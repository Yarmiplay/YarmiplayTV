package com.yarmiplaytv.ui.shared

data class OpenSourceComponent(val name: String, val license: String, val url: String)

const val SOURCE_URL = "https://github.com/Yarmiplay/YarmiplayTV"

const val LICENSE_SUMMARY =
    "YarmiplayTV's own code is open source under the Apache License 2.0. The Android app and the Windows " +
        "installer include mpv and FFmpeg built under the GNU GPL version 3, so those packages as a whole are " +
        "distributed under the GPL 3.0. The complete source code is at $SOURCE_URL."

/** Everything the Android app and desktop packages ship, for the licenses screen. */
val openSourceComponents = listOf(
    OpenSourceComponent("mpv", "GPL 2.0 or later", "https://mpv.io"),
    OpenSourceComponent("FFmpeg", "GPL 3.0 or later (as built here)", "https://ffmpeg.org"),
    OpenSourceComponent("libmpv-android", "MIT", "https://github.com/jarnedemeulemeester/libmpv-android"),
    OpenSourceComponent("libass", "ISC", "https://github.com/libass/libass"),
    OpenSourceComponent("libplacebo", "LGPL 2.1 or later", "https://code.videolan.org/videolan/libplacebo"),
    OpenSourceComponent("dav1d", "BSD 2-Clause", "https://code.videolan.org/videolan/dav1d"),
    OpenSourceComponent("FreeType", "FreeType License", "https://freetype.org"),
    OpenSourceComponent("HarfBuzz", "MIT", "https://harfbuzz.github.io"),
    OpenSourceComponent("FriBidi", "LGPL 2.1 or later", "https://github.com/fribidi/fribidi"),
    OpenSourceComponent("Fontconfig", "MIT", "https://www.freedesktop.org/wiki/Software/fontconfig"),
    OpenSourceComponent("libxml2", "MIT", "https://gitlab.gnome.org/GNOME/libxml2"),
    OpenSourceComponent("libunibreak", "zlib", "https://github.com/adah1972/libunibreak"),
    OpenSourceComponent("Mbed TLS", "Apache 2.0", "https://www.trustedfirmware.org/projects/mbed-tls"),
    OpenSourceComponent("curl", "curl License", "https://curl.se"),
    OpenSourceComponent("Lua", "MIT", "https://www.lua.org"),
    OpenSourceComponent("Chromaprint (fingerprint classifiers)", "MIT", "https://github.com/acoustid/chromaprint"),
    OpenSourceComponent(
        "RNNoise (voice NS framing; 480-sample / 10 ms @ 48 kHz)",
        "BSD 3-Clause",
        "https://gitlab.xiph.org/xiph/rnnoise",
    ),
    OpenSourceComponent(
        "WebRTC Audio Processing (Desktop webrtc-java APM AEC3/NS/AGC; Android platform AEC/NS/AGC; browser getUserMedia)",
        "BSD 3-Clause / Apache 2.0",
        "https://github.com/devopvoid/webrtc-java",
    ),
    OpenSourceComponent(
        "DeepFilterNet3 / libDF (AI noise suppression @ 48 kHz)",
        "MIT or Apache 2.0",
        "https://github.com/Rikorose/DeepFilterNet",
    ),
    OpenSourceComponent(
        "AndroidDeepFilterNet (Kaleyra libDF JNI + bundled mobile model)",
        "Apache 2.0",
        "https://github.com/KaleyraVideo/AndroidDeepFilterNet",
    ),
    OpenSourceComponent(
        "ONNX Runtime (Desktop DeepFilterNet3 inference)",
        "MIT",
        "https://onnxruntime.ai",
    ),
    OpenSourceComponent("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache 2.0", "https://kotlinlang.org"),
    OpenSourceComponent("Jetpack Compose, AndroidX", "Apache 2.0", "https://developer.android.com/jetpack"),
    OpenSourceComponent("Compose Multiplatform", "Apache 2.0", "https://www.jetbrains.com/compose-multiplatform"),
    OpenSourceComponent("OkHttp, Okio", "Apache 2.0", "https://square.github.io/okhttp"),
    OpenSourceComponent("Coil", "Apache 2.0", "https://coil-kt.github.io/coil"),
    OpenSourceComponent("JNA (desktop)", "Apache 2.0 or LGPL 2.1", "https://github.com/java-native-access/jna"),
    OpenSourceComponent("LWJGL, GLFW (desktop)", "BSD 3-Clause, zlib", "https://www.lwjgl.org"),
    OpenSourceComponent("ZXing (Android TV)", "Apache 2.0", "https://github.com/zxing/zxing"),
    OpenSourceComponent(
        "Inter (Android launch wordmark)",
        "SIL Open Font License 1.1",
        "https://github.com/rsms/inter",
    ),
    OpenSourceComponent(
        "Roboto (subtitle and on-screen display)",
        "Apache 2.0",
        "https://github.com/googlefonts/roboto",
    ),
    OpenSourceComponent(
        "Syncplay (Classic theme, look only)",
        "Apache 2.0. The desktop Classic (Syncplay-style) theme recreates the look of the Syncplay " +
            "desktop client. YarmiplayTV does not include Syncplay's source code or logo, is not the official " +
            "Syncplay client, and is not affiliated with the Syncplay project. " +
            "NOTICE: Syncplay is licensed under the Apache License, Version 2.0 " +
            "(http://www.apache.org/licenses/LICENSE-2.0). This notice is included because the theme follows that " +
            "client's window. No Syncplay source is distributed with YarmiplayTV.",
        "https://github.com/Syncplay/syncplay",
    ),
    OpenSourceComponent(
        "FamFamFam Silk icons 1.3 (Mark James)",
        "CC BY 2.5. Used by the desktop Classic (Syncplay-style) theme for its buttons. " +
            "Credit: Mark James, http://www.famfamfam.com/lab/icons/silk/ — " +
            "Creative Commons Attribution 2.5 (http://creativecommons.org/licenses/by/2.5/). " +
            "Checkbox glyphs that are not in Silk 1.3 are Damien Guard's Silk companion set, CC BY 3.0 " +
            "(https://damieng.com/creative/icons/silk-companion-1-icons).",
        "http://www.famfamfam.com/lab/icons/silk/",
    ),
)
