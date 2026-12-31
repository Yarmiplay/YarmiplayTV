import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val appVersion = "3.8.0"

/** Play needs an ever-increasing versionCode: major * 10000 + minor * 100 + patch. */
fun versionCodeOf(name: String): Int {
    val parts = name.split(".").map(String::toInt)
    return parts[0] * 10000 + parts.getOrElse(1) { 0 } * 100 + parts.getOrElse(2) { 0 }
}

/**
 * The Play upload key, from keystore.properties at the repository root (gitignored) or, in CI, from
 * YARMIPLAYTV_KEYSTORE, YARMIPLAYTV_KEYSTORE_PASSWORD, YARMIPLAYTV_KEY_ALIAS and YARMIPLAYTV_KEY_PASSWORD.
 * Without either, release builds are unsigned.
 */
val uploadKey: Map<String, String>? = run {
    val file = rootProject.file("keystore.properties")
    val props = Properties().apply { if (file.isFile) file.inputStream().use { load(it) } }
    fun value(key: String, env: String): String? = props.getProperty(key) ?: System.getenv(env)?.takeIf { it.isNotBlank() }
    val storeFile = value("storeFile", "YARMIPLAYTV_KEYSTORE") ?: return@run null
    mapOf(
        "storeFile" to storeFile,
        "storePassword" to value("storePassword", "YARMIPLAYTV_KEYSTORE_PASSWORD").orEmpty(),
        "keyAlias" to value("keyAlias", "YARMIPLAYTV_KEY_ALIAS").orEmpty(),
        "keyPassword" to value("keyPassword", "YARMIPLAYTV_KEY_PASSWORD").orEmpty(),
    )
}

/**
 * The download page's APK key, from YARMIPLAYTV_APK_KEYSTORE and YARMIPLAYTV_APK_KEYSTORE_PASSWORD (CI on main).
 * Signing every published debug APK with the same key lets new versions install over old ones; without it,
 * debug builds use the machine's debug key.
 */
val apkKey: Map<String, String>? = run {
    val storeFile = System.getenv("YARMIPLAYTV_APK_KEYSTORE")?.takeIf { it.isNotBlank() } ?: return@run null
    mapOf("storeFile" to storeFile, "password" to System.getenv("YARMIPLAYTV_APK_KEYSTORE_PASSWORD").orEmpty())
}

android {
    namespace = "com.yarmiplaytv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yarmiplaytv"
        minSdk = 26
        targetSdk = 36
        versionCode = versionCodeOf(appVersion)
        versionName = appVersion
        testInstrumentationRunner = "com.yarmiplaytv.YarmiplayTestRunner"
        buildConfigField("boolean", "UPDATE_CHECK", "true")
        // MyAnimeList's Client ID: from ~/.gradle/gradle.properties or the CI secret, never the repository.
        val malClientId = (findProperty("MAL_CLIENT_ID") as String?) ?: System.getenv("MAL_CLIENT_ID") ?: ""
        buildConfigField("String", "MAL_CLIENT_ID", "\"${malClientId.filter { it.isLetterOrDigit() }}\"")
        val anilistClientId = (findProperty("ANILIST_CLIENT_ID") as String?) ?: System.getenv("ANILIST_CLIENT_ID") ?: ""
        buildConfigField("String", "ANILIST_CLIENT_ID", "\"${anilistClientId.filter { it.isLetterOrDigit() }}\"")
        val openSubtitlesKey = (findProperty("OPENSUBTITLES_API_KEY") as String?) ?: System.getenv("OPENSUBTITLES_API_KEY") ?: ""
        buildConfigField("String", "OPENSUBTITLES_API_KEY", "\"${openSubtitlesKey.filter { it.isLetterOrDigit() || it == '_' || it == '-' }}\"")
        val subdlKey = (findProperty("SUBDL_API_KEY") as String?) ?: System.getenv("SUBDL_API_KEY") ?: ""
        buildConfigField("String", "SUBDL_API_KEY", "\"${subdlKey.filter { it.isLetterOrDigit() || it == '_' || it == '-' }}\"")
    }

    signingConfigs {
        if (uploadKey != null) {
            create("release") {
                storeFile = rootProject.file(uploadKey.getValue("storeFile"))
                storePassword = uploadKey.getValue("storePassword")
                keyAlias = uploadKey.getValue("keyAlias")
                keyPassword = uploadKey.getValue("keyPassword")
            }
        }
        if (apkKey != null) {
            create("downloadPage") {
                storeFile = file(apkKey.getValue("storeFile"))
                storePassword = apkKey.getValue("password")
                keyAlias = "yarmiplaytv-apk"
                keyPassword = apkKey.getValue("password")
            }
        }
    }

    buildTypes {
        debug {
            // Download page, local installs and instrumented tests. Not shrunk or renamed.
            isMinifyEnabled = false
            signingConfigs.findByName("downloadPage")?.let { signingConfig = it }
        }
        release {
            // Play builds only: apps on Play mustn't update themselves or point to updates outside Play.
            buildConfigField("boolean", "UPDATE_CHECK", "false")
            signingConfig = signingConfigs.findByName("release")
            // Shrink, obfuscate and optimize the Play bundle. mapping.txt goes to Play with it.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // libmpv's .so files are already stripped. SYMBOL_TABLE is the symbol table Play can store.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
        create("sideload") {
            // The download page's APK: debug's updater, permissions and signing key (src/debug, below), so it
            // updates installs of the earlier debug APK in place, but shrunk like the Play build and with only
            // the ARM libraries phones and TVs use. That is about half the debug APK. Names are kept
            // (sideload-rules.pro), so crash logs from it stay readable. Emulators and tests use debug.
            initWith(getByName("release"))
            buildConfigField("boolean", "UPDATE_CHECK", "true")
            signingConfig = signingConfigs.findByName("downloadPage") ?: signingConfigs.getByName("debug")
            proguardFiles("sideload-rules.pro")
            matchingFallbacks += "release"
            ndk {
                // -PsideloadAbis=x86_64 builds one an x86 emulator can install, to try the shrunk build there.
                abiFilters += ((findProperty("sideloadAbis") as String?)?.split(',') ?: listOf("arm64-v8a", "armeabi-v7a"))
                debugSymbolLevel = "NONE"
            }
        }
        create("comfytest") {
            // One-off side-by-side test APK. Distinct applicationId so it cannot replace com.yarmiplaytv.
            // Signed with the debug key only: never the Play upload key or the download-page key.
            initWith(getByName("debug"))
            applicationIdSuffix = ".comfytest"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "UPDATE_CHECK", "false")
            matchingFallbacks += "debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    // The download page's APK is built from debug's sources: its own updater and manifest.
    sourceSets["sideload"].java.srcDir("src/debug/java")
    sourceSets["sideload"].manifest.srcFile("src/debug/AndroidManifest.xml")
    // The side-by-side test APK uses the same local-file permissions as the download-page APK.
    sourceSets["comfytest"].java.srcDir("src/debug/java")
    sourceSets["comfytest"].manifest.srcFile("src/debug/AndroidManifest.xml")

    // Reference screenshots for the safety-net comparison tests, read back from the test APK's assets.
    sourceSets["androidTest"].assets.srcDir("src/androidTest/screenshots")
}

// libmpv ships stripped, so AGP's symbol extraction finds nothing to add. The dynamic symbol tables are still
// in the .so files (mpv, ffmpeg, FreeType). Play accepts that zip as the native debug symbols for a release.
val releaseNativeDebugSymbolsZip = tasks.register<Zip>("releaseNativeDebugSymbolsZip") {
    group = "build"
    description = "Zip release native libraries for the Play Console native debug symbols upload."
    dependsOn("mergeReleaseNativeLibs")
    from(layout.buildDirectory.dir("intermediates/merged_native_libs/release/mergeReleaseNativeLibs/out/lib"))
    include("**/*.so")
    archiveFileName.set("native-debug-symbols.zip")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/native-debug-symbols/release"))
}
tasks.matching { it.name == "bundleRelease" }.configureEach { dependsOn(releaseNativeDebugSymbolsZip) }

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":syncplay-protocol"))
    implementation(project(":voice-media"))
    implementation(project(":media-source"))
    implementation(project(":player-mpv"))
    implementation(project(":shared"))
    implementation(libs.android.deepfilternet)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons)
    implementation(libs.tv.material)
    implementation(libs.zxing.core)
    implementation(libs.compose.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    debugImplementation(libs.compose.ui.tooling)
    // Google Play's in-app update, only in the Play build; the download page's APK (debug) never has it.
    releaseImplementation(libs.play.app.update)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.compose.ui.test.manifest)
}
