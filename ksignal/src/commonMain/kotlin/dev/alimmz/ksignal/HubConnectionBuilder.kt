package dev.alimmz.ksignal

import io.ktor.client.HttpClient
import io.ktor.http.Url

class HubConnectionBuilder private constructor(private val url: String) {
    companion object {
        fun create(url: String) = HubConnectionBuilder(url)
    }

    private var client: HttpClient? = null
    private var transport = HubTransport.WebSockets
    private var trustedOrigins = emptySet<Url>()
    private var skip = false
    private var token: suspend () -> String? = { null }
    private var retry: Backoff? = null
    private val hooks = Lifecycle()
    private var logger = Logger {}
    private var diagnostics = DiagnosticLogger { _, _ -> }
    private var headers = emptyMap<String, String>()
    private var webSocketHeaders = emptyMap<String, String>()
    private var authentication = WebSocketAuthentication.Query
    private var ping = 15000L
    private var timeout = 30000L

    fun withHttpClient(value: HttpClient) = apply { client = value }
    fun withTransport(value: HubTransport) = apply { transport = value }

    /** Allow SignalR negotiation redirects to these additional HTTPS origins. */
    fun withTrustedRedirectOrigins(vararg origins: String) = apply {
        trustedOrigins = origins.map(::trustedOrigin).toSet()
    }

    fun skipNegotiation(value: Boolean = true) = apply { skip = value }
    fun withAccessTokenFactory(factory: suspend () -> String?) = apply { token = factory }
    fun withAutomaticReconnect(policy: Backoff = Backoff()) = apply { retry = policy }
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

    fun withKeepAlive(pingMs: Long, serverTimeoutMs: Long) = apply {
        require(pingMs > 0 && serverTimeoutMs > pingMs)
        ping = pingMs
        timeout = serverTimeoutMs
    }

    fun build(): HubConnection {
        val http = requireNotNull(client) { "Supply an HttpClient" }
        require(!skip || transport == HubTransport.WebSockets) { "Only WebSockets can skip negotiation" }
        val direct = skip
        val factory = token
        val options = SocketOptions(headers, webSocketHeaders, authentication, transport, trustedOrigins)
        val diagnosticLogger = diagnostics
        return HubConnection(
            { entering ->
                entering(ConnectionStage.Authentication)
                val credential = atStage(ConnectionStage.Authentication) { factory()?.takeIf { it.isNotBlank() } }
                openTransport(http, url, direct, credential, options, diagnosticLogger, entering)
            },
            retry, logger = logger, pingMs = ping, timeoutMs = timeout, hooks = hooks.snapshot(), diagnostics = diagnosticLogger
        )
    }
}
