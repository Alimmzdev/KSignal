# Transports and redirects

Long Polling and SignalR negotiation redirects require a [local build of 0.6.0](./versions#build-a-snapshot-locally). WebSockets remain the default. KSignal uses the selected transport on every connection attempt.

## Long Polling

Use this option when a proxy blocks WebSocket upgrades and the hub offers Long Polling with text transfer. Pass the HTTP or HTTPS hub URL. The injected Ktor client only needs HTTP support for this mode.

```kotlin
import dev.alimmz.ksignal.HubConnectionBuilder
import dev.alimmz.ksignal.HubTransport
import io.ktor.client.HttpClient

suspend fun echoOverHttp(client: HttpClient, url: String): String {
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .withTransport(HubTransport.LongPolling)
        .build()

    try {
        hub.start()
        return hub.invoke<String>("Echo", "hello")
    } finally {
        hub.stop()
    }
}
```

Long Polling requires negotiation. Combining it with `skipNegotiation()` fails at build time. If the server does not offer the requested transport, startup fails during negotiation. Automatic transport fallback and SSE are unavailable.

The first GET opens the session. KSignal sends messages in ordered POST requests and holds one GET open for incoming data. An empty HTTP 200 starts another poll. HTTP 204 ends the session. Calling `stop()` cancels the pending poll and attempts to delete the session.

Each GET has a 120-second deadline, allowing for the default ASP.NET Core poll duration of 90 seconds. WebSocket pings and the WebSocket receive timeout do not apply to an established poll. Connection setup and the handshake still use the configured startup timeout. Allow concurrent GET and POST requests and configure engine and proxy timeouts accordingly.

Use `withAccessTokenFactory` for bearer authentication. The token is acquired per connection attempt and used for the session's HTTP requests. Browser clients may need CORS permissions for GET, POST, DELETE, Authorization and Cache-Control.

## Negotiation redirects

A SignalR negotiation response can contain a new hub URL and an access token. KSignal negotiates again at the supplied absolute URL, following at most 100 redirects. This applies to both transports. Direct WebSockets skip this step.

Same-origin redirects retain the current token unless the server supplies a replacement. To permit a move to another origin, specify the exact trusted HTTPS origin, including any non-default port.

```kotlin
val hub = HubConnectionBuilder.create("https://api.example.com/chat")
    .withHttpClient(client)
    .withTrustedRedirectOrigins("https://example.service.signalr.net")
    .withAccessTokenFactory { currentToken() }
    .build()
```

On an origin change KSignal drops its previous token and custom headers. It uses the new token from the redirect response if present. Each reconnect starts with the original URL and a fresh call to the token factory.

The allowlist applies to SignalR JSON redirects. HTTP redirects, default headers, cookies and authentication plugins on the injected Ktor client follow that client's configuration. Scope those credentials to trusted hosts and keep request URLs out of logs.
