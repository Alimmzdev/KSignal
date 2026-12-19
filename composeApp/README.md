# Compose Multiplatform chat

The Android and desktop apps share one screen. The shared screen connects to `/chat`, calls `SendMessage(name, text)` and collects the two arguments of each `ReceiveMessage` broadcast. The sender also waits for the broadcast before displaying the message, so it appears only once. Leaving the screen stops the connection and closes its Ktor client.

## Try it

From the repository root, start the .NET 8 test hub.

```sh
dotnet run --project integration/Interop.csproj --urls http://127.0.0.1:39518
```

Use JDK 21 and Android SDK 35. In a second terminal run one of the following commands with the Gradle wrapper. On Windows use `gradlew.bat`.

- Desktop · `./gradlew -PruntimeChecks :composeApp:run`
- Android · Start an API 34 emulator, run `adb reverse tcp:39518 tcp:39518` and `./gradlew -PruntimeChecks :composeApp:installDebug`, then open **SignalR Klient**.

Open two clients and keep the loopback URL. Enter different display names and select **Connect** on both. Once both show **Connected**, send a message from each. Both screens should show the same conversation, newest first. Disconnect one client to see that the other can still send messages.

The sample keeps up to 100 messages in memory. It has no history replay, authentication or private rooms. Anyone connected to this local hub can see every message and choose any name. Keep it on loopback.

The `runtimeChecks` property includes the optional sample and Chrome test projects. The SDK has no Compose dependency.

## Runtime checks

Start the same server first. Use Chrome and an emulator with the port mapping above.

```sh
./gradlew -PruntimeChecks :browser-test:wasmJsBrowserTest
./gradlew -PruntimeChecks :composeApp:connectedDebugAndroidTest
```

The [shared probe](../integration/runtime/HubProbe.kt) runs against the SDK from Chrome Headless and Android using direct WebSockets. First it sends a message between two independent connections on `/chat` and checks the sender name and body. On `/hub` the server aborts the active transport three times. For each interruption, the probe waits for reconnect callbacks, checks connection state and verifies a multilingual echo before and after the drop. It checks for zero pending calls after shutdown. The emulator and browser stay online. This test does not simulate switching between cellular and Wi-Fi.
