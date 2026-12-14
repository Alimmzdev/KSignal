plugins {
    kotlin("multiplatform") version "2.2.21" apply false
    kotlin("jvm") version "2.2.21" apply false
    kotlin("plugin.serialization") version "2.2.21" apply false
    id("com.android.kotlin.multiplatform.library") version "8.11.2" apply false
}

allprojects {
    group = "io.github.alimmzdev"
    version = "0.1.0-SNAPSHOT"
}
