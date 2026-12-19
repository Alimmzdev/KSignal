# Transports and redirects

Long Polling and SignalR negotiation redirects require a [local build of 0.6.0 or later](./versions#build-a-snapshot-locally). WebSockets remain the default. Use `withTransport` to pin one transport or opt into fallback below.

## Runtime settings

Available in the [0.18.0 snapshot](./versions#v0180). This example uses a hub with two paths on the same origin.

```kotlin
val hub = HubConnectionBuilder.create("https://example.org/hub")
    .withHttpClient(client)
    .withTransport(HubTransport.LongPolling)
    .withAccessTokenFactory { currentToken() }
    .withRequestTimeout(110_000)
    .withAutomaticReconnect(RetryPolicy.flutterDefault())
    .onReconnecting { setBaseUrl("https://example.org/backup") }
    .build()

hub.updateKeepAlive(pingMs = 10_000, serverTimeoutMs = 30_000)
hub.start()
try {
    hub.updateRequestTimeout(115_000)
    hub.invoke<String>("Echo", "hello")
} finally {
    hub.stop()
    hub.setBaseUrl(null)
    hub.updateRequestTimeout(null)
}
```

**Credentials.** The library calls the application token factory for each negotiation request, SSE opening GET, Long Polling GET, HTTP POST and poll cleanup DELETE. A read and write may ask at the same time. Return a cached token when valid and synchronize renewal in your provider. Returning null or blank clears stale credentials supplied in the hub URL or negotiation headers. Avoid putting tokens in URLs yourself. A server-issued token takes precedence for the session. Cross-origin redirects disable the application factory even if a later redirect returns to the original host.

**Deadlines.** The optional HTTP limit applies to each built-in HTTP request and only to opening an SSE stream. An established SSE stream uses the receive timer. The WebSocket lifetime and custom transports are outside this setting. The earliest applicable deadline wins, including engine timeouts, startup, the 120-second poll limit and the three-second cleanup limit. Allow enough time for an idle poll. A library request timeout raises `ConnectionTimeoutException` with the failing stage. Cleanup is best effort.

**Runtime changes.** HTTP and server timeouts apply to subsequent requests and waits. Changing the ping interval reschedules the sleeping ping loop. Long Polling has its own keep-alive. Use positive intervals with the server timeout greater than the ping interval. Passing null to `updateRequestTimeout` restores transport defaults.

**Endpoints.** Call `setBaseUrl` while disconnected or reconnecting. The override applies to the next full connection round and persists until reset with null. It must match the builder URL's scheme, host and port. It takes precedence over `withUrlFactory`. An active session, stateful resume or round already in progress keeps its URL.

**Retry schedule.** `RetryPolicy.flutterDefault()` waits 0, 2, 10 and 30 seconds between attempts, then stops. It is equivalent to `RetryPolicy.delays(0, 2_000, 10_000, 30_000)`. Automatic reconnect remains opt-in.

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
import dev.alimmz.signalr.klient.HubConnectionBuilder
import dev.alimmz.signalr.klient.HubTransport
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
import dev.alimmz.signalr.klient.HubConnectionBuilder
import dev.alimmz.signalr.klient.HubTransport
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

Use `withAccessTokenFactory` for bearer authentication. Through 0.17.0, each session reused its initial token. From 0.18.0, see [per-request authentication](#runtime-settings). Browser clients may need CORS permissions for GET, POST, DELETE, Authorization and Cache-Control.

## Negotiation redirects

A SignalR negotiation response can contain a new hub URL and an access token. SignalR Klient negotiates again at the supplied absolute URL, following at most 100 redirects. This applies to all three transports. Direct WebSockets skip this step.

Same-origin redirects keep the current credential source unless the server supplies a replacement. To permit a move to another origin, specify the exact trusted HTTPS origin, including any non-default port.

```kotlin
val hub = HubConnectionBuilder.create("https://api.example.com/chat")
    .withHttpClient(client)
    .withTrustedRedirectOrigins("https://example.service.signalr.net")
    .withAccessTokenFactory { currentToken() }
    .build()
```

On an origin change SignalR Klient drops its previous token and custom headers. It uses the new token from the redirect response if present. Each reconnect starts with the original URL and a fresh call to the token factory.

The allowlist applies to SignalR JSON redirects. HTTP redirects, default headers, cookies and authentication plugins on the injected Ktor client follow that client's configuration. Scope those credentials to trusted hosts and keep request URLs out of logs.

## Stateful reconnect

The [0.12.0 snapshot](./versions#v0120) can resume an existing SignalR session after a short WebSocket interruption. Enable the feature on an ASP.NET Core 8 or later hub.

```csharp
builder.Services.AddSignalR(options => options.StatefulReconnectBufferSize = 100_000);
// After builder.Build()
app.MapHub<ChatHub>("/chat", options => options.AllowStatefulReconnects = true);
```

Use an injected Ktor client with WebSockets installed. Both JSON and [MessagePack](./messagepack) support recovery.

```kotlin
val hub = HubConnectionBuilder.create(hubUrl)
    .withHttpClient(client)
    .withStatefulReconnect(bufferSizeBytes = 100_000)
    .withAutomaticReconnect()
    .onReconnected { invoke<Unit>("JoinRoom", "general") }
    .build()
```

Stateful reconnect requires negotiated WebSockets. The builder rejects direct WebSockets, SSE, Long Polling and automatic transport fallback in this mode. If the server declines the negotiation flag, the client uses a normal session.

### What happens during a drop

1. The client enters `Reconnecting` and makes one immediate attempt with the existing connection token. It keeps pending calls and streams alive. Invocation deadlines still apply.
2. Peers exchange Sequence messages and replay unacknowledged messages. The client drops duplicates and rejects sequence gaps. A successful resume keeps the same connection ID and group membership. Watch `state` for this transition.
3. If resumption fails, pending calls and streams fail. With automatic reconnect enabled, a new session can start with backoff. Only this full reconnect runs the reconnect callbacks. Rejoin groups in `onReconnected`. The old buffer is never replayed into a fresh session.

Starting with [0.17.0](./versions#v0170), a resume refreshes application credentials through the token factory. If the factory returns no token, the client suppresses stale URL and header credentials from the previous authenticated socket. A token issued during negotiation stays with that session, even when its value matches the original token. A change of origin also disables the application token factory for that resume. A full reconnect starts fresh.

Malformed payloads that fail decoding end the session. Automatic reconnect can still establish a new session.

The client retains up to 100,000 encoded bytes by default. A call that would exceed the limit raises `ReplayBufferFullException` before sending. Acknowledgements free space. The server has a separate buffer. Acknowledgements track protocol receipt, not completion of application work. Persist a cursor or refresh application state after a full reconnect if gaps matter.

The [integration test](./messagepack#run-the-integration-test) aborts a WebSocket during a hub call and checks ordered events, the original result and a subsequent call for both protocols.

## Retry policies and dynamic URLs

The [0.13.0 snapshot](./versions#v0130) adds control over full reconnect rounds. Initial startup errors still return to the caller. A server Close with reconnect disabled always ends the session.

### Choose a retry policy

Use one of the following alternatives. Calling `withAutomaticReconnect()` with no arguments keeps the existing unlimited exponential backoff with jitter.

```kotlin
// At most four rounds per outage with the default backoff.
builder.withAutomaticReconnect(maxAttempts = 4)

// Four rounds with explicit delays in milliseconds, then stop.
builder.withAutomaticReconnect(RetryPolicy.delays(0, 2_000, 10_000, 30_000))

// Stop on HTTP 403 or after the fifth attempt.
builder.withAutomaticReconnect(maxAttempts = 5) { context ->
    val failure = context.lastFailure.failure as? ConnectionStageException
    when {
        failure?.statusCode == 403 -> null
        context.previousRetryCount == 0 -> 0L
        else -> 3_000L
    }
}
```

Import `dev.alimmz.signalr.klient.*` for these examples. A policy receives the last disconnect, the number of completed retries and `elapsedMs` measured with a monotonic clock since the first retry decision. Return zero for immediate retry or null to stop. A negative delay or a thrown exception ends retries. The last builder policy replaces any earlier one.

Transport fallback within a round counts once. A successful handshake resets the counter. Zero attempts disables full reconnects. The single stateful resume attempt is separate and retains the negotiated endpoint.

### Change the destination

```kotlin
val primary = "https://chat.example.com/hub"
val backup = "https://backup.example.com/hub"
var endpoint = primary
val hub = HubConnectionBuilder.create(primary)
    .withHttpClient(client)
    .withUrlFactory("https://backup.example.com") { endpoint }
    .withAutomaticReconnect(maxAttempts = 3)
    .onReconnecting { endpoint = backup }
    .build()
```

The suspending factory runs before authentication on startup and once per fresh reconnect round after the delay. All transports in the round share its result. The example stays on the backup until application code changes the variable. Use thread-safe state if other coroutines update it.

The original origin is permitted by default. Only list additional HTTPS origins you trust with your access token and custom headers. This list is independent of negotiation redirect permissions. Return an absolute HTTP(S) URL without user information or a fragment. A rejected URL fails the round before any request is sent.
