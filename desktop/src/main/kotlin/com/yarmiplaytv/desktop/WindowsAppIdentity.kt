package com.yarmiplaytv.desktop

/**
 * Windows identity for the Comfyplay test build. These values are distinct from YarmiplayTV so the
 * two apps can sit side by side: different install folder, shortcuts, uninstall key, process names
 * and AppUserModelID. The MSI UpgradeCode is set in desktop/build.gradle.kts.
 */
internal const val WINDOWS_APP_NAME = "Comfyplay"
internal const val WINDOWS_EXE = "Comfyplay.exe"
internal const val WINDOWS_APP_EXE = "Comfyplay-app.exe"
internal const val WINDOWS_CFG = "Comfyplay.cfg"
internal const val WINDOWS_APP_CFG = "Comfyplay-app.cfg"
internal const val WINDOWS_UNINSTALL_KEY = "Comfyplay"
internal const val WINDOWS_VIDEO_PROGID = "Comfyplay.video"
internal const val WINDOWS_AUMID = "Yarmiplay.Comfyplay"
/** Previous product, left alone by this installer. */
internal const val LEGACY_WINDOWS_APP_NAME = "YarmiplayTV"
