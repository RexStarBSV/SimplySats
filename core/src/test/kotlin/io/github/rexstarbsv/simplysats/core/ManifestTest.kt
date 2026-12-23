// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class ManifestTest {
    private val android = "http://schemas.android.com/apk/res/android"
    private val appDir = File("../app/src/main")

    private fun parse(file: File): Element {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        return f.newDocumentBuilder().parse(file).documentElement
    }

    private val manifest get() = parse(File(appDir, "AndroidManifest.xml"))

    private fun application(): Element =
        manifest.getElementsByTagName("application").item(0) as Element

    @Test
    fun backupIsOff() {
        val app = application()
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        assertEquals("false", app.getAttributeNS(android, "fullBackupContent"))
        assertEquals("false", app.getAttributeNS(android, "allowAudioPlaybackCapture"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(android, "dataExtractionRules"))
    }

    @Test
    fun permissionsAreInternetNetworkStateCameraAndHideOverlaysOnly() {
        val nodes = manifest.getElementsByTagName("uses-permission")
        val names = (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(android, "name") }.toSet()
        assertEquals(setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.CAMERA",
            "android.permission.HIDE_OVERLAY_WINDOWS"), names)
    }

    @Test
    fun dataExtractionExcludesEverything() {
        val root = parse(File(appDir, "res/xml/data_extraction_rules.xml"))
        for (section in listOf("cloud-backup", "device-transfer")) {
            val node = root.getElementsByTagName(section).item(0) as Element
            val excludes = node.getElementsByTagName("exclude")
            assertEquals(0, node.getElementsByTagName("include").length)
            val domains = (0 until excludes.length)
                .map { (excludes.item(it) as Element).getAttribute("domain") }
                .toSet()
            assertEquals(section, setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref"), domains)
            for (i in 0 until excludes.length) {
                assertEquals(".", (excludes.item(i) as Element).getAttribute("path"))
            }
        }
    }

    @Test
    fun onlyLauncherActivityIsExported() {
        val m = manifest
        var exported = 0
        for (tag in listOf("activity", "activity-alias", "service", "receiver", "provider")) {
            val nodes = m.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as Element
                val name = e.getAttributeNS(android, "name")
                if (e.getAttributeNS(android, "exported") == "true") {
                    exported++
                    assertEquals(".MainActivity", name)
                    val cats = e.getElementsByTagName("category")
                    val launcher = (0 until cats.length).any {
                        (cats.item(it) as Element).getAttributeNS(android, "name") ==
                            "android.intent.category.LAUNCHER"
                    }
                    assertTrue("exported component must be the launcher", launcher)
                } else {
                    assertEquals("$name must set exported=false", "false", e.getAttributeNS(android, "exported"))
                }
            }
        }
        assertEquals(1, exported)
    }

    @Test
    fun activitySetsFlagSecureBeforeContent() {
        val src = File(appDir, "kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText()
        val flag = src.indexOf("FLAG_SECURE")
        val content = src.indexOf("setContent {")
        assertTrue("FLAG_SECURE must be set before setContent", flag in 0 until content)
    }

    @Test
    fun galleryLivesOnlyInTheDebugSourceSet() {
        val app = File("../app/src")
        val main = app.resolve("main").walkTopDown().filter { it.isFile }
        assertTrue("main must not mention the gallery", main.none { f ->
            f.name.contains("Gallery") || (f.extension in setOf("kt", "xml") && f.readText().contains("GalleryActivity"))
        })
        val debug = parse(File(app, "debug/AndroidManifest.xml"))
        val activities = debug.getElementsByTagName("activity")
        assertEquals(1, activities.length)
        val a = activities.item(0) as Element
        assertEquals(".GalleryActivity", a.getAttributeNS(android, "name"))
        assertEquals("true", a.getAttributeNS(android, "exported"))
        val gallery = File(app, "debug/kotlin/io/github/rexstarbsv/simplysats/GalleryActivity.kt").readText()
        assertTrue("the gallery window must not be secure", !gallery.contains("FLAG_" + "SECURE"))
    }
}
