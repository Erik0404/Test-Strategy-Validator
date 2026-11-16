rootProject.name = "Onlab"

pluginManagement {
    repositories {
        maven {
            name = "refinery-snapshots"
            url = uri("https://refinery.tools/maven/snapshots/")
        }
        gradlePluginPortal()
    }
}

plugins {
    // A Refinery main-branch buildje Java 25-ot igenyel: ha nincs telepitve, a Gradle letolti.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
    id("tools.refinery.settings") version "0.3.1-SNAPSHOT"
}