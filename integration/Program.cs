using Microsoft.AspNetCore.SignalR;

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddSignalR().AddMessagePackProtocol();
var app = builder.Build();
app.MapGet("/health", () => "ready");
app.MapHub<InteropHub>("/hub");
app.Run();

public class InteropHub : Hub
{
    public byte[] EchoBytes(byte[] value) => value;
    public DateTime EchoTime(DateTime value) => value;
    public string Echo(string value) => value;
    public Task Notify(byte[] value) => Clients.Caller.SendAsync("Bytes", value);
}
