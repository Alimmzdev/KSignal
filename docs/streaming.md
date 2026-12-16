# Server streaming

Available in the **0.4.0 development snapshot**. Build from source using the [local snapshot instructions](https://github.com/Alimmzdev/KSignal#add-to-a-kmp-app). The Maven Central dependency in Getting Started predates this API.

Use `stream<T>` when a hub method produces multiple results for a single call. For broadcasts sent to an event name, use `on<T>`.

## Define a hub method

Add this method to the [sample ChatHub](https://github.com/Alimmzdev/KSignal/tree/main/sample). ASP.NET Core supplies the cancellation token.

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
- Each stream buffers up to 256 pending items. If the buffer fills and another item arrives, KSignal requests cancellation and raises `StreamBufferOverflowException` after the buffered items drain. Other calls continue.
- A disconnect ends active streams with `ConnectionException`. After reconnecting, collect again to start a new invocation. For resumable data, pass a cursor understood by your server.

Client-to-server stream uploads are outside this version.
