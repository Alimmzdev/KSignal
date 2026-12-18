using Microsoft.AspNetCore.SignalR;

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddSignalR().AddMessagePackProtocol();
var app = builder.Build();
app.MapGet("/health", () => "ready");
app.MapHub<InteropHub>("/hub", options => options.AllowStatefulReconnects = true);
// Keep idle polls shorter than the Flutter test deadline, including during stop.
app.MapHub<InteropHub>("/backup", options => options.LongPolling.PollTimeout = TimeSpan.FromSeconds(2));
app.Run();

public class InteropHub : Hub
{
    public async Task<string> Interrupt()
    {
        await Clients.Caller.SendAsync("Number", 1);
        Context.GetHttpContext()!.Abort();
        await Task.Delay(100);
        await Clients.Caller.SendAsync("Number", 2);
        return Context.ConnectionId;
    }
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

    public string Endpoint() => Context.GetHttpContext()!.Request.Path.Value!;
    public byte[] EchoBytes(byte[] value) => value;
    public DateTime EchoTime(DateTime value) => value;
    public string Echo(string value) => value;
    public Task Notify(byte[] value) => Clients.Caller.SendAsync("Bytes", value);
}
