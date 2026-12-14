# Contributing to KSignal

Use JDK 21 and the checked-in Gradle wrapper. Install Android SDK 35 for Android builds and Xcode on macOS for iOS.

Run `./gradlew :ksignal:jvmTest :ksignal:compileTestKotlinWasmJs :sample:installDist` before submitting a pull request. On Apple Silicon run `./gradlew :ksignal:iosSimulatorArm64Test` too.

Keep protocol logic in commonMain. Add a deterministic test using the fake transport for behavior changes. Avoid real credentials and live service dependencies. Discuss breaking changes in an issue first.

Contributions are accepted under Apache-2.0.

See the [release guide](RELEASING.md) for signing and Maven Central staging.
