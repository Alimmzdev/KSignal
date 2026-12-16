# Streaming

Server streams require **0.4.0 or later**. [Client uploads](#client-to-server-uploads) require **0.5.0 or later**. Follow the [local build guide](./versions#build-a-snapshot-locally) to choose a source revision.

Use `stream<T>` when a hub method produces multiple results for a single call. For broadcasts sent to an event name, use `on<T>`.

## Define a hub method

Add this method to the [sample ChatHub](https://github.com/Alimmzdev/SignalR-Klient/tree/main/sample). ASP.NET Core supplies the cancellation token.

```csharp
public async IAsyncEnumerable<int> Counter(
    int count,
    [System.Runtime.CompilerServices.EnumeratorCancellation] CancellationToken cancellationToken)
{
    for (var i = 0; i < count; i++)
    {
        await Task.Delay(100, cancellationToken);
        yield return i;
    }
}
```

## Collect from commonMain

Pass a connected hub to this function. It prints 0, 1 and 2, then asks the server to stop producing results.

```kotlin
import dev.alimmz.ksignal.HubConnection
import kotlinx.coroutines.flow.take

suspend fun preview(hub: HubConnection) {
    hub.stream<Int>("Counter", 100)
        .take(3)
        .collect { println(it) }
}
```

The Flow is cold. Each collection starts an independent invocation. Arguments follow the same rules as `invoke`. For structured items, use a Kotlin class annotated with `@Serializable`.

## Completion and cancellation

- Collection ends normally when the server completes the stream. A hub error raises `CompletionException`. Treat its `serverError` as sensitive.
- Cancelling the collector, stopping early or failing to decode an item triggers a best-effort `CancelInvocation` while the stream is active.
- Each stream buffers up to 256 pending items. If the buffer fills and another item arrives, SignalR Klient requests cancellation and raises `StreamBufferOverflowException` after the buffered items drain. Other calls continue.
- A disconnect ends active streams with `ConnectionException`. After reconnecting, collect again to start a new invocation. For resumable data, pass a cursor understood by your server.

## Client-to-server uploads

Use `upload<Item, Result>` to send one Flow to a hub method and await its return value. The first type describes an item and the second describes the result. Use `Unit` for a method that returns a plain Task.

```csharp
public async Task<int> Sum(IAsyncEnumerable<int> values)
{
    var total = 0;
    await foreach (var value in values)
        total += value;
    return total;
}
```

```kotlin
import dev.alimmz.ksignal.HubConnection
import kotlinx.coroutines.flow.flowOf

suspend fun sum(hub: HubConnection): Int =
    hub.upload<Int, Int>("Sum", flowOf(1, 2, 3))
```

The sample returns 6. Set `UPLOAD_DEMO=true` when running the JVM sample to try it. For additional hub parameters, pass `args = listOf(hubArg("group"))` in the order of the non-stream parameters. Use serializable types for structured items and results.

SignalR Klient collects the Flow once and sends each item in order. An early hub response or disconnect cancels collection. A server error raises `CompletionException`. A disconnect raises `ConnectionException` and the upload is never replayed automatically.

Cancel the calling coroutine to stop an upload. If the source fails or the caller cancels during streaming, SignalR Klient makes a best-effort attempt to close the input stream with a generic error. The original exception stays on the client. The server may already have processed some items.
