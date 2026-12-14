# KSignal

A Kotlin Multiplatform client for ASP.NET Core SignalR. Share a single JSON hub client across Android, iOS, JVM and WasmJS browser applications. KSignal uses Ktor WebSockets, coroutines and kotlinx.serialization.

**Pre-release** · Apache-2.0 · Maven coordinates `io.github.alimmzdev:ksignal:0.1.0-SNAPSHOT`

The snapshot is available from a local build. There is no Maven Central release yet.

## Try it

Use JDK 21. Clone the repository and run the JVM sample against a test hub.

```sh
export HUB_URL=https://example.org/realtime
export UNIT_ID=demo
# Provide HUB_TOKEN through your environment or secret manager.
./gradlew :sample:run
```

The sample connects directly over WebSockets. Set `NEGOTIATE=true` to POST to the hub's negotiate endpoint first. See [Main.kt](sample/src/main/kotlin/Main.kt) for the full example. Adapt the example string ID and location fields to your hub schema.

## Add to a KMP app

Run `./gradlew :ksignal:publishToMavenLocal` with the Android SDK installed. Build on macOS with Xcode for iOS artifacts. Add `mavenLocal()` to your app's repositories and enable the Kotlin serialization plugin.

```kotlin
commonMain.dependencies {
    implementation("io.github.alimmzdev:ksignal:0.1.0-SNAPSHOT")
}
```

Supply a Ktor 3.3.1 WebSocket engine in each platform source set, for example CIO on JVM, OkHttp on Android, Darwin on iOS and JS on WasmJS. Install `WebSockets` on the injected client. Your application owns that client and closes it after all hubs stop.

## Subscribe to a device

This example uses the Locant-style `/realtime` contract with a placeholder host. Start collecting before subscribing. A hub subscription belongs to a connection, so register it again in `onReconnected`.

```kotlin
import io.github.alimmzdev.ksignal.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class UnitLocationChangedMessage(
    val unitId: String,
    val latitude: Double,
    val longitude: Double
)

suspend fun track(
    client: HttpClient,
    unitId: String,
    token: suspend () -> String,
    update: (UnitLocationChangedMessage) -> Unit
) = coroutineScope {
    val args = listOf(JsonPrimitive(unitId))
    val hub = HubConnectionBuilder.create("https://example.org/realtime")
        .withHttpClient(client)
        .withAccessTokenFactory { token() }
        .skipNegotiation()
        .withAutomaticReconnect(Backoff(initialMs = 1000, maxMs = 30000))
        .onReconnected { invoke<Unit>("SubscribeDevice", args) }
        .build()

    val listener = launch(start = CoroutineStart.UNDISPATCHED) {
        hub.on<UnitLocationChangedMessage>("UnitLocationChanged").collect { update(it) }
    }
    try {
        hub.start()
        hub.invoke<Unit>("SubscribeDevice", args)
        hub.state.first { it == HubState.Disconnected }
    } finally {
        listener.cancel()
        hub.stop()
    }
}
```

## Behavior and limits

- Standard negotiation uses a bearer token and selects WebSockets with text transfer. Direct mode skips the POST. Each attempt reads a fresh token for the WebSocket query. Use HTTPS and disable URL logging on the client and server.
- `send("Notify", args)` returns after sending. `invoke<T>` waits for a matching completion. Catch `CompletionException` for hub errors and `ConnectionException` for connection failures. Wrap calls in `withTimeout` for application deadlines. Calls in flight fail on disconnect and are never replayed.
- `on<T>` decodes a single event argument in order with no replay. Collectors belong to the calling scope. Messages are limited to 1,048,576 UTF-16 code units. A backlog above 256 queued events closes the connection to avoid unbounded memory use.
- `state` is a StateFlow of Disconnected, Connecting, Connected and Reconnecting. Initial connection errors return to the caller. After a successful connection, automatic retries use capped exponential backoff with jitter. A server Close without allowReconnect ends the session.
- `withKeepAlive(15000, 30000)` sets the default ping interval and inbound timeout in milliseconds. The server must also send keepalives. The logger is silent unless configured with `withLogger`.
- JSON protocol v1 supports invocation, completion, ping and close. Streaming, client results, negotiation redirects, MessagePack and alternate transports are outside this preview.

## Development

| Target | Build check |
| --- | --- |
| JVM | `./gradlew :ksignal:jvmTest :sample:installDist` |
| Android API 23+ | `./gradlew :ksignal:compileAndroidMain` with SDK 35 |
| iOS arm64, simulator arm64 and x64 | `./gradlew :ksignal:compileKotlinIosArm64 :ksignal:iosSimulatorArm64Test` on Apple Silicon |
| WasmJS browser | `./gradlew :ksignal:compileTestKotlinWasmJs` |

The common tests use a fake transport and virtual time. Device testing and interoperability with a production-configured ASP.NET Core hub remain release checks.

See [Contributing](CONTRIBUTING.md), [Security](SECURITY.md) and [License](LICENSE).
