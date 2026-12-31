pluginManagement {
    // Override AGP 9.5.3's bundled R8 9.5.29. The published DEX contains a register-type
    // collision in MainActivity's 271-register Compose lambda; later R8 9.5.x includes
    // register-allocation fixes for 8-bit-constrained registers and rematerialization.
    // Keep AGP and Kotlin unchanged so this isolates the shrinker correction.
    buildscript {
        repositories { google() }
        dependencies { classpath("com.android.tools:r8:9.5.39") }
    }
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository { maven("https://raw.githubusercontent.com/HereLiesAz/AzNavRail/update-maven/") }
            filter {
                includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-compat")
                includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-play-compat")
            }
        }
        google()
        mavenCentral()
        // JitPack builds are mutable and unsigned, so it may serve ONLY our own AzNavRail artifacts;
        // every other dependency must come from Google or Maven Central.
        maven {
            url = uri("https://jitpack.io")
            content { includeGroupByRegex("com\\.github\\.HereLiesAz(\\..*)?") }
        }
    }
}
rootProject.name = "GraffitiXR"
include(":app")
include(":core:common", ":core:domain", ":core:data", ":core:nativebridge", ":core:design")

include(":feature:ar", ":feature:editor", ":feature:dashboard")

include(":android_collaboration_module")
project(":android_collaboration_module").projectDir = file("collab")

// OpenCV (Java + native C++) is imported as a normal Maven Central dependency (org.opencv:opencv),
// not vendored. Since 4.9.0 that artifact ships a Prefab part, so `find_package(OpenCV)` in native
// code resolves against it too — nothing to host, fetch, or commit.

