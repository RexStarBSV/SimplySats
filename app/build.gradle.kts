// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/** The ABI sets: debug builds carry all three; the universal sideload release has the phone ABIs, the emulator release x86_64. */
val releaseAbis = listOf("arm64-v8a", "armeabi-v7a")
val emulatorAbis = listOf("x86_64")

/**
 * The release key, from the gitignored `signing.properties` in the repository root or, when that file is absent, from the
 * environment: SIMPLYSATS_KEYSTORE, SIMPLYSATS_KEY_ALIAS, SIMPLYSATS_KEYSTORE_PASSWORD, SIMPLYSATS_KEY_PASSWORD. Nothing
 * supplied gives no signing (an unsigned APK); a partial set fails the build. Values are never printed.
 */
val releaseSigning: Map<String, String>? = run {
    val names = mapOf(
        "storeFile" to "SIMPLYSATS_KEYSTORE",
        "keyAlias" to "SIMPLYSATS_KEY_ALIAS",
        "storePassword" to "SIMPLYSATS_KEYSTORE_PASSWORD",
        "keyPassword" to "SIMPLYSATS_KEY_PASSWORD",
    )
    val file = rootProject.file("signing.properties")
    val given: Map<String, String> = if (file.isFile) {
        val props = Properties().apply { file.inputStream().use { load(it) } }
        names.keys.mapNotNull { k -> props.getProperty(k)?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
    } else {
        names.mapNotNull { (k, env) -> System.getenv(env)?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
    }
    when {
        given.isEmpty() && file.isFile -> throw GradleException("signing.properties exists but holds no signing values. Fill all four or delete the file.")
        given.isEmpty() -> null
        given.size == names.size -> {
            val keystore = rootProject.file(given.getValue("storeFile"))
            if (!keystore.isFile) throw GradleException("The release keystore file named in the signing values does not exist.")
            if (keystore.canonicalFile.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
                throw GradleException("The release keystore lies inside the repository folder. Keep it outside any clone (docs/reference/release-signing.md).")
            }
            given
        }
        else -> throw GradleException("Release signing is incomplete, missing: " + (names.keys - given.keys).joinToString() +
            ". Supply all four values or none (docs/reference/release-signing.md).")
    }
}

android {
    namespace = "io.github.rexstarbsv.simplysats"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.rexstarbsv.simplysats"
        minSdk = 24
        targetSdk = 34
        versionCode = 4
        versionName = "0.1.0-rc4"
        buildConfigField("boolean", "LEVEL3_ENABLED", "true")
    }

    signingConfigs {
        // Created only when the operator supplies a complete key (see releaseSigning below); nothing is created otherwise.
        releaseSigning?.let { k ->
            create("release") {
                storeFile = rootProject.file(k.getValue("storeFile"))
                keyAlias = k.getValue("keyAlias")
                storePassword = k.getValue("storePassword")
                keyPassword = k.getValue("keyPassword")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        // LEVEL3_ENABLED (defaultConfig) is the one level 3 switch: true for debug, false for release in this version.
        // Debug carries all three ABIs (the emulator needs x86_64); the release is one universal APK with the two phone ABIs.
        release {
            isMinifyEnabled = false
            buildConfigField("boolean", "LEVEL3_ENABLED", "false")
            ndk { abiFilters += releaseAbis }
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        // The x86_64 release for emulators only: the same code and key, its own APK, never the sideload file for phones.
        create("releaseEmulator") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            ndk { abiFilters.clear(); abiFilters += emulatorAbis }
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.biometric:biometric:1.1.0")
    // biometric 1.1.0 brings fragment 1.2.5, whose FragmentActivity refuses the request codes of activity 1.9 result launchers
    implementation("androidx.fragment:fragment:1.8.2")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // Pre-resolved (scanner), real dependencies of :app.
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.zxing:core:3.5.3")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    debugImplementation(project(":fixtures"))
    testImplementation(project(":fixtures"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:1.9.24")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:1.9.24")
}

val checkMergedManifest by tasks.registering {
    group = "verification"
    description = "The merged release manifest exports only the launcher activity."
    val merged = layout.buildDirectory.file("intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml")
    dependsOn("processReleaseMainManifest")
    doLast {
        val text = merged.get().asFile.readText()
        val exported = Regex("android:exported=\"true\"").findAll(text).count()
        if (exported != 1 || !text.contains("android:allowBackup=\"false\"")) {
            throw GradleException("Merged manifest must export exactly one component and disable backup")
        }
    }
}

/**
 * Every component of the merged release manifest is on this list, with the reason it stays. A new library that brings a
 * provider, an initializer, a service or a receiver fails the build until it is looked at: a start-up component can reach the
 * network before the user has gone online.
 */
val allowedComponents = mapOf(
    "activity" to setOf("io.github.rexstarbsv.simplysats.MainActivity"),
    // camera-core's holder of the Camera2 config class name: disabled, exported=false, runs nothing
    "service" to setOf("androidx.camera.core.impl.MetadataHolderService"),
    // the one start-up provider: it only starts the initializers below (EmojiCompat's is removed in the source manifest)
    "provider" to setOf("androidx.startup.InitializationProvider", "androidx.core.content.FileProvider"),   // the second hands one seal picture to the share sheet: its private cache folder only
    "receiver" to emptySet(),
)
val allowedInitializers = setOf(
    // lifecycle-process: registers the process lifecycle owner the activity and Compose observe; no I/O
    "androidx.lifecycle.ProcessLifecycleInitializer",
    // profileinstaller: puts the shipped baseline profile in place for the runtime; local files only, its receiver is removed
    "androidx.profileinstaller.ProfileInstallerInitializer",
)

/** The permissions of the merged release manifest, each with its reason; anything else fails the build. */
val allowedPermissions = setOf(
    "android.permission.INTERNET",                       // Tor and the servers, only after the user goes online
    "android.permission.ACCESS_NETWORK_STATE",           // whether the phone has any network, so "no network" is told from "Tor is blocked"; sends nothing
    "android.permission.CAMERA",                         // scanning QR codes
    "android.permission.HIDE_OVERLAY_WINDOWS",           // hides other apps' overlay windows while the app is in front (Android 12 and newer); a normal permission
    "android.permission.USE_BIOMETRIC",                  // the fingerprint unlock (biometric library)
    "android.permission.USE_FINGERPRINT",                // the same, on API 28 and older (biometric library)
    "io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",   // androidx.core's guard for unexported receivers
)

val checkManifestComponents by tasks.registering {
    group = "verification"
    description = "The merged release manifest has only the listed permissions, activities, services, providers, receivers and start-up initializers, and no application-level meta-data."
    val merged = layout.buildDirectory.file("intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml")
    dependsOn("processReleaseMainManifest")
    doLast {
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(merged.get().asFile)
        val ns = "http://schemas.android.com/apk/res/android"
        val problems = ArrayList<String>()
        val application = doc.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        for (kind in listOf("activity", "activity-alias", "service", "provider", "receiver")) {
            val found = application.getElementsByTagName(kind)
            for (i in 0 until found.length) {
                val e = found.item(i) as org.w3c.dom.Element
                val name = e.getAttributeNS(ns, "name")
                if (name !in allowedComponents[kind].orEmpty()) problems += "$kind $name is not on the allowlist"
                if (kind == "provider" && name == "androidx.startup.InitializationProvider") {
                    val data = e.getElementsByTagName("meta-data")
                    for (j in 0 until data.length) {
                        val m = data.item(j) as org.w3c.dom.Element
                        val initializer = m.getAttributeNS(ns, "name")
                        if (initializer !in allowedInitializers) problems += "start-up initializer $initializer is not on the allowlist"
                    }
                }
            }
        }
        // Package visibility: the two Tor Browser packages (the optional explorer link), and nothing else.
        val visible = ArrayList<String>()
        val queries = doc.getElementsByTagName("queries")
        for (i in 0 until queries.length) {
            val inside = (queries.item(i) as org.w3c.dom.Element).getElementsByTagName("*")
            for (j in 0 until inside.length) {
                val e = inside.item(j) as org.w3c.dom.Element
                visible += e.tagName + " " + e.getAttributeNS(ns, "name")
            }
        }
        if (visible.sorted() != listOf("package org.torproject.torbrowser", "package org.torproject.torbrowser_alpha")) problems += "<queries> must hold the two Tor Browser packages only, not $visible"
        for (tag in listOf("uses-permission", "uses-permission-sdk-23")) {
            val found = doc.getElementsByTagName(tag)
            for (i in 0 until found.length) {
                val name = (found.item(i) as org.w3c.dom.Element).getAttributeNS(ns, "name")
                if (name !in allowedPermissions) problems += "permission $name is not on the allowlist"
            }
        }
        val children = application.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is org.w3c.dom.Element && n.tagName == "meta-data") problems += "application-level meta-data ${n.getAttributeNS(ns, "name")} is not allowed"
        }
        if (problems.isNotEmpty()) throw GradleException("Merged release manifest: " + problems.joinToString("; "))
    }
}

val checkReleaseNoGallery by tasks.registering {
    group = "verification"
    description = "The release build has no gallery activity in its merged manifest or its compiled classes."
    val merged = layout.buildDirectory.file("intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml")
    val classes = layout.buildDirectory.dir("tmp/kotlin-classes/release")
    dependsOn("processReleaseMainManifest", "compileReleaseKotlin")
    doLast {
        if (merged.get().asFile.readText().contains("Gallery")) {
            throw GradleException("Release merged manifest must not mention the gallery")
        }
        val leaked = classes.get().asFile.walkTopDown().filter { it.isFile && it.name.contains("Gallery") }.toList()
        if (leaked.isNotEmpty()) throw GradleException("Release classes contain gallery code: $leaked")
    }
}

/** What only a debug build may carry: the external proxy classes and the name of the file that switches it on. */
val extSocksMarks = listOf("ExtSocks", "ext_socks").map { it.toByteArray(Charsets.US_ASCII) }

fun holdsExtSocksMark(bytes: ByteArray) = extSocksMarks.any { m -> (0..bytes.size - m.size).any { i -> m.indices.all { bytes[i + it] == m[it] } } }

val checkReleaseNoExtSocks by tasks.registering {
    group = "verification"
    description = "The release build has no external proxy code: no such class, no mention in the merged manifest, no class file holding its marks."
    val merged = layout.buildDirectory.file("intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml")
    val classes = layout.buildDirectory.dir("tmp/kotlin-classes/release")
    dependsOn("processReleaseMainManifest", "compileReleaseKotlin")
    doLast {
        if (holdsExtSocksMark(merged.get().asFile.readBytes())) throw GradleException("Release merged manifest must not mention the external proxy")
        val leaked = classes.get().asFile.walkTopDown().filter { it.isFile && (holdsExtSocksMark(it.name.toByteArray(Charsets.US_ASCII)) || holdsExtSocksMark(it.readBytes())) }.toList()
        if (leaked.isNotEmpty()) throw GradleException("Release classes carry external proxy code: $leaked")
    }
}

val checkReleaseNoFixtures by tasks.registering {
    group = "verification"
    description = "No Fake* or sample class is in the release runtime classpath or the compiled release classes."
    val classes = layout.buildDirectory.dir("tmp/kotlin-classes/release")
    val runtime = configurations.named("releaseRuntimeClasspath")
    dependsOn("compileReleaseKotlin")
    inputs.files(runtime)
    doLast {
        val fixture = Regex("(^|/)(Fake[A-Za-z0-9_$]*|SampleWordList)\\.class$")
        val leaked = ArrayList<String>()
        classes.get().asFile.walkTopDown().filter { it.isFile && fixture.containsMatchIn(it.name) }.forEach { leaked += it.path }
        for (f in runtime.get().files) {
            if (f.isFile && (f.extension == "jar")) {
                ZipFile(f).use { z -> z.entries().asSequence().filter { fixture.containsMatchIn(it.name) }.forEach { leaked += "${f.name}: ${it.name}" } }
            } else if (f.isDirectory) {
                f.walkTopDown().filter { it.isFile && fixture.containsMatchIn(it.name) }.forEach { leaked += it.path }
            }
        }
        if (leaked.isNotEmpty()) throw GradleException("Release build carries fixture classes: $leaked")
    }
}

tasks.named("check") { dependsOn(checkMergedManifest, checkManifestComponents, checkReleaseNoGallery, checkReleaseNoExtSocks, checkReleaseNoFixtures) }

if (file("src/main/jniLibs").exists()) {
    throw GradleException("app/src/main/jniLibs exists: the native libraries come only from tor-shim (build/tor-jniLibs). Remove that folder.")
}

val torAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val torLibName = "libsimplysats_tor.so"
/** The only native libraries an APK may carry per ABI: the Tor library and the camera library of CameraX. */
val allowedNativeLibs = setOf(torLibName, "libimage_processing_util_jni.so")
val torShimDir = rootProject.file("tor-shim")

/** The Rust compiler is pinned in tor-shim/rust-toolchain.toml. The NDK and cargo-ndk are pinned here and named in docs/reference/build-and-release.md. */
val torTriples = listOf("aarch64-linux-android", "armv7-linux-androideabi", "x86_64-linux-android")
val expectedNdk = "27.3.13750724"
val expectedCargoNdk = "4.1.2"

/**
 * Environment that must not reach a build or test child process: the signing values (no third-party build script, procedural
 * macro or test may see the release key) and the variables that change what cargo and the C compiler produce.
 */
val buildEnvironmentDropped = rootProject.extra["buildEnvironmentDropped"] as String

/** ELF machine numbers of the three ABIs, so a library built for another one is not accepted. */
val torAbiMachine = mapOf("arm64-v8a" to 183, "armeabi-v7a" to 40, "x86_64" to 62)

/** Source paths the compiler would write into the library, replaced by fixed ones so the bytes do not depend on where the build ran. */
fun cargoPathRemaps(): String {
    val home = System.getenv("CARGO_HOME") ?: File(System.getProperty("user.home"), ".cargo").path
    val remaps = linkedMapOf(home to "/cargo", torShimDir.path to "/tor-shim")
    val config = File(home, "config.toml")
    if (config.isFile) {
        Regex("directory\\s*=\\s*\"([^\"]+)\"").findAll(config.readText()).forEach { remaps[it.groupValues[1]] = "/vendor" }
    }
    return remaps.entries.joinToString(" ") { "--remap-path-prefix=${it.key}=${it.value}" }
}

val signingInputsPresent = rootProject.extra["signingInputsPresent"] as Boolean

@Suppress("UNCHECKED_CAST")
val signingHistoryHeld = rootProject.extra["signingHistoryHeld"] as Lazy<Boolean>

fun signingGuardMessage(task: String) = "$task runs third-party code and must not run while signing.properties or a SIMPLYSATS_ signing variable is present, " +
    "or while the Gradle execution history of an earlier signing pass is in .gradle " +
    "(pass 1 has no key; in pass 2 this task must be up to date: if it is not, remove the key, delete .gradle and app/build, and run pass 1 again). docs/reference/release-signing.md"

/** The only variables the cargo build process starts with: every other one could change what cargo or the C compiler produce. */
val cargoEnvironmentKept = "PATH|HOME|USER|LOGNAME|CARGO_HOME|RUSTUP_HOME|ANDROID_NDK_HOME|ANDROID_NDK_ROOT|ANDROID_HOME|ANDROID_SDK_ROOT|JAVA_HOME|TMPDIR|TMP|TEMP|LANG|LC_ALL"

abstract class BuildTorShim @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val toolchain: RegularFileProperty
    @get:Internal abstract val keepEnv: Property<String>
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val remaps: Property<String>
    @get:Internal abstract val shimDir: DirectoryProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @get:Internal abstract val refusal: Property<String>

    @TaskAction
    fun build() {
        refusal.get().takeIf { it.isNotEmpty() }?.let { throw GradleException(it) }
        val out = outDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val args = mutableListOf("ndk")
        abis.get().forEach { args += listOf("-t", it) }
        args += listOf("-P", "24", "-o", out.path, "build", "--offline", "--locked", "--release")
        val keep = Regex(keepEnv.get())
        exec.exec {
            workingDir = shimDir.get().asFile
            environment.keys.retainAll { keep.matches(it) }
            environment("RUSTUP_AUTO_INSTALL", "0")
            environment("RUSTFLAGS", remaps.get())
            environment("CARGO_INCREMENTAL", "0")
            commandLine(listOf("cargo") + args)
        }
    }
}

/** Refuses a build with another Rust, NDK or cargo-ndk than the pinned ones, or without the Android targets, and records the versions. */
abstract class CheckTorToolchain @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val shimDir: DirectoryProperty
    @get:Input abstract val triples: ListProperty<String>
    @get:Input abstract val ndk: Property<String>
    @get:Input abstract val cargoNdk: Property<String>
    @get:Input abstract val dropEnv: Property<String>
    @get:Input abstract val buildTools: Property<String>
    @get:Input abstract val gradleVersion: Property<String>
    @get:Input abstract val jvm: Property<String>
    @get:OutputFile abstract val report: RegularFileProperty
    /** Not empty while a signing input is present: the task then runs no tool at all (see check). */
    @get:Internal abstract val refusal: Property<String>

    init { outputs.upToDateWhen { false } }

    private fun run(vararg cmd: String): String = runAll(*cmd).trim().lines().firstOrNull().orEmpty()

    private fun runAll(vararg cmd: String): String {
        val out = ByteArrayOutputStream()
        val drop = Regex(dropEnv.get())
        exec.exec {
            workingDir = shimDir.get().asFile
            environment.keys.removeAll { drop.matches(it) }
            environment("RUSTUP_AUTO_INSTALL", "0")
            commandLine(*cmd)
            standardOutput = out
            errorOutput = ByteArrayOutputStream()
            isIgnoreExitValue = true
        }
        return out.toString()
    }

    /** "vendored (Cargo.lock sha256 ...)" when $CARGO_HOME/config.toml replaces crates-io with an existing directory source, else null. */
    private fun vendoredCrates(shim: File): String? {
        val home = System.getenv("CARGO_HOME") ?: File(System.getProperty("user.home"), ".cargo").path
        val config = File(home, "config.toml").takeIf { it.isFile }?.readText() ?: return null
        val replacement = Regex("\\[source\\.crates-io\\][^\\[]*?replace-with\\s*=\\s*\"([^\"]+)\"").find(config)?.groupValues?.get(1) ?: return null
        val section = Regex("\\[source\\.${Regex.escape(replacement)}\\]([^\\[]*)").find(config)?.groupValues?.get(1) ?: return null
        val dir = Regex("directory\\s*=\\s*\"([^\"]+)\"").find(section)?.groupValues?.get(1) ?: return null
        if (!File(dir).isDirectory) return null
        val lock = MessageDigest.getInstance("SHA-256").digest(File(shim, "Cargo.lock").readBytes()).joinToString("") { "%02x".format(it) }
        return "vendored (Cargo.lock sha256 $lock)"
    }

    private fun ndkRevision(): String? {
        val home = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
            ?: (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))?.let { sdk ->
                File(sdk, "ndk").listFiles { f -> f.isDirectory }?.maxByOrNull { f -> f.name.split('.').map { it.toIntOrNull() ?: 0 }.fold(0L) { a, n -> a * 1000 + n } }?.path
            } ?: return null
        val props = File(home, "source.properties").takeIf { it.isFile } ?: return null
        return Regex("^Pkg\\.Revision\\s*=\\s*(\\S+)", RegexOption.MULTILINE).find(props.readText())?.groupValues?.get(1)
    }

    @TaskAction
    fun check() {
        // Pass 2: nothing is started. A rustup proxy or cargo-ndk would run as the user with the key in reach. The pass 1 report stays as it is.
        if (refusal.get().isNotEmpty()) return
        val problems = mutableListOf<String>()
        val channel = Regex("channel\\s*=\\s*\"([^\"]+)\"").find(File(shimDir.get().asFile, "rust-toolchain.toml").readText())?.groupValues?.get(1)
            ?: throw GradleException("tor-shim/rust-toolchain.toml names no channel")
        val rustc = run("rustc", "--version")
        if (!rustc.startsWith("rustc $channel ")) problems += "rustc here is '$rustc', tor-shim/rust-toolchain.toml says $channel"
        val sysroot = run("rustc", "--print", "sysroot")
        for (t in triples.get()) if (!File(sysroot, "lib/rustlib/$t/lib").isDirectory) problems += "the Rust target $t is not installed (rustup target add $t)"
        val cargoNdkVersion = run("cargo", "ndk", "--version")
        if (!cargoNdkVersion.endsWith(" ${cargoNdk.get()}")) problems += "cargo-ndk here is '$cargoNdkVersion', the build needs ${cargoNdk.get()}"
        val rev = ndkRevision()
        if (rev != ndk.get()) problems += "the Android NDK here is ${rev ?: "not found"}, the build needs ${ndk.get()} (ANDROID_NDK_HOME)"
        val crates = vendoredCrates(shimDir.get().asFile)
        if (crates == null) problems += "the crates are not supplied the one release way: a vendored directory from `cargo vendor --locked <dir>` (run in tor-shim/), set as the source replacement of crates-io in \$CARGO_HOME/config.toml " +
            "(docs/reference/build-and-release.md). A registry cache gives different library bytes"
        if (problems.isNotEmpty()) throw GradleException("The native toolchain is not the pinned one:\n" + problems.joinToString("\n"))
        val rustcFull = runAll("rustc", "-vV").lines().filter { it.startsWith("commit-hash:") || it.startsWith("host:") }.joinToString(" ") { it.trim() }
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText("$rustc ($rustcFull)\n$cargoNdkVersion\nndk $rev\ncrates: $crates\ngradle ${gradleVersion.get()}\njava ${jvm.get()} (runs Gradle)\nandroid build-tools ${buildTools.get()}\n")
        }
    }
}

abstract class CheckTorLibs : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val libsDir: DirectoryProperty
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val machines: MapProperty<String, Int>
    @get:Input abstract val libName: Property<String>
    @get:OutputFile abstract val stamp: RegularFileProperty

    @TaskAction
    fun check() {
        val problems = mutableListOf<String>()
        for (abi in abis.get()) {
            val f = File(libsDir.get().asFile, "$abi/${libName.get()}")
            if (!f.isFile || f.length() < 1024) { problems += "$abi: ${libName.get()} is missing"; continue }
            val bytes = f.readBytes()
            val machine = (bytes[18].toInt() and 0xff) or ((bytes[19].toInt() and 0xff) shl 8)
            if (bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() || bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()) {
                problems += "$abi: not an ELF file"
            } else if (machine != machines.get().getValue(abi)) {
                problems += "$abi: built for another processor (machine $machine)"
            }
            if (!String(bytes, Charsets.ISO_8859_1).contains("Java_io_github_rexstarbsv_simplysats_app_TorNative_nativeStart")) {
                problems += "$abi: the JNI entry points are missing"
            }
        }
        if (problems.isNotEmpty()) throw GradleException("The Tor library is not complete:\n" + problems.joinToString("\n"))
        stamp.get().asFile.apply { parentFile.mkdirs(); writeText("ok\n") }
    }
}

val checkTorToolchain by tasks.registering(CheckTorToolchain::class) {
    group = "verification"
    description = "The Rust compiler, its Android targets, the NDK and cargo-ndk are the pinned versions."
    shimDir.set(torShimDir)
    triples.set(torTriples)
    ndk.set(expectedNdk)
    cargoNdk.set(expectedCargoNdk)
    dropEnv.set(buildEnvironmentDropped)
    buildTools.set(provider { android.buildToolsVersion })
    gradleVersion.set(gradle.gradleVersion)
    jvm.set(System.getProperty("java.runtime.version") + " " + System.getProperty("java.vm.name"))
    report.set(layout.buildDirectory.file("tor-toolchain.txt"))
    refusal.set(provider { if (signingInputsPresent || signingHistoryHeld.value) signingGuardMessage(":app:checkTorToolchain") else "" })
}

val buildTorShim by tasks.registering(BuildTorShim::class) {
    group = "build"
    description = "Builds tor-shim for every ABI with cargo-ndk, offline and locked, into build/tor-jniLibs."
    sources.from(fileTree(torShimDir) { include("Cargo.toml", "Cargo.lock", "src/**") })
    abis.set(torAbis)
    remaps.set(provider { cargoPathRemaps() })
    toolchain.set(checkTorToolchain.flatMap { it.report })
    keepEnv.set(cargoEnvironmentKept)
    shimDir.set(torShimDir)
    refusal.set(provider { if (signingInputsPresent || signingHistoryHeld.value) signingGuardMessage(":app:buildTorShim") else "" })
    outDir.set(layout.buildDirectory.dir("tor-jniLibs"))
}

val checkTorLibs by tasks.registering(CheckTorLibs::class) {
    group = "verification"
    description = "Fails if libsimplysats_tor.so is missing, or wrong, for any ABI."
    libsDir.set(buildTorShim.flatMap { it.outDir })
    abis.set(torAbis)
    machines.set(torAbiMachine)
    libName.set(torLibName)
    stamp.set(layout.buildDirectory.file("tor-jniLibs.checked"))
}

val cargoTestTorShim by tasks.registering(Exec::class) {
    group = "verification"
    description = "Runs the tor-shim unit tests on the host target, offline and locked."
    val stamp = layout.buildDirectory.file("tor-shim-tests.ok")
    inputs.files(fileTree(torShimDir) { include("Cargo.toml", "Cargo.lock", "src/**") })
    outputs.file(stamp)
    workingDir = torShimDir
    dependsOn(checkTorToolchain)
    doFirst { if (signingInputsPresent || signingHistoryHeld.value) throw GradleException(signingGuardMessage(path)) }
    environment.keys.removeAll { Regex(buildEnvironmentDropped).matches(it) }
    environment("RUSTUP_AUTO_INSTALL", "0")
    commandLine("cargo", "test", "--offline", "--locked")
    doLast { stamp.get().asFile.apply { parentFile.mkdirs(); writeText("ok\n") } }
}

/** The APK each variant writes in this build (variant name to file), filled in below; stale files from earlier builds are not in it. */
val builtApks = linkedMapOf<String, File>()
val legalAssets = listOf("LICENSE", "NOTICE", "THIRD-PARTY-NOTICES")

val checkApkTorLibs by tasks.registering {
    group = "verification"
    description = "Every APK this build produced carries libsimplysats_tor.so for exactly its ABIs (all three for debug, the two phone ABIs for release) and the licence files."
    doLast {
        val apks = builtApks.filterKeys { gradle.taskGraph.hasTask(":app:assemble" + it.replaceFirstChar { c -> c.uppercase() }) }
        if (apks.isEmpty()) throw GradleException("No APK was built by this run")
        val problems = mutableListOf<String>()
        for ((variant, apk) in apks) {
            if (!apk.isFile) { problems += "${apk.name}: the $variant build did not write it"; continue }
            if (variant != "debug") {
                ZipFile(apk).use { z ->
                    for (e in z.entries().asSequence().filter { it.name.endsWith(".dex") }) {
                        if (holdsExtSocksMark(z.getInputStream(e).use { it.readBytes() })) problems += "${apk.name}: ${e.name} carries external proxy code"
                    }
                }
            }
            val want = when (variant) { "release" -> releaseAbis; "releaseEmulator" -> emulatorAbis; else -> torAbis }
            ZipFile(apk).use { z ->
                for (abi in torAbis) {
                    val e = z.getEntry("lib/$abi/$torLibName")
                    if (abi in want && (e == null || e.size < 1024)) problems += "${apk.name}: lib/$abi/$torLibName is missing"
                    if (abi !in want && z.entries().asSequence().any { it.name.startsWith("lib/$abi/") }) problems += "${apk.name}: carries lib/$abi/"
                }
                for (e in z.entries().asSequence().filter { it.name.startsWith("lib/") && !it.isDirectory }) {
                    val parts = e.name.split('/')
                    if (parts.size != 3 || parts[2] !in allowedNativeLibs) problems += "${apk.name}: carries ${e.name}, which is not an expected native library"
                }
                for (name in legalAssets) {
                    val e = z.getEntry("assets/legal/$name")
                    if (e == null || e.size < 100) problems += "${apk.name}: assets/legal/$name is missing"
                    else if (!z.getInputStream(e).use { it.readBytes() }.contentEquals(rootProject.file(name).readBytes())) problems += "${apk.name}: assets/legal/$name is not the file in the repository"
                }
                for (name in listOf("AGE-LICENSE.txt", "GO-LICENSES.txt")) {
                    if (z.getEntry("assets/decrypt/$name") == null) problems += "${apk.name}: assets/decrypt/$name is missing"
                }
            }
        }
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

/** Packs the licence files of the repository root into the app as assets/legal/, where More > About and licences reads them. */
abstract class PackLegalFiles : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val dir = outDir.get().asFile.resolve("legal")
        dir.deleteRecursively()
        dir.mkdirs()
        for (f in files.files) f.copyTo(dir.resolve(f.name))
    }
}

val packLegalFiles by tasks.registering(PackLegalFiles::class) {
    description = "Copies LICENSE, NOTICE and THIRD-PARTY-NOTICES into the app's assets."
    files.from(legalAssets.map { rootProject.file(it) })
    outDir.set(layout.buildDirectory.dir("generated/legal-assets"))
}

android.applicationVariants.all {
    val base = when (buildType.name) { "release" -> "simplysats-universal"; "releaseEmulator" -> "simplysats-emulator-x86_64"; else -> null }
    if (base != null) outputs.all {
        (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = if (releaseSigning != null) "$base.apk" else "$base-unsigned.apk"
    }
    val variantName = name
    outputs.all { builtApks[variantName] = (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFile }
}

androidComponents {
    onVariants { v ->
        v.sources.jniLibs?.addGeneratedSourceDirectory(buildTorShim, BuildTorShim::outDir)
        v.sources.assets?.addGeneratedSourceDirectory(packLegalFiles, PackLegalFiles::outDir)
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkTorLibs) }
tasks.matching { it.name == "assembleDebug" || it.name == "assembleRelease" || it.name == "assembleReleaseEmulator" }.configureEach { finalizedBy(checkApkTorLibs) }
tasks.named("check") { dependsOn(cargoTestTorShim, checkTorLibs) }


abstract class BuildInfoTask : DefaultTask() {
    @get:Input abstract val commit: Property<String>
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @TaskAction
    fun write() {
        val d = outDir.get().asFile.resolve("values")
        d.mkdirs()
        d.resolve("build_info.xml").writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n" +
                "    <string name=\"source_commit\" translatable=\"false\">${commit.get()}</string>\n</resources>\n",
        )
    }
}

val sourceCommit = providers.exec {
    commandLine("git", "rev-parse", "HEAD")
    workingDir = rootDir
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }

androidComponents {
    onVariants { v ->
        val t = tasks.register<BuildInfoTask>("generate${v.name.replaceFirstChar { it.uppercase() }}BuildInfo") {
            commit.set(sourceCommit)
        }
        v.sources.res?.addGeneratedSourceDirectory(t, BuildInfoTask::outDir)
    }
}

/** Every activity result launcher (camera permission, file pickers) crashes on a fragment library older than 1.3. */
val checkFragmentVersion by tasks.registering {
    val resolved = configurations.named("releaseRuntimeClasspath").map { c ->
        c.incoming.resolutionResult.allComponents.mapNotNull { (it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier) }
            .filter { it.group == "androidx.fragment" && it.module == "fragment" }.map { it.version }
    }
    doLast {
        val versions = resolved.get()
        val ok = versions.isNotEmpty() && versions.all { v ->
            val (maj, min) = v.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }.let { it[0] to it.getOrElse(1) { 0 } }
            maj > 1 || (maj == 1 && min >= 3)
        }
        if (!ok) throw GradleException("androidx.fragment must be 1.3 or newer on the release classpath, found $versions")
    }
}
tasks.named("check") { dependsOn(checkFragmentVersion) }
