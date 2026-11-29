# The download page's APK (the sideload build type), on top of proguard-rules.pro: unused code is removed and the
# rest optimized, but nothing is renamed, so a crash log someone sends from it reads like one from debug.
-dontobfuscate
