plugins {
    id("org.jetbrains.dokka") version "2.1.0"
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("com.vanniktech.maven.publish") version "0.34.0"
}

kotlin {
    explicitApi()
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { enabled.set(true) }
    jvm()
    androidLibrary {
        namespace = "dev.alimmz.signalr.klient"
        compileSdk = 35
        minSdk = 23
    }
    iosArm64()
    iosSimulatorArm64()
    iosX64()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }

    sourceSets {
        commonMain.dependencies {
            api("io.ktor:ktor-client-core:3.3.1")
            api("io.ktor:ktor-client-websockets:3.3.1")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        }
        jvmTest.dependencies { implementation("io.ktor:ktor-client-cio:3.3.1") }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
    }
}

mavenPublishing {
    publishToMavenCentral()
    if (providers.gradleProperty("releaseVersion").isPresent) {
        signAllPublications()
    }

    pom {
        name.set("SignalR Klient")
        description.set("Kotlin Multiplatform client for ASP.NET Core SignalR using Ktor and coroutines.")
        url.set("https://github.com/Alimmzdev/SignalR-Klient")
        licenses {
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }
        developers {
            developer {
                id.set("Alimmzdev")
                name.set("Ali Mohammadzadeh")
                url.set("https://alimmz.dev")
            }
        }
        scm {
            url.set("https://github.com/Alimmzdev/SignalR-Klient")
            connection.set("scm:git:https://github.com/Alimmzdev/SignalR-Klient.git")
            developerConnection.set("scm:git:ssh://git@github.com/Alimmzdev/SignalR-Klient.git")
        }
    }
}
