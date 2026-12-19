// Generates the release build's Baseline Profile and Startup Profile on a connected emulator or phone
// (Android 13 or later): gradle :app:generateBaselineProfile -Pzulix.abi=x86_64. Never part of a normal build.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "dev.ondt.zulix.baselineprofile"
    compileSdk {
        val (major, minor) = libs.versions.compile.sdk.get().split(".").map { it.toInt() }
        version = release(major) { minorApiLevel = minor }
    }
    buildToolsVersion = libs.versions.build.tools.get()

    defaultConfig {
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.target.sdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
}

kotlin { jvmToolchain(21) }

baselineProfile { useConnectedDevices = true }

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.uiautomator)
}
