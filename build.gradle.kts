plugins {
    kotlin("multiplatform") version "2.2.21" apply false
    kotlin("jvm") version "2.2.21" apply false
    kotlin("plugin.serialization") version "2.2.21" apply false
    id("com.android.kotlin.multiplatform.library") version "8.11.2" apply false
    id("com.android.application") version "8.11.2" apply false
}

allprojects {
    group = "dev.alimmz"
    version = providers.gradleProperty("releaseVersion").getOrElse("1.0.0-RC1-SNAPSHOT")
}
