# Platform Setup

[Install SignalR Klient](./getting-started#install-signalr-klient) in `commonMain` and supply a Ktor engine in each platform source set your app targets. The examples use Ktor 3.3.1, the version used by SignalR Klient 1.0.0-RC1.

## Add the engine

Place the dependency in the corresponding block under `kotlin { sourceSets { ... } }`.

::: code-group

```kotlin [Android]
androidMain.dependencies {
    implementation("io.ktor:ktor-client-okhttp:3.3.1")
}
```

```kotlin [iOS]
iosMain.dependencies {
    implementation("io.ktor:ktor-client-darwin:3.3.1")
}
```

```kotlin [JVM]
jvmMain.dependencies {
    implementation("io.ktor:ktor-client-cio:3.3.1")
}
```

```kotlin [WasmJS]
wasmJsMain.dependencies {
    implementation("io.ktor:ktor-client-js:3.3.1")
}
```

:::

## Create the client

Place the appropriate factory in your platform source set and pass the resulting client to your shared code.

::: code-group

```kotlin [Android]
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets

fun createHubClient() = HttpClient(OkHttp) { install(WebSockets) }
```

```kotlin [iOS]
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets

fun createHubClient() = HttpClient(Darwin) { install(WebSockets) }
```

```kotlin [JVM]
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets

fun createHubClient() = HttpClient(CIO) { install(WebSockets) }
```

```kotlin [WasmJS]
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.websocket.WebSockets

fun createHubClient() = HttpClient(Js) { install(WebSockets) }
```

:::

- **Android** requires API 23 or newer. Declare the `android.permission.INTERNET` permission in the app manifest. In the Android Emulator, use `10.0.2.2` to reach a hub on your development machine.
- **iOS** supports arm64 devices and arm64 and x64 simulators. Use an HTTPS hub URL for App Transport Security.
- **WasmJS** runs in the browser. Use HTTPS when the page uses HTTPS. For a different hub origin, configure CORS for negotiation on the server and allow the app origin for WebSocket connections.

For [Long Polling and SSE](./transports), you can omit the WebSockets plugin. SSE requires an engine that streams HTTP responses and allows a POST while the GET is active.

Continue with [Getting Started](./getting-started#connect-and-invoke-a-method).
