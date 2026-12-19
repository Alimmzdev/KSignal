<h1 align="center">
  <img src=".github/assets/signalr-klient.svg" alt="SignalR Klient for Kotlin Multiplatform" width="100%">
</h1>

<p align="center">
  <strong>Connect to ASP.NET Core SignalR from shared Kotlin.</strong><br>
  Call hub methods and collect live events on Android, iOS, JVM and WebAssembly.
</p>

<p align="center">
  <a href="https://central.sonatype.com/artifact/dev.alimmz/signalr-klient/1.0.0-RC1"><img alt="Maven Central 1.0.0-RC1" src="https://img.shields.io/badge/Maven_Central-1.0.0--RC1-6755cc"></a>
  <a href="https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/ci.yml"><img alt="CI on main" src="https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/ci.yml/badge.svg?branch=main"></a>
  <a href="https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/runtime.yml"><img alt="Runtime tests on main" src="https://github.com/Alimmzdev/SignalR-Klient/actions/workflows/runtime.yml/badge.svg?branch=main"></a>
  <a href="LICENSE"><img alt="Apache License 2.0" src="https://img.shields.io/badge/license-Apache_2.0-087f78"></a>
</p>

<p align="center">
  <a href="#quickstart"><strong>Quickstart</strong></a> ·
  <a href="https://signalr-klient.alimmz.dev/">Documentation</a> ·
  <a href="https://signalr-klient.alimmz.dev/api/">API reference</a> ·
  <a href="COOKBOOK.md">Cookbook</a> ·
  <a href="#live-chat">Chat demo</a> ·
  <a href="https://github.com/Alimmzdev/SignalR-Klient/releases">Releases</a>
</p>

## Quickstart

SignalR Klient uses your Ktor client, Kotlin coroutines and kotlinx.serialization. Keep hub calls, event handlers and reconnect logic in `commonMain`. Choose a Ktor engine for each platform.

### 1. Add the dependency

With `mavenCentral()` enabled, add the **1.0.0-RC1 release candidate** to your shared module’s `build.gradle.kts`.

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("dev.alimmz:signalr-klient:1.0.0-RC1")
        }
    }
}
```

> [!NOTE]
> **Upgrading from KSignal?** We changed the name to avoid confusion with another KSignal on Klibs.io. Replace both the dependency and the import prefix. See the [migration guide](https://signalr-klient.alimmz.dev/migration.html).

### 2. Choose an engine

Add the engine dependency to each target you ship. See [platform setup](https://signalr-klient.alimmz.dev/platform-setup.html) for complete Gradle and client examples.

| Platform | Source set | Ktor engine |
| --- | --- | --- |
| Android 23+ | `androidMain` | `io.ktor:ktor-client-okhttp:3.3.1` |
| iOS device and simulator | `iosMain` | `io.ktor:ktor-client-darwin:3.3.1` |
| JVM and desktop | `jvmMain` | `io.ktor:ktor-client-cio:3.3.1` |
| WebAssembly in browsers | `wasmJsMain` | `io.ktor:ktor-client-js:3.3.1` |

### 3. Call a hub method

The [sample ASP.NET Core server](integration/Program.cs) exposes `Echo(string)` at `/hub`. Pass its URL and a Ktor client with `WebSockets` installed to this function in `commonMain`.

```kotlin
import dev.alimmz.signalr.klient.HubConnectionBuilder
import io.ktor.client.HttpClient

suspend fun echo(client: HttpClient, hubUrl: String, message: String): String {
    val hub = HubConnectionBuilder.create(hubUrl)
        .withHttpClient(client)
        .build()

    try {
        hub.start()
        return hub.invoke<String>("Echo", message)
    } finally {
        hub.stop()
    }
}
```

For a live feed, keep the hub open for the lifetime of the screen or service. Your app owns the HTTP client and closes it after all hubs stop.

## Live chat

[Run the Compose sample](composeApp/README.md) on Android and desktop. Both clients connect to `/chat`, send messages with `invoke<Unit>` and collect the server’s broadcasts as a typed Kotlin Flow.

![Ada and Max receive the same three messages, newest first](composeApp/chat.gif)

*Illustration of a conversation exchanged through the sample hub.*

The [shared screen](composeApp/src/commonMain/kotlin/App.kt) subscribes before connecting so it can receive the first broadcast. The same pattern works for any two-argument event.

```kotlin
val listener = scope.launch(start = CoroutineStart.UNDISPATCHED) {
    hub.onPair<String, String>("ReceiveMessage").collect { (sender, text) ->
        println("$sender — $text")
    }
}
```

Cancel the listener with `listener.cancel()` or cancel its owning scope. Enable the Kotlin serialization plugin when using your own `@Serializable` payloads.

## Explore the API

| What you want to do | Where to start |
| --- | --- |
| Call a method, send without waiting or return a client result | [Hub calls](COOKBOOK.md#arguments-and-events-since-020) · [Client results](docs/client-results.md) |
| Choose WebSockets, Server-Sent Events or Long Polling | [Negotiation and fallback](docs/transports.md) |
| Refresh credentials and restore subscriptions after reconnecting | [Reconnect example](COOKBOOK.md#listen-for-events-and-reconnect) · [Authentication](https://signalr-klient.alimmz.dev/getting-started.html#authentication) |
| Stream results, upload a Flow or do both in one call | [Streaming](docs/streaming.md) |
| Switch from JSON to binary messages | [MessagePack](docs/messagepack.md) |
| Measure traffic and troubleshoot a connection | [Metrics and logging](docs/performance.md) · [Behavior and limits](COOKBOOK.md#behavior-and-limits) |
| Implement a custom protocol or transport | [Extension points](docs/extensions.md) |

> [!TIP]
> Start with WebSockets and JSON. For direct WebSocket connections, use `.skipNegotiation()`. Keep negotiation enabled for transport fallback or stateful reconnect.

## Releases and compatibility

[Changelog](CHANGELOG.md) · [Release notes](https://github.com/Alimmzdev/SignalR-Klient/releases/tag/v1.0.0-RC1) · [Versions and upgrade notes](docs/versions.md) · [Migration from 0.x](docs/migration.md)

<details>
<summary>Version history and first appearance of each feature</summary>

| Version | Availability | Added in this version |
| --- | --- | --- |
| 1.0.0-RC1 | Maven Central (pre-release) | [New artifact, module and package](docs/migration.md) |
| 0.19.0 | Local snapshot | [Toggle hub message logging](docs/performance.md#message-content-logging) |
| 0.18.0 | Local snapshot | [Runtime settings, HTTP token refresh and Flutter retry schedule](docs/transports.md#runtime-settings) |
| 0.17.0 | Local snapshot | [Credential handling, diagnostics and session cleanup](https://signalr-klient.alimmz.dev/versions.html#v0170) |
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

</details>

## Contributing

Try the [JVM sample](sample/) or the [Compose chat](composeApp/README.md). If something breaks, [open an issue](https://github.com/Alimmzdev/SignalR-Klient/issues/new/choose) with your target, Ktor engine and a minimal reproduction. Remove tokens and private URLs from logs.

Read the [contribution guide](CONTRIBUTING.md) for build requirements, API compatibility checks and integration tests.

<details>
<summary>Build and test commands by target</summary>

| Target | Build check |
| --- | --- |
| JVM | `./gradlew :signalr-klient:jvmTest :sample:installDist` |
| Android API 23+ | `./gradlew :signalr-klient:compileAndroidMain` with SDK 35 |
| iOS arm64, simulator arm64 and x64 | `./gradlew :signalr-klient:compileKotlinIosArm64 :signalr-klient:iosSimulatorArm64Test` on Apple Silicon |
| WasmJS browser | `./gradlew :signalr-klient:compileTestKotlinWasmJs` |

</details>

[Code of conduct](CODE_OF_CONDUCT.md) · [Report a security issue](SECURITY.md) · [Apache License 2.0](LICENSE)
