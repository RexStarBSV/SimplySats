// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // Pre-resolved (keys and signatures), real dependency of :core.
    api(project(":inkan"))
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation(project(":fixtures"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:1.9.24")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:1.9.24")
}

tasks.test {
    useJUnit()
    // the backup file's scrypt at logN 18 needs 256 MiB
    maxHeapSize = "1g"
    // lets a test reach its loopback TLS server under the name its certificate carries
    systemProperty("jdk.net.hosts.file", file("src/test/resources/test-hosts").absolutePath)
    // The long scale tests: -PsimplysatsScale=1, or SIMPLYSATS_SCALE=1 / SCALE_LONG=1 in the Gradle process. The test JVM strips
    // SIMPLYSATS_* variables, so the switch reaches it as this system property.
    val scale = providers.gradleProperty("simplysatsScale").orNull == "1" ||
        System.getenv("SIMPLYSATS_SCALE") == "1" || System.getenv("SCALE_LONG") == "1"
    systemProperty("simplysats.scale", if (scale) "1" else "0")
    inputs.property("simplysatsScale", scale)
}

fun registerToolTask(name: String, description: String, main: String, argument: Provider<String>) =
    tasks.register<JavaExec>(name) {
        group = "print"
        this.description = description
        dependsOn("testClasses")
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set(main)
        workingDir = projectDir
        systemProperty("java.awt.headless", "true")
        argumentProviders.add(CommandLineArgumentProvider { listOf(argument.get()) })
    }

val checkTranslations = tasks.register<JavaExec>("checkTranslations") {
    group = "verification"
    description = "Every language has every string, with the English placeholders, no em dash and the protected terms kept."
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.rexstarbsv.simplysats.core.i18n.TranslationCheckTool")
    workingDir = projectDir
    inputs.dir(rootProject.file("app/src/main/res"))
    args(rootProject.file("app/src/main/res").path)
}
tasks.named("check") { dependsOn(checkTranslations) }

registerToolTask(
    "printPreview",
    "Debug only: writes the sample wallet's sheets as SVG files under core/build/print-preview.",
    "io.github.rexstarbsv.simplysats.core.print.PrintPreview",
    layout.buildDirectory.dir("print-preview").map { it.asFile.path },
)

registerToolTask(
    "writeG11Pixels",
    "Writes the picture hashes of the anchors in gold/g11-sheet-page.json for gold/generators/gen_g11_sheet_page.py (second step).",
    "io.github.rexstarbsv.simplysats.core.print.G11Pixels",
    layout.buildDirectory.file("g11-pixels.json").map { it.asFile.path },
)

registerToolTask(
    "writeG7Gold",
    "Rewrites gold/g7-print.json from the page model (the test compares against the file).",
    "io.github.rexstarbsv.simplysats.core.print.G7Gold",
    provider { rootProject.file("gold/g7-print.json").path },
)

registerToolTask(
    "writeG9Gold",
    "Rewrites gold/g9-backup (record samples, age files by our writer, SHA256SUMS). The build never runs it.",
    "io.github.rexstarbsv.simplysats.core.backup.G9Gold",
    provider { rootProject.file("gold/g9-backup").path },
)

tasks.register<JavaExec>("writeG8Gold") {
    group = "print"
    description = "Rewrites gold/g8-scripthash.json from gold/g1-simplysats-wallets.json."
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.rexstarbsv.simplysats.core.electrum.G8Gold")
    workingDir = projectDir
    args(rootProject.file("gold/g1-simplysats-wallets.json").path, rootProject.file("gold/g8-scripthash.json").path)
}

tasks.register<JavaExec>("writeHeaderPack") {
    group = "print"
    description = "Checks raw mainnet headers (-PrawHeaders=<file>) from the genesis block and writes the checkpoint pack, ladder and manifest into core/src/main/resources/checkpoints. The build never runs it."
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.rexstarbsv.simplysats.core.tools.HeaderPackTool")
    workingDir = projectDir
    maxHeapSize = "3g"
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(
            providers.gradleProperty("rawHeaders").get(),
            file("src/main/resources/checkpoints").path,
        ) + listOfNotNull(providers.gradleProperty("checkpoint").orNull)
    })
}
