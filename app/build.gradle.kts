// FILE: app/build.gradle.kts
import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlinx.serialization)
}

// Load version properties
val versionPropsFile = project.rootProject.file("version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) {
        versionPropsFile.inputStream().use { load(it) }
    }
}

// Load local properties
val localProperties = Properties().apply {
    val localPropertiesFile = project.rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

// Version resolution. version.properties belongs to the shared version contract
// (HereLiesAz/workflows `version-contract`): its bot commits `chore(version): M.m.p.b` and owns every
// field. The build only READS it; nothing here increments or rewrites it.
// Releases are built only by the central HereLiesAz/workflows Android Play / GitHub Release workflows,
// which pass the contract's version as Gradle properties:
//   - versionCode = -PversionCodeOverride, else 1 for local builds. Without it every bundle shipped
//     versionCode 1 and Play refused each upload ("Version code 1 has already been used").
//   - versionName = -PversionNameOverride, else versionMajor.versionMinor.versionPatch.versionBuild.
val verMajor = versionProps.getProperty("versionMajor", "1").trim()
val verMinor = versionProps.getProperty("versionMinor", "0").trim()
val verPatch = versionProps.getProperty("versionPatch", "0").trim()
val verBuild = versionProps.getProperty("versionBuild", "0").trim()
val currentVersionCode = (project.findProperty("versionCodeOverride") as String?)?.toIntOrNull()?.takeIf { it > 0 }
    ?: 1
val currentVersionName = (project.findProperty("versionNameOverride") as String?)?.trim()?.takeIf { it.isNotEmpty() }
    ?: "$verMajor.$verMinor.$verPatch.$verBuild"

// Optional ARCore API key (lifts Cloud Anchors from 1-day keyless anchors to 365 days). Read from the first
// non-blank of: the Gradle property ARCORE_API_KEY, the environment variable of the same name, and the
// ARCORE_API_KEY line of local.properties (where the central release workflows write the secret). When all are
// blank NOTHING is written to the manifest, so a keyless build is byte-for-byte what it was. When set, a manifest
// overlay with the <meta-data> is generated into app/build/ (never committed) and merged into debug and release.
// Never put a key in the repository. See docs/RELEASE.md "Build config".
val arcoreApiKey: String = listOf(
    project.findProperty("ARCORE_API_KEY") as String?,
    System.getenv("ARCORE_API_KEY"),
    localProperties.getProperty("ARCORE_API_KEY"),
).firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) } ?: ""
val arcoreKeyManifest: File = layout.buildDirectory.file("generated/arcore-key/AndroidManifest.xml").get().asFile
if (arcoreApiKey.isNotEmpty()) {
    val escaped = arcoreApiKey.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    arcoreKeyManifest.parentFile.mkdirs()
    arcoreKeyManifest.writeText(
        """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application>
        <meta-data android:name="com.google.android.ar.API_KEY" android:value="$escaped" />
    </application>
</manifest>
""",
    )
}

android {
    namespace = "com.hereliesaz.graffitixr"
    compileSdk = 37

    // Store ONNX models uncompressed in the APK. Leaving them gz-packed slows load and breaks
    // AssetManager.openFd(), and ONNX Runtime memory-maps the weights, which needs them uncompressed
    // on disk anyway. (The depth model is now MiDaS Small int8 — a single ~17 MB self-contained graph.)
    androidResources {
        noCompress += listOf("onnx")
    }

    defaultConfig {
        applicationId = "com.hereliesaz.graffitixr"
        minSdk = 26
        targetSdk = 37
        versionCode = currentVersionCode
        versionName = currentVersionName

        // Non-ARCore (artoolkitX) smoke test: build with -PposeProbe=true to run the non-ARCore pose
        // source at app launch and log poses to logcat (tag POSEPROBE), independent of the ARCore-gated
        // AR mode. Default false — zero effect on normal builds.
        buildConfigField(
            "boolean",
            "POSE_FORCE_PROBE",
            ((project.findProperty("poseProbe") as String?)?.toBoolean() ?: false).toString(),
        )

        // "Own one app, get the other": the promo code server (server/promo-codes/README.md) and the Google
        // Cloud project linked for Play Integrity. Both are public values. Blank hides the offer.
        buildConfigField("String", "PROMO_SERVER_URL", "\"${project.findProperty("PROMO_SERVER_URL") ?: ""}\"")
        buildConfigField("long", "PROMO_CLOUD_PROJECT", "${(project.findProperty("PROMO_CLOUD_PROJECT") as String?)?.toLongOrNull() ?: 0L}L")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            // ARM only, matching :core:nativebridge. Keeps the OpenCV Prefab prebuilts (which ship
            // all four ABIs) from packaging x86 .so files that would have no matching libgraffitixr.so.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        // Crash auto-reporting (opt-in) is credentialed by a token the artist enters in Settings and
        // that lives only in the app's DataStore (see SettingsRepository.crashReportToken) — NEVER
        // compiled into the APK. The old BuildConfig.CRASH_REPORT_TOKEN baked a live GitHub credential
        // into every published binary, where decompiling it took minutes; that whole path is gone.
    }

    // Release signing is a property of the project, not of each CI invocation. The keystore and
    // credentials come from the environment: CI decodes the base64 `KEYSTORE_RAW` secret to
    // app/keystore.jks and exports KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD (see
    // HereLiesAz/workflows android-play-release.yml / android-github-release.yml, the only workflows
    // that sign). KEYSTORE_FILE may override the path.
    //
    // When no keystore is present (local dev without the secrets) the "release" config is simply
    // not created — `findByName` then returns null below, so release builds stay unsigned and debug
    // builds keep the default debug key. Nothing breaks, and no plaintext credentials live in Git.
    val envKeystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val envKeyAlias = System.getenv("KEY_ALIAS")
    val envKeyPassword = System.getenv("KEY_PASSWORD")
    // Resolve KEYSTORE_FILE against the repo root so a relative CI path can't become app/app/...;
    // default to this module's keystore.jks. Enable signing only when the keystore AND all three
    // credentials are present, so a stray local keystore without env credentials still falls back
    // gracefully (configuration succeeds; the build doesn't blow up at execution on missing creds).
    val releaseKeystore = (System.getenv("KEYSTORE_FILE")?.let { rootProject.file(it) } ?: file("keystore.jks"))
        .takeIf {
            it.exists() &&
                !envKeystorePassword.isNullOrEmpty() &&
                !envKeyAlias.isNullOrEmpty() &&
                !envKeyPassword.isNullOrEmpty()
        }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = envKeystorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
            }
        }
    }

    sourceSets {
        if (arcoreApiKey.isNotEmpty()) {
            getByName("debug").manifest.srcFile(arcoreKeyManifest)
            getByName("release").manifest.srcFile(arcoreKeyManifest)
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Null (unsigned) only when no keystore was supplied — e.g. a local build without secrets.
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // Always the default debug key. A debuggable APK signed with the release key can be
            // installed over a real release, and `run-as` then exposes the app's private data, so
            // the production key never signs debug builds (including the CI-published one).
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21

    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            pickFirsts += "**/libc++_shared.so"
        }
    }

    // App Bundle configuration. These splits are ON by default for an AAB; we set
    // them explicitly so the modular-delivery intent is documented in the build.
    // Play generates optimized per-device APKs from `bundleRelease`, so the large
    // per-ABI native payload (:core:nativebridge / OpenCV / LiteRT NPU runtimes)
    // is only downloaded for the device's actual ABI — no separate artifacts to
    // build. See docs/RELEASE.md.
    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        language { enableSplit = true }
    }
}


tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        // MainScreen hands ArViewModel's SphereSLAM :models DepthEstimator to the standalone
        // overlay; the type is experimental in the library.
        freeCompilerArgs.add(
            "-opt-in=com.hereliesaz.sphereslam.models.ExperimentalSphereSlamModelsApi"
        )
    }
}

// The replacement distortion head embeds the MIT rpautrat SuperPoint backbone. Only the
// exact Colab export reviewed for this integration may be bundled; a stale Magic Leap-derived
// graph or an unreviewed replacement must fail the build.
val checkNoForbiddenAssets = tasks.register("checkNoForbiddenAssets") {
    val assetFiles = rootProject.fileTree(rootProject.projectDir) {
        include("**/src/*/assets/**/distortion_head.onnx")
        exclude("**/build/**", ".claude/**", ".gradle/**")
    }
    val approvedPath = rootProject.file("core/nativebridge/src/main/assets/distortion_head.onnx")
    val approvedSize = 11_769_592L
    val approvedSha256 = "95feba5db067328cbed1541fc5492868aba418f98a87fd8bcd68afebcbdf889f"
    inputs.files(assetFiles)
    doLast {
        val unexpected = assetFiles.files.filter { it.canonicalFile != approvedPath.canonicalFile }
        if (unexpected.isNotEmpty()) {
            throw GradleException("Unapproved distortion-head assets: ${unexpected.joinToString()}")
        }
        if (approvedPath.exists()) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(approvedPath.readBytes())
                .joinToString("") { "%02x".format(it) }
            if (approvedPath.length() != approvedSize || digest != approvedSha256) {
                throw GradleException("distortion_head.onnx does not match the reviewed Colab export (size/SHA-256 mismatch)")
            }
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkNoForbiddenAssets) }

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val version = variant.outputs.first().versionName.get()
            val apkName = "GraffitiXR-${variant.name}-$version.apk"
            (output as? com.android.build.api.variant.impl.VariantOutputImpl)?.outputFileName?.set(apkName)
        }
    }
}

dependencies {
    implementation(project(":android_collaboration_module"))
    implementation(project(":core:nativebridge"))
    implementation(project(":feature:ar"))
    implementation(project(":feature:editor"))
    implementation(project(":feature:dashboard"))
    implementation(project(":core:common"))
    implementation(project(":core:design"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)

    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.timber)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    implementation(libs.arcore.client) // CloudAnchorGate
    implementation(libs.play.services.base)
    implementation(libs.play.integrity)
    implementation(libs.play.review)
    implementation("com.github.HereLiesAz.AzNavRail:aznavrail-updates-compat:7052fedf07d3235b74c4848ab5284031393c6d5b")
    implementation("com.github.HereLiesAz.AzNavRail:aznavrail-updates-play-compat:7052fedf07d3235b74c4848ab5284031393c6d5b")

    implementation(libs.convey)
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.zxing.core)
    implementation(libs.zxing.android.embedded)
}
