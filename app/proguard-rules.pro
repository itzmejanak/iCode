# The rest of iCode is Compose and plain Kotlin and needs no project-specific keep rules.

# The assistant (docs/assistant-and-mcp.md). Koog's AARs ship no consumer rules, and parts of
# it are reflective (tool schemas, serializers found at run time). Kept whole until a release build
# has been checked on a device; then trimmed to what is reflective.
-keep class ai.koog.** { *; }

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
# serializers found at run time. Kept whole, as Koog is, until a release build is checked.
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
