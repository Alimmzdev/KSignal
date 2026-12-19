package dev.alimmz.signalr.klient

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** SignalR client created with [HubConnectionBuilder]. Call [start] before invoking methods and [stop] when done. */
public class HubConnection internal constructor(
    private val connect: suspend (TransportAttempt) -> TransportSession,
    private val retry: RetryPolicy? = null,
    private val logger: Logger = Logger {},
    pingMs: Long = 15000,
    timeoutMs: Long = 30000,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val hooks: Lifecycle = Lifecycle(),
    private val priority: List<HubTransport> = listOf(HubTransport.WebSockets),
    private val invocationTimeoutMs: Long? = null,
    private val clientResultTimeoutMs: Long? = null,
    @PublishedApi internal val messagePack: Boolean = false,
    private val protocol: HubProtocol = if (messagePack) MessagePackHubProtocol else JsonHubProtocol,
    private val endpointFactory: (suspend () -> String)? = null,
    metricsEnabled: Boolean = false,
    private val baseUrl: String? = null,
    private val requestDeadline: RequestDeadline = RequestDeadline(),
    logMessageContent: Boolean = false,
    private val diagnostics: DiagnosticLogger = DiagnosticLogger { _, _ -> },
) {
    private val contentLogging = MutableStateFlow(logMessageContent)

    /** Opt in to Debug diagnostics for application messages. Defaults to false and persists across reconnects. */
    public var logMessageContent: Boolean
        get() = contentLogging.value
        set(value) { contentLogging.value = value }

    private data class KeepAlive(val ping: Long, val timeout: Long)
    private val timing = MutableStateFlow(KeepAlive(pingMs, timeoutMs))
    private val timeoutMs: Long get() = timing.value.timeout
    private val endpointOverride = MutableStateFlow<String?>(null)

    /** Changes the next ping interval and subsequent receive and startup deadlines. */
    public fun updateKeepAlive(pingMs: Long, serverTimeoutMs: Long) {
        require(pingMs > 0 && serverTimeoutMs > pingMs)
        timing.value = KeepAlive(pingMs, serverTimeoutMs)
    }

    /** Applies to subsequent HTTP requests. Null restores transport defaults. */
    public fun updateRequestTimeout(timeoutMs: Long?) {
        require(timeoutMs == null || timeoutMs > 0)
        requestDeadline.timeout.value = timeoutMs
    }

    /** Override the next full connection's same-origin URL. Null restores the builder or URL factory. */
    public suspend fun setBaseUrl(url: String?) {
        lock.withLock {
            check(status.value == HubState.Disconnected || status.value == HubState.Reconnecting) {
                "Change the hub URL only while disconnected or reconnecting"
            }
            endpointOverride.value = url?.let { validateEndpoint(requireNotNull(baseUrl), it, emptySet()) }
        }
    }

    private class Owner(val hub: HubConnection) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Owner>
    }

    private val stats = if (metricsEnabled) MutableStateFlow(HubMetrics()) else null
    /** Enabled by withMetrics(). Values accumulate across reconnects and restarts. */
    public val metrics: StateFlow<HubMetrics>? = stats?.asStateFlow()

    private val lock = Mutex()
    private val status = MutableStateFlow(HubState.Disconnected)
    /** Current lifecycle state including reconnect transitions. */
    public val state: StateFlow<HubState> = status.asStateFlow()
    private val selectedTransport = MutableStateFlow<HubTransport?>(null)
    /** The transport that completed the handshake, or null outside an active session. */
    public val activeTransport: StateFlow<HubTransport?> = selectedTransport.asStateFlow()
    private val failures = MutableStateFlow<List<TransportFailure>>(emptyList())
    /** Startup failures in the latest connection or reconnection round, in priority order. */
    public val transportFailures: StateFlow<List<TransportFailure>> = failures.asStateFlow()
    private val negotiatedId = MutableStateFlow<String?>(null)
    /** Negotiated identifier, or null when unavailable. */
    public val connectionId: String? get() = negotiatedId.value
    /** Observe identifier changes across sessions. */
    public val connectionIds: StateFlow<String?> = negotiatedId.asStateFlow()
    private val listeners = MutableStateFlow<Map<Job, String>>(emptyMap())
    private var worker: Job? = null
    private var active: TransportSession? = null
    private var sequence = 0L
    private val pending = mutableMapOf<String, CompletableDeferred<JsonElement>>()
    private val streams = mutableMapOf<String, Channel<JsonElement>>()
    private val events = MutableSharedFlow<JsonObject>()

    @PublishedApi internal val json: Json = Json { ignoreUnknownKeys = true }

    @PublishedApi
    internal inline fun <reified T> decodeValue(value: JsonElement): T {
        if (messagePack && (T::class == ByteArray::class || T::class == MessagePackTimestamp::class ||
                T::class == MessagePackExtension::class)) {
            if (value === JsonNull && null is T) return null as T
            return value.specialPayload() as? T ?: error("Unexpected MessagePack value")
        }
        return json.decodeFromJsonElement<T>(value)
    }

    @PublishedApi
    internal inline fun <reified T> encodeValue(value: T): JsonElement {
        if (messagePack) specialValue(value)?.let { return it }
        return json.encodeToJsonElement<T>(value)
    }

    private val results = ResultRegistry()

    /** Register one result provider per target. Unit input represents zero arguments. */
    public inline fun <reified A, reified R> onResult(
        target: String, crossinline handler: suspend (A) -> R,
    ): ResultRegistration = onResultArguments<R>(target) { args ->
        val value = if (A::class == Unit::class && args.isEmpty()) Unit as A
            else decodeValue<A>(args.single())
        handler(value)
    }

    /** Answer a server invocation with two typed arguments. */
    public inline fun <reified A, reified B, reified R> onResultPair(
        target: String, crossinline handler: suspend (A, B) -> R,
    ): ResultRegistration = onResultArguments<R>(target) { args ->
        require(args.size == 2)
        handler(decodeValue<A>(args[0]), decodeValue<B>(args[1]))
    }

    /** Answer a server invocation using its raw JSON argument array. */
    public inline fun <reified R> onResultArguments(
        target: String, crossinline handler: suspend (JsonArray) -> R,
    ): ResultRegistration = registerResult(target) { args ->
        val value = handler(args)
        if (R::class == Unit::class && value is Unit) null else encodeValue<R>(value)
    }

    @PublishedApi
    internal fun registerResult(target: String, handler: ResultHandler): ResultRegistration = results.register(target, handler)

    /** Collect future invocations of [target] as JSON argument arrays. */
    public fun onArguments(target: String): Flow<JsonArray> = events
        .filter { it.getValue("target").jsonPrimitive.content.equals(target, ignoreCase = true) }
        .map { it.getValue("arguments").jsonArray }

    /** Collect typed events for [target]. Begin collecting before the server emits events. */
    public inline fun <reified T> on(target: String): Flow<T> = onArguments(target).map {
        if (T::class == Unit::class && it.isEmpty()) Unit as T
        else decodeValue<T>(it.single())
    }

    /** Decode two event arguments as an ordered pair. */
    public inline fun <reified A, reified B> onPair(target: String): Flow<Pair<A, B>> =
        onArguments(target).map {
            require(it.size == 2) { "Expected two event arguments" }
            decodeValue<A>(it[0]) to decodeValue<B>(it[1])
        }

    /** Register immediately. The supplied scope owns the listener across reconnects. */
    public fun listen(scope: CoroutineScope, target: String, handler: suspend (JsonArray) -> Unit): Job {
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            onArguments(target).collect(handler)
        }
        listeners.update { it + (job to target) }
        job.invokeOnCompletion { listeners.update { entries -> entries - job } }
        return job
    }

    /** Cancel a listener job registered with [listen]. */
    public fun off(listener: Job) {
        if (listener in listeners.value) listener.cancel()
    }

    /** Remove listeners registered through [listen] for this target. */
    public fun off(target: String) {
        listeners.value.forEach { (job, name) ->
            if (name.equals(target, ignoreCase = true)) job.cancel()
        }
    }

    /** Each collection starts a separate server stream on the current connection. */
    public inline fun <reified T> stream(target: String, args: List<JsonElement> = emptyList()): Flow<T> =
        streamItems(target, args).map { decodeValue<T>(it) }

    /** Start a server stream with Kotlin arguments on each collection. */
    public inline fun <reified T> stream(target: String, first: Any?, vararg rest: Any?): Flow<T> =
        stream<T>(target, arguments(first, rest, messagePack))

    /** Upload one or more flows while collecting results from the same invocation. */
    public inline fun <reified Result> duplex(
        target: String, first: HubInput, vararg rest: HubInput,
        args: List<JsonElement> = emptyList(),
    ): Flow<Result> = streamItems(target, args, listOf(first, *rest)).map { decodeValue<Result>(it) }

    @PublishedApi
    internal fun streamItems(
        target: String, args: List<JsonElement>, inputs: List<HubInput> = emptyList(),
    ): Flow<JsonElement> = flow {
        val items = Channel<JsonElement>(256)
        val (socket, id, ids) = lock.withLock {
            val current = active ?: throw ConnectionException()
            val key = (++sequence).toString()
            streams[key] = items
            Triple(current, key, List(inputs.size) { (++sequence).toString() })
        }
        try {
            write(socket, invocation(target, args, id, streaming = true, uploadIds = ids))
            if (inputs.isEmpty()) {
                for (item in items) emit(item)
            } else {
                val ended = CompletableDeferred<Unit>()
                withInputs(socket, inputs, ids, ended) { producers ->
                    items.invokeOnClose {
                        ended.complete(Unit)
                        producers.cancel()
                    }
                    for (item in items) emit(item)
                }
            }
        } finally {
            withContext(NonCancellable) {
                // Completion and disconnect already remove their registrations.
                val unfinished = lock.withLock { streams.remove(id) != null }
                items.cancel()
                if (unfinished) cancelStream(socket, id)
            }
        }
    }

    private suspend fun cancelStream(socket: TransportSession, id: String) {
        // Best effort. Preserve the collector's original exception or cancellation.
        try {
            withTimeoutOrNull(minOf(timeoutMs, 1000L)) { write(socket, cancelInvocation(id)) }
        } catch (_: ConnectionException) {
            diagnostics.record(LogLevel.Warning, "Stream cancellation failed")
        }
    }

    /** Send Kotlin arguments without waiting for a hub completion. */
    public suspend fun send(target: String, first: Any?, vararg rest: Any?): Unit =
        send(target, arguments(first, rest, messagePack))

    /** Invoke with Kotlin arguments and await a typed result. Server errors throw [CompletionException]. */
    public suspend inline fun <reified T> invoke(target: String, first: Any?, vararg rest: Any?): T =
        invoke<T>(target, arguments(first, rest, messagePack))

    /** Invoke with JSON arguments and await the matching completion. Use Unit for a void result. */
    public suspend inline fun <reified T> invoke(target: String, args: List<JsonElement> = emptyList()): T {
        val value = call(target, args)
        return if (T::class == Unit::class) Unit as T else decodeValue<T>(value)
    }

    /** Collect one input stream and await the hub method's result. */
    public suspend inline fun <reified Item, reified Result> upload(
        target: String,
        items: Flow<Item>,
        args: List<JsonElement> = emptyList(),
    ): Result {
        return upload<Result>(target, hubInput(items), args = args)
    }

    /** Inputs follow the order of the hub method's streaming parameters. */
    public suspend inline fun <reified Result> upload(
        target: String, first: HubInput, vararg rest: HubInput,
        args: List<JsonElement> = emptyList(),
    ): Result {
        val value = call(target, args, listOf(first, *rest))
        return if (Result::class == Unit::class) Unit as Result else decodeValue<Result>(value)
    }

    /** Send JSON arguments without waiting for a return value. */
    public suspend fun send(target: String, args: List<JsonElement> = emptyList()) {
        val socket = lock.withLock { active ?: throw ConnectionException() }
        write(socket, invocation(target, args, null))
    }

    private suspend fun write(socket: TransportSession, message: JsonObject) {
        val logging = logMessageContent
        if (socket is StatefulSession) socket.write(message)
        else transmit(socket) {
            when {
                protocol === JsonHubProtocol -> socket.send(message.toString() + RS)
                protocol.transferFormat == TransferFormat.Binary -> socket.sendBinary(protocol.encode(message))
                else -> socket.send(protocol.encode(message).decodeToString(throwOnInvalidSequence = true))
            }
        }
        if (logging && logMessageContent) diagnostics.recordContent("Sent", message)
    }

    private suspend fun transmit(socket: TransportSession, send: suspend () -> Unit) {
        try {
            send()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            socket.shutdown()
            if (e is ConnectionException) throw e
            throw ConnectionStageException(ConnectionStage.Send)
        }
    }

    @PublishedApi
    internal suspend fun call(
        target: String,
        args: List<JsonElement>,
        inputs: List<HubInput> = emptyList(),
    ): JsonElement {
        val started = stats?.let { TimeSource.Monotonic.markNow() }
        stats?.update { it.copy(activeCalls = it.activeCalls + 1) }
        try {
            val limit = invocationTimeoutMs
            val result = if (limit == null) callOnce(target, args, inputs)
                else withTimeoutOrNull(limit) { callOnce(target, args, inputs) }
                    ?: throw InvocationTimeoutException(limit)
            val duration = started?.elapsedNow()?.inWholeMicroseconds
            stats?.update { it.copy(successfulCalls = it.successfulCalls + 1, lastCallDurationUs = duration) }
            return result
        } catch (e: CancellationException) {
            stats?.update { it.copy(cancelledCalls = it.cancelledCalls + 1) }
            throw e
        } catch (e: Exception) {
            val timeout = e is InvocationTimeoutException
            stats?.update { it.copy(failedCalls = it.failedCalls + 1,
                timedOutCalls = it.timedOutCalls + if (timeout) 1 else 0) }
            diagnostics.record(LogLevel.Warning, if (timeout) "Invocation timed out" else "Invocation failed")
            throw e
        } finally {
            stats?.update { it.copy(activeCalls = it.activeCalls - 1) }
        }
    }

    private suspend fun callOnce(target: String, args: List<JsonElement>, inputs: List<HubInput>): JsonElement {
        val reply = CompletableDeferred<JsonElement>()
        val (socket, id, ids) = lock.withLock {
            val current = active ?: throw ConnectionException()
            val key = (++sequence).toString()
            pending[key] = reply
            Triple(current, key, List(inputs.size) { (++sequence).toString() })
        }
        try {
            write(socket, invocation(target, args, id, uploadIds = ids))
            if (inputs.isEmpty()) return reply.await()
            return withInputs(socket, inputs, ids, reply) { reply.await() }
        } finally {
            withContext(NonCancellable) { lock.withLock { pending.remove(id) } }
        }
    }

    private suspend fun <R> withInputs(
        socket: TransportSession,
        inputs: List<HubInput>,
        ids: List<String>,
        ended: Deferred<*>,
        receive: suspend (Job) -> R,
    ): R {
        val finished = BooleanArray(inputs.size)
        try {
            return coroutineScope {
                val producers = launch {
                    val group = coroutineContext.job
                    inputs.forEachIndexed { index, input ->
                        launch {
                            val id = ids[index]
                            try {
                                input.encode(this@HubConnection).collect { item ->
                                    ensureActive()
                                    write(socket, uploadItem(id, item))
                                    // Let sibling inputs and the reader run on single-threaded targets.
                                    yield()
                                }
                                ensureActive()
                                write(socket, uploadCompletion(id))
                                finished[index] = true
                            } catch (e: CancellationException) {
                                // A source can cancel itself without cancelling its collector.
                                if (group.isActive) this@coroutineScope.cancel(e)
                                throw e
                            }
                        }
                    }
                }
                try {
                    receive(producers)
                } finally {
                    producers.cancel()
                }
            }
        } finally {
            // All producers have joined. Use a single cleanup budget for the invocation.
            if (!ended.isCompleted) withContext(NonCancellable) {
                withTimeoutOrNull(minOf(timeoutMs, 1000L)) {
                    ids.forEachIndexed { index, id ->
                        if (!finished[index]) try {
                            write(socket, uploadCompletion(id, failed = true))
                        } catch (_: ConnectionException) {
                            diagnostics.record(LogLevel.Warning, "Upload cleanup failed")
                        }
                    }
                }
            }
        }
    }

    /** Open the transport and await the SignalR handshake. Handle initial connection failures at the call site. */
    public suspend fun start() {
        val ready = CompletableDeferred<Unit>()
        val job = lock.withLock {
            check(worker?.isCompleted != false) { "Connection already started" }
            status.value = HubState.Connecting
            val scope = CoroutineScope(dispatcher)
            scope.launch(Owner(this), start = CoroutineStart.LAZY) {
                runConnection(ready)
            }.also {
                worker = it
                it.invokeOnCompletion {
                    status.value = HubState.Disconnected
                    ready.completeExceptionally(ConnectionException())
                    scope.cancel()
                }
                it.start()
            }
        }
        try {
            ready.await()
        } catch (e: Exception) {
            withContext(NonCancellable) { job.cancelAndJoin() }
            throw e
        }
    }

    /** Stop reconnect attempts and release session resources. The caller retains ownership of the HTTP client. */
    public suspend fun stop() {
        val insideWorker = currentCoroutineContext()[Owner]?.hub === this
        withContext(NonCancellable) {
            val job = lock.withLock {
                val current = worker?.takeUnless { it.isCompleted } ?: return@withContext
                status.value = HubState.Disconnecting
                current.cancel()
                current
            }
            if (!insideWorker) job.join()
        }
    }

    private suspend fun runConnection(ready: CompletableDeferred<Unit>) {
        var lastId: String? = null
        var connected = false
        var cause = DisconnectInfo(DisconnectCause.Stopped, null)
        try {
            runAttempts(ready) {
                if (it.cause == DisconnectCause.Stopped) connected = true
                cause = it
                lastId = it.connectionId
            }
        } finally {
            if (connected) {
                val end = if (currentCoroutineContext().isActive) cause
                    else DisconnectInfo(DisconnectCause.Stopped, lastId)
                status.value = HubState.Disconnecting
                withContext(NonCancellable) {
                    withTimeoutOrNull(timeoutMs) {
                        hooks.closed.notifyEach(logger) { it(this@HubConnection, end) }
                    }
                }
            }
        }
    }

    private suspend fun runAttempts(ready: CompletableDeferred<Unit>, report: (DisconnectInfo) -> Unit) {
        var attempt = 0
        var outageStart = TimeSource.Monotonic.markNow()
        var endpoint: String? = null
        var candidates = priority
        var lastId: String? = null
        while (currentCoroutineContext().isActive) {
            var transport: TransportSession? = null
            var pendingError: ConnectionException = ConnectionException()
            val failure: DisconnectInfo
            if (candidates == priority) failures.value = emptyList()
            val opening = TransportAttempt(candidates)
            var established = false
            try {
                val frames = HubReader(messagePack, protocol = protocol)
                val workerScope = CoroutineScope(currentCoroutineContext())
                val (socket, messages) = withTimeout(timeoutMs) {
                    if (endpoint == null) endpoint = atStage(ConnectionStage.Connect) {
                        endpointOverride.value ?: endpointFactory?.invoke()
                    }
                    opening.endpoint = endpoint
                    val raw = connect(opening)
                    val opened = when {
                        stats == null -> raw
                        raw is StatefulSession -> raw.apply { observeSessions { MeteredSession(it, stats) } }
                        else -> MeteredSession(raw, stats)
                    }
                    transport = opened
                    opened.start(workerScope)
                    opening.stage = ConnectionStage.Handshake
                    diagnostics.record(LogLevel.Debug, "Starting hub handshake")
                    atStage(ConnectionStage.Handshake) {
                        val handshake = buildJsonObject {
                            put("protocol", protocol.name)
                            put("version", if (opened is StatefulSession) 2 else protocol.version)
                        }
                        transmit(opened) { opened.send(handshake.toString() + RS) }
                        var batch = emptyList<JsonObject>()
                        while (batch.isEmpty()) batch = readBatch(frames, opened)
                        val response = batch.first()
                        if ("error" in response) {
                            throw ConnectionStageException(
                                ConnectionStage.Handshake,
                                serverError = response["error"]?.jsonPrimitive?.contentOrNull,
                            )
                        }
                        check("type" !in response)
                        opened to batch.drop(1)
                    }
                }
                lock.withLock {
                    currentCoroutineContext().ensureActive()
                    active = socket
                    established = true
                    selectedTransport.value = opening.selected ?: candidates.first()
                    lastId = socket.connectionId
                    negotiatedId.value = lastId
                    report(DisconnectInfo(DisconnectCause.Stopped, lastId))
                    status.value = HubState.Connected
                }
                if (ready.isCompleted) stats?.update { it.copy(reconnects = it.reconnects + 1) }
                attempt = 0
                diagnostics.record(LogLevel.Info, "Hub connected")
                opening.stage = ConnectionStage.Receive
                val resumed = !ready.complete(Unit)
                listen(socket, frames, messages, resumed)
                return
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val error = when (e) {
                    is TimeoutCancellationException -> ConnectionTimeoutException(opening.stage)
                    is ConnectionException -> e
                    else -> ConnectionStageException(opening.stage)
                }
                if (e !is HubClose) stats?.update {
                    it.copy(connectionFailures = it.connectionFailures + 1,
                        lastFailureStage = (error as? ConnectionStageException)?.stage ?: opening.stage,
                        lastHttpStatus = (error as? ConnectionStageException)?.statusCode)
                }
                val selected = opening.selected
                if (!established && selected != null) {
                    failures.value = failures.value + TransportFailure(selected, error)
                    diagnostics.record(LogLevel.Warning, "$selected startup failed during ${opening.stage}")
                    // A hub rejection applies to all transports. A failed open or dropped
                    // handshake can instead be retried with a fresh negotiation and framer.
                    val rejected = error is ConnectionStageException &&
                        (error.serverError != null || error.statusCode == 401 || error.statusCode == 403)
                    if (!rejected && opening.remaining.isNotEmpty()) {
                        candidates = opening.remaining
                        continue
                    }
                }
                if (e is HubClose) {
                    diagnostics.record(LogLevel.Info, "Server closed the connection")
                } else {
                    pendingError = error
                    val warning = when (error) {
                        is ConnectionStageException -> error.message
                        is ConnectionTimeoutException -> error.message
                        else -> null
                    }
                    diagnostics.record(LogLevel.Warning, warning ?: "Hub connection failed during ${opening.stage}")
                }
                failure = when {
                    e is HubClose -> DisconnectInfo(DisconnectCause.ServerClose, lastId, e.reason)
                    error is ConnectionTimeoutException -> DisconnectInfo(DisconnectCause.Timeout, lastId, failure = error)
                    else -> DisconnectInfo(DisconnectCause.ConnectionLost, lastId, failure = error)
                }
                report(failure)
                if (!ready.isCompleted) {
                    ready.completeExceptionally(error)
                    return
                }
                if (retry == null || (e is HubClose && !e.retry)) return
            } finally {
                withContext(NonCancellable) {
                    lock.withLock {
                        active = null
                        selectedTransport.value = null
                        negotiatedId.value = null
                        pending.values.forEach { it.completeExceptionally(pendingError) }
                        pending.clear()
                        streams.values.forEach { it.close(pendingError) }
                        streams.clear()
                    }
                    transport?.close()
                }
            }
            if (attempt == 0) outageStart = TimeSource.Monotonic.markNow()
            val context = RetryContext(attempt, outageStart.elapsedNow().inWholeMilliseconds, failure)
            val waitMs = try {
                requireNotNull(retry).nextDelayMs(context)?.also { require(it >= 0) } ?: return
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                diagnostics.record(LogLevel.Warning, "Retry policy failed")
                return
            }
            lock.withLock {
                currentCoroutineContext().ensureActive()
                status.value = HubState.Reconnecting
            }
            if (attempt == 0) hooks.reconnecting.notifyEach(logger) { it(this, failure) }
            runCatching { logger.log("Reconnecting") }
            diagnostics.record(LogLevel.Info, "Reconnecting")
            if (waitMs == 0L) yield() else delay(waitMs)
            stats?.update { it.copy(reconnectAttempts = it.reconnectAttempts + 1) }
            attempt++
            endpoint = null
            candidates = priority
        }
    }

    private suspend fun readBatch(reader: HubReader, socket: TransportSession): List<JsonObject> {
        val batch = reader.read(socket)
        if (batch.isNotEmpty()) stats?.update { it.copy(messagesReceived = it.messagesReceived + batch.size) }
        return batch
    }

    private suspend fun listen(
        socket: TransportSession, frames: HubReader, initial: List<JsonObject>, resumed: Boolean,
    ): Unit = coroutineScope {
        // Keep the reader free to resolve calls made by event collectors.
        val requests = ClientRequests(this, results, clientResultTimeoutMs) { write(socket, it) }
        val queue = Channel<JsonObject>(256)
        launch { for (event in queue) events.emit(event) }
        if (!socket.inherentKeepAlive) launch {
            while (isActive) {
                val current = timing.value
                // Reschedule only the sleep. Never cancel a write in progress.
                if (withTimeoutOrNull(current.ping) { timing.first { it.ping != current.ping } } != null) continue
                write(socket, pingMessage)
            }
        }
        if (resumed) launch {
            hooks.reconnected.notifyEach(logger) { it(this@HubConnection) }
        }
        val session = socket as? StatefulSession
        var reader = frames
        var batch = initial
        while (isActive) {
            for (obj in batch) {
                if (session != null && !session.accept(obj)) continue
                val type = obj.getValue("type").jsonPrimitive.int
                if (logMessageContent) diagnostics.recordContent("Received", obj)
                when (type) {
                    1 -> {
                        obj["invocationId"]?.jsonPrimitive?.contentOrNull?.let { requests.dispatch(it, obj) }
                        check(queue.trySend(obj).isSuccess)
                    }
                    2 -> {
                        val id = obj.getValue("invocationId").jsonPrimitive.content
                        val items = lock.withLock { streams[id] }
                        if (items != null && items.trySend(obj.getValue("item")).isFailure) {
                            // A slow stream must never block unrelated completions or pings.
                            if (lock.withLock { streams.remove(id) != null }) {
                                items.close(StreamBufferOverflowException())
                                launch { cancelStream(socket, id) }
                            }
                        }
                    }
                    3 -> {
                        val id = obj.getValue("invocationId").jsonPrimitive.content
                        val error = obj["error"]?.jsonPrimitive?.contentOrNull?.let(::CompletionException)
                        val (reply, stream) = lock.withLock { pending.remove(id) to streams.remove(id) }
                        stream?.close(error)
                        if (error != null) reply?.completeExceptionally(error)
                        else reply?.complete(obj["result"] ?: JsonNull)
                    }
                    5 -> requests.cancel(obj.getValue("invocationId").jsonPrimitive.content)
                    6 -> Unit
                    7 -> throw HubClose(
                        obj["allowReconnect"]?.jsonPrimitive?.booleanOrNull == true,
                        obj["error"]?.jsonPrimitive?.contentOrNull
                    )
                }
                if (type in 1..5) session?.acknowledge()
            }
            batch = try {
                if (socket.inherentKeepAlive) readBatch(reader, socket) else withTimeout(timeoutMs) {
                    var next = emptyList<JsonObject>()
                    while (next.isEmpty()) next = readBatch(reader, socket)
                    next
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (session == null || e is HubClose || e is InvalidHubPayload) throw e
                stats?.update { it.copy(reconnectAttempts = it.reconnectAttempts + 1) }
                status.value = HubState.Reconnecting
                diagnostics.record(LogLevel.Info, "Resuming WebSocket session")
                reader = HubReader(messagePack, handshake = false)
                val replay = withTimeout(timeoutMs) {
                    session.recover()
                    var messages = emptyList<JsonObject>()
                    while (messages.isEmpty()) messages = readBatch(reader, socket)
                    val first = messages.first()
                    if (first["type"]?.jsonPrimitive?.int == 7) {
                        throw HubClose(first["allowReconnect"]?.jsonPrimitive?.booleanOrNull == true,
                            first["error"]?.jsonPrimitive?.contentOrNull)
                    }
                    check(first.getValue("type").jsonPrimitive.int == 9)
                    session.accept(first)
                    messages.drop(1)
                }
                currentCoroutineContext().ensureActive()
                stats?.update { it.copy(reconnects = it.reconnects + 1, statefulResumes = it.statefulResumes + 1) }
                diagnostics.record(LogLevel.Info, "WebSocket session resumed")
                status.value = HubState.Connected
                replay
            }
        }
    }
}
