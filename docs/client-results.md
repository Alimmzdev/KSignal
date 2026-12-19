# Client results

Available in the [0.9.0 snapshot](./versions#v090). An ASP.NET Core 7 or later hub can invoke a method on a specific client and await its reply. This is useful when the answer depends on local state, such as whether a document has unsaved changes.

## Register a handler

Register before `start()` so the client can answer the first request. The input and result types must match the server contract.

```kotlin
import dev.alimmz.signalr.klient.*

fun registerEditor(hub: HubConnection, isDirty: suspend (String) -> Boolean): ResultRegistration =
    hub.onResult<String, Boolean>("HasChanges") { documentId ->
        isDirty(documentId)
    }
```

In the ASP.NET Core hub, select a single client by connection ID. This example asks the client that called `CheckEditor`.

```csharp
public Task<bool> CheckEditor(string documentId) =>
    Clients.Client(Context.ConnectionId).InvokeAsync<bool>(
        "HasChanges", documentId, Context.ConnectionAborted);
```

From the connected Kotlin client, call `hub.invoke<Boolean>("CheckEditor", "draft-1")`. The hub asks the client for the result before completing the original call. Treat replies as client input and enforce authorization on the server.

For a runnable example, set `CLIENT_RESULTS_DEMO=true` in the [JVM sample](https://github.com/Alimmzdev/SignalR-Klient/tree/main/sample). The sample uses a room name and prints `Client result: true` for a nonblank name.

## Arguments and replies

```kotlin
hub.onResult<Unit, String>("Locale") { "en" }
hub.onResultPair<Int, Int, Int>("Add") { a, b -> a + b }
hub.onResultArguments<Int>("Count") { args -> args.size }
```

Use `Unit` for zero arguments or a void reply. A nullable result of `null` sends an explicit JSON null. For custom types, use kotlinx.serialization with serializable classes.

A target accepts one result handler, matched case-insensitively. Keep the registration and call `registration.dispose()` to remove it. Existing calls can finish. Registrations survive reconnects. Regular event observers can still see the invocation. A broadcast without an invocation ID only reaches event observers.

## Errors and cancellation

Throw `ClientResultException("Document unavailable")` to send that exact message to the hub. Only include text safe to share. Unexpected exceptions, invalid arguments and missing handlers return generic errors. The connection stays open.

Handlers can suspend and run concurrently. Up to 64 requests can be active on one connection. Additional requests receive a busy error. A server cancellation frame for an active request cancels its job. Disconnecting cancels all handlers in that session. Use cooperative cancellation and release resources in `finally`.

## Timeouts

Both deadlines are optional and measured in milliseconds.

```kotlin
val hub = HubConnectionBuilder.create(url)
    .withHttpClient(client)
    .withInvocationTimeout(15_000)
    .withClientResultTimeout(5_000)
    .build()
```

- `withInvocationTimeout` covers an outgoing `invoke` or `upload`, including time spent collecting the upload Flow. It throws `InvocationTimeoutException` and ignores late replies. The server may still complete the operation. It does not limit `send` or `stream`.
- `withClientResultTimeout` limits an incoming handler. The hub receives a generic timeout error.

Neither deadline is enabled by default. The connection keepalive and receive timeout are configured separately.
