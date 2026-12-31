import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release being built (docs/build-and-release.md): the release workflow passes its channel and, for
// a pre-release, its number, from the tag (v0.2.0-beta.3: beta, 3). A local build is stable, numbered 0.
val releaseChannel = (project.findProperty("releaseChannel") as String?) ?: "stable"
val releaseNumber = (project.findProperty("releaseNumber") as String?)?.toInt() ?: 0
require(releaseNumber in 0..99) { "releaseNumber is 0 to 99" }
// Where the channel sits in versionCode: preview before beta before stable, for the same version.
val releaseStage = mapOf("preview" to 1, "beta" to 2, "stable" to 9)[releaseChannel]
    ?: error("releaseChannel is preview, beta or stable, not $releaseChannel")

// One version for the editor engine: the dependency, and what About reports.
val soraEditorVersion = "0.24.6"

android {
    namespace = "dev.icode.mobile"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "dev.icode.mobile"
        minSdk = 30
        targetSdk = 36
        versionName = "1.5.1"
        // MAJOR·10 000 000 + MINOR·100 000 + PATCH·1 000 + stage·100 + number: it rises within every channel
        // and across them. Order is by this code, never by name: in SemVer, beta sorts before preview.
        versionCode = versionName!!.split('.').map(String::toInt).let { (major, minor, patch) ->
            major * 10_000_000 + minor * 100_000 + patch * 1_000
        } + releaseStage * 100 + releaseNumber

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // PRoot's syscall translation and the runtime rootfs are ARM64 only.
        ndk.abiFilters += "arm64-v8a"

        buildConfigField("String", "EDITOR_ENGINE_VERSION", "\"$soraEditorVersion\"")
        buildConfigField("int", "MIN_SDK", "$minSdk")
        // The iCode website (icode-web): Settings › Application, update checks, opt-in device info.
        // Set with -PicodeWebUrl=https://… or in gradle.properties; empty turns every web feature off.
        val icodeWebUrl = (project.findProperty("icodeWebUrl") as String?).orEmpty()
        buildConfigField("String", "ICODE_WEB_URL", "\"$icodeWebUrl\"")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The editor's TextMate engine logs through android.util.Log while it loads grammars; the
    // JVM tests that drive that engine need the stub to be quiet rather than throw. No test
    // relies on a log call throwing (GrammarAssetsTest checks what the parser returns).
    testOptions {
        unitTests.isReturnDefaultValues = true
        // SyntaxBenchmark runs only when asked: -Picode.benchmark=true (docs/editor-and-language-services.md).
        unitTests.all {
            it.systemProperty("icode.benchmark", providers.gradleProperty("icode.benchmark").getOrElse("false"))
            // Tests read the shipped assets as files: without this, a changed asset alone would not run them again.
            it.inputs.dir("src/main/assets").withPropertyName("shippedAssets").withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }

    // EditorColours runs on the JVM and on the phone (native Oniguruma): one source for both.
    sourceSets {
        getByName("test").kotlin.directories.add("src/sharedTest/java")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/java")
        // RaTeX's prebuilt native library, with its provenance (third_party/ratex/README.md).
        getByName("main").jniLibs.directories.add("../third_party/ratex/jniLibs")
        // Termux's emulator, with iCode's output tap (third_party/termux-terminal-emulator/README.md).
        getByName("main").java.directories.add("../third_party/termux-terminal-emulator/src/main/java")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // One build type per environment (docs/build-and-release.md), as Firefox for Android has one per
    // channel: each installs beside the others, with its own icon in src/<type>/res and its icon's accent.
    // debug is development; release is stable, the original icon in src/main.
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "ENVIRONMENT", "\"Development\"")
            buildConfigField("String", "UPDATE_CHANNEL", "\"\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            buildConfigField("String", "ENVIRONMENT", "\"Stable\"")
            buildConfigField("String", "UPDATE_CHANNEL", "\"stable\"")
        }
        // Staging is checked before a release and updates from nowhere; preview and beta from their own channel.
        listOf("staging" to "Staging", "preview" to "Preview", "beta" to "Beta").forEach { (type, environment) ->
            create(type) {
                initWith(getByName("release"))
                applicationIdSuffix = ".$type"
                versionNameSuffix = if (type == "staging") "-staging" else "-$type.$releaseNumber"
                buildConfigField("String", "ENVIRONMENT", "\"$environment\"")
                buildConfigField("String", "UPDATE_CHANNEL", "\"${if (type == "staging") "" else type}\"")
            }
        }
    }

    // Only development carries the screenshot tools; every other build has release's stand-in.
    sourceSets {
        listOf("staging", "preview", "beta").forEach { getByName(it).kotlin.directories.add("src/release/java") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Sora's TextMate module uses newer java.time APIs below Android 13.
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/LICENSE*",
            "/META-INF/NOTICE*",
            // Several assistant and networking libraries (Ktor, kotlinx, MCP) carry one each;
            // an Android app has no Java module path (docs/assistant-and-mcp.md).
            "/META-INF/versions/9/module-info.class",
        )
        jniLibs {
            // Android forbids executing binaries from the app data directory
            // (W^X, enforced by SELinux for untrusted_app). Runtime executables
            // must therefore live in the native library directory, which only
            // exists on disk when native libs are extracted at install time.
            // Modern AGP defaults this to false and loads libs from the APK.
            useLegacyPackaging = true
            // Termux's prebuilt libtermux.so is linked for 4 KB pages; the one
            // CMake builds from the same source is 16 KB aligned and must be the
            // one packaged (third_party/termux-terminal-jni/README.md).
            pickFirsts += "lib/*/libtermux.so"
            // sherpa-onnx JNI binds directly; its standalone C/C++ API libs are unused (#80).
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

/**
 * Downloads a release archive once into [output], skipping network access when the cached file's
 * SHA-256 already matches [sha256]. Used for `sherpa-onnx`, which ships its Android AAR on GitHub.
 */
abstract class DownloadVerifiedFile : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun run() {
        val out = output.get().asFile
        if (out.isFile && fileSha256(out) == sha256.get()) return
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, "${out.name}.part")
        try {
            URI(url.get()).toURL().openStream().use { input ->
                tmp.outputStream().use { outputStream -> input.copyTo(outputStream) }
            }
            val got = fileSha256(tmp)
            check(got == sha256.get()) { "${url.get()}: SHA-256 is $got, expected ${sha256.get()}" }
            if (out.exists()) out.delete()
            check(tmp.renameTo(out)) { "Failed to move ${tmp.path} to ${out.path}" }
        } finally {
            tmp.delete()
        }
    }

    private fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

val downloadSherpaOnnx = tasks.register<DownloadVerifiedFile>("downloadSherpaOnnx") {
    val version = "2.0.2"
    url.set("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar")
    sha256.set("6420cfb86c2ef8462dadd77b2202b7430487bdfb2bc715e9ce2864871209a80e")
    output.set(layout.projectDirectory.file("libs/sherpa-onnx-$version.aar"))
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    val soraBom = platform("io.github.rosemoe:editor-bom:$soraEditorVersion")

    implementation(composeBom)
    implementation(soraBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    // Accent colour picker (docs/design-and-navigation.md).
    implementation("com.github.skydoves:colorpicker-compose:1.3.0")
    implementation("org.apache.commons:commons-compress:1.27.1")
    // Commons Compress's own optional dependency for .7z and .xz (0BSD, pure Java;
    // docs/workspaces-and-files.md).
    implementation("org.tukaani:xz:1.10")
    // The renderer and input view. Apache-2.0 per termux-app LICENSE.md; see docs/runtime-and-terminal.md.
    // Its emulator is built from third_party/termux-terminal-emulator, the same release with iCode's tap.
    implementation("com.github.termux.termux-app:terminal-view:v0.118.3") {
        exclude(module = "terminal-emulator")
    }
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    // The opt-in device heartbeat (PRIVACY.md): periodic, network-constrained, survives restarts.
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    // The file and folder icons (Material Icon Theme, docs/workspaces-and-files.md) and SVG thumbnails.
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("io.github.rosemoe:editor")
    implementation("io.github.rosemoe:language-textmate")
    // The regex engine the TextMate grammars are written for (Oniguruma, as in VS Code).
    // Without it tm4e falls back to joni, which rejects variable-length lookbehinds and
    // dropped CSS selectors, TypeScript's `export default`, and C#'s `await`.
    implementation("io.github.rosemoe:oniguruma-native")
    // Markdown as GitHub reads it, math included, for the preview and the assistant's answers
    // (docs/editor-and-language-services.md). Pure Kotlin; depends only on kotlin-stdlib.
    implementation("org.jetbrains:markdown:0.7.17")
    // Unified Ktor 3.6.3 HTTP engine shared by the native assistant engine, MCP, voice, and agentd.
    implementation("io.ktor:ktor-client-okhttp:3.6.3")
    // MCP servers' tools for the assistant (docs/assistant-and-mcp.md): client + local Streamable HTTP server bridge for coding agents.
    implementation("io.modelcontextprotocol:kotlin-sdk-client:0.17.0")
    implementation("io.modelcontextprotocol:kotlin-sdk-server:0.17.0")
    implementation("io.ktor:ktor-server-cio:3.6.3")
    // JSON for the native assistant engine, MCP, and language servers (docs/editor-and-language-services.md).
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    // The coroutines the MCP SDK runs on; Android's dispatcher at the same version.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Shizuku (docs/voice-and-phone-control.md): its binder, the user's permission, and a UserService of
    // iCode's own in a shell process. Apache-2.0 / MIT, on Maven Central.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // On-device VAD, STT, and TTS runtime (Apache-2.0, #80); models download on demand.
    implementation(files(downloadSherpaOnnx))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    // Speech providers' WebSockets, served on this machine for their adapters' tests (docs/voice-and-phone-control.md).
    testImplementation("io.ktor:ktor-server-websockets:3.6.3")
    // Android provides org.json in production; this supplies the same API to local JVM parser tests.
    testImplementation("org.json:json:20260814")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

/**
 * Every native library that ships must be 16 KB page aligned, which recent
 * Android requires. libtermux.so is the one at risk: ours is built so,
 * Termux's prebuilt is not, and only pickFirsts decides which ships. Checked on
 * what is merged for packaging, so the build fails instead of trusting order.
 */
abstract class CheckPageAlignment : DefaultTask() {
    @get:InputDirectory
    abstract val nativeLibs: DirectoryProperty

    @get:Input
    abstract val abis: ListProperty<String>

    @TaskAction
    fun check() {
        val misaligned = abis.get().flatMap { abi ->
            nativeLibs.get().asFile.resolve(abi).listFiles { file -> file.name.endsWith(".so") }.orEmpty().toList()
        }.filter { lib -> loadAlignments(lib).any { it < 16_384L } }
        if (misaligned.isNotEmpty()) {
            throw GradleException("Not 16 KB aligned: ${misaligned.joinToString { it.path }}")
        }
    }

    /** p_align of each PT_LOAD segment of a 64-bit little-endian ELF; none for a 32-bit one. */
    private fun loadAlignments(lib: File): List<Long> {
        val elf = ByteBuffer.wrap(lib.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        if (elf.get(4).toInt() != 2) return emptyList()
        val table = elf.getLong(0x20).toInt()
        val entrySize = elf.getShort(0x36).toInt()
        val entries = elf.getShort(0x38).toInt()
        return (0 until entries).map { index -> table + index * entrySize }
            .filter { offset -> elf.getInt(offset) == 1 }
            .map { offset -> elf.getLong(offset + 48) }
    }
}

/**
 * The file types each language opens, from the language catalog (assets/textmate/catalog.json, written by
 * tools/import-grammars.py) as a Kotlin table for domain/FileTypes.kt, so a language is declared once, in
 * the catalog, and FileTypes answers at once, with no asset to read first
 * (docs/editor-grammar-provenance.md). Each "files" entry: type (the language's id when absent), family,
 * extensions, names, prefixes, firstLine.
 */
abstract class GenerateCatalogFileTypes : DefaultTask() {
    @get:InputFile
    abstract val catalog: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        @Suppress("UNCHECKED_CAST")
        val languages = (groovy.json.JsonSlurper().parse(catalog.get().asFile) as Map<String, Any?>)["languages"] as List<Map<String, Any?>>
        fun literal(text: String?) = text?.let {
            "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
        } ?: "null"
        fun words(entry: Map<String, Any?>, key: String) = literal((entry[key] as List<*>?).orEmpty().joinToString(" "))
        val rows = languages.flatMap { language ->
            @Suppress("UNCHECKED_CAST")
            (language["files"] as List<Map<String, Any?>>?).orEmpty().map { entry ->
                val family = (entry["family"] as String).replaceFirstChar(Char::titlecase)
                "    FileTypes.Declared(${literal((entry["type"] ?: language["id"]) as String)}, FileFamily.$family, " +
                    "${literal(language["id"] as String)}, ${words(entry, "extensions")}, ${words(entry, "names")}, " +
                    "${words(entry, "prefixes")}, ${literal(entry["firstLine"] as String?)}),"
            }
        }
        val file = output.get().asFile.resolve("dev/icode/mobile/domain/CatalogFileTypes.kt")
        file.parentFile.mkdirs()
        file.writeText(
            "// Generated from src/main/assets/textmate/catalog.json by app/build.gradle.kts (GenerateCatalogFileTypes). Do not edit.\n" +
                "package dev.icode.mobile.domain\n\n" +
                "/** Every file type the language catalog declares, in its order. */\n" +
                "internal val catalogFileTypes: List<FileTypes.Declared> = listOf(\n" + rows.joinToString("\n") + "\n)\n",
        )
    }
}

/**
 * Cross-compiles the trimmed Go coding-agent supervisor (`agentd/`) for `linux/arm64` and packages
 * it under APK assets (`runtime/icode-agentd` + `runtime/icode-agentd.sha256`); the APK's Deflate
 * compresses the binary without AGP stripping a `.gz` suffix.
 */
abstract class BuildAgentd : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val moduleDir: DirectoryProperty

    @get:Optional
    @get:Input
    abstract val goBinOverride: Property<String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        val goExe = resolveGo()
        val runtimeDir = output.get().asFile.resolve("runtime")
        runtimeDir.mkdirs()
        runtimeDir.resolve("icode-agentd.gz").delete()
        val outBin = runtimeDir.resolve("icode-agentd")
        val process = ProcessBuilder(
            goExe, "build", "-trimpath", "-ldflags=-s -w", "-o", outBin.absolutePath, ".",
        ).apply {
            directory(moduleDir.get().asFile)
            environment()["CGO_ENABLED"] = "0"
            environment()["GOOS"] = "linux"
            environment()["GOARCH"] = "arm64"
            redirectErrorStream(true)
        }.start()
        val log = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        if (exit != 0) {
            throw GradleException("go build agentd failed (exit $exit):\n$log")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        outBin.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        runtimeDir.resolve("icode-agentd.sha256").writeText(sha256)
    }

    private fun resolveGo(): String {
        val explicit = goBinOverride.orNull?.trim().orEmpty()
        if (explicit.isNotEmpty()) {
            val file = File(explicit)
            if (file.isFile && file.canExecute()) return file.absolutePath
            throw GradleException("Configured goBin/GO_BIN is not executable: $explicit")
        }
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparator).orEmpty()
        val candidates = pathDirs.map { File(it, "go") } + listOf(
            File(System.getProperty("user.home"), ".local/go/bin/go"),
            File("/usr/local/go/bin/go"),
        )
        return candidates.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
            ?: throw GradleException("Go toolchain not found. Install Go (matching agentd/go.mod) or pass -PgoBin=/path/to/go.")
    }
}

androidComponents {
    beforeVariants { variant ->
        if (variant.buildType == "release") {
            variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
        }
    }
    val buildAgentd = tasks.register<BuildAgentd>("buildAgentd") {
        moduleDir.set(rootProject.layout.projectDirectory.dir("agentd"))
        sources.from(rootProject.fileTree("agentd") { include("**/*.go", "go.mod", "go.sum") })
        goBinOverride.set(providers.gradleProperty("goBin").orElse(providers.environmentVariable("GO_BIN")))
        output.set(layout.buildDirectory.dir("generated/agentdAssets"))
    }
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::titlecase)
        val fileTypes = tasks.register<GenerateCatalogFileTypes>("generate${name}CatalogFileTypes") {
            catalog.set(layout.projectDirectory.file("src/main/assets/textmate/catalog.json"))
        }
        variant.sources.java?.addGeneratedSourceDirectory(fileTypes, GenerateCatalogFileTypes::output)
        variant.sources.assets?.addGeneratedSourceDirectory(buildAgentd, BuildAgentd::output)
        val check = tasks.register<CheckPageAlignment>("check${name}PageAlignment") {
            nativeLibs.set(layout.buildDirectory.dir("intermediates/merged_native_libs/${variant.name}/merge${name}NativeLibs/out/lib"))
            abis.set(android.defaultConfig.ndk.abiFilters.toList())
            dependsOn("merge${name}NativeLibs")
        }
        tasks.matching { it.name == "package$name" }.configureEach { dependsOn(check) }
    }
}
