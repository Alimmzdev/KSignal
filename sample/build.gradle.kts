plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}
dependencies {
    implementation(project(":signalr-klient"))
    implementation("io.ktor:ktor-client-cio:3.3.1")
}
application { mainClass.set("MainKt") }
