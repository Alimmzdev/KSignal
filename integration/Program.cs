using Microsoft.AspNetCore.SignalR;

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddSignalR().AddMessagePackProtocol();
var app = builder.Build();
app.MapGet("/health", () => "ready");
app.MapHub<InteropHub>("/hub", options => options.AllowStatefulReconnects = true);
app.MapHub<InteropHub>("/backup");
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
    public string Endpoint() => Context.GetHttpContext()!.Request.Path.Value!;
    public byte[] EchoBytes(byte[] value) => value;
    public DateTime EchoTime(DateTime value) => value;
    public string Echo(string value) => value;
    public Task Notify(byte[] value) => Clients.Caller.SendAsync("Bytes", value);
}
