# Contributing to SignalR Klient

Use JDK 21 and the checked-in Gradle wrapper. Install Android SDK 35 for Android builds and Xcode on macOS for iOS.

Run `./gradlew :ksignal:jvmTest :ksignal:compileTestKotlinWasmJs :sample:installDist` before submitting a pull request. On Apple Silicon run `./gradlew :ksignal:iosSimulatorArm64Test` too.

Keep protocol logic in commonMain. The library uses Kotlin explicit API mode. Declare visibility and return types for public APIs. Add a deterministic test using the fake transport for behavior changes. Avoid real credentials and live service dependencies. Discuss breaking changes in an issue first.

The CI interop job runs the JVM and Flutter clients against one loopback ASP.NET Core hub. To reproduce it, start the hub as shown in [ci.yml](.github/workflows/ci.yml), set `KSIGNAL_INTEROP_URL` to its absolute /hub URL and `KSIGNAL_TRACE` to a writable absolute file path. Run `./gradlew :ksignal:jvmTest --tests dev.alimmz.ksignal.FlutterComparisonTest --rerun`, then run `flutter test` in `integration/flutter` with the same environment. The trace compares the retry schedule, connection states, endpoint selection, JSON echo and token factory activity on WebSockets and Long Polling. Keep tokens out of the trace.

Contributions are accepted under Apache-2.0.

See the [release guide](RELEASING.md) for signing and Maven Central staging.

## Submit a change

1. Search open issues and pull requests. Open an issue first for a breaking API change, new transport, or new dependency. Small fixes and documentation updates can go straight to a pull request.
2. Fork the repository, create a branch from `main`, and open a pull request targeting `main`. Use a draft pull request if you want early feedback.
3. Explain the problem and your change. Link any related issue, list the platforms you checked, and update the examples for public API changes.
4. Address review feedback and wait for CI before merging. CI checks JVM tests, Android and WasmJS compilation, and the iOS simulator. A maintainer handles the merge.

Follow the [Code of Conduct](CODE_OF_CONDUCT.md). Report vulnerabilities through the process in [SECURITY.md](SECURITY.md).
