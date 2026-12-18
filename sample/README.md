# Run the JVM chat sample

This example connects to a SignalR hub, joins a room and prints incoming messages. The server below also implements the Echo method used in the library quickstart.

The sample builds against the library in this checkout. The chat example uses 0.2.0 APIs. `STREAM_DEMO` requires 0.4.0 and `UPLOAD_DEMO` requires 0.5.0. See [Versions](../docs/versions.md) for source revisions.

## Start a local hub

With the .NET SDK installed, run `dotnet new web -o ChatServer` outside the repository. Replace `ChatServer/Program.cs` with the following code.

```csharp
using Microsoft.AspNetCore.SignalR;

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddSignalR();
var app = builder.Build();
app.MapHub<ChatHub>("/chat");
app.Run();

public class ChatHub : Hub
{
    public async Task<string> Combine(string prefix, IAsyncEnumerable<int> numbers, IAsyncEnumerable<string> words)
    {
        var total = 0;
        await foreach (var number in numbers) total += number;
        await foreach (var word in words) prefix += word;
        return prefix + total;
    }

    public async IAsyncEnumerable<string> Pair(IAsyncEnumerable<int> numbers, IAsyncEnumerable<string> words,
        [System.Runtime.CompilerServices.EnumeratorCancellation] CancellationToken cancellationToken)
    {
        await using var reader = words.GetAsyncEnumerator(cancellationToken);
        await foreach (var number in numbers.WithCancellation(cancellationToken))
        {
            if (!await reader.MoveNextAsync()) yield break;
            yield return reader.Current + number;
        }
    }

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

    public async Task<int> Sum(IAsyncEnumerable<int> values)
    {
        var total = 0;
        await foreach (var value in values)
            total += value;
        return total;
    }

    public Task<bool> CheckRoom(string room) =>
        Clients.Client(Context.ConnectionId).InvokeAsync<bool>(
            "CanJoin", room, Context.ConnectionAborted);

    public string Echo(string text) => text;

    public async Task JoinRoom(string room)
    {
        await Groups.AddToGroupAsync(Context.ConnectionId, room);
        await Clients.Group(room).SendAsync("MessageReceived",
            new { sender = "Server", text = $"Welcome to {room}!" });
    }
}
```

Run `dotnet run --project ChatServer --no-launch-profile --urls http://127.0.0.1:5050`.

## Start the client

From the SignalR Klient repository root with JDK 21 installed, run the following command.

```sh
HUB_URL=http://127.0.0.1:5050/chat ./gradlew :sample:run
```

Expect `Server: Welcome to general!` and `Joined room` in either order. Restart the server to exercise reconnection. Press Ctrl+C to exit.

| Environment variable | Purpose |
| --- | --- |
| `HUB_URL` | Required HTTP or HTTPS hub URL |
| `MESSAGE_PACK` | Set to `true` after [enabling MessagePack on the server](../docs/messagepack.md). Works with WebSockets or Long Polling in 0.10.0. |
| `CLIENT_RESULTS_DEMO` | Set to `true` in 0.9.0 to have the hub call CanJoin on the client and return its reply. Requires ASP.NET Core 7 or later. |
| `AUTO_FALLBACK` | Set to `true` in 0.8.0 to try WebSockets, SSE and Long Polling. Overrides the fixed transport flags. Leave `SKIP_NEGOTIATION` unset. |
| `SSE` | Set to `true` in 0.7.0 for Server-Sent Events. Leave `SKIP_NEGOTIATION` unset. SSE takes precedence over `LONG_POLLING`. |
| `LONG_POLLING` | Set to `true` in 0.6.0 to use HTTP polling. Leave `SKIP_NEGOTIATION` unset. |
| `METRICS` | Set to `true` to print the chat connection metrics after joining the room. |
| `EXTENSIONS_DEMO` | Set to `true` for a standalone Echo call with [a custom JSON codec and WebSocket transport](../docs/extensions.md). Other demo modes are ignored. |
| `DUPLEX_DEMO` | Set to `true` to upload two flows and stream pairs back in 0.14.0. Expect `sum:ab3`, then `a1` and `b2`. |
| `UPLOAD_DEMO` | Set to `true` to upload three integers and print `Sum: 6` |
| `STREAM_DEMO` | Set to `true` to collect the first three Counter items and cancel the stream |
| `CHAT_ROOM` | Room name, defaults to `general` |
| `SKIP_NEGOTIATION` | Set to `true` for direct WebSockets |
| `HUB_TOKEN` | Optional bearer token for a secured hub |

The local hub is anonymous. Use HTTPS for remote hosts. For expiring tokens, replace the environment lookup in [Main.kt](src/main/kotlin/Main.kt) with your application's token provider.
