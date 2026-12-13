import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.jetbrains.kotlin.plugin.serialization)
}

// Release signing credentials live in local.properties (gitignored, never committed) so the
// keystore path/passwords never end up in source control.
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
    namespace = "com.masterclock.app"
    // 37.1: Compose 1.13 (BOM 2026.12.00, Material 3 1.5.0) will not be compiled against less. Written
    // as a release with its minor level, not `= 37`: F-Droid's buildserver has no platform installed and
    // AGP fetches the one named here; a bare 37 is what fails there on "target with hash string".
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.usernamealreadytakensht.masterclock.app"
        minSdk = 24
        targetSdk = 37
        versionCode = 52
        versionName = "0.8.51"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // v3 carries the proof-of-rotation chain, and AGP leaves it off unless asked. It
                // adds to v2 rather than replacing it, so older Android keeps reading the v2 block
                // and the certificate is unchanged -- nothing about an existing install or about
                // F-Droid's AllowedAPKSigningKeys moves.
                //
                // What it buys is the ability to replace this key later. Without a v3 block there
                // is nowhere to put the proof that a new key succeeds this one, so a compromise or
                // a lost keystore would mean a new package name and every user reinstalling by
                // hand. It has to be enabled before that day, not on it.
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Without this a debug build carries the same application id as the release one, so
            // installing it replaces the real app -- taking its settings, history and notebook with
            // it, since the two then share one data directory. Testing a change should not cost
            // anyone the install they were using.
            //
            // debugOptimized picks this up through initWith, which is what it wants too.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("debugOptimized") {
            initWith(getByName("debug"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            matchingFallbacks += listOf("debug")
        }
    }

    flavorDimensions += "version"
    productFlavors {
        create("complete") {
            dimension = "version"
            applicationIdSuffix = ".complete"
            // No versionNameSuffix: F-Droid's automatic updates and its Binaries line build the tag
            // (v%v) and the release asset (masterclock-complete-v%v.apk) from the version name, and
            // "0.8.49-complete" named neither. The reduced builds keep theirs; F-Droid lists Complete only.
            // The ticking clock's sounds: see handInTheTickTock.
            buildConfigField("boolean", "TICK_TOCK", "true")
        }
        create("standard") {
            dimension = "version"
            applicationIdSuffix = ".standard"
            versionNameSuffix = "-standard"
            buildConfigField("boolean", "TICK_TOCK", "true")
        }
        create("lite") {
            dimension = "version"
            applicationIdSuffix = ".lite"
            versionNameSuffix = "-lite"
            buildConfigField("boolean", "TICK_TOCK", "false")
        }
        create("mini") {
            dimension = "version"
            applicationIdSuffix = ".mini"
            versionNameSuffix = "-mini"
            buildConfigField("boolean", "TICK_TOCK", "false")
        }
    }

    // Standard, Lite and Mini share one extra source set. Gradle gives each flavor its own
    // directory but has no notion of "every flavor except complete", and duplicating src/reduced
    // three times would be three copies to keep in step.
    //
    // What lives there is every screen COMPLETE alone can reach, stubbed out at the same signature
    // so MainActivity can register the navigation graph unconditionally. That buys two things: the
    // resource shrinker drops the rulebook PDFs once nothing references them, and the tool screens'
    // code and libraries stop being compiled into builds that cannot open them.
    //
    // kotlin.directories, not java.srcDir: the sources here are .kt, the Kotlin compilation does not
    // pick them up from the Java source set, and srcDir is deprecated in this AGP -- for res and
    // assets too, which went on using it and printed the deprecation on every configuration.
    // res and assets are registered alongside the sources, even though src/reduced has neither
    // today. Wiring only the Kotlin directory meant a shared string or drawable dropped into
    // src/reduced/res would be picked up by nothing at all -- no error, no warning, just an
    // unresolved R field in three flavors at once, at the first reference. Registering the
    // directories costs nothing while they are empty and removes that trap.
    sourceSets {
        // The simulated boards of the board's screen are in the debug build and in no other: one
        // directory holds them, the other holds the nothing that stands in their place, and each
        // build type compiles one. debugOptimized is not debuggable and is shrunk as a release is,
        // so it goes without, as a release does. See SimulatedBoardSlot, in both.
        getByName("debug") { kotlin.directories.add("src/simulatedBoard/java") }
        listOf("release", "debugOptimized").forEach { type ->
            getByName(type) { kotlin.directories.add("src/noSimulatedBoard/java") }
        }
        listOf("standard", "lite", "mini").forEach { flavor ->
            getByName(flavor) {
                kotlin.directories.add("src/reduced/java")
                res.directories.add("src/reduced/res")
                assets.directories.add("src/reduced/assets")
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
    // Without this, lint stops at this module's own sources: checkDependencies defaults to false,
    // so :app:lintCompleteRelease -- the task RELEASING.md calls the bar -- never opened a single
    // file in core/, which is where the logic, the persistence and the whole import/export chain
    // live. That is how a call to an API 37 class shipped in a minSdk 24 module and reached a
    // release: the check that exists for exactly that was pointed somewhere else.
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

    // The app has no native code of its own, but AndroidX DataStore ships one small library per ABI,
    // and AGP strips it again on any machine that has an NDK. The CI APK held AndroidX's copy as it
    // came; a Windows build of the same tag, with an NDK installed, stripped the x86_64 one from 7424
    // bytes to 7416 -- the one difference in the APK. F-Droid rebuilds on its own server and checks
    // the result against the published APK, byte for byte, before it will carry our signature, and
    // what NDK that server has is not ours to know. Left as AndroidX built it, the library is the
    // same wherever the app is built. It is stripped already, so this costs nothing in size.
    packaging {
        jniLibs {
            keepDebugSymbols += "**/*.so"
        }
    }
}

// compileOptions above only sets the language level and the class-file version; it does not decide
// which JDK compiles. This does, so the output stops depending on whatever JDK happened to launch
// Gradle -- which is what makes the build reproducible for someone who is not us.
//
// Measured before adding it: the same revision built with Android Studio's JBR 21 and with Temurin
// 21.0.12.1 produced byte-identical APKs, so this is not fixing a difference that exists today. It
// is here so a contributor on JDK 17 or 25 gets the same bytes rather than finding out otherwise.
kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core"))

    // UI & Compose Dependencies
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.material)
    
    implementation(libs.androidx.compose.adaptive)
    implementation(libs.androidx.compose.adaptive.layout)
    implementation(libs.androidx.compose.adaptive.navigation3)

    // Complete only. The QR scanner, the notebook's photo/video notes and the Chess960 board are
    // the sole users of these, and they all live in src/complete now. Declaring them per flavor
    // rather than for the whole module is what actually keeps the code out of the other three
    // builds -- moving the screens alone would leave the libraries linked in.
    "completeImplementation"(libs.androidx.camera.camera2)
    "completeImplementation"(libs.androidx.camera.core)
    "completeImplementation"(libs.androidx.camera.lifecycle)
    "completeImplementation"(libs.androidx.camera.view)
    // zxing-android-embedded was declared here and never imported. The QR screens use
    // com.google.zxing from zxing-core for decoding and encoding, and CameraX for the preview,
    // which is the whole of what that library would have provided.
    "completeImplementation"(libs.accompanist.permissions)
    // Moved out of core, which declared it as `api` while importing none of it: the QR encoder and
    // decoder are used only by this flavour's two QR screens.
    "completeImplementation"(libs.zxing.core)
    "completeImplementation"(libs.coil.compose)
    "completeImplementation"(libs.coil.svg)

    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

tasks.register("buildAllReleaseFlavors") {
    group = "build"
    description = "Builds all release APKs for all flavors (+ paper) and prints their sizes"

    val flavors = listOf("complete", "standard", "lite", "mini")
    val buildTasks = flavors.map { "assemble${it.replaceFirstChar { c -> c.uppercase() }}Release" }
    dependsOn(buildTasks)
    dependsOn(":paper:assembleRelease")

    doLast {
        println("\n==========================================")
        println("       BUILD ALL FLAVORS SUMMARY")
        println("==========================================")
        println(String.format("%-15s | %-15s", "Flavor", "Size (KB)"))
        println("------------------------------------------")

        flavors.forEach { flavor ->
            val apkDir = layout.buildDirectory.dir("outputs/apk/$flavor/release").get().asFile
            val apk = apkDir.listFiles()?.find { it.name.endsWith(".apk") }
            val size = if (apk != null) String.format("%.2f", apk.length() / 1024.0) else "N/A"
            println(String.format("%-15s | %-15s", flavor, size))
        }

        val paperApkDir = project(":paper").layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val paperApk = paperApkDir.listFiles()?.find { it.name.endsWith(".apk") }
        val paperSize = if (paperApk != null) String.format("%.2f", paperApk.length() / 1024.0) else "N/A"
        println(String.format("%-15s | %-15s", "paper", paperSize))
        println("==========================================")
    }
}

tasks.register("buildAllReleaseBundles") {
    group = "build"
    description = "Builds all release AABs (Android App Bundles) for all flavors (+ paper) and prints their sizes"

    val flavors = listOf("complete", "standard", "lite", "mini")
    val buildTasks = flavors.map { "bundle${it.replaceFirstChar { c -> c.uppercase() }}Release" }
    dependsOn(buildTasks)
    dependsOn(":paper:bundleRelease")

    doLast {
        println("\n==========================================")
        println("       BUILD ALL BUNDLES SUMMARY")
        println("==========================================")
        println(String.format("%-15s | %-15s", "Flavor", "Size (KB)"))
        println("------------------------------------------")

        flavors.forEach { flavor ->
            val aabDir = layout.buildDirectory.dir("outputs/bundle/${flavor}Release").get().asFile
            val aab = aabDir.listFiles()?.find { it.name.endsWith(".aab") }
            val size = if (aab != null) String.format("%.2f", aab.length() / 1024.0) else "N/A"
            println(String.format("%-15s | %-15s", flavor, size))
        }

        val paperAabDir = project(":paper").layout.buildDirectory.dir("outputs/bundle/release").get().asFile
        val paperAab = paperAabDir.listFiles()?.find { it.name.endsWith(".aab") }
        val paperSize = if (paperAab != null) String.format("%.2f", paperAab.length() / 1024.0) else "N/A"
        println(String.format("%-15s | %-15s", "paper", paperSize))
        println("==========================================")
    }
}
