import org.gradle.internal.os.OperatingSystem
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(17)
}

val os: OperatingSystem = OperatingSystem.current()
val arch: String = System.getProperty("os.arch").lowercase()
val isArm64: Boolean = arch == "aarch64" || arch == "arm64"
val webrtcClassifier: String = when {
    os.isWindows -> if (isArm64) "windows-aarch64" else "windows-x86_64"
    os.isMacOsX -> if (isArm64) "macos-aarch64" else "macos-x86_64"
    else -> if (isArm64) "linux-aarch64" else "linux-x86_64"
}

val deepFilterModel: Configuration by configurations.creating {
    isTransitive = false
}

// ONNX Runtime's jar carries its native library for every OS, with their debug symbols (a 300 MB Windows .pdb
// among them): 89 MB in each package. The app ships a copy with only the library this build's OS loads.
val onnxPlatform: String = when {
    os.isWindows -> "win-x64"
    os.isMacOsX -> if (isArm64) "osx-aarch64" else "osx-x64"
    else -> if (isArm64) "linux-aarch64" else "linux-x64"
}
val onnxRuntime: Configuration by configurations.creating {
    isTransitive = false
}
val slimOnnxRuntime = tasks.register<Jar>("slimOnnxRuntime") {
    description = "ONNX Runtime's jar with only $onnxPlatform's native library and no debug symbols."
    archiveFileName.set("onnxruntime-${libs.versions.onnxruntime.get()}-$onnxPlatform.jar")
    destinationDirectory.set(layout.buildDirectory.dir("onnxruntime"))
    // Locals only in the filter, which the configuration cache stores with the task.
    val natives = "ai/onnxruntime/native/"
    val keep = "ai/onnxruntime/native/$onnxPlatform"
    from({ zipTree(onnxRuntime.singleFile) }) {
        exclude { it.path.startsWith(natives) && !it.path.startsWith(keep) }
        exclude("**/*.pdb", "**/*.dSYM/**")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":voice-media"))
    implementation(project(":player-mpv-desktop"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.coil.network.okhttp)
    implementation(libs.webrtc.java)
    runtimeOnly(variantOf(libs.webrtc.java) { classifier(webrtcClassifier) })
    compileOnly(libs.onnxruntime)
    onnxRuntime(libs.onnxruntime)
    runtimeOnly(files(slimOnnxRuntime))
    testImplementation(files(slimOnnxRuntime))
    deepFilterModel(libs.android.deepfilternet)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.jetbrains.lifecycle.runtime.compose)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

// Join/leave/mic cues live under shared composeResources for Android; the shared module does not
// apply the Compose Multiplatform resources plugin, so desktop never got them on the classpath.
tasks.named<ProcessResources>("processResources") {
    dependsOn(deepFilterModel)
    from(rootProject.file("shared/src/commonMain/composeResources/files")) {
        include("voice_*.wav")
    }
    from({
        zipTree(deepFilterModel.singleFile).matching {
            include("res/raw/deep_filter_mobile_model")
        }
    }) {
        eachFile {
            path = "deepfilternet3_onnx.tar.gz"
        }
        includeEmptyDirs = false
    }
}

tasks.test {
    dependsOn(":player-mpv-desktop:prepareLibmpv")
    dependsOn(tasks.named("processResources"))
    maxParallelForks = 1
    val screenshots = layout.buildDirectory.dir("desktop-screenshots")
    outputs.dir(screenshots).withPropertyName("screenshots")
    systemProperty("yarmiplaytv.screenshotDir", screenshots.get().asFile.absolutePath)
    systemProperty("yarmiplaytv.libmpv.dir", libmpvDir.get().asFile.absolutePath)
    systemProperty("yarmiplaytv.syncClip", rootProject.file("app/src/androidTest/assets/yarmiplaytv-sync-clip.mp4").absolutePath)
    environment("SYNCPLAY_TEST_SERVER", System.getenv("SYNCPLAY_TEST_SERVER") ?: "")
    environment("SYNCPLAY_E2E_ROOM", System.getenv("SYNCPLAY_E2E_ROOM") ?: "")
    testLogging { events("passed", "skipped", "failed") }
}

val appVersion = "3.8.0"
val libmpvDir = project(":player-mpv-desktop").layout.buildDirectory.dir("libmpv")

/** Draws the app logo (the two play triangles of ic_logo.xml on the banner gradient) as png, ico and icns. */
abstract class GenerateAppIcons : DefaultTask() {
    @get:InputFile
    @get:Optional
    abstract val masterIcon: RegularFileProperty

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = outputDir.get().asFile.apply { mkdirs() }
        dir.resolve("icon.png").writeBytes(png(512))
        dir.resolve("icon.ico").writeBytes(ico(listOf(16, 20, 24, 32, 40, 48, 64, 96, 128, 256)))
        dir.resolve("icon.icns").writeBytes(
            icns(listOf("icp4" to 16, "icp5" to 32, "icp6" to 64, "ic07" to 128, "ic08" to 256, "ic09" to 512, "ic10" to 1024)),
        )
        // The Linux store packages install these under their app ID (packaging/linux).
        listOf(128, 256, 512).forEach { size ->
            dir.resolve("hicolor/${size}x$size/apps").apply { mkdirs() }.resolve("com.yarmiplay.TV.png").writeBytes(png(size))
        }
        // The logos desktop/msix/AppxManifest.xml names, for scripts/make-msix.ps1.
        val msix = dir.resolve("msix").apply { mkdirs() }
        listOf("Square44x44Logo" to 44, "StoreLogo" to 50, "Square150x150Logo" to 150).forEach { (name, size) ->
            msix.resolve("$name.png").writeBytes(png(size))
        }
        // Without unplated variants (resolved through the resources.pri make-msix.ps1 builds), the taskbar,
        // Start and Settings draw the icon on an accent-coloured plate. Light taskbars look for lightunplated.
        listOf(16, 20, 24, 30, 32, 36, 40, 48, 60, 64, 72, 80, 96, 256).forEach { size ->
            val bytes = png(size)
            listOf("", "_altform-unplated", "_altform-lightunplated").forEach { alt ->
                msix.resolve("Square44x44Logo.targetsize-$size$alt.png").writeBytes(bytes)
            }
        }
        val wide = BufferedImage(310, 150, BufferedImage.TYPE_INT_ARGB)
        wide.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            paint = GradientPaint(0f, 0f, Color(0x1B2A41), 310f, 150f, Color(0x0E1116))
            fillRect(0, 0, 310, 150)
            drawImage(render(110), 20, 20, null)
            val f = Font("Segoe UI", Font.BOLD, 28)
            font = f
            paint = Color(0xF5, 0xF0, 0xFC)
            drawString("Comfy", 145, 75)
            paint = Color(0xB9, 0x8B, 0xE6)
            drawString("play", 145, 108)
            dispose()
        }
        msix.resolve("Wide310x150Logo.png").writeBytes(ByteArrayOutputStream().also { ImageIO.write(wide, "png", it) }.toByteArray())
    }

    private fun render(size: Int): BufferedImage {
        val masterFile = masterIcon.orNull?.asFile
        if (masterFile != null && masterFile.exists()) {
            var current = ImageIO.read(masterFile)
            var w = current.width
            var h = current.height
            while (w > size * 2 || h > size * 2) {
                w = maxOf(size, w / 2)
                h = maxOf(size, h / 2)
                val step = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                val sg = step.createGraphics()
                sg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                sg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                sg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                sg.drawImage(current, 0, 0, w, h, null)
                sg.dispose()
                current = step
            }
            val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.drawImage(current, 0, 0, size, size, null)
            g.dispose()
            return image
        }
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val margin = size * 0.06
        val side = size - 2 * margin
        val tile = RoundRectangle2D.Double(margin, margin, side, side, side * 0.44, side * 0.44)
        g.paint = GradientPaint(0f, 0f, Color(0x1B2A41), size.toFloat(), size.toFloat(), Color(0x0E1116))
        g.fill(tile)
        g.paint = Color(255, 255, 255, 28)
        g.stroke = BasicStroke((size / 128.0).coerceAtLeast(1.0).toFloat())
        g.draw(tile)
        // ic_logo.xml uses a 108-unit viewport centred on (54, 54).
        val scale = size / 108.0 * 1.3
        g.translate(size / 2.0, size / 2.0)
        g.scale(scale, scale)
        g.translate(-54.0, -54.0)
        fun triangle(vararg points: Double) = Path2D.Double().apply {
            moveTo(points[0], points[1]); lineTo(points[2], points[3]); lineTo(points[4], points[5]); closePath()
        }
        g.paint = Color(0x3D, 0xA5, 0xF4)
        g.fill(triangle(30.0, 28.0, 30.0, 80.0, 70.0, 54.0))
        g.paint = Color(255, 255, 255, 0xCC)
        g.fill(triangle(46.0, 34.0, 46.0, 74.0, 78.0, 54.0))
        g.dispose()
        return image
    }

    private fun png(size: Int): ByteArray = ByteArrayOutputStream().also { ImageIO.write(render(size), "png", it) }.toByteArray()

    /** An .ico with PNG payloads (supported since Windows Vista). */
    private fun ico(sizes: List<Int>): ByteArray {
        val images = sizes.map(::png)
        val out = ByteArrayOutputStream()
        fun le16(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }
        fun le32(v: Int) { le16(v and 0xFFFF); le16(v ushr 16) }
        le16(0); le16(1); le16(images.size)
        var offset = 6 + 16 * images.size
        sizes.zip(images).forEach { (size, data) ->
            out.write(if (size >= 256) 0 else size); out.write(if (size >= 256) 0 else size)
            out.write(0); out.write(0); le16(1); le16(32); le32(data.size); le32(offset)
            offset += data.size
        }
        images.forEach(out::write)
        return out.toByteArray()
    }

    /** An .icns with PNG payloads (supported since macOS 10.7). */
    private fun icns(entries: List<Pair<String, Int>>): ByteArray {
        val chunks = entries.map { (type, size) -> type to png(size) }
        val out = ByteArrayOutputStream()
        fun be32(v: Int) { out.write(v ushr 24); out.write(v shr 16 and 0xFF); out.write(v shr 8 and 0xFF); out.write(v and 0xFF) }
        out.write("icns".toByteArray(Charsets.US_ASCII))
        be32(8 + chunks.sumOf { 8 + it.second.size })
        chunks.forEach { (type, data) -> out.write(type.toByteArray(Charsets.US_ASCII)); be32(8 + data.size); out.write(data) }
        return out.toByteArray()
    }
}

val generateAppIcons = tasks.register<GenerateAppIcons>("generateAppIcons") {
    masterIcon.set(rootProject.layout.projectDirectory.file("packaging/app_icon.png"))
    outputDir.set(layout.buildDirectory.dir("icons"))
}

// Installers read resources from <root>/common and <root>/<os>; Windows gets the bundled libmpv-2.dll.
val prepareDesktopAppResources = tasks.register<Sync>("prepareDesktopAppResources") {
    dependsOn(":player-mpv-desktop:prepareLibmpv")
    from(libmpvDir) {
        include("*.dll")
        into("windows")
    }
    into(layout.buildDirectory.dir("appResources"))
}

val videoTypes = listOf(
    Triple("video/x-matroska", "mkv", "Matroska video"),
    Triple("video/mp4", "mp4", "MPEG-4 video"),
    Triple("video/x-m4v", "m4v", "MPEG-4 video"),
    Triple("video/x-msvideo", "avi", "AVI video"),
    Triple("video/quicktime", "mov", "QuickTime video"),
    Triple("video/webm", "webm", "WebM video"),
    Triple("video/x-ms-wmv", "wmv", "Windows Media video"),
    Triple("video/x-flv", "flv", "Flash video"),
    Triple("video/mpeg", "mpg", "MPEG video"),
    Triple("video/ogg", "ogv", "Ogg video"),
)

compose.desktop {
    application {
        mainClass = "com.yarmiplaytv.desktop.MainKt"
        jvmArgs += "-Dyarmiplaytv.version=$appVersion"
        // Before AWT starts, so the update window is DPI-aware and its icon is drawn at device pixels
        // instead of Windows bitmap-stretching a 96 DPI frame.
        jvmArgs += "-Dsun.java2d.dpiaware=true"
        jvmArgs += "-Dsun.java2d.uiScale.enabled=true"
        // MyAnimeList's Client ID: from ~/.gradle/gradle.properties or the CI secret, never the repository.
        val malClientId = ((findProperty("MAL_CLIENT_ID") as String?) ?: System.getenv("MAL_CLIENT_ID") ?: "").filter { it.isLetterOrDigit() }
        if (malClientId.isNotEmpty()) jvmArgs += "-Dyarmiplaytv.malClientId=$malClientId"
        val anilistClientId = ((findProperty("ANILIST_CLIENT_ID") as String?) ?: System.getenv("ANILIST_CLIENT_ID") ?: "").filter { it.isLetterOrDigit() }
        if (anilistClientId.isNotEmpty()) jvmArgs += "-Dyarmiplaytv.anilistClientId=$anilistClientId"
        val openSubtitlesKey = ((findProperty("OPENSUBTITLES_API_KEY") as String?) ?: System.getenv("OPENSUBTITLES_API_KEY") ?: "").filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (openSubtitlesKey.isNotEmpty()) jvmArgs += "-Dyarmiplaytv.openSubtitlesApiKey=$openSubtitlesKey"
        val subdlKey = ((findProperty("SUBDL_API_KEY") as String?) ?: System.getenv("SUBDL_API_KEY") ?: "").filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (subdlKey.isNotEmpty()) jvmArgs += "-Dyarmiplaytv.subdlApiKey=$subdlKey"

        nativeDistributions {
            // The download-page installer is packageSetupExe (branded window), not jpackage's Exe wizard.
            // Msi stays so already-installed 2.6.x / 2.7.0 copies can still update, and for winget.
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "Comfyplay"
            packageVersion = appVersion
            // On Windows this becomes the launcher's FileDescription, which Task Manager shows as the process name.
            description = if (System.getProperty("os.name").startsWith("Windows")) "Comfyplay"
                else "Watch videos in sync with friends on Syncplay servers"
            vendor = "Yarmiplay"
            copyright = "© 2026 Yarmiplay"
            appResourcesRootDir.set(layout.dir(prepareDesktopAppResources.map { it.destinationDir }))
            // suggestRuntimeModules, plus the elliptic-curve TLS provider that HTTPS and Syncplay TLS servers need.
            modules("java.instrument", "jdk.management", "jdk.unsupported", "jdk.crypto.ec")
            // File associations stay off the MSI so a silent install cannot take over Comfyplay's
            // defaults. The branded setup.exe offers them as an unchecked choice.
            windows {
                iconFile.set(generateAppIcons.flatMap { it.outputDir.file("icon.ico") })
                menuGroup = "Comfyplay"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Distinct from YarmiplayTV's 6F0C2B1E-4E59-4C1B-9B7E-2D1A5C3F8E41 so the MSI installs beside it.
                upgradeUuid = "533f475e-1807-4adc-9378-9c63e2a1ba15"
            }
            macOS {
                iconFile.set(generateAppIcons.flatMap { it.outputDir.file("icon.icns") })
                bundleID = "com.yarmiplaytv.desktop"
                dockName = "Comfyplay"
                appCategory = "public.app-category.entertainment"
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Comfyplay uses the microphone for optional room voice chat when you join a YarmiplayServerTV room with voice on. Listening alone does not need the microphone.</string>
                    """.trimIndent()
                }
            }
            linux {
                iconFile.set(generateAppIcons.flatMap { it.outputDir.file("icon.png") })
                packageName = "yarmiplaytv"
                debMaintainer = "Yarmiplay@users.noreply.github.com"
                appCategory = "AudioVideo"
                menuGroup = "AudioVideo;Video;Player"
                shortcut = true
            }
        }
    }
}

// The .deb uses the distro's libmpv (apt), the same client API through mpv 0.42.0. Ubuntu 24.04 and
// Debian 12 ship libmpv2, Ubuntu 22.04 libmpv1; a floor of 0.42 would make the package uninstallable
// there. macOS resolves Homebrew's mpv the same way. Free args go into jpackage's @argfile as they
// are, so a value with spaces needs its own quotes.
tasks.withType<AbstractJPackageTask>().configureEach {
    if (targetFormat == TargetFormat.Deb) freeArgs.addAll("--linux-package-deps", "\"libmpv2 | libmpv1\"")
}

// Branded setup.exe: a small stub with the app image appended. Running it extracts the image and opens the
// install window (Comfyplay.exe --setup). The footer matches writeSetupFooter in WindowsSetup.kt.
abstract class PackageSetupExe : DefaultTask() {
    @get:InputDirectory abstract val imageDir: DirectoryProperty
    @get:InputFile abstract val stubSource: RegularFileProperty
    @get:InputFile abstract val iconFile: RegularFileProperty
    @get:Input abstract val packageVersion: Property<String>
    @get:OutputFile abstract val setupExe: RegularFileProperty

    @TaskAction
    fun build() {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            error("packageSetupExe builds the Windows installer and has to run on Windows")
        }
        val csc = File("C:/Windows/Microsoft.NET/Framework64/v4.0.30319/csc.exe")
        if (!csc.isFile) error("Windows setup needs the .NET Framework compiler at ${csc.path}")
        val version = packageVersion.get()
        val out = setupExe.get().asFile
        val work = File(out.parentFile, "setup-stub").apply { mkdirs() }
        val parts = version.split('.')
        val asmVersion = List(4) { index -> parts.getOrNull(index)?.toIntOrNull() ?: 0 }.joinToString(".")
        val assembly = File(work, "AssemblyInfo.cs")
        assembly.writeText(
            """
            using System.Reflection;
            [assembly: AssemblyTitle("Comfyplay Setup")]
            [assembly: AssemblyProduct("Comfyplay")]
            [assembly: AssemblyCompany("Yarmiplay")]
            [assembly: AssemblyVersion("$asmVersion")]
            [assembly: AssemblyFileVersion("$asmVersion")]
            """.trimIndent(),
        )
        val stub = File(work, "stub.exe")
        val compile = ProcessBuilder(
            csc.absolutePath,
            "/nologo",
            "/target:winexe",
            "/optimize+",
            "/reference:System.IO.Compression.FileSystem.dll",
            "/reference:System.Windows.Forms.dll",
            "/win32icon:${iconFile.get().asFile.absolutePath}",
            "/out:${stub.absolutePath}",
            stubSource.get().asFile.absolutePath,
            assembly.absolutePath,
        ).redirectErrorStream(true).start()
        val compileLog = compile.inputStream.bufferedReader().readText()
        if (compile.waitFor() != 0) error("setup stub failed to compile\n$compileLog")

        val image = imageDir.get().asFile
        if (image.walkTopDown().none { it.isFile && it.name == "Comfyplay.exe" }) {
            error("app image ${image.path} has no Comfyplay.exe")
        }
        out.parentFile.mkdirs()
        out.outputStream().use { stream ->
            stub.inputStream().use { it.copyTo(stream) }
            val counted = object : FilterOutputStream(stream) {
                var count = 0L
                override fun write(b: Int) {
                    stream.write(b)
                    count++
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    stream.write(b, off, len)
                    count += len
                }
            }
            // Closing the zip must not close setup.exe: the footer is written after the zip.
            val keepOpen = object : FilterOutputStream(counted) {
                override fun write(b: ByteArray, off: Int, len: Int) = counted.write(b, off, len)
                override fun close() { flush() }
            }
            ZipOutputStream(keepOpen).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                image.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entry = ZipEntry(file.relativeTo(image).invariantSeparatorsPath)
                    entry.time = file.lastModified()
                    zip.putNextEntry(entry)
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            var length = counted.count
            repeat(8) {
                stream.write((length and 0xFF).toInt())
                length = length ushr 8
            }
            stream.write("YPTVZIP1".toByteArray(Charsets.US_ASCII))
        }
    }
}

tasks.register<PackageSetupExe>("packageSetupExe") {
    imageDir.set(tasks.named<AbstractJPackageTask>("createDistributable").flatMap { it.destinationDir })
    stubSource.set(rootProject.layout.projectDirectory.file("packaging/windows/SetupStub.cs"))
    iconFile.set(generateAppIcons.flatMap { it.outputDir.file("icon.ico") })
    packageVersion.set(appVersion)
    setupExe.set(layout.buildDirectory.file("compose/binaries/main/exe/Comfyplay-$appVersion-setup.exe"))
}

// The jpackage launcher reads app\<exe-name>.cfg in-process, so a zeroed cfg exits 1 before Java. This task
// renames that launcher to Comfyplay-app.exe (and copies the cfg) and puts LaunchGuard.cs in front of it.
abstract class GuardWindowsLauncher : DefaultTask() {
    // The image is createDistributable's output. This task rewrites the launcher in place, so the directory
    // is not declared as an input or output (that would overlap the packaging tasks that read it next).
    @get:Internal abstract val imageDir: DirectoryProperty
    @get:InputFile abstract val stubSource: RegularFileProperty
    @get:InputFile abstract val iconFile: RegularFileProperty

    @TaskAction
    fun guard() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val csc = File("C:/Windows/Microsoft.NET/Framework64/v4.0.30319/csc.exe")
        if (!csc.isFile) error("Windows launcher guard needs the .NET Framework compiler at ${csc.path}")
        // createDistributable's directory is the parent of the image (…/app/Comfyplay/Comfyplay.exe).
        val distribution = imageDir.get().asFile
        val exe = distribution.walkTopDown().firstOrNull { it.isFile && it.name.equals("Comfyplay.exe", ignoreCase = true) }
            ?: error("app image ${distribution.path} has no Comfyplay.exe")
        val image = exe.parentFile
        val work = File(distribution.parentFile, "launch-guard").apply { mkdirs() }
        val compiled = File(work, "Comfyplay-guard.exe")
        val compile = ProcessBuilder(
            csc.absolutePath,
            "/nologo",
            "/target:winexe",
            "/optimize+",
            "/reference:System.Windows.Forms.dll",
            "/win32icon:${iconFile.get().asFile.absolutePath}",
            "/out:${compiled.absolutePath}",
            stubSource.get().asFile.absolutePath,
        ).redirectErrorStream(true).start()
        val compileLog = compile.inputStream.bufferedReader().readText()
        if (compile.waitFor() != 0) error("launcher guard failed to compile\n$compileLog")
        val inner = File(image, "Comfyplay-app.exe")
        // UTF-16LE, matching how the C# compiler stores the GuardId string.
        val needle = "YPTVGUARD".toByteArray(Charsets.UTF_16LE)
        if (!fileContains(exe, needle)) {
            if (inner.exists()) inner.delete()
            if (!exe.renameTo(inner)) {
                exe.copyTo(inner, overwrite = true)
                if (!exe.delete()) error("Couldn't move the jpackage launcher aside")
            }
        }
        if (!inner.isFile) error("Comfyplay-app.exe is missing from ${image.path}")
        compiled.copyTo(exe, overwrite = true)
        val cfg = File(image, "app/Comfyplay.cfg")
        if (!cfg.isFile) error("app image is missing app/Comfyplay.cfg")
        cfg.copyTo(File(image, "app/Comfyplay-app.cfg"), overwrite = true)
    }

    private fun fileContains(file: File, needle: ByteArray): Boolean {
        val bytes = file.readBytes()
        if (needle.isEmpty() || bytes.size < needle.size) return false
        for (i in 0..bytes.size - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (bytes[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }
}

tasks.register<GuardWindowsLauncher>("guardWindowsLauncher") {
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    dependsOn("createDistributable")
    imageDir.set(tasks.named<AbstractJPackageTask>("createDistributable").flatMap { it.destinationDir })
    stubSource.set(rootProject.layout.projectDirectory.file("packaging/windows/LaunchGuard.cs"))
    iconFile.set(generateAppIcons.flatMap { it.outputDir.file("icon.ico") })
}

afterEvaluate {
    if (System.getProperty("os.name").startsWith("Windows")) {
        val windowsPackages = listOf("packageMsi", "packageSetupExe", "packagePortableZip")
        for (name in windowsPackages) {
            tasks.findByName(name)?.dependsOn("guardWindowsLauncher")
        }
    }
}

// Portable Linux / Steam Deck: AppImage with bundled libmpv, no .deb or writable root.
tasks.register<Exec>("packageAppImage") {
    group = "distribution"
    description = "Portable x86_64 AppImage with bundled libmpv for Steam Deck and other Linux PCs."
    onlyIf { System.getProperty("os.name").lowercase().contains("linux") }
    dependsOn("createDistributable", generateAppIcons)
    val version = appVersion
    val imageDir = tasks.named<AbstractJPackageTask>("createDistributable").flatMap { it.destinationDir }
    val icon = generateAppIcons.flatMap { it.outputDir.file("icon.png") }
    val outDir = layout.buildDirectory.dir("compose/binaries/main/appimage")
    val script = rootProject.layout.projectDirectory.file("scripts/package-appimage.sh")
    inputs.file(script)
    inputs.property("version", version)
    outputs.dir(outDir)
    val scriptPath = script.asFile.absolutePath
    val versionCopy = version
    doFirst {
        val image = imageDir.get().asFile
        val nested = image.listFiles()?.firstOrNull { File(it, "bin/Comfyplay").isFile } ?: image
        commandLine(
            "bash",
            scriptPath,
            versionCopy,
            nested.absolutePath,
            icon.get().asFile.absolutePath,
            outDir.get().asFile.absolutePath,
        )
    }
}

// The portable Windows app: the app image zipped, with its launcher marked portable so it keeps its settings
// in its own folder and doesn't install updates (DesktopPaths.portableDir). The launcher reads the .cfg's
// [JavaOptions] lines as JVM options.
tasks.register<Zip>("packagePortableZip") {
    from(tasks.named<AbstractJPackageTask>("createDistributable").flatMap { it.destinationDir })
    filesMatching("*/app/*.cfg") {
        filter { line: String -> if (line == "[JavaOptions]") "$line\r\njava-options=-Dyarmiplaytv.portable=true" else line }
    }
    archiveFileName.set("Comfyplay-$appVersion-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("compose/binaries/main/portable"))
}

afterEvaluate {
    val libmpvPath = libmpvDir.get().asFile.absolutePath
    tasks.named<JavaExec>("run") {
        dependsOn(":player-mpv-desktop:prepareLibmpv")
        systemProperty("yarmiplaytv.libmpv.dir", libmpvPath)
    }
}
