// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.pow

class LauncherIconTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test
    fun manifestDeclaresAdaptiveIconAndRoundIcon() {
        val manifest = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml not found", manifest != null)
        val xml = manifest!!.readText()
        assertTrue(
            "Manifest must declare android:icon=\"@mipmap/ic_launcher\"",
            """android:icon="@mipmap/ic_launcher"""" in xml
        )
        assertTrue(
            "Manifest must declare android:roundIcon=\"@mipmap/ic_launcher_round\"",
            """android:roundIcon="@mipmap/ic_launcher_round"""" in xml
        )
    }

    @Test
    fun adaptiveLauncherIconsContainBackgroundForegroundAndMonochromeLayers() {
        val mipmapFiles = listOf(
            "ic_launcher.xml",
            "ic_launcher_round.xml"
        )
        mipmapFiles.forEach { filename ->
            val file = locateFile(
                "app/src/main/res/mipmap-anydpi-v26/$filename",
                "src/main/res/mipmap-anydpi-v26/$filename"
            )
            assertTrue("Missing $filename", file != null)
            val doc = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }.newDocumentBuilder().parse(file!!)
            val root = doc.documentElement
            assertEquals("adaptive-icon", root.tagName)

            val bg = firstChildByTag(root, "background")
            val fg = firstChildByTag(root, "foreground")
            val mono = firstChildByTag(root, "monochrome")
            assertTrue("$filename must define <background>", bg != null)
            assertTrue("$filename must define <foreground>", fg != null)
            assertTrue("$filename must define <monochrome>", mono != null)

            listOf(bg!!, fg!!, mono!!).forEach { layer ->
                val ref = layer.getAttributeNS(androidNs, "drawable")
                assertTrue("Expected @drawable/... reference on ${layer.tagName}", ref.startsWith("@drawable/"))
                val drawableName = ref.removePrefix("@drawable/") + ".xml"
                val drawableFile = locateFile(
                    "app/src/main/res/drawable/$drawableName",
                    "src/main/res/drawable/$drawableName"
                )
                assertTrue("Referenced drawable $drawableName does not exist", drawableFile != null)
            }
        }
    }

    @Test
    fun foregroundAndMonochromePathsStayWithin66dpSafeZone() {
        val vectorFiles = listOf(
            "ic_launcher_foreground.xml",
            "ic_launcher_monochrome.xml"
        )
        val numberRegex = Regex("""-?\d+(?:\.\d+)?""")
        vectorFiles.forEach { name ->
            val file = locateFile("app/src/main/res/drawable/$name", "src/main/res/drawable/$name")
            assertTrue("Missing $name", file != null)
            val doc = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }.newDocumentBuilder().parse(file!!)
            val paths = doc.getElementsByTagName("path")
            assertTrue("$name must contain at least one <path>", paths.length > 0)

            for (i in 0 until paths.length) {
                val pathEl = paths.item(i) as Element
                val pathData = pathEl.getAttributeNS(androidNs, "pathData")
                assertTrue("pathData must not be empty in $name", pathData.isNotBlank())
                val tokens = tokenizePath(pathData)
                var idx = 0
                var cmd = ' '
                var curX = 0.0
                var curY = 0.0
                while (idx < tokens.size) {
                    val t = tokens[idx]
                    if (t.length == 1 && t[0].isLetter()) {
                        cmd = t[0]
                        idx++
                        continue
                    }
                    when (cmd) {
                        'M', 'L', 'C' -> {
                            val pairs = if (cmd == 'C') 3 else 1
                            repeat(pairs) {
                                val x = tokens[idx++].toDouble()
                                val y = tokens[idx++].toDouble()
                                curX = x
                                curY = y
                                assertInSafeZone(name, x, y)
                            }
                            if (cmd == 'M') cmd = 'L'
                        }
                        'h' -> {
                            curX += tokens[idx++].toDouble()
                            assertInSafeZone(name, curX, curY)
                        }
                        'v' -> {
                            curY += tokens[idx++].toDouble()
                            assertInSafeZone(name, curX, curY)
                        }
                        'c' -> {
                            val baseX = curX
                            val baseY = curY
                            repeat(3) { step ->
                                val dx = tokens[idx++].toDouble()
                                val dy = tokens[idx++].toDouble()
                                val px = baseX + dx
                                val py = baseY + dy
                                assertInSafeZone(name, px, py)
                                if (step == 2) {
                                    curX = px
                                    curY = py
                                }
                            }
                        }
                        else -> {
                            val match = numberRegex.matchEntire(t)
                            if (match != null) {
                                idx++
                            } else {
                                error("Unsupported path command '$cmd' in $name")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun darkTileBackgroundIsNeutralAndForegroundContrastExceedsWcagAa() {
        val bgFile = locateFile(
            "app/src/main/res/drawable/ic_launcher_background.xml",
            "src/main/res/drawable/ic_launcher_background.xml"
        )!!
        val fgFile = locateFile(
            "app/src/main/res/drawable/ic_launcher_foreground.xml",
            "src/main/res/drawable/ic_launcher_foreground.xml"
        )!!
        val bgColor = extractFirstFillColor(bgFile)
        val fgColor = extractFirstFillColor(fgFile)

        // Near-neutral dark tile check (channels within 8 of each other) and dark
        // luminance target (~#1D1E23, the dark-mode design background of the new icon)
        val (r, g, b) = parseRgb(bgColor)
        assertTrue(
            "Background channels should be near-neutral (max-min <= 8), was $bgColor",
            maxOf(r, g, b) - minOf(r, g, b) <= 8
        )
        assertTrue("Background should be dark neutral (#14..#28), was $bgColor", r in 0x14..0x28)

        val ratio = contrastRatio(bgColor, fgColor)
        assertTrue("Expected keycap vs tile contrast >= 4.5:1, got $ratio", ratio >= 4.5)
    }

    private fun assertInSafeZone(file: String, x: Double, y: Double) {
        assertTrue(
            "$file coordinate ($x, $y) outside 66dp safe box [21.0, 87.0]",
            x in 21.0..87.0 && y in 21.0..87.0
        )
    }

    private fun tokenizePath(pathData: String): List<String> =
        Regex("""[A-Za-z]|-?\d+(?:\.\d+)?""").findAll(pathData).map { it.value }.toList()

    private fun firstChildByTag(parent: Element, tag: String): Element? {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val item = nodes.item(i)
            if (item is Element && item.tagName == tag) return item
        }
        return null
    }

    private fun extractFirstFillColor(xmlFile: File): String {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(xmlFile)
        val path = doc.getElementsByTagName("path").item(0) as Element
        return path.getAttributeNS(androidNs, "fillColor")
    }

    private fun parseRgb(argbHex: String): Triple<Int, Int, Int> {
        val hex = argbHex.removePrefix("#").let { if (it.length == 8) it.substring(2) else it }
        return Triple(
            hex.substring(0, 2).toInt(16),
            hex.substring(2, 4).toInt(16),
            hex.substring(4, 6).toInt(16)
        )
    }

    private fun relativeLuminance(argbHex: String): Double {
        val (r, g, b) = parseRgb(argbHex)
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun contrastRatio(c1: String, c2: String): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun locateFile(vararg candidates: String): File? =
        candidates.map(::File).firstOrNull { it.isFile }
}
