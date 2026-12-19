# SignalR Klient versions

We renamed **KSignal** to **SignalR Klient** to avoid confusion with another KSignal on [klibs.io](https://klibs.io/). The RC1 source preview uses `dev.alimmz:signalr-klient` and `dev.alimmz.signalr.klient`. See the [migration guide](./migration) before upgrading.

Use **0.2.0** for installations from [Maven Central](https://repo.maven.apache.org/maven2/dev/alimmz/ksignal/maven-metadata.xml). For RC1 follow the [migration guide](./migration). All 0.x revisions below use the old module and import prefix. Choose a local build below if you need newer APIs. Each version includes the features of the preceding versions.

| Version | First available feature | Gradle version | Source |
| --- | --- | --- | --- |
| [1.0.0-RC1](./migration) | New coordinates and public API baseline | `1.0.0-RC1-SNAPSHOT` | [e94033b](https://github.com/Alimmzdev/SignalR-Klient/tree/e94033b02bd4fce41569e7f9940e8b200460f23a) |
| [0.19.0](#v0190) | Opt-in message content logging | `0.19.0-SNAPSHOT` | [5ea9bbc](https://github.com/Alimmzdev/SignalR-Klient/tree/5ea9bbc16a70c6e16c9d77200347f2aaf462ee17) |
| [0.18.0](#v0180) | Runtime settings and per-request credentials | `0.18.0-SNAPSHOT` | [8139072](https://github.com/Alimmzdev/SignalR-Klient/tree/813907264b57c0c785e1a7e673782070d8a80e00) |
| [0.17.0](#v0170) | Connection safety and API stability | `0.17.0-SNAPSHOT` | [cc2b95e](https://github.com/Alimmzdev/SignalR-Klient/tree/cc2b95e2697753191cc2cff37087b8377381aa59) |
| [0.16.0](#v0160) | Metrics and load testing | `0.16.0-SNAPSHOT` | [70d5e11](https://github.com/Alimmzdev/SignalR-Klient/tree/70d5e1157e3a1f083f28d00e9176bd7b551dba25) |
| [0.15.0](#v0150) | Custom protocols and transports | `0.15.0-SNAPSHOT` | [bb43644](https://github.com/Alimmzdev/SignalR-Klient/tree/bb436442a3ad3d0c9b0a5ed26873f58cd9c1c8b6) |
| [0.14.0](#v0140) | Multiple uploads and duplex streaming | `0.14.0-SNAPSHOT` | [6250d16](https://github.com/Alimmzdev/SignalR-Klient/tree/6250d16c8ef2cb4e54eb9e68f0fbf6c85d045b94) |
| [0.13.0](#v0130) | Custom retry policies and dynamic URLs | `0.13.0-SNAPSHOT` | [500a215](https://github.com/Alimmzdev/SignalR-Klient/tree/500a215bd57d45d8d7d04afbe50c071ac294690f) |
| [0.12.0](#v0120) | Stateful reconnect | `0.12.0-SNAPSHOT` | [9fd256d](https://github.com/Alimmzdev/SignalR-Klient/tree/9fd256da6d065f00e4058a0b70fe72e9212af376) |
| [0.11.0](#v0110) | Native MessagePack values | `0.11.0-SNAPSHOT` | [696feb0](https://github.com/Alimmzdev/SignalR-Klient/tree/696feb029f897d10c37ed027f35c98065debb9b3) |
| [0.10.0](#v0100) | MessagePack | `0.10.0-SNAPSHOT` | [2348b0c](https://github.com/Alimmzdev/SignalR-Klient/tree/2348b0c48ebc00a333777ca8b2272978fa10c1a6) |
| [0.9.0](#v090) | Client results and invocation deadlines | `0.9.0-SNAPSHOT` | [a354027](https://github.com/Alimmzdev/SignalR-Klient/tree/a354027951f392cbaa598c0989549e2bfe03eafb) |
| [0.8.0](#v080) | Automatic transport fallback | `0.8.0-SNAPSHOT` | [f546144](https://github.com/Alimmzdev/SignalR-Klient/tree/f54614491c59b13e212a7aa6dfbf91e0b968b63e) |
| [0.7.0](#v070) | Server-Sent Events | `0.7.0-SNAPSHOT` | [0eab23b](https://github.com/Alimmzdev/SignalR-Klient/tree/0eab23bf26130f11050030e3be572303c8226890) |
| [0.6.0](#v060) | Long Polling and negotiation redirects | `0.6.0-SNAPSHOT` | [7a6d169](https://github.com/Alimmzdev/SignalR-Klient/tree/7a6d16999111b7d4f5d2d54457450501e6c0458f) |
| [0.5.0](#v050) | Upload a Flow and receive a result | `0.5.0-SNAPSHOT` | [5daea29](https://github.com/Alimmzdev/SignalR-Klient/tree/5daea2920347a05bd7e2ea8e509be345208042fb) |
| [0.4.0](#v040) | Collect a server stream | `0.4.0-SNAPSHOT` | [04f1106](https://github.com/Alimmzdev/SignalR-Klient/tree/04f110682a4e4852ef14ce735803600b8753944d) |
| [0.3.0](#v030) | Configure headers and diagnose failures | `0.3.0-SNAPSHOT` | [v0.3.0](https://github.com/Alimmzdev/SignalR-Klient/tree/v0.3.0) |
| [0.2.0](#v020) | Pass Kotlin arguments and manage listeners | `0.2.0` | [v0.2.0](https://github.com/Alimmzdev/SignalR-Klient/tree/v0.2.0) |
| [0.1.0](#v010) | Connect and call a hub | `0.1.0` | [v0.1.0](https://github.com/Alimmzdev/SignalR-Klient/tree/v0.1.0) |

## Build a snapshot locally

For RC1 use the [new module and commands](./migration). The following instructions cover 0.x. Use JDK 21 and Android SDK 35. Building the iOS artifacts requires macOS with Xcode. In a fresh checkout, select the source revision from the table. For example, to try 0.19.0, run the following commands.

```sh
git clone https://github.com/Alimmzdev/SignalR-Klient.git
cd SignalR-Klient
git switch --detach 5ea9bbc16a70c6e16c9d77200347f2aaf462ee17
./gradlew :ksignal:publishToMavenLocal
```

On Windows run `gradlew.bat :ksignal:publishToMavenLocal`. This writes to your local Maven repository. In your app, add `mavenLocal()` alongside `mavenCentral()` in the dependency repositories. Use the matching version from the table in your shared module.

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("dev.alimmz:ksignal:0.19.0-SNAPSHOT")
        }
    }
}
```

Follow [Platform Setup](./platform-setup) for the Ktor engine. The examples below assume a connected hub unless they show the builder.

## 0.19.0 · Message content logging {#v0190}

Use `withMessageContentLogging()` on the builder or change `hub.logMessageContent` while connected. The [diagnostics guide](./performance#message-content-logging) covers setup, redaction and privacy risks.

## 0.18.0 · Runtime settings and HTTP authentication {#v0180}

- [Configure HTTP deadlines and change timing](./transports#runtime-settings) after building a connection. Override the next full connection URL while disconnected or reconnecting.
- SSE and Long Polling now request fresh application credentials for each request. Token factories may run concurrently.
- Choose `RetryPolicy.flutterDefault()` to try reconnecting after 0, 2, 10 and 30 seconds. The existing exponential backoff remains the default when you enable automatic reconnect.
- CI compares selected JSON WebSocket and Long Polling behavior with [signalr_netcore 1.4.4](https://pub.dev/packages/signalr_netcore/versions/1.4.4) against the same ASP.NET Core hub.

## 0.17.0 · Connection safety and API stability {#v0170}

- Use absolute HTTP(S) hub URLs without embedded credentials or fragments. Check static URLs as well as URLs supplied by your factory.
- [Stateful reconnect](./transports) tracks who issued the access token. A decoder error ends the session without replaying malformed input.
- Diagnostics omit custom exception text. The string representations of `DisconnectInfo` and `TransportFailure` omit IDs and error details. Treat the original fields as sensitive when inspecting failures.
- [Custom transports](./extensions) have three seconds for cooperative cleanup before the library calls `shutdown()`.
- Kotlin explicit API mode now checks public declarations at build time. Existing imports and Maven coordinates stay the same.

## 0.16.0 · Metrics and performance {#v0160}

Enable [metrics](./performance) with `withMetrics()`. This version also avoids copying complete JSON frames through a scratch buffer and writes short ASCII MessagePack strings directly. CI compares both protocols against ASP.NET Core and tests concurrent shutdown.

## 0.15.0 · Custom protocols and transports {#v0150}

Use [the extension interfaces](./extensions) to install a protocol or transport. When upgrading, handle the new `HubTransport.Custom` enum value in exhaustive `when` expressions.

## 0.14.0 · Multiple uploads and duplex streaming {#v0140}

Wrap each input Flow with `hubInput`. Use `upload<Result>` for a single response or `duplex<Result>` for a Flow of responses. See [streaming examples](./streaming#multiple-inputs-and-duplex-streaming) for server signatures and cancellation.

## 0.13.0 · Retry policies and dynamic URLs {#v0130}

Configure [retry limits, schedules and URL factories](./transports#retry-policies-and-dynamic-urls). Existing Backoff configurations continue to work unchanged.

## 0.12.0 · Stateful reconnect {#v0120}

Use [stateful reconnect](./transports#stateful-reconnect) with negotiated WebSockets and ASP.NET Core 8+. Keep automatic reconnect enabled for a fresh session if recovery fails. Existing clients retain their previous behavior unless they opt in.

## 0.11.0 · Native MessagePack values {#v0110}

Use `ByteArray`, `MessagePackTimestamp` and `MessagePackExtension` directly with [MessagePack](./messagepack#native-values). The codec now reads from the framing buffer and transfers encoded segments without creating intermediate full-body byte arrays. CI runs both protocols against ASP.NET Core 8.

## 0.10.0 · MessagePack {#v0100}

Enable [MessagePack](./messagepack) with `withMessagePack()` after configuring the server. Existing JSON applications need no changes. Automatic fallback skips SSE when using MessagePack.

## 0.9.0 · Client results and timeouts {#v090}

Register `onResult` before connecting to answer requests from an ASP.NET Core 7 or later hub. Existing event collectors continue to receive events. The new invocation and handler deadlines are opt-in.

See [Client results](./client-results) for typed replies, error handling and cancellation.

## 0.8.0 · Automatic transport fallback {#v080}

Add `withAutomaticTransportFallback()` to try WebSockets, Server-Sent Events and Long Polling in order. Remove `skipNegotiation()` when enabling this option. Existing fixed transport configurations continue to work.

Observe `hub.activeTransport` and `hub.transportFailures` to see which transport connected and which attempts failed. See [Automatic fallback](./transports#automatic-fallback) for custom priorities and reconnect behavior.

## 0.7.0 · Server-Sent Events {#v070}

Choose `withTransport(HubTransport.ServerSentEvents)` to receive hub messages through a single HTTP response. Keep negotiation enabled. If your code matches the transport or connection stage exhaustively, add `HubTransport.ServerSentEvents` and `ConnectionStage.ServerSentEvents`.

See [SSE setup and timeouts](./transports#server-sent-events) for engine and proxy requirements.

## 0.6.0 · HTTP transport and redirects {#v060}

WebSockets remain the default. Select `withTransport(HubTransport.LongPolling)` on the builder to use HTTP polling. Remove `skipNegotiation()` when switching to polling. If you match `ConnectionStage` exhaustively, handle the new `LongPolling` case.

Both transports follow same-origin SignalR redirects. See [Transports and redirects](./transports) for trusted HTTPS origins and polling timeouts.

## 0.5.0 · Client uploads {#v050}

Send one Flow to a hub method that consumes an `IAsyncEnumerable<int>`. The type parameters describe the item and the method result, in that order.

```kotlin
val sum = hub.upload<Int, Int>("Sum", kotlinx.coroutines.flow.flowOf(1, 2, 3))
```

The caller waits for the hub's result. Cancelling the caller stops collection. See [upload errors and cancellation](./streaming#client-to-server-uploads).

## 0.4.0 · Server streaming {#v040}

Each collection starts a separate call. This example asks the server for 100 numbers and ends the stream after three.

```kotlin
import kotlinx.coroutines.flow.take

hub.stream<Int>("Counter", 100).take(3).collect { println(it) }
```

After a disconnect, collect again to start a new call. See the [server method and buffer limits](./streaming).

## 0.3.0 · Authentication and diagnostics {#v030}

Use different headers for negotiation and the WebSocket upgrade. On Android, iOS and JVM, a hub can accept the token in the upgrade request's Authorization header.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withAccessTokenFactory { currentToken() }
    .withNegotiationHeaders(mapOf("X-Client" to "sample"))
    .withWebSocketAuthentication(WebSocketAuthentication.BearerHeader)
    .withDiagnostics(DiagnosticLogger { level, message -> println("$level $message") })
    .build()
```

For WasmJS, keep the default query mode. Inspect `ConnectionStageException.stage` or `ConnectionTimeoutException.stage` when startup fails. Lifecycle callbacks can inspect `DisconnectInfo.failure`. See [authentication and diagnostics](./getting-started#authentication).

## 0.2.0 · Arguments, events and lifecycle {#v020}

Pass ordinary Kotlin values directly. Register listeners before calling a method that may trigger an event.

```kotlin
val listener = hub.listen(scope, "Score") { args -> updateScore(args) }
hub.invoke<Unit>("JoinRoom", "general")
hub.off(listener)
```

Use `onPair<String, Int>("Score")` for a two-argument event, or `onArguments` for arbitrary arity. Use `hubArg(model)` for serializable models. Existing JSON argument lists still work.

When upgrading, handle `HubState.Disconnecting` in exhaustive state checks. Use `onReconnecting`, `onReconnected` and `onClosed` to track recovery. The public `connectionId` can change after reconnecting and is null with direct WebSockets.

## 0.1.0 · Core hub client {#v010}

Connect through WebSockets with negotiation or `skipNegotiation()`. Supply a Ktor client with WebSockets installed. Use explicit JSON arguments with this version.

```kotlin
val args = listOf(kotlinx.serialization.json.JsonPrimitive("hello"))
val echo = hub.invoke<String>("Echo", args)
```

Use `send` for a call without a reply, `on<T>` for a single event argument and `state` to observe the connection. Automatic reconnect is opt-in. Register subscriptions again in `onReconnected`.
