# Getting Started

Add SignalR Klient to a Kotlin Multiplatform project, supply a Ktor WebSocket engine for your target, and call a method on an ASP.NET Core SignalR hub.

This quickstart uses **0.2.0** from Maven Central. For RC1 use the [new dependency and imports](./migration). Other guides use the RC1 package. For older versions and newer source builds, check [Versions & upgrades](./versions).

## Install SignalR Klient

Add `mavenCentral()` to your project's dependency repositories. Then add SignalR Klient to the shared module's `build.gradle.kts`.

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("dev.alimmz:ksignal:0.2.0")
        }
    }
}
```

Follow [Platform Setup](./platform-setup) to create the Ktor client for your target.

## Connect and invoke a method

Put this function in `commonMain`. Pass the HTTP(S) URL for your hub, such as `https://example.com/chat`, and the client from your platform setup.

```kotlin
import dev.alimmz.ksignal.HubConnectionBuilder
import io.ktor.client.HttpClient

suspend fun echo(http: HttpClient, hubUrl: String, message: String): String {
    val hub = HubConnectionBuilder.create(hubUrl)
        .withHttpClient(http)
        .build()

    try {
        hub.start()
        return hub.invoke<String>("Echo", message)
    } finally {
        hub.stop()
    }
}
```

The hub needs a method named `Echo` that accepts a string and returns a string. If you need a server to try it with, the [chat sample](https://github.com/Alimmzdev/SignalR-Klient/tree/main/sample) includes an ASP.NET Core hub and a JVM client.

The application owns the injected `HttpClient`. Reuse it and close it when all connections using it have stopped.

To answer requests from a hub in the 0.9.0 snapshot, see [Client results](./client-results).

## Authentication and diagnostics in 0.3.0 {#authentication}

These APIs require a [local build of 0.3.0 or later](./versions#build-a-snapshot-locally). Configure bearer tokens with
`withAccessTokenFactory { ... }`. The factory runs for every connection attempt.
For a native client whose server expects an Authorization header, use
`withWebSocketAuthentication(WebSocketAuthentication.BearerHeader)`. Keep the
default query mode for WasmJS because browsers cannot attach WebSocket headers.

Use `withNegotiationHeaders(mapOf(...))` for the HTTP negotiation request and
`withWebSocketHeaders(mapOf(...))` for the native WebSocket upgrade. A nonblank token
replaces any `access_token` in the hub URL and any `Authorization` header
configured through the builder. Negotiation uses a bearer header. WebSockets
send the token using the selected mode. A token returned by successful
negotiation applies only to the current attempt. For automatic fallback, SSE, Long Polling and redirect settings, see [Transports and redirects](./transports).

Catch `ConnectionStageException` to inspect the stage and available HTTP status,
or `ConnectionTimeoutException` for a connection or receive timeout. The
`serverError` field may contain untrusted server text. Treat it as sensitive.
`withDiagnostics(DiagnosticLogger { level, message -> ... })` reports connection
progress without URLs, token values, custom headers, or payloads. Logging
configured separately on the injected Ktor client follows that client's settings.
