# Migrating from KSignal to SignalR Klient

The new name avoids a conflict with another KSignal on [klibs.io](https://klibs.io/). The 1.0 release candidate moves the package and artifact together. Install [1.0.0-RC1 from Maven Central](https://central.sonatype.com/artifact/dev.alimmz/signalr-klient/1.0.0-RC1) using `mavenCentral()`.

| | Published 0.2.0 | 1.0.0-RC1 |
| --- | --- | --- |
| Dependency | `dev.alimmz:ksignal:0.2.0` | `dev.alimmz:signalr-klient:1.0.0-RC1` |
| Imports | `dev.alimmz.ksignal.*` | `dev.alimmz.signalr.klient.*` |
| Gradle project | `:ksignal` | `:signalr-klient` |

## Update your app

1. Replace the old dependency in your shared module or version catalog. Gradle treats the two artifact IDs as separate libraries. Remove direct references to the old one.
2. Replace the import prefix in all source sets, including tests. Update fully qualified names in configuration and any platform wrappers.
3. Rebuild all modules exposing hub types. The package move breaks binary compatibility. Check persisted serializer names if you derived them from fully qualified Kotlin names.

```kotlin
commonMain.dependencies {
    implementation("dev.alimmz:signalr-klient:1.0.0-RC1")
}
```

```kotlin
import dev.alimmz.signalr.klient.HubConnectionBuilder
import io.ktor.client.HttpClient

fun createHub(client: HttpClient, url: String) =
    HubConnectionBuilder.create(url).withHttpClient(client).build()
```

The hub URL, method names and wire protocol stay the same. The move from 0.19.0 keeps the same Kotlin call patterns. If upgrading from an earlier build, review [changes by version](./versions), especially token factory behavior on HTTP transports.

## Verify the migration

Build each target and run a hub call using the [quickstart](./getting-started). Check your dependency report for duplicate 0.x artifacts. To roll back, restore both the old dependency and the old imports and rebuild.
