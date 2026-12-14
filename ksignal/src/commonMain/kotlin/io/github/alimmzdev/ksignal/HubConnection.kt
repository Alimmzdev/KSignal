package io.github.alimmzdev.ksignal

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

class HubConnection internal constructor(
    private val connect: suspend () -> Transport,
    private val retry: Backoff? = null,
    private val callback: suspend HubConnection.() -> Unit = {},
    private val logger: Logger = Logger {},
    private val pingMs: Long = 15000,
    private val timeoutMs: Long = 30000,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private class Owner(val hub: HubConnection) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Owner>
    }

    private val lock = Mutex()
    private val status = MutableStateFlow(HubState.Disconnected)
    val state = status.asStateFlow()
    private var worker: Job? = null
    private var active: Transport? = null
    private var sequence = 0L
    private val pending = mutableMapOf<String, CompletableDeferred<JsonElement>>()
    private val events = MutableSharedFlow<JsonObject>()

    @PublishedApi internal val json = Json { ignoreUnknownKeys = true }

    @PublishedApi
    internal fun payloads(target: String) = events
        .filter { it.getValue("target").jsonPrimitive.content.equals(target, ignoreCase = true) }
        .map { it.getValue("arguments").jsonArray.single() }

    inline fun <reified T> on(target: String): Flow<T> =
        payloads(target).map { json.decodeFromJsonElement<T>(it) }

    suspend inline fun <reified T> invoke(target: String, args: List<JsonElement> = emptyList()): T {
        val value = call(target, args)
        return if (T::class == Unit::class) Unit as T else json.decodeFromJsonElement<T>(value)
    }

    suspend fun send(target: String, args: List<JsonElement> = emptyList()) {
        val socket = lock.withLock { active ?: throw ConnectionException() }
        write(socket, invocation(target, args, null))
    }

    private suspend fun write(socket: Transport, text: String) {
        try {
            socket.send(text + RS)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            socket.shutdown()
            throw ConnectionException()
        }
    }

    @PublishedApi
    internal suspend fun call(target: String, args: List<JsonElement>): JsonElement {
        val reply = CompletableDeferred<JsonElement>()
        val (socket, id) = lock.withLock {
            val current = active ?: throw ConnectionException()
            val key = (++sequence).toString()
            pending[key] = reply
            current to key
        }
        try {
            write(socket, invocation(target, args, id))
            return reply.await()
        } finally {
            withContext(NonCancellable) { lock.withLock { pending.remove(id) } }
        }
    }

    suspend fun start() {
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

    suspend fun stop() {
        val insideWorker = currentCoroutineContext()[Owner]?.hub === this
        withContext(NonCancellable) {
            val job = lock.withLock { worker } ?: return@withContext
            job.cancel()
            if (!insideWorker) job.join()
        }
    }

    private suspend fun runConnection(ready: CompletableDeferred<Unit>) {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            var transport: Transport? = null
            try {
                val frames = Framer()
                val (socket, messages) = withTimeout(timeoutMs) {
                    val opened = connect()
                    transport = opened
                    write(opened, HANDSHAKE)
                    var batch = emptyList<String>()
                    while (batch.isEmpty()) batch = frames.feed(opened.read())
                    val response = json.parseToJsonElement(batch.first()).jsonObject
                    check("error" !in response && "type" !in response)
                    opened to batch.drop(1)
                }
                lock.withLock {
                    active = socket
                    status.value = HubState.Connected
                }
                attempt = 0
                val resumed = !ready.complete(Unit)
                listen(socket, frames, messages, resumed)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (!ready.isCompleted || retry == null || (e is HubClose && !e.retry)) return
            } finally {
                withContext(NonCancellable) {
                    lock.withLock {
                        active = null
                        pending.values.forEach { it.completeExceptionally(ConnectionException()) }
                        pending.clear()
                    }
                    transport?.shutdown()
                }
            }
            status.value = HubState.Reconnecting
            runCatching { logger.log("Reconnecting") }
            delay(requireNotNull(retry).delayMs(attempt++))
        }
    }

    private suspend fun listen(
        socket: Transport, frames: Framer, initial: List<String>, resumed: Boolean,
    ): Unit = coroutineScope {
        // Keep the reader free to resolve calls made by event collectors.
        val queue = Channel<JsonObject>(256)
        launch { for (event in queue) events.emit(event) }
        launch {
            while (isActive) {
                delay(pingMs)
                write(socket, PING)
            }
        }
        if (resumed) launch { callback(this@HubConnection) }
        var batch = initial
        while (isActive) {
            for (message in batch) {
                val obj = json.parseToJsonElement(message).jsonObject
                when (obj.getValue("type").jsonPrimitive.int) {
                    1 -> check(queue.trySend(obj).isSuccess)
                    3 -> {
                        val id = obj.getValue("invocationId").jsonPrimitive.content
                        val reply = lock.withLock { pending.remove(id) } ?: continue
                        val error = obj["error"]?.jsonPrimitive?.contentOrNull
                        if (error != null) reply.completeExceptionally(CompletionException(error))
                        else reply.complete(obj["result"] ?: JsonNull)
                    }
                    6 -> Unit
                    7 -> throw HubClose(obj["allowReconnect"]?.jsonPrimitive?.booleanOrNull == true)
                }
            }
            batch = withTimeout(timeoutMs) {
                var next = emptyList<String>()
                while (next.isEmpty()) next = frames.feed(socket.read())
                next
            }
        }
    }
}
