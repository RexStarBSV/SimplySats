// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    base
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("org.jetbrains.kotlin.jvm") version "1.9.24" apply false
}

val repoRoot: File = rootDir

fun sourceFiles(): List<File> {
    val skip = setOf("build", ".gradle", ".git", ".idea")
    return repoRoot.walkTopDown()
        .onEnter { it.name !in skip }
        .filter { it.isFile }
        .filter { f ->
            val rel = f.relativeTo(repoRoot).invariantSeparatorsPath
            val ext = f.extension
            (ext == "kt" || ext == "kts" || ext == "xml") &&
                (rel.contains("/src/") || !rel.contains("/")  || rel.endsWith(".gradle.kts"))
        }
        .toList()
}

val checkHeaders by tasks.registering {
    group = "verification"
    description = "Every .kt, .kts and .xml source file carries the MIT header."
    doLast {
        val exceptions = File(repoRoot, "gradle/third-party-files.txt").readLines()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
        val bad = sourceFiles().filter { f ->
            val rel = f.relativeTo(repoRoot).invariantSeparatorsPath
            if (rel in exceptions) return@filter false
            val head = f.useLines { it.take(4).joinToString("\n") }
            !(head.contains("SimplySats contributors") && head.contains("MIT"))
        }.map { it.relativeTo(repoRoot).invariantSeparatorsPath }
        if (bad.isNotEmpty()) throw GradleException("Missing MIT header:\n" + bad.joinToString("\n"))
    }
}

/**
 * Paths of a developer machine do not belong in published text. Matched without regard to case, written with a bracket so
 * this file does not match itself. The process words and names are in the private list (SIMPLYSATS_FORBIDDEN_NAMES, one
 * regular expression per line) and are checked too when that variable names a file.
 */
val developerPaths = Regex("/run/medi[a]/|/hom[e]/|scratc[h]/", RegexOption.IGNORE_CASE)

fun privatePatterns(file: File): List<Regex> =
    file.readLines().map { it.removePrefix("\uFEFF").trim() }.filter { it.isNotEmpty() }.map { Regex(it, RegexOption.IGNORE_CASE) }

/** "file:line" for each line of each text file in [rels] that matches [developerPaths] or one of [extra]. Binary files are skipped. */
fun developerTraceHits(root: File, rels: List<String>, extra: List<Regex> = emptyList()): List<String> {
    require(rels.isNotEmpty()) { "no files to check" }
    val hits = mutableListOf<String>()
    for (rel in rels) {
        val file = File(root, rel)
        if (!file.isFile) continue
        val bytes = file.readBytes()
        if (bytes.take(8000).any { it == 0.toByte() }) continue
        bytes.toString(Charsets.UTF_8).lineSequence().forEachIndexed { n, line ->
            if (developerPaths.containsMatchIn(line) || extra.any { it.containsMatchIn(line) }) hits += "$rel:${n + 1}"
        }
    }
    return hits
}

fun trackedFiles(): List<String> {
    val proc = ProcessBuilder("git", "ls-files", "-z").directory(repoRoot).redirectErrorStream(false).start()
    val tracked = proc.inputStream.readBytes().toString(Charsets.UTF_8).split('\u0000').filter { it.isNotEmpty() }
    val code = proc.waitFor()
    if (code != 0 || tracked.isEmpty()) throw GradleException("git ls-files failed or listed nothing (exit $code): the tracked files cannot be checked")
    return tracked
}

val checkNoDeveloperTraces by tasks.registering {
    group = "verification"
    description = "No tracked text file holds the path of a developer machine or a match of the private list."
    doLast {
        val names = System.getenv("SIMPLYSATS_FORBIDDEN_NAMES")?.takeIf { it.isNotEmpty() }?.let { File(it) }
        if (names != null && !names.isFile) throw GradleException("SIMPLYSATS_FORBIDDEN_NAMES does not name a file")
        val extra = names?.let { privatePatterns(it) } ?: emptyList()
        if (names != null && extra.isEmpty()) throw GradleException("SIMPLYSATS_FORBIDDEN_NAMES names an empty file: the private list must hold at least one entry")
        if (names == null) logger.warn("SimplySats: SIMPLYSATS_FORBIDDEN_NAMES is not set, so only developer paths were checked (publish-snapshot.sh needs the private list)")
        val hits = developerTraceHits(repoRoot, trackedFiles(), extra)
        if (hits.isNotEmpty()) throw GradleException("Developer traces found in:\n" + hits.joinToString("\n"))
    }
}

val checkSigningHistorySelfTest by tasks.registering {
    group = "verification"
    description = "The signing-history guard ignores an ordinary debug build, refuses a release pass, and fails closed on a format it cannot read."
    doLast {
        // Gradle writes non-printable length bytes around the name; the fixture uses them too, or the
        // name would parse with the separator attached.
        // The fixture carries the SAME framing the real file does, 0x03 0x86 before the name and
        // 0xc2 0x01 after. A tidier fixture passed while the real history still refused.
        fun hist(vararg names: String) = names.joinToString("") {
            "signingConfigData.keyPasswordHash\u0003\u0086deadbeef\u00c2\u0001signingConfigData.name\u0003\u0086" + it + "\u00c2\u0001"
        }
        check(!releaseSigningInHistory("nothing of interest here")) { "no hash is not a signing pass" }
        check(!releaseSigningInHistory(hist("debug"))) { "an ordinary debug build must not trip the guard" }
        check(!releaseSigningInHistory(hist("debug", "debug"))) { "two debug builds must not trip it either" }
        check(releaseSigningInHistory(hist("release"))) { "a release pass must trip it" }
        check(releaseSigningInHistory(hist("debug", "release"))) { "a release pass beside a debug one must trip it" }
        check(releaseSigningInHistory(hist("releaseEmulator"))) { "the emulator release config must trip it" }
        check(releaseSigningInHistory("PasswordHash with no config name at all")) { "an unreadable format must fail closed" }
        logger.lifecycle("signing-history guard: debug ignored, release refused, unknown format refused")
    }
}

val checkNoDeveloperTracesSelfTest by tasks.registering {
    group = "verification"
    description = "The developer-path check finds each pattern in any letter case, a private-list match in any case, ignores clean text and binary files, and refuses an empty file list."
    doLast {
        val dir = layout.buildDirectory.dir("developer-traces-selftest").get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        val bad = listOf("/run/" + "media/x", "/RUN/" + "Media/x", "/ho" + "me/x", "/HO" + "ME/x", "scrat" + "ch/x", "SCRAT" + "CH/x")
        File(dir, "clean.txt").writeText("nothing here\nhome directory, scratch buffer, delta\n")
        bad.forEachIndexed { i, text -> File(dir, "bad$i.txt").writeText("ok\n$text\n") }
        File(dir, "word.txt").writeText("ok\nsome ZzWordzz here\n")
        File(dir, "binary.bin").writeBytes(byteArrayOf(0) + bad[0].toByteArray())
        val list = File(dir, "list.txt").apply { writeText("\uFEFF\\bzzwordzz\\b\n\n") }
        val rels = listOf("clean.txt", "binary.bin", "word.txt") + bad.indices.map { "bad$it.txt" }
        val hits = developerTraceHits(dir, rels, privatePatterns(list))
        check(hits.toSet() == (bad.indices.map { "bad$it.txt:2" } + "word.txt:2").toSet()) { "self test: $hits" }
        check(developerTraceHits(dir, rels).toSet() == bad.indices.map { "bad$it.txt:2" }.toSet()) { "self test without the list: $hits" }
        check(runCatching { developerTraceHits(dir, emptyList()) }.isFailure) { "an empty file list must fail" }
        dir.deleteRecursively()
    }
}

val allowedLicences = listOf(
    "Apache-2.0" to listOf("apache license, version 2.0", "apache software license, version 2.0", "apache-2.0", "apache.org/licenses/license-2.0"),
    "MIT" to listOf("mit license", "mit licence", "the mit license", "opensource.org/licenses/mit", "opensource.org/license/mit"),
    "BSD-2-Clause" to listOf("bsd-2-clause", "bsd 2-clause", "simplified bsd", "opensource.org/licenses/bsd-2-clause"),
    "BSD-3-Clause" to listOf("bsd-3-clause", "bsd 3-clause", "new bsd license", "bsd license", "opensource.org/licenses/bsd-3-clause"),
    "Bouncy Castle Licence" to listOf("bouncy castle licence", "bouncy castle license", "bouncycastle.org/licence"),
    "GPL-2.0 with Classpath Exception" to listOf("general public license, version 2, with the classpath exception", "gpl-2.0-with-classpath-exception"),
)

/** A licence that is allowed only for the artifacts named here (group:artifact). */
val allowedOnlyFor = mapOf("GPL-2.0 with Classpath Exception" to setOf("com.android.tools:desugar_jdk_libs"))

/** An artifact that is shipped must be named in NOTICE and in THIRD-PARTY-NOTICES under this word. */
val noticeWords = mapOf(
    "com.android.tools:desugar_jdk_libs" to "desugar_jdk_libs",
    "androidx.camera:camera-core" to "libyuv",
)

fun classify(name: String, url: String): String? {
    val n = name.lowercase()
    val u = url.lowercase()
    return allowedLicences.firstOrNull { (_, keys) -> keys.any { n.contains(it) || u.contains(it) } }?.first
}

fun child(e: Element, tag: String): Element? {
    val list = e.childNodes
    for (i in 0 until list.length) {
        val c = list.item(i)
        if (c is Element && c.tagName == tag) return c
    }
    return null
}

fun text(e: Element?, tag: String): String = e?.let { child(it, tag)?.textContent?.trim() } ?: ""

val checkLicences by tasks.registering {
    group = "verification"
    description = "Every shipped dependency has a licence on the allowed list."
    doLast {
        val configs = listOf(
            project(":core").configurations.getByName("runtimeClasspath"),
            project(":app").configurations.getByName("releaseRuntimeClasspath"),
            project(":app").configurations.getByName("coreLibraryDesugaring"),
        )
        val ids = linkedSetOf<ModuleComponentIdentifier>()
        for (c in configs) {
            c.incoming.resolutionResult.allComponents.forEach { r ->
                val id = r.id
                if (id is ModuleComponentIdentifier) ids += id
            }
        }
        val pomCache = HashMap<String, Element?>()
        fun pomFor(id: ModuleComponentIdentifier): Element? = pomCache.getOrPut(id.toString()) {
            val result = dependencies.createArtifactResolutionQuery()
                .forComponents(id)
                .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
                .execute()
            val file = result.resolvedComponents.firstOrNull()
                ?.getArtifacts(MavenPomArtifact::class.java)
                ?.filterIsInstance<org.gradle.api.artifacts.result.ResolvedArtifactResult>()
                ?.firstOrNull()?.file
            file?.let { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement }
        }
        fun licencesOf(id: ModuleComponentIdentifier, depth: Int = 0): List<Pair<String, String>> {
            val pom = pomFor(id) ?: return emptyList()
            val lic = child(pom, "licenses")
            if (lic != null) {
                val out = mutableListOf<Pair<String, String>>()
                for (i in 0 until lic.childNodes.length) {
                    val n = lic.childNodes.item(i)
                    if (n is Element && n.tagName == "license") out += text(n, "name") to text(n, "url")
                }
                if (out.isNotEmpty()) return out
            }
            val parent = child(pom, "parent")
            if (parent != null && depth < 5) {
                val pid = object : org.gradle.api.artifacts.ModuleIdentifier {
                    override fun getGroup() = text(parent, "groupId")
                    override fun getName() = text(parent, "artifactId")
                }
                val pidComponent = object : ModuleComponentIdentifier {
                    override fun getDisplayName() = "${pid.group}:${pid.name}:${text(parent, "version")}"
                    override fun getGroup() = pid.group
                    override fun getModule() = pid.name
                    override fun getVersion() = text(parent, "version")
                    override fun getModuleIdentifier() = pid
                }
                return licencesOf(pidComponent, depth + 1)
            }
            return emptyList()
        }
        val report = StringBuilder()
        val problems = mutableListOf<String>()
        val mapped = File(repoRoot, "gradle/licences.txt").readLines()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line -> line.split(Regex("\\s+"), limit = 2).let { it[0] to it.getOrElse(1) { "" } } }
        fun fromMap(id: ModuleComponentIdentifier): String? {
            val key = "${id.group}:${id.module}"
            val hit = mapped.firstOrNull { (p, _) ->
                p == key || p == id.group || (p.endsWith(".*") && id.group.startsWith(p.removeSuffix("*")))
            }
            return hit?.second?.let { classify(it, "") }
        }
        // Exact group:artifact:version pins for artifacts whose POM is not in the offline cache, with the licence a
        // person read in the published POM. Anything not pinned here and without a cached POM still fails.
        val attested = File(repoRoot, "gradle/licences-attested.txt").takeIf { it.isFile }?.readLines().orEmpty()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { line -> line.split(Regex("\\s+"), limit = 2).let { it[0] to it.getOrElse(1) { "" } } }
        for (id in ids.sortedBy { it.toString() }) {
            if (pomFor(id) == null) {
                val pinned = attested["${id.group}:${id.module}:${id.version}"]?.let { classify(it, "") }
                if (pinned == null) {
                    problems += "$id: POM missing from the dependency cache"
                } else {
                    val only = allowedOnlyFor[pinned]
                    if (only != null && "${id.group}:${id.module}" !in only) problems += "$id: $pinned is not allowed for this artifact"
                    report.append("${id.group}:${id.module}:${id.version}\t$pinned\tattested\n")
                }
                continue
            }
            val lics = licencesOf(id)
            val source: String
            val kinds: List<String?>
            if (lics.isNotEmpty()) {
                source = "pom"
                kinds = lics.map { classify(it.first, it.second) }
                if (kinds.none { it != null }) problems += "$id: ${lics.joinToString { it.first + " " + it.second }}"
                for (k in kinds.filterNotNull()) {
                    val only = allowedOnlyFor[k]
                    if (only != null && "${id.group}:${id.module}" !in only) problems += "$id: $k is not allowed for this artifact"
                }
            } else {
                source = "map"
                kinds = listOf(fromMap(id))
                if (kinds.single() == null) problems += "$id: no licence in POM and none in gradle/licences.txt"
            }
            report.append("${id.group}:${id.module}:${id.version}\t${kinds.filterNotNull().distinct().joinToString("/")}\t$source\n")
        }
        val out = layout.buildDirectory.file("reports/licences.tsv").get().asFile
        out.parentFile.mkdirs()
        out.writeText(report.toString())
        if (problems.isNotEmpty()) throw GradleException("Disallowed or unknown licences:\n" + problems.joinToString("\n"))

        val notice = File(repoRoot, "NOTICE").readText()
        val inkanLicence = File(repoRoot, "inkan/LICENSE").readText()
        if (!inkanLicence.contains("Apache License") || !inkanLicence.contains("Version 2.0") ||
            !File(repoRoot, "inkan/NOTICE").isFile || !notice.contains("Inkan Standard")
        ) {
            throw GradleException(":inkan must carry its Apache-2.0 LICENSE and NOTICE and be named in NOTICE")
        }
        val missing = ids.map { if (it.group.startsWith("androidx.")) "androidx" else it.group }.distinct()
            .filter { !notice.contains(it) }
        if (missing.isNotEmpty()) throw GradleException("NOTICE does not mention: " + missing.joinToString())
        val thirdParty = File(repoRoot, "THIRD-PARTY-NOTICES").takeIf { it.isFile }?.readText().orEmpty()
        val unnamed = ids.map { "${it.group}:${it.module}" }.distinct().mapNotNull { key -> noticeWords[key]?.let { key to it } }
            .filter { (_, word) -> !notice.contains(word) || !thirdParty.contains(word) }
        if (unnamed.isNotEmpty()) throw GradleException("NOTICE and THIRD-PARTY-NOTICES must both name: " + unnamed.joinToString { it.second })
    }
}

data class Pin(val group: String, val name: String, val version: String, val file: String, val sha: String)

fun sha256(f: File): String {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    f.inputStream().use { s ->
        val buf = ByteArray(65536)
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

// A configuration that cannot be resolved is a FAILURE, not a line in the log. Gradle refuses a resolve
// whose artifact does not match the metadata, so catching that error and logging it at info level
// hides exactly what this gate is for: with the catch in place, corrupting one pin made the artifact
// vanish from the comparison and checkChecksums still passed. Found 2026-12-14 while porting this task
// to another app, by corrupting a bcprov pin and watching the gate stay green.
class Unresolvable(val where: String, val why: String)

fun resolvedPins(problems: MutableList<Unresolvable>): Set<Pin> {
    val out = linkedSetOf<Pin>()
    for (p in listOf(project(":core"), project(":app"))) {
        for (c in p.configurations.toList()) {
            if (!c.isCanBeResolved) continue
            try {
                c.incoming.artifactView { isLenient = true }.artifacts.artifacts.forEach { a ->
                    val id = a.id.componentIdentifier
                    if (id is ModuleComponentIdentifier) {
                        val fname = a.id.displayName.substringBefore(" (")
                        out += Pin(id.group, id.module, id.version, fname, sha256(a.file))
                    }
                }
            } catch (e: Exception) {
                problems += Unresolvable("${p.path}:${c.name}", e.message?.take(400) ?: e.toString())
            }
        }
    }
    return out
}

val metadataFile = File(repoRoot, "gradle/verification-metadata.xml")

fun readPins(): Set<Pin> {
    if (!metadataFile.isFile) return emptySet()
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(metadataFile)
    val out = linkedSetOf<Pin>()
    val comps = doc.getElementsByTagName("component")
    for (i in 0 until comps.length) {
        val c = comps.item(i) as Element
        val arts = c.getElementsByTagName("artifact")
        for (j in 0 until arts.length) {
            val a = arts.item(j) as Element
            val sha = (a.getElementsByTagName("sha256").item(0) as Element).getAttribute("value")
            out += Pin(c.getAttribute("group"), c.getAttribute("name"), c.getAttribute("version"), a.getAttribute("name"), sha)
        }
    }
    return out
}

val checkChecksums by tasks.registering {
    group = "verification"
    description = "Every resolved artifact matches the SHA-256 pinned in gradle/verification-metadata.xml."
    doLast {
        val pinned = readPins().associateBy { listOf(it.group, it.name, it.version, it.file) }
        val unresolved = mutableListOf<Unresolvable>()
        val resolved = resolvedPins(unresolved)
        if (unresolved.isNotEmpty()) {
            throw GradleException("These configurations could not be resolved, so nothing about them is proved:\n" +
                unresolved.joinToString("\n") { "${it.where}: ${it.why}" })
        }
        val bad = resolved.mapNotNull { p ->
            val want = pinned[listOf(p.group, p.name, p.version, p.file)]
            when {
                want == null -> "${p.group}:${p.name}:${p.version} ${p.file}: not pinned"
                want.sha != p.sha -> "${p.group}:${p.name}:${p.version} ${p.file}: checksum differs"
                else -> null
            }
        }
        if (bad.isNotEmpty()) throw GradleException("Artifact pin problems:\n" + bad.joinToString("\n"))
    }
}

val checkInkanVendored by tasks.registering {
    group = "verification"
    description = "The vendored Inkan files are byte-identical to the pinned import, and no other file sits in the vendored trees."
    doLast {
        val pins = File(repoRoot, "gradle/inkan-files.sha256").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { l -> l.substringAfter("  ") to l.substringBefore("  ") }
        val problems = mutableListOf<String>()
        for ((path, want) in pins) {
            val f = File(repoRoot, path)
            if (!f.isFile) problems += "$path: missing" else if (sha256(f) != want) problems += "$path: differs from the pinned import"
        }
        for (dir in listOf("inkan/src/main", "inkan/src/test")) {
            File(repoRoot, dir).walkTopDown().filter { it.isFile }.forEach {
                val rel = it.relativeTo(repoRoot).invariantSeparatorsPath
                if (rel !in pins) problems += "$rel: not in gradle/inkan-files.sha256"
            }
        }
        if (problems.isNotEmpty()) throw GradleException("Vendored Inkan files changed:\n" + problems.joinToString("\n"))
    }
}

val sealApks by tasks.registering(JavaExec::class) {
    group = "release"
    description = "Seals the signed universal release APK and the signed x86_64 emulator APK (sidecar and image next to each). An unsigned APK is never sealed."
    dependsOn(":app:assembleRelease", ":app:assembleReleaseEmulator")
    val apkDirs = listOf("release", "releaseEmulator").map { File(repoRoot, "app/build/outputs/apk/$it") }
    val explicit = gradle.startParameter.taskNames.any { it.substringAfterLast(":") == "sealApks" }
    classpath = project(":core").extensions.getByType<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("io.github.rexstarbsv.simplysats.core.release.ReleaseSeal")
    dropFromEnvironment(environment)
    doFirst {
        val apks = apkDirs.map { dir ->
            val found = dir.listFiles { f -> f.extension == "apk" }.orEmpty().toList()
            if (found.size != 1) throw GradleException("Expected exactly one release APK in $dir, found ${found.map { it.name }}")
            found.single()
        }
        val unsigned = apks.filter { it.name.contains("unsigned") }
        if (unsigned.isNotEmpty()) {
            val msg = "${unsigned.map { it.name }} UNSIGNED: not a release, not sealed. Supply a signing key (docs/reference/release-signing.md)."
            if (explicit) throw GradleException(msg)
            logger.warn("SimplySats: $msg")
            throw StopExecutionException()
        }
        args(apks.map { it.path })
    }
}

project(":app").tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(sealApks) }

/**
 * What a child process of a build or test task may not see: the signing values and any other SIMPLYSATS_ variable, except the
 * few that a test run is meant to receive (the regtest rig, the gold writer, the opt-in for the Gradle tests of the tools and the opt-in for the PayMail test against a second host on regtest).
 */
val passedToTests = setOf("SIMPLYSATS_REGTEST", "SIMPLYSATS_REGTEST_RPC", "SIMPLYSATS_WRITE_GOLD", "SIMPLYSATS_GRADLE_TESTS", "SIMPLYSATS_PAYMAIL_HOST")
val buildEnvironmentDropped = "SIMPLYSATS_.*|RUSTFLAGS|CARGO_ENCODED_RUSTFLAGS|CARGO_BUILD_RUSTFLAGS|CARGO_TARGET_.*_RUSTFLAGS|CARGO_PROFILE_.*|" +
    "RUSTC_WRAPPER|RUSTC_WORKSPACE_WRAPPER|RUSTDOCFLAGS|LIBSQLITE3_FLAGS|CFLAGS.*|CXXFLAGS.*|CPPFLAGS.*"
extra["buildEnvironmentDropped"] = buildEnvironmentDropped
val childEnvironmentDropped = Regex(buildEnvironmentDropped)

fun dropFromEnvironment(env: MutableMap<String, Any>, keep: Set<String> = emptySet()) {
    env.keys.removeAll { childEnvironmentDropped.matches(it) && it !in keep }
}

/**
 * True while a signing.properties file or any of the four signing variables is present. Tasks that run third-party code
 * (the Rust build, the Rust tests, the notices check, every unit test) refuse to run then, so a leftover signing file or
 * variable can never reach it, and a second pass that would have to rebuild any of them fails instead.
 */
val signingInputsPresent: Boolean = rootProject.file("signing.properties").exists() ||
    listOf("SIMPLYSATS_KEYSTORE", "SIMPLYSATS_KEY_ALIAS", "SIMPLYSATS_KEYSTORE_PASSWORD", "SIMPLYSATS_KEY_PASSWORD").any { !System.getenv(it).isNullOrEmpty() }
extra["signingInputsPresent"] = signingInputsPresent

/**
 * Whether Gradle's execution history still holds the password hashes of a RELEASE signing pass.
 *
 * It cannot be "any PasswordHash": an ordinary `assembleDebug` records the debug keystore's hashes the
 * same way, and the guard then refused every later task with a message about signing keys that are not
 * present, sending the reader toward deleting .gradle and handling signing state for no reason. That
 * happened four times in one afternoon.
 *
 * Gradle records the config's own name beside each hash, as
 * `signingConfigData.name<len>debug`, so the name is the discriminator. A history holding hashes for
 * `debug` alone is an ordinary debug build and no reason to refuse anything.
 *
 * It fails CLOSED: hashes present but no name we can read means an unrecognised format, and the guard
 * refuses rather than guess.
 */
fun releaseSigningInHistory(history: String): Boolean {
    if (!history.contains("PasswordHash")) return false
    val marker = "signingConfigData.name"
    val names = ArrayList<String>()
    var i = history.indexOf(marker)
    while (i >= 0) {
        // The real bytes are `03 86 d e b u g c2 01 ...`: the length prefix is not always below 32
        // (0x86 here), so the name is the first run of printable ASCII, not whatever follows the low
        // bytes. Getting this wrong made every name parse empty, and an empty read fails closed, which
        // is why the first attempt still refused an ordinary debug build.
        val after = history.substring(i + marker.length, minOf(history.length, i + marker.length + 48))
        val name = Regex("[\\x20-\\x7e]{3,}").find(after)?.value?.trim()
        if (!name.isNullOrEmpty()) names.add(name)
        i = history.indexOf(marker, i + marker.length)
    }
    if (names.isEmpty()) return true
    return names.any { it != "debug" }
}

val signingHistoryHeld: Lazy<Boolean> = lazy {
    File(repoRoot, ".gradle").listFiles { f -> f.isDirectory }.orEmpty().any { v ->
        val bin = File(v, "executionHistory/executionHistory.bin")
        bin.isFile && releaseSigningInHistory(bin.readBytes().toString(Charsets.ISO_8859_1))
    }
}
extra["signingHistoryHeld"] = signingHistoryHeld

fun refuseWhileSigningInputsPresent(task: String) {
    if (signingInputsPresent || signingHistoryHeld.value) {
        throw GradleException("$task runs third-party code and must not run while signing.properties or a SIMPLYSATS_ signing variable is present, " +
            "or while the Gradle execution history of an earlier signing pass is in .gradle " +
            "(pass 1 has no key; in pass 2 this task must be up to date: if it is not, remove the key, delete .gradle and app/build, and run pass 1 again). docs/reference/release-signing.md")
    }
}

subprojects {
    tasks.withType<Test>().configureEach {
        dropFromEnvironment(environment, passedToTests)
        doFirst { refuseWhileSigningInputsPresent(path) }
    }
}

val checkReleaseTools by tasks.registering(Exec::class) {
    group = "verification"
    description = "Unit tests of the Python tools (compare-apk, release-files, publish-snapshot, third_party_notices)."
    workingDir = File(repoRoot, "tools/tests")
    dropFromEnvironment(environment, setOf("SIMPLYSATS_GRADLE_TESTS", "SIMPLYSATS_PAYMAIL_HOST"))
    commandLine("python3", "-B", "-m", "unittest", "discover", "-s", ".")
}

val checkReachability by tasks.registering(Exec::class) {
    group = "verification"
    description = "Who calls this? Every production file is reachable from the app's entry point, or is in docs/reachability-register.json with a reason."
    workingDir = repoRoot
    dropFromEnvironment(environment)
    doFirst { refuseWhileSigningInputsPresent(path) }
    commandLine("python3", "-I", "tools/reachability.py")
}

val checkThirdPartyNotices by tasks.registering(Exec::class) {
    group = "verification"
    description = "Every Rust crate in the Tor library has an allowed licence, and THIRD-PARTY-NOTICES is what tools/third_party_notices.py writes."
    workingDir = repoRoot
    dropFromEnvironment(environment)
    environment("RUSTUP_AUTO_INSTALL", "0")
    doFirst { refuseWhileSigningInputsPresent(path) }
    commandLine("python3", "-B", "tools/third_party_notices.py", "--check")
}

tasks.named("check") {
    dependsOn(checkReleaseTools, checkThirdPartyNotices, checkReachability, checkInkanVendored, checkHeaders, checkNoDeveloperTraces, checkNoDeveloperTracesSelfTest, checkSigningHistorySelfTest, checkLicences, checkChecksums)
    dependsOn(subprojects.map { "${it.path}:check" })
}
