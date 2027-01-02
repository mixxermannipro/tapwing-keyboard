// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.PlaintextPassThroughCodec
import com.tapwing.keyboard.ui.keyboard.resolveGermanUmlautCornerHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TouchModelProfileTest {

    private val passthroughCodec = PlaintextPassThroughCodec

    @Test
    fun separatesTouchOffsetsPerHandModeAndPersistsAcrossReload() {
        val dir = Files.createTempDirectory("touch-profile-test").toFile()
        try {
            val file = File(dir, "offsets.enc")
            val store = PersonalTouchOffsetStore(
                file = file,
                codec = passthroughCodec,
                minSamplesPerKey = 2,
                synchronousPersistence = true
            )
            repeat(3) {
                store.recordTapOffset('a', dx = 8f, dy = -2f, allowed = true, handMode = OneHandedMode.LEFT)
                store.recordTapOffset('a', dx = -9f, dy = 1f, allowed = true, handMode = OneHandedMode.RIGHT)
                store.recordTapOffset('a', dx = 1f, dy = 0f, allowed = true, handMode = OneHandedMode.OFF)
            }
            store.flush()

            val left = store.offsetsSnapshot(OneHandedMode.LEFT)['a']!!
            val right = store.offsetsSnapshot(OneHandedMode.RIGHT)['a']!!
            val off = store.offsetsSnapshot(OneHandedMode.OFF)['a']!!
            assertEquals(8f, left.first, 0.05f)
            assertEquals(-9f, right.first, 0.05f)
            assertEquals(1f, off.first, 0.05f)

            val reloaded = PersonalTouchOffsetStore(
                file = file,
                codec = passthroughCodec,
                minSamplesPerKey = 2,
                synchronousPersistence = true
            )
            assertEquals(8f, reloaded.offsetsSnapshot(OneHandedMode.LEFT)['a']!!.first, 0.05f)
            assertEquals(-9f, reloaded.offsetsSnapshot(OneHandedMode.RIGHT)['a']!!.first, 0.05f)
            assertEquals(1f, reloaded.offsetsSnapshot(OneHandedMode.OFF)['a']!!.first, 0.05f)

            // Disabled in private/incognito fields
            store.recordTapOffset('z', dx = 12f, dy = 12f, allowed = false, handMode = OneHandedMode.RIGHT)
            assertTrue(store.offsetsSnapshot(OneHandedMode.RIGHT)['z'] == null)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun loadsLegacySingleBucketFileIntoOffHandMode() {
        val dir = Files.createTempDirectory("touch-legacy-test").toFile()
        try {
            val file = File(dir, "legacy.enc").apply { writeText("e:4.50,-1.50,6\n") }
            val store = PersonalTouchOffsetStore(
                file = file,
                codec = passthroughCodec,
                minSamplesPerKey = 5,
                synchronousPersistence = true
            )
            assertEquals(4.5f, store.offsetsSnapshot(OneHandedMode.OFF)['e']!!.first, 0.05f)
            assertNull(store.offsetsSnapshot(OneHandedMode.LEFT)['e'])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun germanUmlautCornerHintsAppearOnlyWhenDedicatedKeysHidden() {
        assertEquals("ä", resolveGermanUmlautCornerHint("a", "de-DE", showGermanUmlautKeys = false))
        assertEquals("ö", resolveGermanUmlautCornerHint("O", "de-AT", showGermanUmlautKeys = false))
        assertEquals("ü", resolveGermanUmlautCornerHint("u", "de", showGermanUmlautKeys = false))
        assertEquals("ß", resolveGermanUmlautCornerHint("s", "de-DE", showGermanUmlautKeys = false))
        assertNull(resolveGermanUmlautCornerHint("k", "de-DE", showGermanUmlautKeys = false))
        assertNull(resolveGermanUmlautCornerHint("a", "de-DE", showGermanUmlautKeys = true))
        assertNull(resolveGermanUmlautCornerHint("a", "en-US", showGermanUmlautKeys = false))
    }
}
