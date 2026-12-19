plugins { kotlin("multiplatform") }

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            testTask { useKarma { useChromeHeadless() } }
        }
    }
    sourceSets {
        wasmJsTest {
            kotlin.srcDir("../integration/runtime")
            dependencies {
                implementation(project(":signalr-klient"))
                implementation(kotlin("test"))
                implementation("io.ktor:ktor-client-js:3.3.1")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
            }
        }
    }
}
