package dev.alimmz.signalr.klient

import io.ktor.client.HttpClient
import io.ktor.http.Url

/** Configures a SignalR connection. Supply a client via [withHttpClient] before calling [build]. */
public class HubConnectionBuilder private constructor(private val url: String) {
    /** Factory for hub connection builders. */
    public companion object {
        /** Begin configuration with the HTTP or HTTPS hub URL. */
        public fun create(url: String): HubConnectionBuilder = HubConnectionBuilder(url)
    }

    private var client: HttpClient? = null
    private var transport = HubTransport.WebSockets
    private var replayBytes = 0
    private var protocol: HubProtocol = JsonHubProtocol
    private var custom: Transport? = null
    private var fallback: List<HubTransport>? = null
    private var trustedOrigins = emptySet<Url>()
    private var skip = false
    private var token: (suspend () -> String?)? = null
    private var requestTimeout: Long? = null
    private var retry: RetryPolicy? = null
    private var endpoint: (suspend () -> String)? = null
    private val hooks = Lifecycle()
    private var logger = Logger {}
    private var metricsEnabled = false
    private var logMessageContent = false
    private var diagnostics = DiagnosticLogger { _, _ -> }
    private var headers = emptyMap<String, String>()
    private var webSocketHeaders = emptyMap<String, String>()
    private var authentication = WebSocketAuthentication.Query
    private var invocationTimeout: Long? = null
    private var clientResultTimeout: Long? = null
    private var ping = 15000L
    private var timeout = 30000L

    /** Use a caller-owned Ktor client. Install WebSockets for WebSocket connections. */
    public fun withHttpClient(value: HttpClient): HubConnectionBuilder = apply { client = value }
    /** Use SignalR MessagePack v1 over binary-capable transports. */
    public fun withMessagePack(): HubConnectionBuilder = withHubProtocol(MessagePackHubProtocol)

    /** Select the hub message codec. JSON is the default. */
    public fun withHubProtocol(value: HubProtocol): HubConnectionBuilder = apply {
        require(value.name.isNotBlank() && value.version > 0)
        protocol = value
    }

    /** Use a custom transport implementation. */
    public fun withTransport(value: Transport): HubConnectionBuilder = apply {
        require(value.name.isNotBlank())
        custom = value
        transport = HubTransport.Custom
        fallback = null
    }

    /** Select a built-in transport for the connection. */
    public fun withTransport(value: HubTransport): HubConnectionBuilder = apply {
        require(value != HubTransport.Custom) { "Supply a Transport instance" }
        custom = null
        transport = value
        fallback = null
    }

    /** Try the supplied transports in order, or WebSockets, SSE and Long Polling by default. */
    public fun withAutomaticTransportFallback(vararg priority: HubTransport): HubConnectionBuilder = apply {
        val order = priority.toList().ifEmpty {
            listOf(HubTransport.WebSockets, HubTransport.ServerSentEvents, HubTransport.LongPolling)
        }
        require(order.distinct().size == order.size) { "Transport priorities must be unique" }
        require(custom == null && HubTransport.Custom !in order) { "Fallback requires built-in transports" }
        fallback = order
    }

    /** Allow SignalR negotiation redirects to these additional HTTPS origins. */
    public fun withTrustedRedirectOrigins(vararg origins: String): HubConnectionBuilder = apply {
        trustedOrigins = origins.map(::trustedOrigin).toSet()
    }

    /** Connect directly over WebSockets. Incompatible with fallback and stateful reconnect. */
    public fun skipNegotiation(value: Boolean = true): HubConnectionBuilder = apply { skip = value }
    /** Resolve credentials on connection attempts. Return null to connect anonymously. */
    public fun withAccessTokenFactory(factory: suspend () -> String?): HubConnectionBuilder = apply { token = factory }
    /** Request ASP.NET Core 8+ session recovery over negotiated WebSockets. */
    public fun withStatefulReconnect(bufferSizeBytes: Int = 100_000): HubConnectionBuilder = apply {
        require(bufferSizeBytes > 0)
        replayBytes = bufferSizeBytes
    }

    /** Retry lost connections with exponential backoff. */
    public fun withAutomaticReconnect(policy: Backoff = Backoff()): HubConnectionBuilder = apply { retry = policy }

    /** Consult the supplied policy after a connection loss. */
    public fun withAutomaticReconnect(policy: RetryPolicy): HubConnectionBuilder = apply { retry = policy }

    /** Limit full reconnect rounds per outage. Zero disables full reconnects. */
    public fun withAutomaticReconnect(maxAttempts: Int, policy: RetryPolicy = Backoff()): HubConnectionBuilder = apply {
        retry = policy.limitedTo(maxAttempts)
    }

    /** Resolve once per fresh session attempt. Additional HTTPS origins receive credentials. */
    public fun withUrlFactory(vararg additionalOrigins: String, factory: suspend () -> String): HubConnectionBuilder = apply {
        val allowed = additionalOrigins.map(::trustedOrigin).toSet()
        endpoint = { validateEndpoint(url, factory(), allowed) }
    }

    /** Run after reconnection, for example to restore server subscriptions. */
    public fun onReconnected(block: suspend HubConnection.() -> Unit): HubConnectionBuilder = apply { hooks.reconnected += block }
    /** Observe the cause before reconnecting. */
    public fun onReconnecting(block: suspend HubConnection.(DisconnectInfo) -> Unit): HubConnectionBuilder =
        apply { hooks.reconnecting += block }
    /** Run when the connection closes without further retries. */
    public fun onClosed(block: suspend HubConnection.(DisconnectInfo) -> Unit): HubConnectionBuilder =
        apply { hooks.closed += block }
    /** Receive lifecycle log messages. */
    public fun withLogger(value: Logger): HubConnectionBuilder = apply { logger = value }
    /** Expose cumulative counters through [HubConnection.metrics]. */
    public fun withMetrics(enabled: Boolean = true): HubConnectionBuilder = apply { metricsEnabled = enabled }
    /** Emit application messages to withDiagnostics at Debug level. Payloads may contain private data. */
    public fun withMessageContentLogging(enabled: Boolean = true): HubConnectionBuilder = apply {
        logMessageContent = enabled
    }

    /** Receive structured log levels and diagnostic messages. */
    public fun withDiagnostics(value: DiagnosticLogger): HubConnectionBuilder = apply { diagnostics = value }
    /** Attach additional headers to negotiation requests. */
    public fun withNegotiationHeaders(values: Map<String, String>): HubConnectionBuilder = apply { headers = values.toMap() }
    /** Configure native WebSocket upgrade headers. Browsers restrict custom headers. */
    public fun withWebSocketHeaders(values: Map<String, String>): HubConnectionBuilder = apply { webSocketHeaders = values.toMap() }
    /** Choose query or bearer authentication for WebSocket upgrades. */
    public fun withWebSocketAuthentication(value: WebSocketAuthentication): HubConnectionBuilder = apply { authentication = value }

    /** Deadline per built-in HTTP request, including polls and SSE startup. */
    public fun withRequestTimeout(timeoutMs: Long): HubConnectionBuilder = apply {
        require(timeoutMs > 0)
        requestTimeout = timeoutMs
    }

    /** Total deadline for an outgoing invoke or upload, disabled by default. */
    public fun withInvocationTimeout(timeoutMs: Long): HubConnectionBuilder = apply {
        require(timeoutMs > 0)
        invocationTimeout = timeoutMs
    }

    /** Time allowed for an incoming result handler, disabled by default. */
    public fun withClientResultTimeout(timeoutMs: Long): HubConnectionBuilder = apply {
        require(timeoutMs > 0)
        clientResultTimeout = timeoutMs
    }

    /** Set the ping interval and receive timeout in milliseconds. The timeout must exceed the interval. */
    public fun withKeepAlive(pingMs: Long, serverTimeoutMs: Long): HubConnectionBuilder = apply {
        require(pingMs > 0 && serverTimeoutMs > pingMs)
        ping = pingMs
        timeout = serverTimeoutMs
    }

    /** Validate the configuration and create a disconnected client. */
    public fun build(): HubConnection {
        val http = requireNotNull(client) { "Supply an HttpClient" }
        val binary = protocol.transferFormat == TransferFormat.Binary
        require(!binary || custom?.name != "ServerSentEvents")
        require(replayBytes == 0 || protocol === JsonHubProtocol || protocol === MessagePackHubProtocol) {
            "Stateful reconnect requires a built-in protocol"
        }
        require(!skip || (fallback == null && (custom?.name ?: transport.name) == "WebSockets")) { "Only WebSockets can skip negotiation" }
        require(replayBytes == 0 || (!skip && fallback == null && transport == HubTransport.WebSockets)) {
            "Stateful reconnect requires negotiated WebSockets"
        }
        val direct = skip
        val factory = token
        val deadline = RequestDeadline(requestTimeout)
        val options = SocketOptions(headers, webSocketHeaders, authentication, transport, trustedOrigins,
            binary, custom, replayBytes, factory, deadline)
        val priority = (fallback ?: listOf(transport)).filterNot {
            binary && it == HubTransport.ServerSentEvents
        }
        require(priority.isNotEmpty()) { "Binary protocols require a binary transport" }
        val diagnosticLogger = diagnostics
        return HubConnection(
            { attempt ->
                attempt.stage = ConnectionStage.Authentication
                val credential = atStage(ConnectionStage.Authentication) { factory?.invoke()?.takeIf { it.isNotBlank() } }
                openTransport(http, attempt.endpoint ?: url, direct, credential, options, diagnosticLogger, attempt)
            },
            retry, logger = logger, pingMs = ping, timeoutMs = timeout, hooks = hooks.snapshot(), diagnostics = diagnosticLogger,
            invocationTimeoutMs = invocationTimeout, clientResultTimeoutMs = clientResultTimeout,
            logMessageContent = logMessageContent,
            metricsEnabled = metricsEnabled, baseUrl = url, requestDeadline = deadline,
            priority = priority, messagePack = protocol === MessagePackHubProtocol, protocol = protocol, endpointFactory = endpoint,
        )
    }
}
