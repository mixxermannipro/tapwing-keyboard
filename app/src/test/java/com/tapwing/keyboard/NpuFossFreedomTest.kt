// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards FOSS freedom of the NPU backend chain and its architecture docs (#340). */
class NpuFossFreedomTest {

    private fun repoFile(path: String): File {
        val file = listOf(File(path), File("..", path), File("../..", path)).firstOrNull { it.isFile }
        assertNotNull("Could not locate $path", file)
        return requireNotNull(file)
    }

    @Test
    fun buildFilesDeclareNoProprietaryVendorBinaries() {
        val forbidden = listOf("qualcomm", "qnn", "mediatek", "neuropilot", "com.google.android.play:ai", "play:feature-delivery")
        val text = (repoFile("app/build.gradle.kts").readText() + repoFile("gradle/libs.versions.toml").readText())
            .lines()
            .filterNot { it.trim().startsWith("//") }
            .joinToString("\n")
            .lowercase()
        forbidden.forEach { assertFalse("Forbidden vendor dependency: $it", text.contains(it)) }
    }

    @Test
    fun architectureDocCoversBackendTiersAndCaching() {
        val doc = repoFile("docs/ARCHITECTURE.md").readText()
        listOf("NPU", "GPU", "CPU", "Failure caching", "PODAI", "foss").forEach {
            assertTrue("ARCHITECTURE.md missing $it", doc.contains(it))
        }
    }
}
