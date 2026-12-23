// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemtagModeTest {

    private fun locate(path: String): File {
        val candidates = listOf(File("app/$path"), File(path))
        return candidates.firstOrNull { it.isFile } ?: error("Cannot locate $path")
    }

    @Test
    fun releaseManifestEnablesAsyncMemtag() {
        val manifest = locate("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "Release manifest must enable async Armv9 MTE",
            Regex("""android:memtagMode\s*=\s*"async"""").containsMatchIn(manifest)
        )
    }

    @Test
    fun debugManifestEnablesSyncMemtag() {
        val manifest = locate("src/debug/AndroidManifest.xml").readText()
        assertTrue(
            "Debug manifest must enable sync Armv9 MTE for instant crash detection",
            Regex("""android:memtagMode\s*=\s*"sync"""").containsMatchIn(manifest)
        )
    }
}
