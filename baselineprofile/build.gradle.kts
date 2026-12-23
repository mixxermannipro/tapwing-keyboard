plugins {
    alias(libs.plugins.android.library)
    // AGP 9 built-in Kotlin: org.jetbrains.kotlin.android must NOT be applied.
    // The androidx.baselineprofile *Gradle* plugin (1.3.3) rejects AGP 9
    // modules ("not a supported android module"), so this module deliberately
    // uses only the macrobenchmark *libraries* (BaselineProfileRule /
    // MacrobenchmarkRule). Profile generation is therefore a documented
    // manual step; see docs/BASELINE_PROFILE.md.
}

android {
    namespace = "com.tapwing.keyboard.baselineprofile"
    compileSdk = 37
    // Compose 1.13.x AARs require compileSdk >= 37.1 (checkAarMetadata);
    // kept in sync with :app.
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // No project(":app") dependency: generator/benchmark tests address the
    // app by package name (com.tapwing.keyboard), not by class references.
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.benchmark.macro.junit4)
}
