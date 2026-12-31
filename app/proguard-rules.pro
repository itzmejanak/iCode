# The rest of iCode is Compose and plain Kotlin and needs no project-specific keep rules.

# Code the assistant's libraries carry for the JVM only, never reached on Android: Typesafe Config
# (through ktor-server-core) reads java.beans; the coroutines debug agent uses java.lang.management
# and java.lang.instrument; kotlin-logging can bind to Logback; OkHttp has Conscrypt and OpenJSSE
# shims. Measured with Animal Sniffer against the API 30 signature (§2).
-dontwarn java.beans.**
-dontwarn java.lang.management.**
-dontwarn java.lang.instrument.**
-dontwarn ch.qos.logback.**
-dontwarn org.slf4j.impl.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# The MCP SDK (docs/assistant-and-mcp.md): its protocol types are kotlinx.serialization classes, their
# serializers found at run time. Kept whole until a release build is checked.
-keep class io.modelcontextprotocol.** { *; }

# Shizuku starts iCode's shell service by its class name, with either constructor
# (docs/voice-and-phone-control.md); its tag, not its name, identifies it after R8.
-keep class dev.icode.mobile.data.phone.shizuku.ShellUserService { <init>(...); }

# Sora's tm4e native Oniguruma bridge: NativeOnigSearcher holds `List<NativeOnigRegExp> regExps`
# solely to keep each regex alive while `long[] pointers` passes raw C++ addresses to
# `OnigNative.regexSearchBatch(...)`. Because `NativeOnigConfig.searchInBatch` defaults to true
# and is never mutated, R8 constant-folds batch mode, deletes the non-batch branch, and strips
# `regExps`, letting GC finalize live `NativeOnigRegExp` objects (`onig_free` + `delete`) while
# cached grammars still search with their freed pointers -> release-only SIGSEGV/SIGABRT.
-keep class org.eclipse.tm4e.core.internal.oniguruma.impl.onig.** { *; }

# AGP 9 / R8 full mode requires an explicit member block to retain reflective constructors.
# androidx.room:room-runtime:2.6.1 (pulled in by WorkManager) only keeps the RoomDatabase class
# without `{ <init>(); }`, stripping WorkDatabase_Impl.<init>() and crashing InitializationProvider
# on release launch. Keep RoomDatabase, WorkManager workers/mergers, and Ktor ServiceLoader engine
# containers as reflectively instantiated entry points.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class io.ktor.client.engine.** implements io.ktor.client.HttpClientEngineContainer { *; }

# sherpa-onnx native JNI reflection & TTS callback (#80)
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Integer invoke(float[]);
}
# libicodeturn JNI entry points (#80)
-keep class dev.icode.mobile.data.voice.local.SmartTurnNative { *; }
-keep class dev.icode.mobile.data.voice.local.TinyAsrNative { *; }
