package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.http.Url

class HubConnectionBuilder private constructor(private val url: String) {
    companion object {
        fun create(url: String) = HubConnectionBuilder(url)
    }

    private var client: HttpClient? = null
    private var transport = HubTransport.WebSockets
    private var replayBytes = 0
    private var messagePack = false
    private var fallback: List<HubTransport>? = null
    private var trustedOrigins = emptySet<Url>()
    private var skip = false
    private var token: suspend () -> String? = { null }
    private var retry: RetryPolicy? = null
    private var endpoint: (suspend () -> String)? = null
    private val hooks = Lifecycle()
    private var logger = Logger {}
    private var diagnostics = DiagnosticLogger { _, _ -> }
    private var headers = emptyMap<String, String>()
    private var webSocketHeaders = emptyMap<String, String>()
    private var authentication = WebSocketAuthentication.Query
    private var invocationTimeout: Long? = null
    private var clientResultTimeout: Long? = null
    private var ping = 15000L
    private var timeout = 30000L

    fun withHttpClient(value: HttpClient) = apply { client = value }
    /** Use SignalR MessagePack v1 over binary-capable transports. */
    fun withMessagePack() = apply { messagePack = true }

    fun withTransport(value: HubTransport) = apply {
        transport = value
        fallback = null
    }

    /** Try the supplied transports in order, or WebSockets, SSE and Long Polling by default. */
    fun withAutomaticTransportFallback(vararg priority: HubTransport) = apply {
        val order = priority.toList().ifEmpty {
            listOf(HubTransport.WebSockets, HubTransport.ServerSentEvents, HubTransport.LongPolling)
        }
        require(order.distinct().size == order.size) { "Transport priorities must be unique" }
        fallback = order
    }

    /** Allow SignalR negotiation redirects to these additional HTTPS origins. */
    fun withTrustedRedirectOrigins(vararg origins: String) = apply {
        trustedOrigins = origins.map(::trustedOrigin).toSet()
    }

    fun skipNegotiation(value: Boolean = true) = apply { skip = value }
    fun withAccessTokenFactory(factory: suspend () -> String?) = apply { token = factory }
    /** Request ASP.NET Core 8+ session recovery over negotiated WebSockets. */
    fun withStatefulReconnect(bufferSizeBytes: Int = 100_000) = apply {
        require(bufferSizeBytes > 0)
        replayBytes = bufferSizeBytes
    }

    fun withAutomaticReconnect(policy: Backoff = Backoff()) = apply { retry = policy }

    fun withAutomaticReconnect(policy: RetryPolicy) = apply { retry = policy }

    /** Limit full reconnect rounds per outage. Zero disables full reconnects. */
    fun withAutomaticReconnect(maxAttempts: Int, policy: RetryPolicy = Backoff()) = apply {
        retry = policy.limitedTo(maxAttempts)
    }

    /** Resolve once per fresh session attempt. Additional HTTPS origins receive credentials. */
    fun withUrlFactory(vararg additionalOrigins: String, factory: suspend () -> String) = apply {
        val allowed = additionalOrigins.map(::trustedOrigin).toSet()
        endpoint = { validateEndpoint(url, factory(), allowed) }
    }

    fun onReconnected(block: suspend HubConnection.() -> Unit) = apply { hooks.reconnected += block }
    fun onReconnecting(block: suspend HubConnection.(DisconnectInfo) -> Unit) =
        apply { hooks.reconnecting += block }
    fun onClosed(block: suspend HubConnection.(DisconnectInfo) -> Unit) =
        apply { hooks.closed += block }
    fun withLogger(value: Logger) = apply { logger = value }
    fun withDiagnostics(value: DiagnosticLogger) = apply { diagnostics = value }
    fun withNegotiationHeaders(values: Map<String, String>) = apply { headers = values.toMap() }
    fun withWebSocketHeaders(values: Map<String, String>) = apply { webSocketHeaders = values.toMap() }
    fun withWebSocketAuthentication(value: WebSocketAuthentication) = apply { authentication = value }

    /** Total deadline for an outgoing invoke or upload, disabled by default. */
    fun withInvocationTimeout(timeoutMs: Long) = apply {
        require(timeoutMs > 0)
        invocationTimeout = timeoutMs
    }

    /** Time allowed for an incoming result handler, disabled by default. */
    fun withClientResultTimeout(timeoutMs: Long) = apply {
        require(timeoutMs > 0)
        clientResultTimeout = timeoutMs
    }

    fun withKeepAlive(pingMs: Long, serverTimeoutMs: Long) = apply {
        require(pingMs > 0 && serverTimeoutMs > pingMs)
        ping = pingMs
        timeout = serverTimeoutMs
    }

    fun build(): HubConnection {
        val http = requireNotNull(client) { "Supply an HttpClient" }
        require(!skip || (fallback == null && transport == HubTransport.WebSockets)) { "Only WebSockets can skip negotiation" }
        require(replayBytes == 0 || (!skip && fallback == null && transport == HubTransport.WebSockets)) {
            "Stateful reconnect requires negotiated WebSockets"
        }
        val direct = skip
        val factory = token
        val options = SocketOptions(headers, webSocketHeaders, authentication, transport, trustedOrigins, messagePack, replayBytes)
        val priority = (fallback ?: listOf(transport)).filterNot {
            messagePack && it == HubTransport.ServerSentEvents
        }
        require(priority.isNotEmpty()) { "MessagePack requires WebSockets or Long Polling" }
        val diagnosticLogger = diagnostics
        return HubConnection(
            { attempt ->
                attempt.stage = ConnectionStage.Authentication
                val credential = atStage(ConnectionStage.Authentication) { factory()?.takeIf { it.isNotBlank() } }
                openTransport(http, attempt.endpoint ?: url, direct, credential, options, diagnosticLogger, attempt, factory)
            },
            retry, logger = logger, pingMs = ping, timeoutMs = timeout, hooks = hooks.snapshot(), diagnostics = diagnosticLogger,
            invocationTimeoutMs = invocationTimeout, clientResultTimeoutMs = clientResultTimeout,
            priority = priority, messagePack = messagePack, endpointFactory = endpoint,
        )
    }
}
