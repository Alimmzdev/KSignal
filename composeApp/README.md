# Compose Multiplatform echo client

The Android and desktop apps share one screen. It connects to an ASP.NET Core SignalR endpoint, displays connection state, calls `Echo(string)` and renders the result. Leaving the screen stops the connection and closes its Ktor client.

## Try it

From the repository root, start the .NET 8 test hub.

```sh
dotnet run --project integration/Interop.csproj --urls http://127.0.0.1:39518
```

Use JDK 21 and Android SDK 35. In a second terminal run one of the following commands with the Gradle wrapper. On Windows use `gradlew.bat`.

- Desktop · `./gradlew -PruntimeChecks :composeApp:run`
- Android · Start an API 34 emulator, run `adb reverse tcp:39518 tcp:39518` and `./gradlew -PruntimeChecks :composeApp:installDebug`, then open **SignalR Klient**.

Keep the default loopback URL. Select **Connect**, wait for **Connected**, type a message and select **Send echo**. Try **Disconnect** and connect again. For remote servers use HTTPS and a compatible Echo method.

The `runtimeChecks` property includes the optional sample and Chrome test projects. The SDK has no Compose dependency.

## Runtime checks

Start the same server first. Use Chrome and an emulator with the port mapping above.

```sh
./gradlew -PruntimeChecks :browser-test:wasmJsBrowserTest
./gradlew -PruntimeChecks :composeApp:connectedDebugAndroidTest
```

The [shared probe](../integration/runtime/HubProbe.kt) runs against the SDK from Chrome Headless and Android using direct WebSockets. The server aborts the active transport three times. For each interruption, the probe waits for reconnect callbacks, checks connection state and verifies a multilingual echo before and after the drop. It checks for zero pending calls after shutdown. The emulator and browser stay online. This test does not simulate switching between cellular and Wi-Fi.
