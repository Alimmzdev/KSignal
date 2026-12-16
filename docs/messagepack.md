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
import dev.alimmz.ksignal.HubConnectionBuilder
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

The codec limits each message body to 1 MiB and nesting to 64 levels. Raw MessagePack bin values, extension types (including timestamps) and non-string map keys are unsupported. Receiving them fails the connection. Agree on a string representation such as ISO 8601 for dates or Base64 for bytes when designing a shared contract.
