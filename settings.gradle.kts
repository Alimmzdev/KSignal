pluginManagement {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}
rootProject.name = "SignalR Klient"
include(":signalr-klient", ":sample")

if (providers.gradleProperty("runtimeChecks").isPresent) {
    include(":composeApp", ":browser-test")
}
