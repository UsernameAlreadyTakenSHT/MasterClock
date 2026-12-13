import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jetbrains.kotlin.plugin.serialization)
}

// Same release keystore as :app -- see :app/build.gradle.kts for details.
val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}
val releaseStoreFile = localProperties.getProperty("MASTERCLOCK_RELEASE_STORE_FILE")
val releaseStorePassword = localProperties.getProperty("MASTERCLOCK_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = localProperties.getProperty("MASTERCLOCK_RELEASE_KEY_ALIAS")
val releaseKeyPassword = localProperties.getProperty("MASTERCLOCK_RELEASE_KEY_PASSWORD")
val hasReleaseSigningConfig = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.masterclock.paper"
    // 37.1: Compose 1.13 (BOM 2026.12.00, Material 3 1.5.0) will not be compiled against less. Written
    // as a release with its minor level, not `= 37`: F-Droid's buildserver has no platform installed and
    // AGP fetches the one named here; a bare 37 is what fails there on "target with hash string".
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.usernamealreadytakensht.masterclock.paper"
        minSdk = 24
        targetSdk = 37
        versionCode = 52
        versionName = "0.8.51-paper"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // See app/build.gradle.kts: v3 adds the proof-of-rotation block that makes
                // replacing this key possible later, and has to be on before it is needed.
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // See app/build.gradle.kts: without the suffix a debug install replaces the released
            // app and inherits its data directory.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    // Same reason as app/build.gradle.kts: :paper:lintRelease is the other half of the documented
    // bar, and it too stopped at this module's own sources while core went unread.
    lint {
        checkDependencies = true
    }

    // AGP writes into every APK a list of the app's dependencies, encrypted with a key only Google
    // holds: Play reads it, nobody else can. F-Droid will not distribute a blob it cannot inspect,
    // and nothing here is published through Play, so it is left out of the APK and the bundle.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // See app/build.gradle.kts: DataStore's native library, left as AndroidX built it so that every
    // machine packages the same bytes.
    packaging {
        jniLibs {
            keepDebugSymbols += "**/*.so"
        }
    }
}

// See app/build.gradle.kts for why this is here as well as compileOptions.
kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.material)
    // Mudita Mindful Design, Mudita's own E Ink component library (Apache 2.0): the theme, the
    // Lato type scale and the components the Kompakt's own apps are built from. The interface was
    // hand-written in its shape until it was published; see MMDComponents.kt for what is left.
    implementation(libs.mudita.mmd)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
}
