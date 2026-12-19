# SignalR Klient

A Kotlin Multiplatform client for ASP.NET Core SignalR. Share a single hub client across Android, iOS, JVM and WasmJS browser applications. SignalR Klient uses Ktor, coroutines and kotlinx.serialization.

We renamed **KSignal** to **SignalR Klient** to avoid confusion with another KSignal on [klibs.io](https://klibs.io/). The RC1 source preview uses `dev.alimmz:signalr-klient` and `dev.alimmz.signalr.klient`. See the [migration guide](docs/migration.md) before upgrading.

[Documentation](https://signalr-klient.alimmz.dev) · [Maven Central 0.2.0](https://central.sonatype.com/artifact/dev.alimmz/ksignal/0.2.0) · [Apache-2.0](LICENSE)

## Run the Compose sample

The [Compose Multiplatform app](composeApp/README.md) shares its UI between Android and desktop. Connect to the local .NET hub, send an echo and watch connection state changes. Run `./gradlew -PruntimeChecks :composeApp:run` for desktop.

The [runtime workflow](.github/workflows/runtime.yml) tests the SDK on an Android emulator and in headless Chrome. Both clients exercise three forced WebSocket interruptions against ASP.NET Core. See [runtime and memory checks](docs/performance.md#runtime-checks).

## Choose a version

| Version | Availability | Added in this version |
| --- | --- | --- |
| 1.0.0-RC1 | Local snapshot | [New artifact, module and package](docs/migration.md) |
| 0.19.0 | Local snapshot | [Toggle hub message logging](docs/performance.md#message-content-logging) |
| 0.18.0 | Local snapshot | [Runtime settings, HTTP token refresh and Flutter retry schedule](docs/transports.md#runtime-settings) |
| 0.17.0 | Local snapshot | [Credential handling, diagnostics and session cleanup](docs/versions.md#v0170) |
| 0.16.0 | Local snapshot | [Metrics, diagnostics and load testing](docs/performance.md) |
| 0.15.0 | Local snapshot | [Custom protocols and transports](docs/extensions.md) |
| 0.14.0 | Local snapshot | [Multiple uploads and duplex streaming](docs/streaming.md#multiple-inputs-and-duplex-streaming) |
| 0.13.0 | Local snapshot | [Custom retries and dynamic URLs](docs/transports.md#retry-policies-and-dynamic-urls) |
| 0.12.0 | Local snapshot | [Stateful reconnect](docs/transports.md#stateful-reconnect) |
| 0.11.0 | Local snapshot | [MessagePack bytes, timestamps and custom extensions](docs/messagepack.md#native-values) |
| 0.10.0 | Local snapshot | [MessagePack over WebSockets and Long Polling](docs/messagepack.md) |
| 0.9.0 | Local snapshot | [Client results and invocation deadlines](docs/client-results.md) |
| 0.8.0 | Local snapshot | [Automatic fallback and transport status](docs/transports.md#automatic-fallback) |
| 0.7.0 | Local snapshot | [Server-Sent Events](docs/transports.md#server-sent-events) |
| 0.6.0 | Local snapshot | [Long Polling and negotiation redirects](docs/transports.md) |
| 0.5.0 | Local snapshot | `upload<Item, Result>` sends a Flow to the hub and awaits its result |
| 0.4.0 | Local snapshot | `stream<T>` receives server items and supports early cancellation |
| 0.3.0 | [Source tag](https://github.com/Alimmzdev/SignalR-Klient/tree/v0.3.0) | Custom headers, bearer mode, diagnostics and typed connection failures |
| 0.2.0 | Maven Central | Kotlin arguments, multi-argument events, listener removal and lifecycle callbacks |
| 0.1.0 | Maven Central | WebSocket connections, hub calls, events, keepalive and reconnect |

See the [version guide](docs/versions.md) for exact source revisions, local builds, examples and upgrade notes. Start with the [quickstart](docs/getting-started.md) and [platform setup](docs/platform-setup.md).

## Connect from commonMain

The examples use RC1 imports. For the published 0.2.0 library use `dev.alimmz.ksignal` instead of `dev.alimmz.signalr.klient`.

Pass a hub URL and an existing Ktor client with the WebSockets plugin installed. The server defines the method names, argument types and event payloads. For example, a hub with an `Echo(string text)` method returning a string can be called like this.

```kotlin
import dev.alimmz.signalr.klient.HubConnectionBuilder
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonPrimitive

suspend fun echo(client: HttpClient, hubUrl: String, text: String): String {
    val hub = HubConnectionBuilder.create(hubUrl)
        .withHttpClient(client)
        .build()
    try {
        hub.start()
        return hub.invoke<String>("Echo", listOf(JsonPrimitive(text)))
    } finally {
        hub.stop()
    }
}
```

For a long-lived connection, start once and stop when the owning scope ends. The [JVM sample](sample/) shows typed events, authentication and reconnects.

## Add to a KMP app

With `mavenCentral()` configured, add the latest published version to your shared module.

```kotlin
commonMain.dependencies {
    implementation("dev.alimmz:ksignal:0.2.0")
}
```

For the [RC1 preview](docs/migration.md), run `./gradlew :signalr-klient:publishToMavenLocal` with the Android SDK installed. Build on macOS with Xcode for iOS artifacts. Add `mavenLocal()` to your app's repositories and enable the Kotlin serialization plugin.

```kotlin
commonMain.dependencies {
    implementation("dev.alimmz:signalr-klient:1.0.0-RC1-SNAPSHOT")
}
```

Supply a Ktor 3.3.1 WebSocket engine in each platform source set, for example CIO on JVM, OkHttp on Android, Darwin on iOS and JS on WasmJS. Install `WebSockets` on the injected client. Your application owns that client and closes it after all hubs stop.

## Runtime settings (0.18.0 snapshot)

Use `withRequestTimeout` for HTTP deadlines and `RetryPolicy.flutterDefault()` for four reconnect attempts. Adjust timing with `hub.updateKeepAlive` and `hub.updateRequestTimeout`. Use `hub.setBaseUrl` while disconnected or reconnecting.

**Upgrading HTTP transports** · SSE and Long Polling now call the token factory per request. Return a cached valid token and coordinate refresh across concurrent requests. See [runtime settings](docs/transports.md#runtime-settings).

## Listen for events and reconnect

The [chat example](sample/src/main/kotlin/Main.kt) uses an application-defined `JoinRoom` method and a `MessageReceived` event. Collect before joining so that the first event can arrive before the server returns a completion. SignalR group membership belongs to the connection, so join again after reconnecting.

```kotlin
import dev.alimmz.signalr.klient.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class ChatMessage(val sender: String, val text: String)

suspend fun listen(
    client: HttpClient,
    hubUrl: String,
    room: String,
    token: suspend () -> String?,
    receive: (ChatMessage) -> Unit
) = coroutineScope {
    val args = listOf(JsonPrimitive(room))
    val hub = HubConnectionBuilder.create(hubUrl)
        .withHttpClient(client)
        .withAccessTokenFactory { token() }
        .withAutomaticReconnect(Backoff(initialMs = 1000, maxMs = 30000))
        .onReconnected { invoke<Unit>("JoinRoom", args) }
        .build()

    val listener = launch(start = CoroutineStart.UNDISPATCHED) {
        hub.on<ChatMessage>("MessageReceived").collect { receive(it) }
    }
    try {
        hub.start()
        hub.invoke<Unit>("JoinRoom", args)
        hub.state.first { it == HubState.Disconnected }
    } finally {
        listener.cancel()
        hub.stop()
    }
}
```

## Authentication and diagnostics (since 0.3.0)

Use `withNegotiationHeaders` and `withWebSocketHeaders` to configure each request independently. Keep query authentication in browsers. For native clients, see the [bearer header and diagnostic logger example](docs/versions.md).

### Message content logging (0.19.0 snapshot)

Configure `withDiagnostics` and set `hub.logMessageContent = true` to inspect sent and received messages at Debug level. Set it to `false` without restarting the hub. This is off by default. Application data can contain secrets. Read the [redaction limits and example](docs/performance.md#message-content-logging) before enabling it.

## Connection metrics (0.16.0 snapshot)

Enable `withMetrics()` on the builder and read `hub.metrics?.value` for traffic, call timing, failures and reconnects. Metrics stay local. See [the field definitions and load test](docs/performance.md) for the JSON and MessagePack comparison.

## Custom protocols and transports (0.15.0 snapshot)

Supply a `HubProtocol` or a `Transport` factory independently. The [JVM example](sample/src/main/kotlin/Extensions.kt) combines both.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withHubProtocol(MeasuredJson)
    .withTransport(SampleSocket)
    .build()
```

See [extension contracts and compatibility](docs/extensions.md). Add `HubTransport.Custom` to exhaustive transport checks when upgrading.

## Duplex streaming (0.14.0 snapshot)

Send two typed flows and collect results while the inputs are still running.

```kotlin
hub.duplex<String>("Pair", hubInput(flowOf(1, 2)), hubInput(flowOf("a", "b")))
    .collect { println(it) }
```

See [multiple inputs and duplex streaming](docs/streaming.md#multiple-inputs-and-duplex-streaming) for single-result uploads and the sample hub.

## Retry policies (0.13.0 snapshot)

Retry immediately, then after two, ten and thirty seconds. Stop if all four attempts fail.

```kotlin
val hub = HubConnectionBuilder.create(hubUrl)
    .withHttpClient(client)
    .withAutomaticReconnect(RetryPolicy.delays(0, 2_000, 10_000, 30_000))
    .build()
```

Use `withAutomaticReconnect(maxAttempts = 4)` for bounded exponential backoff. See [custom policies and endpoint failover](docs/transports.md#retry-policies-and-dynamic-urls) for `withUrlFactory`.

## Stateful reconnect (0.12.0 snapshot)

Enable `AllowStatefulReconnects` on ASP.NET Core 8+ and use negotiated WebSockets.

```kotlin
val hub = HubConnectionBuilder.create(hubUrl)
    .withHttpClient(client)
    .withStatefulReconnect()
    .withAutomaticReconnect()
    .build()
```

A successful resume preserves the connection ID and pending invocations. Full reconnects start a new session. See [buffer limits and recovery behavior](docs/transports.md#stateful-reconnect).

## MessagePack (0.10.0 snapshot)

Enable `AddMessagePackProtocol()` on the ASP.NET Core server and select the protocol on the builder.

```kotlin
val hub = HubConnectionBuilder.create(hubUrl)
    .withHttpClient(client)
    .withMessagePack()
    .withAutomaticTransportFallback()
    .build()
```

With 0.11.0, a connected MessagePack hub can round-trip a .NET `byte[]` directly.

```kotlin
val bytes = hub.invoke<ByteArray>("EchoBytes", byteArrayOf(0, 1, -1))
```

JSON stays the default. MessagePack fallback skips SSE. See [server setup and supported payloads](docs/messagepack.md).

## Client results (0.9.0 snapshot)

An ASP.NET Core 7 or later hub can ask a connected client for a typed reply. Register the handler before starting the connection.

```kotlin
val registration = hub.onResult<String, Boolean>("CanJoin") { room ->
    room.isNotBlank()
}
hub.start()
```

Call `registration.dispose()` to stop accepting requests for that target. See [Client results](docs/client-results.md) for the server code, error handling and optional deadlines. Set `CLIENT_RESULTS_DEMO=true` to try the round trip in the JVM sample.

## Automatic transport fallback (since 0.8.0)

If a proxy blocks WebSocket upgrades, let SignalR Klient try SSE and then Long Polling. JSON requires text support and MessagePack requires binary support.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withAutomaticTransportFallback()
    .withAutomaticReconnect()
    .build()

hub.start()
println(hub.activeTransport.value)
```

Keep negotiation enabled. Each reconnect starts from the highest priority again. See [custom priorities and failure reporting](docs/transports.md#automatic-fallback). Set `AUTO_FALLBACK=true` in the JVM sample to try it.

## Server-Sent Events (since 0.7.0)

Use SSE when a proxy allows streaming HTTP responses and blocks WebSocket upgrades.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withTransport(HubTransport.ServerSentEvents)
    .withAutomaticReconnect()
    .build()
```

Keep negotiation enabled. SignalR Klient receives events on one open GET and sends messages through ordered POST requests. The JVM sample supports `SSE=true`.

## Long Polling and redirects (since 0.6.0)

Choose Long Polling for a server that supports HTTP polling when WebSocket upgrades are unavailable.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withTransport(HubTransport.LongPolling)
    .build()
```

Long Polling requires negotiation. All three transports support SignalR negotiation redirects. See [Transports and redirects](docs/transports.md) for cross-origin settings and timeouts.

## Client uploads (0.5.0 snapshot)

Send a Flow to a hub method and await its typed result.

```kotlin
val total = hub.upload<Int, Int>("Sum", flowOf(1, 2, 3))
```

See [Client-to-server uploads](docs/streaming.md#client-to-server-uploads) for the ASP.NET Core method and cancellation behavior.

## Server streaming (since 0.4.0)

After starting the hub, collect a typed Flow. Each collection calls the server once.

```kotlin
hub.stream<Int>("Counter", 100).take(3).collect { println(it) }
```

See [Server Streaming](docs/streaming.md) for the ASP.NET Core method, cancellation and buffer limits.

## Arguments and events (since 0.2.0)

Existing calls with a list of JSON arguments still work.

```kotlin
hub.invoke<Unit>("JoinRoom", "general")
hub.send("Post", "general", 42, true, null)
hub.send("Update", hubArg(model)) // @Serializable model

// Launch each collector in its own coroutine.
launch { hub.on<Unit>("Reset").collect { reset() } }
launch { hub.onPair<String, Int>("Score").collect { (name, score) -> show(name, score) } }
launch { hub.onArguments("Batch").collect { args -> handle(args) } }
```

The vararg API accepts strings, numbers, booleans, null, JSON elements, lists and string-keyed maps. A single `List<JsonElement>` is the legacy argument list. Use `hubArg(list)` to pass one array. Typed collectors expect the declared argument count. Use `onArguments` for arbitrary arity.

```kotlin
val listener = hub.listen(scope, "Batch") { args -> handle(args) }
hub.off(listener) // remove one registration
hub.off("Batch")  // remove all listen registrations for this event
```

Listeners survive reconnects and end when their scope is cancelled or they are removed. Cancel independent Flow collectors through their own jobs.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withAutomaticReconnect()
    .onReconnecting { info -> println(info.cause) }
    .onReconnected { invoke<Unit>("JoinRoom", "general") }
    .onClosed { info -> println(info.cause) }
    .build()
```

Read `hub.connectionId` while connected or collect `hub.connectionIds`. The public ID is null during reconnect and when skipping negotiation. Each new session can have a different ID. The negotiation token stays private.

Lifecycle handlers run in registration order. The reconnecting callback fires once per full reconnect cycle. Closed fires once for a previously connected session during Disconnecting and receives the last ID, cause and optional server error. Treat server errors as untrusted data. Handlers share the connection worker, so keep them short. Closing handlers share a time budget equal to the server timeout. Exceptions are logged without details and do not retry failed subscriptions. Handle subscription failures in the callback.

When upgrading, add `HubState.Disconnecting` to exhaustive state checks.

## Behavior and limits

- Standard negotiation uses a bearer token and selects WebSockets by default. Use `.skipNegotiation()` to connect directly to a WebSocket endpoint. Each attempt reads a fresh token. WebSockets use query authentication by default. Use HTTPS and disable URL logging on the client and server.
- `send("Notify", args)` returns after sending. `invoke<T>` waits for a matching completion. Catch `CompletionException` for hub errors and `ConnectionException` for connection failures. Wrap calls in `withTimeout` for application deadlines. Calls in flight fail on disconnect and are never replayed.
- `on<T>` decodes a single event argument in order with no replay. Collectors belong to the calling scope. Messages are limited to 1,048,576 UTF-16 code units. A backlog above 256 queued events closes the connection to avoid unbounded memory use.
- `state` is a StateFlow of Disconnected, Connecting, Connected, Reconnecting and Disconnecting. Initial connection errors return to the caller. After a successful connection, automatic retries use capped exponential backoff with jitter. A server Close without allowReconnect ends the session.
- `withKeepAlive(15000, 30000)` sets the default ping interval and inbound timeout in milliseconds. For WebSockets and SSE the server must also send keepalives. Long Polling uses a separate 120-second poll deadline. The logger is silent unless configured with `withLogger` or `withDiagnostics`.
- JSON protocol v1 supports invocation, completion, ping and close. The snapshot supports streaming in both directions. The 0.10.0 snapshot also supports MessagePack v1.

## Development

| Target | Build check |
| --- | --- |
| JVM | `./gradlew :signalr-klient:jvmTest :sample:installDist` |
| Android API 23+ | `./gradlew :signalr-klient:compileAndroidMain` with SDK 35 |
| iOS arm64, simulator arm64 and x64 | `./gradlew :signalr-klient:compileKotlinIosArm64 :signalr-klient:iosSimulatorArm64Test` on Apple Silicon |
| WasmJS browser | `./gradlew :signalr-klient:compileTestKotlinWasmJs` |

The common tests use a fake transport and virtual time. Runtime testing on each target and interoperability with a production-configured ASP.NET Core hub remain release checks.

See [Contributing](CONTRIBUTING.md), [Code of Conduct](CODE_OF_CONDUCT.md), [Security](SECURITY.md) and [License](LICENSE).
