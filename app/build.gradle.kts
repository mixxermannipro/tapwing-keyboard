import com.github.triplet.gradle.androidpublisher.ReleaseStatus
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
    alias(libs.plugins.play.publisher)
}

val versionProps = Properties().apply {
    val versionFile = rootProject.file("version.properties")
    if (versionFile.isFile) {
        versionFile.inputStream().use { load(it) }
    }
}
val appVersionCode = versionProps.getProperty("versionCode")?.trim()?.toIntOrNull() ?: 17
val appVersionName = versionProps.getProperty("versionName")?.trim()?.takeIf { it.isNotEmpty() } ?: "2.9.0"

val envKeystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
val envKeyAlias = System.getenv("SIGNING_KEY_ALIAS")
val envStorePassword = System.getenv("SIGNING_STORE_PASSWORD")
val envKeyPassword = System.getenv("SIGNING_KEY_PASSWORD")

val hasReleaseSigning = !envKeystorePath.isNullOrBlank() &&
    file(envKeystorePath).isFile &&
    !envKeyAlias.isNullOrBlank() &&
    !envStorePassword.isNullOrBlank() &&
    !envKeyPassword.isNullOrBlank()

val playServiceAccountPath = System.getenv("PLAY_SERVICE_ACCOUNT_JSON_PATH")
val hasPlayServiceAccount = !playServiceAccountPath.isNullOrBlank() &&
    file(playServiceAccountPath).isFile

// Issue #339: optional Play for On-Device AI (PODAI) packaging hook (`play` flavor only).
// AGP declares `assetPacks` and `bundle.deviceTargetingConfig` at extension level, not per
// productFlavor, so PODAI stays off by default and is only attached when explicitly enabled
// with `-Ptapwing.enablePodai=true` for a `play`-only Gradle invocation (never for `foss`,
// unflavored, or mixed `play`+`foss` invocations).
val podaiEnabled = providers.gradleProperty("tapwing.enablePodai").orNull.toBoolean()
val requestedTaskLeafNames = gradle.startParameter.taskNames.map {
    it.substringAfterLast(':').lowercase()
}
val requestsPlayTask = requestedTaskLeafNames.any { it.contains("play") }
val requestsFossTask = requestedTaskLeafNames.any { it.contains("foss") }
val podaiActive = podaiEnabled && requestsPlayTask && !requestsFossTask
val podaiPackPathPattern = Regex("^:[A-Za-z0-9_]+(:[A-Za-z0-9_]+)*$")
val podaiAssetPacks = if (podaiActive) {
    providers.gradleProperty("tapwing.podaiPacks")
        .orNull
        .orEmpty()
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf(":ai_pack_npu") }
        .map { if (it.startsWith(":")) it else ":$it" }
        .filter { podaiPackPathPattern.matches(it) && rootProject.findProject(it) != null }
} else {
    emptyList()
}
val podaiDeviceTargetingConfig = if (podaiActive) {
    val explicitConfigPath = providers.gradleProperty("tapwing.podaiDeviceTargetingConfig")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val candidate = if (explicitConfigPath != null) {
        rootProject.file(explicitConfigPath)
    } else {
        file("device_targeting_config.xml")
    }
    candidate.takeIf { it.isFile }
} else {
    null
}

android {
    namespace = "com.tapwing.keyboard"
    compileSdk = 37
    // Compose 1.13.x AARs require compileSdk >= 37.1 (checkAarMetadata);
    // API level stays 37; targetSdk is 37 (Issue #353).
    compileSdkMinor = 2
    buildToolsVersion = "37.0.0"
    // Issue #368: pin the NDK so the declared toolchain cannot drift with
    // whatever SDK happens to be installed on the build host. No native
    // code is compiled in this project (engines ship as prebuilt AARs);
    // the pin keeps the toolchain declaration exact either way.
    ndkVersion = "28.2.13676358"
    // NOTE (Issue #238): testBuildType intentionally stays at its default
    // ("debug") so that the flavored debug unit-test and instrumentation
    // tasks (e.g. :app:testPlayDebugUnitTest) keep existing. The
    // release-smoke workflow flips testBuildType to "release" via a Gradle
    // init script for its invocation only, so that ReleaseSmokeTest runs
    // against the R8-minified release build.

    defaultConfig {
        applicationId = "com.tapwing.keyboard"
        minSdk = 29
        // API 37 (Android 17) audit in #353: no orientation/resize opt-outs
        // are relied on (manifest declares no screenOrientation), background
        // audio is mic-press-gated per docs/battery.md, and Certificate
        // Transparency is opt-in only for the user's own HTTPS endpoints.
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    androidResources {
        // Keep only Tapwing's 9 supported keyboard/UI locales and strip 75+ unused AndroidX/GMS locales
        localeFilters += listOf("en", "de", "es", "fr", "it", "nl", "pl", "pt", "tr")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(envKeystorePath!!)
                storePassword = envStorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    // Issue #325: distribution flavors. `play` is the default (Play Store,
    // current dependency set). `foss` is a separate build target for the
    // F-Droid/IzzyOnDroid distribution; its dependency, manifest and
    // source-set separation (no INTERNET, no Google ML Kit / Play
    // services) is in app/src/foss vs app/src/play (#326). Signing and
    // Play publishing stay on `play`.
    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            isDefault = true
        }
        create("foss") {
            dimension = "distribution"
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
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
                abiFilters += listOf("arm64-v8a")
            }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            if (providers.gradleProperty("tapwingTestBuild").orNull == "true") {
                applicationIdSuffix = ".debug"
                versionNameSuffix = "-test"
                manifestPlaceholders["appLabel"] = "Tapwing Test"
                signingConfig = signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    packaging {
        // Issue #368: strip volatile metadata from packaged resources so
        // archive contents depend only on the source tree, never on build
        // order or host state (reproducible-build support).
        resources {
            excludes += setOf(
                "/META-INF/*.version",
                "/META-INF/proguard/**",
                "/META-INF/maven/**",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
            merges += setOf(
                "META-INF/NOTICE*",
                "META-INF/LICENSE*"
            )
        }
    }

    if (podaiAssetPacks.isNotEmpty()) {
        assetPacks += podaiAssetPacks
    }

    bundle {
        language {
            enableSplit = false
        }
        if (podaiActive && podaiDeviceTargetingConfig != null) {
            deviceTargetingConfig.set(podaiDeviceTargetingConfig)
            deviceGroup {
                enableSplit = true
                defaultGroup = "other"
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        baseline = file("lint-baseline.xml")
        error += setOf(
            "HardcodedDebugMode",
            "SetJavaScriptEnabled",
            "AllowBackup",
            "TrustAllX509TrustManager",
            "BadHostnameVerifier",
            "ExportedService",
            "ExportedReceiver",
            "ExportedContentProvider",
            "WorldReadableFiles",
            "WorldWriteableFiles",
            "InsecureBaseConfiguration",
            "NetworkSecurityConfig"
        )
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Issue #364: AGP 9 reads startup-prof.txt from baselineProfiles source
// directories (default: app/src/main/baselineProfiles/), and MergeArtProfileTask
// sweeps every file in those directories. Stage only app/src/main/startup-prof.txt
// into a dedicated generated directory so non-profile files under src/main/ are
// never merged into baseline-prof.txt.
@CacheableTask
abstract class StageStartupProfileTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sourceFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun stage() {
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        sourceFile.get().asFile.copyTo(dir.resolve("startup-prof.txt"), overwrite = true)
    }
}

val stageStartupProfile = tasks.register<StageStartupProfileTask>("stageStartupProfile") {
    sourceFile.set(layout.projectDirectory.file("src/main/startup-prof.txt"))
    outputDir.set(layout.buildDirectory.dir("generated/startupProfile/main"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.baselineProfiles?.addGeneratedSourceDirectory(
            stageStartupProfile,
            StageStartupProfileTask::outputDir
        )
    }
}

// Issue #368: deterministic archive packaging for reproducible builds.
// Every archive task (bundle/zip/jar outputs) writes its entries in a
// stable order with a fixed timestamp instead of file modification times,
// so two builds from the same source tree on the same toolchain produce
// identical SHA-256 hashes. Toolchain pins: JDK 21 (CI setup-java step),
// Gradle wrapper distribution SHA-256 (gradle/wrapper/
// gradle-wrapper.properties), compileSdk/build-tools 37 and the NDK pin
// above.
tasks.withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

play {
    enabled.set(hasPlayServiceAccount)
    if (hasPlayServiceAccount) {
        serviceAccountCredentials.set(file(playServiceAccountPath!!))
    }
    track.set(System.getenv("PLAY_TRACK")?.takeIf { it.isNotBlank() } ?: "internal")
    releaseStatus.set(ReleaseStatus.COMPLETED)
    defaultToAppBundles.set(true)
}

kover {
    reports {
        filters {
            excludes {
                // Issue #238: Kover measures JVM core logic only. Compose UI
                // screens/previews and debug screens are covered by
                // instrumentation tests (androidTest), not by JVM unit tests,
                // so they are excluded from the gate scope instead of counting
                // as uncovered "logic". The remaining scope is the core logic:
                // dictionary, ime, voice, clipboard, data, stt, undo, ai
                // (plus the tiny emoji/util packages).
                packages(
                    "com.tapwing.keyboard.ui",
                    "com.tapwing.keyboard.settings",
                    "com.tapwing.keyboard.debug"
                )
                classes("*Preview*")
            }
        }
        verify {
            rule("core-logic") {
                // Measured LINE coverage in the filtered scope above (PlayDebug):
                // 71.08% (21,505/30,253 lines) on 2026-12-25 (Issue #373),
                // up from 69.73% (21,096/30,253 lines) on baseline main 6055b6b
                // (Issue #372 measured 70.22%, 20,443/29,111 lines;
                // Issue #371 measured 63.18%, 17,631/27,905 lines).
                // CoverageRatchet70Test added +409 covered lines across
                // ime (+131), ai (+199), data (+36), and stt (+43) with zero
                // new excludes. This 70% floor completes the #285 ratchet
                // (55% -> 60% -> 65% -> 70%) with >1pp buffer.
                minBound(70)
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// DictationBenchmarkInstrumentedTest uses debug-only harness activities
// (app/src/debug/.../debug/), which do not exist in the release variant that
// release instrumentation compiles against (Issue #238). Exclude that one
// debug-only benchmark from the release AndroidTest compilation; it remains
// part of the debug source set and runs on device via the debug build.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    // Flavor-prefixed since Issue #325 (e.g. compilePlayReleaseAndroidTestKotlin).
    if (name.endsWith("ReleaseAndroidTestKotlin")) {
        exclude("**/DictationBenchmarkInstrumentedTest.kt")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.savedstate.ktx)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    // Baseline Profiles: installs the compiled profile (assets/dexopt/
    // baseline.prof) ahead-of-time at install/update time (Issue #236).
    implementation(libs.androidx.profileinstaller)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.autofill)
    // Foldable hinge posture detection for SplitKeyboardMode.AUTO (Issue #330);
    // Apache-2.0 AndroidX library (already covered by the AndroidX notice in
    // OpenSourceLicensesCatalog.kt).
    implementation("androidx.window:window:1.5.0")
    implementation(libs.kotlinx.coroutines.android)

    // Google ML Kit / Play services exist only in the `play` flavor (Issue #326);
    // the foss flavor links none of them. Play Services dynamically delivers ML Kit
    // OCR (~260 KB vs ~13.5 MB bundled native library).
    "playImplementation"(libs.play.services.mlkit.text.recognition)
    // Issue #367: on-device ML Kit Digital Ink Recognition for stylus handwriting (`play` only).
    // Declared directly to keep gradle/libs.versions.toml untouched for this scoped change;
    // covered by LICENSE-EXCEPTION.md (GPLv3 Sec. 7 exception).
    "playImplementation"("com.google.mlkit:digital-ink-recognition:19.0.0")
    implementation(libs.llamatik.android)
    implementation(libs.sherpa.onnx) {
        artifact {
            type = "aar"
        }
    }
    implementation(libs.commons.compress)
    implementation(libs.okhttp)
    "playImplementation"(libs.mlkit.genai.proofreading)
    "playImplementation"(libs.mlkit.genai.rewriting)
    "playImplementation"(libs.mlkit.genai.speech.recognition)
    "playImplementation"(libs.mlkit.genai.prompt)
    implementation(libs.litertlm.android)
    "playImplementation"(libs.kotlinx.coroutines.guava)

    // In `foss`, litertlm-android transitively pulls play-services-basement:18.4.0
    // -> androidx.fragment:fragment:1.1.0 (in `play`, ML Kit upgrades it to 1.3.6).
    // Pin the minimum needed for Activity Result API lint (InvalidFragmentVersionForActivityResult).
    constraints {
        implementation("androidx.fragment:fragment:1.3.6") {
            because("androidx.activity requires Fragment >= 1.3.0; play resolves 1.3.6 transitively")
        }
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.json)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    // Release instrumentation (release-smoke workflow flips testBuildType)
    // needs the Compose test activity manifest merged into the *test* APK,
    // not only into the debug app.
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
