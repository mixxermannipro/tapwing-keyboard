// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the F-Droid / IzzyOnDroid fastlane metadata layout for en-US and de-DE. */
class FastlaneMetadataTest {

    private val locales = listOf("en-US", "de-DE")

    private fun repoDir(relativePath: String): File {
        val dir = listOf(File(relativePath), File("..", relativePath), File("../..", relativePath))
            .firstOrNull { it.isDirectory }
        assertNotNull("Could not locate $relativePath", dir)
        return requireNotNull(dir)
    }

    private fun localeDir(locale: String) = repoDir("fastlane/metadata/android/$locale")

    @Test
    fun textFilesExistWithinStoreLimits() {
        val limits = mapOf("title.txt" to 30, "short_description.txt" to 80, "full_description.txt" to 4000)
        for (locale in locales) {
            for ((name, max) in limits) {
                val f = File(localeDir(locale), name)
                assertTrue("$locale/$name missing", f.isFile)
                val text = f.readText().trim()
                assertTrue("$locale/$name empty", text.isNotEmpty())
                assertTrue("$locale/$name exceeds $max chars", text.length <= max)
            }
        }
    }

    @Test
    fun changelogMatchesCurrentVersionCode() {
        val props = listOf(File("version.properties"), File("../version.properties"), File("../../version.properties"))
            .firstOrNull { it.isFile }
        assertNotNull("Could not locate version.properties", props)
        val code = requireNotNull(props).readLines()
            .first { it.startsWith("versionCode=") }.substringAfter('=').trim()
        for (locale in locales) {
            val f = File(localeDir(locale), "changelogs/$code.txt")
            assertTrue("$locale changelog for versionCode $code missing", f.isFile)
            val text = f.readText().trim()
            assertTrue("$locale changelog empty", text.isNotEmpty())
            assertTrue("$locale changelog exceeds 500 chars", text.length <= 500)
        }
    }

    @Test
    fun screenshotsPresentAndOnlyImages() {
        for (locale in locales) {
            val dir = File(localeDir(locale), "images/phoneScreenshots")
            val files = dir.listFiles()?.toList().orEmpty()
            assertTrue("$locale has no phone screenshots", files.isNotEmpty())
            assertTrue(
                "$locale screenshots must be jpg/png only: ${files.map { it.name }}",
                files.all { it.extension.lowercase() in setOf("jpg", "jpeg", "png") && it.length() > 0 },
            )
        }
    }
}
