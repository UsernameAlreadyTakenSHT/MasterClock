plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.jetbrains.kotlin.plugin.serialization)
}

android {
    namespace = "com.masterclock.core"
    // 37.1: Compose 1.13 (BOM 2026.12.00, Material 3 1.5.0) will not be compiled against less. Written
    // as a release with its minor level, not `= 37`: F-Droid's buildserver has no platform installed and
    // AGP fetches the one named here; a bare 37 is what fails there on "target with hash string".
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        // Unmocked android.jar methods throw by default, which puts any code path that logs out of
        // reach of a unit test. ZipBackupManager degrades through android.util.Log when a backup's
        // logs.json or scoreboard.json will not parse, and those branches are worth pinning.
        unitTests.isReturnDefaultValues = true
    }
}

// See app/build.gradle.kts for why this is here as well as compileOptions.
kotlin {
    jvmToolchain(21)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Shared Logic Dependencies
    api(libs.androidx.core.ktx)
    api(libs.androidx.datastore.preferences)
    api(libs.androidx.lifecycle.viewmodel.ktx)
    api(libs.androidx.lifecycle.runtime.ktx)
    api(libs.androidx.room.ktx)
    api(libs.androidx.room.runtime)
    api(libs.kotlinx.coroutines.android)
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.core)
    api(libs.kotlinx.serialization.json)
    
    // No zxing here. Nothing in core imports com.google.zxing -- the encoder and decoder are used
    // only by app/src/complete's two QR screens -- and declaring it as `api` put both on the
    // compile classpath of all four flavours and of paper. That is precisely the leak
    // "completeImplementation" exists to prevent for CameraX and Coil, so it now sits beside them
    // in app/build.gradle.kts.
    "ksp"(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
}
