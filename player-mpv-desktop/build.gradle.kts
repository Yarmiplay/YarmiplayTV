plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(17)
}

val lwjglNatives = listOf("natives-windows", "natives-linux", "natives-macos", "natives-macos-arm64")

dependencies {
    api(project(":player-api"))
    api(libs.kotlinx.coroutines.core)
    api(libs.jna)
    implementation(libs.lwjgl)
    implementation(libs.lwjgl.glfw)
    implementation(libs.lwjgl.opengl)
    lwjglNatives.forEach { classifier ->
        runtimeOnly(variantOf(libs.lwjgl) { classifier(classifier) })
        runtimeOnly(variantOf(libs.lwjgl.glfw) { classifier(classifier) })
        runtimeOnly(variantOf(libs.lwjgl.opengl) { classifier(classifier) })
    }
    implementation(compose.desktop.common)

    testImplementation(libs.junit)
    testImplementation(compose.desktop.currentOs)
}

// --- libmpv for Windows -------------------------------------------------------------------------
// macOS and Linux use the system libmpv (Homebrew / distro package). On Windows we bundle our own slim
// libmpv-2.dll (mpv 0.42.0, FFmpeg 9.1), built by scripts/build-windows-libmpv.sh with only what this player uses:
// about a third of a general-purpose build's 116 MB.

val isWindows = System.getProperty("os.name").startsWith("Windows")
val libmpvDir = layout.buildDirectory.dir("libmpv")
val prebuiltLibmpv = layout.projectDirectory.file("src/main/prebuilt-libmpv/windows-x86_64/libmpv-2.dll")

val prepareLibmpv by tasks.registering(Copy::class) {
    description = "Puts the bundled libmpv-2.dll where the tests and the installers read it (Windows only)."
    val windows = isWindows
    onlyIf { windows }
    val dll = prebuiltLibmpv.asFile
    from(dll)
    into(libmpvDir)
    doFirst {
        check(dll.isFile) { "Missing $dll; run scripts/build-windows-libmpv.sh" }
    }
}

val testClip = rootProject.file("app/src/androidTest/assets/yarmiplaytv-test-clip.mp4").absolutePath

tasks.test {
    dependsOn(prepareLibmpv)
    // A new libmpv-2.dll is a reason to run the playback tests again.
    inputs.files(prepareLibmpv)
    systemProperty("jna.library.path", libmpvDir.get().asFile.absolutePath)
    systemProperty("yarmiplaytv.testClip", testClip)
    // The integration tests need a display and libmpv; set YARMIPLAYTV_SKIP_MPV_TESTS=1 to skip them.
    environment("YARMIPLAYTV_SKIP_MPV_TESTS", System.getenv("YARMIPLAYTV_SKIP_MPV_TESTS") ?: "")
    environment("YARMIPLAYTV_NETWORK_TESTS", System.getenv("YARMIPLAYTV_NETWORK_TESTS") ?: "")
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}
