# R8 rules for the release build (see app/build.gradle.kts).
#
# The app's own code is shrunk, optimized and renamed. The parts that are reached by name from
# outside the app (the Android manifest, Shizuku, binder stubs, native code) stay intact.

# ---- Shizuku ----
# Shizuku starts ShellService in a separate process by its class name and calls this constructor.
-keep class com.loomis.stream.ShellService { <init>(android.content.Context); *; }
# Binder interfaces are resolved through their Stub/Proxy class names across processes.
-keep class com.loomis.stream.IShellService { *; }
-keep class com.loomis.stream.IShellService$Stub { *; }
-keep class com.loomis.stream.IShellService$Stub$Proxy { *; }
# The Shizuku client library talks to its own server through reflection and binder lookups.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class dev.rikka.** { *; }

# ---- MediaPipe ----
# Hand tracking crosses into native code that looks up Java classes and methods by name.
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# ---- Flogger (used by MediaPipe) ----
# Flogger's logger lookup walks the stack and expects its own package and the caller's class name
# to be intact; it ships no consumer rules, so keep the library as is.
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**

# ---- Protocol Buffers (Lite, used by MediaPipe) ----
# The lite runtime looks up message fields by name with reflection and ships no consumer rules.
-keep class com.google.protobuf.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.protobuf.**

# ---- ARCore ----
# ARCore's own consumer rules cover its native interfaces; keep the rest of its API too so optional
# room scanning behaves exactly as in the unminified build.
-keep class com.google.ar.core.** { *; }
-dontwarn com.google.ar.**

# ---- Hybrid AI JNI bridge (llama.cpp) & ML Kit ----
-keep class com.loomis.stream.ai.LocalLlamaBridge { *; }
-keep class com.loomis.stream.ai.LocalLlamaBridge$TokenCallback { *; }
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# Crash reports show the file name only, not the real source files.
-renamesourcefileattribute SourceFile
