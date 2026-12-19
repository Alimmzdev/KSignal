# MessagePack

The [0.10.0 snapshot](./versions#v0100) can send SignalR hub messages as compact binary arrays. JSON remains the default. Follow [Versions](./versions#build-a-snapshot-locally) to build this snapshot and [Platform Setup](./platform-setup) to configure your Ktor client.

## Enable the server protocol

Install `Microsoft.AspNetCore.SignalR.Protocols.MessagePack` in the ASP.NET Core project, matching your framework version. For a .NET 8 project, for example, run the following in the server directory.

```sh
dotnet add package Microsoft.AspNetCore.SignalR.Protocols.MessagePack --version "8.0.*"
```

Extend the existing service registration in Program.cs.

```csharp
builder.Services.AddSignalR().AddMessagePackProtocol();
```

## Connect from commonMain

For a hub that exposes `public string Echo(string text) => text;`, use the same invocation API as JSON.

```kotlin
import dev.alimmz.signalr.klient.HubConnectionBuilder
import io.ktor.client.HttpClient

suspend fun echo(client: HttpClient, url: String): String {
    val hub = HubConnectionBuilder.create(url)
        .withHttpClient(client)
        .withMessagePack()
        .withAutomaticTransportFallback()
        .build()
    try {
        hub.start()
        return hub.invoke<String>("Echo", "Hello")
    } finally {
        hub.stop()
    }
}
```

The SignalR handshake still uses JSON with a record separator. Subsequent messages carry a variable-length byte count followed by MessagePack. Events, client results, streams and uploads use the same APIs as JSON.

## Transport selection

Automatic fallback selects WebSockets and then Long Polling when the server advertises Binary. SSE is text-only and the builder rejects an SSE-only configuration. To connect directly over WebSockets, replace `withAutomaticTransportFallback()` with `skipNegotiation()`. If the server rejects the protocol, startup fails at the handshake. Remove `withMessagePack()` to use JSON.

## Payload compatibility

Use strings, booleans, null, 64-bit integers, finite floating-point numbers, arrays and string-keyed maps. Property names are case-sensitive. For a C# property named `Sender`, use `@SerialName("Sender")` on the Kotlin field or configure matching names on the server. Use `hubArg(model)` for serializable arguments.

The codec limits each message body to 1 MiB and nesting to 64 levels. Non-string map keys remain unsupported.

## Native values

Starting in [0.11.0](./versions#v0110), pass native values directly to a hub configured with `withMessagePack()`. The examples use the [integration hub](https://github.com/Alimmzdev/SignalR-Klient/blob/main/integration/Program.cs).

```kotlin
import dev.alimmz.signalr.klient.HubConnection
import dev.alimmz.signalr.klient.MessagePackTimestamp

suspend fun checkEcho(hub: HubConnection) {
    val data = byteArrayOf(0, 1, -1)
    check(hub.invoke<ByteArray>("EchoBytes", data).contentEquals(data))

    val utc = MessagePackTimestamp(epochSeconds = -1, nanoseconds = 500_000_000)
    check(hub.invoke<MessagePackTimestamp>("EchoTime", utc) == utc)
}
```

- `ByteArray` uses MessagePack bin8, bin16 or bin32. The hub receives a .NET `byte[]`.
- `MessagePackTimestamp` uses the shortest valid 32-, 64- or 96-bit timestamp. Fractions range from 0 through 999,999,999 nanoseconds. .NET DateTime has 100 ns precision.
- `MessagePackExtension(42, data)` uses application code 42. Agree on a code from 0 through 127 and register a matching formatter on the server. Negative codes are reserved.

Use these types directly for typed events, client results and stream items too. Native conversion applies to individual values. Fields inside `@Serializable` DTOs and values wrapped in `hubArg` still use kotlinx.serialization JSON mapping. The 0.10.0 codec rejects native values, so upgrade clients before enabling these payloads.

## Run the integration test

With .NET 8 and the [snapshot build tools](./versions#build-a-snapshot-locally) installed, run the following from the repository root.

```sh
dotnet run --project integration/Interop.csproj --urls http://127.0.0.1:39511
```

In another terminal, set `KSIGNAL_INTEROP_URL` to `http://127.0.0.1:39511/hub` and run the test. In PowerShell use the following commands.

```powershell
$env:KSIGNAL_INTEROP_URL = "http://127.0.0.1:39511/hub"
.\gradlew.bat :signalr-klient:jvmTest --tests dev.alimmz.signalr.klient.InteropTest --rerun
```

The CI interop job starts its own local server. Ordinary JVM test runs without the environment variable skip the network calls.
