# Custom protocols and transports

[SignalR Klient 0.15.0](./versions#v0150) lets you replace the hub message codec, the transport, or both in common Kotlin. The library still handles negotiation, the JSON handshake, invocation IDs, typed events, streaming and full reconnects.

## Run the sample

Set `EXTENSIONS_DEMO=true` and `HUB_URL` to an ASP.NET Core hub exposing `string Echo(string text)`. Run `./gradlew :sample:run`. The [sample implementations](https://github.com/Alimmzdev/SignalR-Klient/blob/main/sample/src/main/kotlin/Extensions.kt) use the standard JSON wire format and a custom Ktor WebSocket session.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withHubProtocol(MeasuredJson)
    .withTransport(SampleSocket)
    .build()
```

## Implement a protocol

For metrics, delegate to an existing codec. This example only records the frame size.

```kotlin
import dev.alimmz.signalr.klient.*
import kotlinx.serialization.json.JsonObject

object MeasuredJson : HubProtocol by JsonHubProtocol {
    override fun encode(message: JsonObject): ByteArray =
        JsonHubProtocol.encode(message).also { println("Sent ${it.size} bytes") }
}
```

For a new wire format, install a matching protocol on the server and implement these members.

| Member | Contract |
| --- | --- |
| `name`, `version` | Sent in the JSON handshake. Version defaults to 1. |
| `transferFormat` | Choose `TransferFormat.Text` for UTF-8 or `TransferFormat.Binary` for bytes. |
| `encode` | Convert one SignalR message object into a complete framed message. Concurrent calls are possible. |
| `newDecoder` | Return a fresh `HubDecoder` per connection. Its `feed` receives chunks after the handshake. Buffer incomplete data, enforce size limits and return all complete messages in order. |

Use the SignalR JSON field names in the shared message model, including `type`, `invocationId`, `target` and `arguments`. Custom codecs own their framing. They receive no automatic record separator or length prefix. Native MessagePack argument conversion requires selecting `MessagePackHubProtocol` directly or calling `withMessagePack()`.

## Implement a transport

`Transport.connect(context)` runs for each attempt. Return a fresh `TransportSession` and release any partially opened resources if connection fails. The factory's `name` must match a server-advertised transport with the selected transfer format. The default name is `WebSockets`. Only WebSockets can skip negotiation.

- Use the supplied client and negotiated URL. The public connection ID and the connection token in the URL have different purposes. Keep URLs, headers and credentials out of logs.
- For Ktor WebSockets, call `context.configureWebSocket(this)` in the request builder to apply the negotiated address and authentication settings.
- Implement `send` for the text handshake. Text protocols use `read` and `send`. Binary protocols use `readBytes` from the first handshake response and `sendBinary` for subsequent messages. Preserve wire order and support concurrent writers.
- Launch session work in the scope supplied to `start`. Throw on end of input. Make `shutdown` idempotent and unblock pending operations. The library cancels the session scope and calls `close` before the next attempt. Leave the injected HTTP client open.
- In [0.17.0](./versions#v0170), cancellation of `close` after three seconds triggers a fallback call to `shutdown`. Keep cleanup cancellable and make sure child jobs respond to cancellation. Blocking code can still delay `stop()`.

## Compatibility

Custom transports report `HubTransport.Custom` through `activeTransport`. Add this case to exhaustive Kotlin `when` expressions. Select a custom factory directly. Automatic transport fallback supports built-in transports only. A custom protocol can use built-in fallback, with SSE excluded for binary protocols. Stateful reconnect currently requires a built-in protocol and the built-in negotiated WebSocket transport.
