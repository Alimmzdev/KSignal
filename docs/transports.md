# Transports and redirects

Long Polling and SignalR negotiation redirects require a [local build of 0.6.0 or later](./versions#build-a-snapshot-locally). WebSockets remain the default. Use `withTransport` to pin one transport or opt into fallback below.

## Automatic fallback

Available in the [0.8.0 snapshot](./versions#v080). The default order with fallback enabled is WebSockets, Server-Sent Events, then Long Polling. For example, a proxy may block a WebSocket upgrade even when the server advertises it. SignalR Klient can then open an SSE connection.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withAutomaticTransportFallback()
    .withAutomaticReconnect()
    .build()
```

To restrict and reorder the candidates, pass them to the builder in priority order. This example uses HTTP only.

```kotlin
.withAutomaticTransportFallback(HubTransport.ServerSentEvents, HubTransport.LongPolling)
```

Each transport may appear once. The last call to `withTransport` or `withAutomaticTransportFallback` determines the selection mode. Fallback requires negotiation and cannot be combined with `skipNegotiation()`.

SignalR Klient requires text transfer for JSON. [MessagePack](./messagepack) requires binary transfer and skips SSE. After a failed open, a dropped handshake or a timeout during transport startup, SignalR Klient closes the failed attempt, refreshes the token and negotiates a new session before trying the next candidate. The startup timeout applies separately to each attempt. A negotiation failure, explicit hub rejection, or reported HTTP 401 or 403 ends the round.

After a successful handshake, a later connection loss follows your reconnect policy. With automatic reconnect enabled, each retry starts with the full configured priority list. Calls in flight are never replayed.

### Inspect the connection

- `hub.activeTransport` is a nullable StateFlow. It becomes non-null after the handshake and clears on disconnect.
- `hub.transportFailures` is a StateFlow containing failed startup attempts in order. It retains the failures after a successful fallback and resets at the start of the next round. Unsupported transports are skipped without recording a failure.
- If startup fails, `start()` throws the last connection error. Failures before a transport is selected, such as token factory errors, are reported directly. Use `withDiagnostics` for live progress.

```kotlin
for (failure in hub.transportFailures.value) {
    println("${failure.transport} — ${failure.error.message}")
}
```

## Server-Sent Events

Available in the [0.7.0 snapshot](./versions#v070). Choose SSE when the hub offers ServerSentEvents with text transfer and your proxy supports streaming responses. Use the HTTP or HTTPS hub URL.

```kotlin
import dev.alimmz.ksignal.HubConnectionBuilder
import dev.alimmz.ksignal.HubTransport
import io.ktor.client.HttpClient

fun createSseHub(client: HttpClient, url: String) =
    HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .withTransport(HubTransport.ServerSentEvents)
        .withAutomaticReconnect()
        .build()
```

Call `start()` and `stop()` as in [Getting Started](./getting-started). Leave negotiation enabled. The Ktor engine must deliver the response incrementally and allow concurrent requests to the hub. No SSE or WebSockets plugin is required for this mode.

SignalR Klient opens a GET with `Accept: text/event-stream`. It sends the handshake, calls and pings through ordered POST requests. Configure `withAccessTokenFactory` for bearer authentication on both methods. For cross-origin browser clients, allow GET, POST, Authorization and Cache-Control in the hub's CORS policy.

Disable proxy buffering. The HTTP response stays open, and the hub's receive timeout still applies. SSE comments do not count as SignalR pings. If the stream ends unexpectedly, automatic reconnect negotiates a new session and asks for a fresh token. Rejoin groups in `onReconnected`. SignalR Klient does not replay events missed during an outage.

## Long Polling

Use this option when a proxy blocks WebSocket upgrades and the hub offers Long Polling with the transfer format required by your protocol. Pass the HTTP or HTTPS hub URL. The injected Ktor client only needs HTTP support for this mode.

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

Long Polling requires negotiation. Combining it with `skipNegotiation()` fails at build time. When pinned to Long Polling, startup fails during negotiation if the server does not offer it.

The first GET opens the session. SignalR Klient sends messages in ordered POST requests and holds one GET open for incoming data. An empty HTTP 200 starts another poll. HTTP 204 ends the session. Calling `stop()` cancels the pending poll and attempts to delete the session.

Each GET has a 120-second deadline, allowing for the default ASP.NET Core poll duration of 90 seconds. WebSocket pings and the WebSocket receive timeout do not apply to an established poll. Connection setup and the handshake still use the configured startup timeout. Allow concurrent GET and POST requests and configure engine and proxy timeouts accordingly.

Use `withAccessTokenFactory` for bearer authentication. The token is acquired per connection attempt and used for the session's HTTP requests. Browser clients may need CORS permissions for GET, POST, DELETE, Authorization and Cache-Control.

## Negotiation redirects

A SignalR negotiation response can contain a new hub URL and an access token. SignalR Klient negotiates again at the supplied absolute URL, following at most 100 redirects. This applies to all three transports. Direct WebSockets skip this step.

Same-origin redirects retain the current token unless the server supplies a replacement. To permit a move to another origin, specify the exact trusted HTTPS origin, including any non-default port.

```kotlin
val hub = HubConnectionBuilder.create("https://api.example.com/chat")
    .withHttpClient(client)
    .withTrustedRedirectOrigins("https://example.service.signalr.net")
    .withAccessTokenFactory { currentToken() }
    .build()
```

On an origin change SignalR Klient drops its previous token and custom headers. It uses the new token from the redirect response if present. Each reconnect starts with the original URL and a fresh call to the token factory.

The allowlist applies to SignalR JSON redirects. HTTP redirects, default headers, cookies and authentication plugins on the injected Ktor client follow that client's configuration. Scope those credentials to trusted hosts and keep request URLs out of logs.
