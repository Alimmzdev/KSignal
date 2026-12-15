# Getting Started

Add KSignal to a Kotlin Multiplatform project, supply a Ktor WebSocket engine for your target, and call a method on an ASP.NET Core SignalR hub.

## Install KSignal

Add `mavenCentral()` to your project's dependency repositories. Then add KSignal to the shared module's `build.gradle.kts`.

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

The hub needs a method named `Echo` that accepts a string and returns a string. If you need a server to try it with, the [chat sample](https://github.com/Alimmzdev/KSignal/tree/main/sample) includes an ASP.NET Core hub and a JVM client.

The application owns the injected `HttpClient`. Reuse it and close it when all connections using it have stopped.
