package dev.alimmz.ksignal

import io.ktor.client.HttpClient

class HubConnectionBuilder private constructor(private val url: String) {
    companion object {
        fun create(url: String) = HubConnectionBuilder(url)
    }

    private var client: HttpClient? = null
    private var skip = false
    private var token: suspend () -> String? = { null }
    private var retry: Backoff? = null
    private val hooks = Lifecycle()
    private var logger = Logger {}
    private var ping = 15000L
    private var timeout = 30000L

    fun withHttpClient(value: HttpClient) = apply { client = value }
    fun skipNegotiation(value: Boolean = true) = apply { skip = value }
    fun withAccessTokenFactory(factory: suspend () -> String?) = apply { token = factory }
    fun withAutomaticReconnect(policy: Backoff = Backoff()) = apply { retry = policy }
    fun onReconnected(block: suspend HubConnection.() -> Unit) = apply { hooks.reconnected += block }
    fun onReconnecting(block: suspend HubConnection.(DisconnectInfo) -> Unit) =
        apply { hooks.reconnecting += block }
    fun onClosed(block: suspend HubConnection.(DisconnectInfo) -> Unit) =
        apply { hooks.closed += block }
    fun withLogger(value: Logger) = apply { logger = value }
    fun withKeepAlive(pingMs: Long, serverTimeoutMs: Long) = apply {
        require(pingMs > 0 && serverTimeoutMs > pingMs)
        ping = pingMs
        timeout = serverTimeoutMs
    }

    fun build(): HubConnection {
        val http = requireNotNull(client) { "Supply an HttpClient with WebSockets installed" }
        val direct = skip
        val factory = token
        return HubConnection(
            { openSocket(http, url, direct, factory()) },
            retry, logger = logger, pingMs = ping, timeoutMs = timeout, hooks = hooks.snapshot()
        )
    }
}
