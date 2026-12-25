// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.tapwing.keyboard.data.PersonalProfileStorage
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.ui.keyboard.FLOATING_EDGE_MARGIN_DP
import com.tapwing.keyboard.ui.keyboard.FLOATING_MIN_WIDTH_DP
import com.tapwing.keyboard.ui.keyboard.FLOATING_OFFSET_X_ABS_MAX_DP
import com.tapwing.keyboard.ui.keyboard.FLOATING_OFFSET_Y_MAX_DP
import com.tapwing.keyboard.ui.keyboard.FLOATING_WIDTH_MAX_PERCENT
import com.tapwing.keyboard.ui.keyboard.FLOATING_WIDTH_MIN_PERCENT
import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.ui.keyboard.ShiftGlyphVisual
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.adjustFloatingWidthPercent
import com.tapwing.keyboard.ui.keyboard.applyFloatingDragDelta
import com.tapwing.keyboard.ui.keyboard.clampFloatingOffsetXDp
import com.tapwing.keyboard.ui.keyboard.clampFloatingOffsetYDp
import com.tapwing.keyboard.ui.keyboard.clampFloatingWidthPercent
import com.tapwing.keyboard.ui.keyboard.computeFloatingKeyboardBounds
import com.tapwing.keyboard.ui.keyboard.computeKeyboardGridMetrics
import com.tapwing.keyboard.ui.keyboard.resolveShiftGlyphVisual
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeyboardGridMetricsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun shiftGlyphVisualClearlyDistinguishesOffSingleShiftAndCapsLock() {
        assertEquals(
            ShiftGlyphVisual(filled = false, showCapsLockBar = false),
            resolveShiftGlyphVisual(ShiftState.OFF)
        )
        assertEquals(
            ShiftGlyphVisual(filled = true, showCapsLockBar = false),
            resolveShiftGlyphVisual(ShiftState.ONCE)
        )
        assertEquals(
            ShiftGlyphVisual(filled = true, showCapsLockBar = true),
            resolveShiftGlyphVisual(ShiftState.CAPS_LOCK)
        )
    }

    @Test
    fun totalGridHeightRemainsConstantAcrossAllLayoutPages() {
        val presets = listOf(44, 48, 56)
        val scales = listOf(85, 100, 115)
        val screenConfigs = listOf(400 to 800, 840 to 390)

        for ((screenW, screenH) in screenConfigs) {
            for (preset in presets) {
                for (scale in scales) {
                    for (showNumberRow in listOf(true, false)) {
                        for (rounded in listOf(true, false)) {
                            val lettersRows = if (showNumberRow) 5 else 4
                            val letters = computeKeyboardGridMetrics(
                                presetRowHeightDp = preset,
                                scalePercent = scale,
                                showNumberRow = showNumberRow,
                                roundedExpressiveKeys = rounded,
                                activeRowCount = lettersRows,
                                screenWidthDp = screenW,
                                screenHeightDp = screenH
                            )
                            val symbols = computeKeyboardGridMetrics(
                                presetRowHeightDp = preset,
                                scalePercent = scale,
                                showNumberRow = showNumberRow,
                                roundedExpressiveKeys = rounded,
                                activeRowCount = 4,
                                screenWidthDp = screenW,
                                screenHeightDp = screenH
                            )
                            assertEquals(letters.totalGridHeightDp, symbols.totalGridHeightDp, 0.01f)
                            assertEquals(
                                letters.totalGridHeightDp,
                                lettersRows * letters.rowSlotHeightDp,
                                0.05f
                            )
                            assertEquals(
                                symbols.totalGridHeightDp,
                                4 * symbols.rowSlotHeightDp,
                                0.05f
                            )
                            assertTrue(symbols.keyVisualHeightDp >= 24f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun symbolsPageUsesWiderVerticalSpacingWhenNumberRowIsEnabled() {
        val letters = computeKeyboardGridMetrics(
            presetRowHeightDp = 48,
            scalePercent = 100,
            showNumberRow = true,
            roundedExpressiveKeys = true,
            activeRowCount = 5
        )
        val symbols = computeKeyboardGridMetrics(
            presetRowHeightDp = 48,
            scalePercent = 100,
            showNumberRow = true,
            roundedExpressiveKeys = true,
            activeRowCount = 4
        )

        assertTrue(
            "Expected wider vertical spacing in 4-row ?123 mode than 5-row LETTERS",
            symbols.keyInnerPaddingVerticalDp > letters.keyInnerPaddingVerticalDp + 3f
        )
        assertTrue(
            "Expected key pill height in ?123 mode to stay balanced close to LETTERS",
            kotlin.math.abs(symbols.keyVisualHeightDp - letters.keyVisualHeightDp) <= 4f
        )
        assertFalse(symbols.rowSlotHeightDp == letters.rowSlotHeightDp)
    }

    @Test
    fun realKeyboardLayoutsProduceIdenticalTotalHeightAcrossAllPages() {
        for (locale in listOf("de_DE", "en_US")) {
            for (showNumberRow in listOf(true, false)) {
                val pages = listOf(
                    KeyboardLayoutPage.LETTERS,
                    KeyboardLayoutPage.SYMBOLS,
                    KeyboardLayoutPage.SYMBOLS_EXT,
                    KeyboardLayoutPage.NUMPAD,
                    KeyboardLayoutPage.PHONE_PAD
                )
                val heights = pages.map { page ->
                    val rowCount = KeyboardLayouts.rowsFor(
                        page = page,
                        locale = locale,
                        showGermanUmlauts = false,
                        showNumberRow = showNumberRow,
                        fieldContext = KeyboardFieldContext.DEFAULT
                    ).size
                    val metrics = computeKeyboardGridMetrics(
                        presetRowHeightDp = 48,
                        scalePercent = 100,
                        showNumberRow = showNumberRow,
                        roundedExpressiveKeys = true,
                        activeRowCount = rowCount
                    )
                    rowCount * metrics.rowSlotHeightDp
                }
                val expected = heights.first()
                heights.forEachIndexed { idx, h ->
                    assertEquals("Page ${pages[idx]} height mismatch for $locale", expected, h, 0.05f)
                }
            }
        }
    }

    @Test
    fun floatingBoundsClampWidthAndPositionInsideVisibleArea() {
        // Too-narrow and too-wide percentages clamp to [55, 100] and respect margins.
        val narrow = computeFloatingKeyboardBounds(
            screenWidthDp = 412f,
            screenHeightDp = 915f,
            keyboardHeightDp = 340f,
            widthPercent = 10,
            offsetXDp = -999f,
            offsetYDp = -50f
        )
        assertEquals(FLOATING_WIDTH_MIN_PERCENT, narrow.widthPercent)
        assertTrue(narrow.widthDp >= FLOATING_MIN_WIDTH_DP)
        assertTrue(narrow.offsetXDp >= -narrow.maxOffsetXDp)
        assertEquals(-narrow.maxOffsetXDp, narrow.offsetXDp, 0.01f)
        assertEquals(0f, narrow.offsetYDp, 0.01f)

        val wide = computeFloatingKeyboardBounds(
            screenWidthDp = 412f,
            screenHeightDp = 915f,
            keyboardHeightDp = 340f,
            widthPercent = 180,
            offsetXDp = 999f,
            offsetYDp = 999f
        )
        assertEquals(FLOATING_WIDTH_MAX_PERCENT, wide.widthPercent)
        assertEquals(412f - 2f * FLOATING_EDGE_MARGIN_DP, wide.widthDp, 0.01f)
        assertEquals(0f, wide.maxOffsetXDp, 0.01f)
        assertEquals(0f, wide.offsetXDp, 0.01f)
        assertEquals(FLOATING_OFFSET_Y_MAX_DP.toFloat(), wide.offsetYDp, 0.01f)

        // Landscape keeps top inside margin when remaining vertical space is smaller than 480 dp.
        val landscape = computeFloatingKeyboardBounds(
            screenWidthDp = 915f,
            screenHeightDp = 412f,
            keyboardHeightDp = 280f,
            widthPercent = 60,
            offsetXDp = 500f,
            offsetYDp = 300f
        )
        val expectedMaxY = 412f - 280f - FLOATING_EDGE_MARGIN_DP
        assertEquals(expectedMaxY, landscape.offsetYDp, 0.01f)
        val leftEdge = (915f - landscape.widthDp) / 2f + landscape.offsetXDp
        val rightEdge = leftEdge + landscape.widthDp
        assertTrue("Left edge $leftEdge must stay >= margin", leftEdge >= FLOATING_EDGE_MARGIN_DP - 0.01f)
        assertTrue("Right edge $rightEdge must stay <= screen - margin", rightEdge <= 915f - FLOATING_EDGE_MARGIN_DP + 0.01f)

        // Tiny screen smaller than min width never crashes or violates margin invariants.
        val tiny = computeFloatingKeyboardBounds(
            screenWidthDp = 180f,
            screenHeightDp = 200f,
            keyboardHeightDp = 250f,
            widthPercent = 80,
            offsetXDp = 40f,
            offsetYDp = 40f
        )
        assertEquals(180f - 2f * FLOATING_EDGE_MARGIN_DP, tiny.widthDp, 0.01f)
        assertEquals(0f, tiny.offsetXDp, 0.01f)
        assertEquals(0f, tiny.offsetYDp, 0.01f)
    }

    @Test
    fun floatingDragDeltaAndWidthAdjustmentStayClamped() {
        // Dragging right (+X) and up (-Y) increases offsetX and offsetY.
        val moved = applyFloatingDragDelta(
            currentOffsetXDp = 0f,
            currentOffsetYDp = 20f,
            dragDeltaXDp = 40f,
            dragDeltaYDp = -60f,
            screenWidthDp = 800f,
            screenHeightDp = 900f,
            keyboardHeightDp = 320f,
            widthPercent = 60
        )
        assertEquals(40f, moved.offsetXDp, 0.01f)
        assertEquals(80f, moved.offsetYDp, 0.01f)

        // Extreme drag clamps cleanly to visible edges.
        val clamped = applyFloatingDragDelta(
            currentOffsetXDp = moved.offsetXDp,
            currentOffsetYDp = moved.offsetYDp,
            dragDeltaXDp = -1000f,
            dragDeltaYDp = 1000f,
            screenWidthDp = 800f,
            screenHeightDp = 900f,
            keyboardHeightDp = 320f,
            widthPercent = 60
        )
        assertEquals(-clamped.maxOffsetXDp, clamped.offsetXDp, 0.01f)
        assertEquals(0f, clamped.offsetYDp, 0.01f)

        assertEquals(85, adjustFloatingWidthPercent(currentPercent = 80, deltaDp = 40f, screenWidthDp = 800f))
        assertEquals(FLOATING_WIDTH_MIN_PERCENT, adjustFloatingWidthPercent(60, -200f, 800f))
        assertEquals(FLOATING_WIDTH_MAX_PERCENT, adjustFloatingWidthPercent(95, 200f, 800f))
        assertEquals(FLOATING_WIDTH_MIN_PERCENT, clampFloatingWidthPercent(10))
        assertEquals(FLOATING_WIDTH_MAX_PERCENT, clampFloatingWidthPercent(150))
        assertEquals(-FLOATING_OFFSET_X_ABS_MAX_DP, clampFloatingOffsetXDp(-9999))
        assertEquals(FLOATING_OFFSET_X_ABS_MAX_DP, clampFloatingOffsetXDp(9999))
        assertEquals(0, clampFloatingOffsetYDp(-25))
        assertEquals(FLOATING_OFFSET_Y_MAX_DP, clampFloatingOffsetYDp(9999))
    }

    @Test
    fun floatingPreferencesRoundTripAndClampOutOfRangeValues() = runTest {
        val profileStorage = PersonalProfileStorage(
            isUnlocked = { true },
            kvStore = NoOpKvStore(),
            cipherBackend = NoOpCipherBackend()
        )
        val dataStoreFile = File(tempFolder.root, "floating_prefs_test.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { dataStoreFile }
        )
        val repo = TapwingPreferencesRepository(
            dataStore = dataStore,
            profileStorage = profileStorage,
            isUserUnlockedProvider = { true }
        )

        val initial = repo.prefsFlow.first()
        assertFalse(initial.floatingKeyboardEnabled)
        assertEquals(80, initial.floatingKeyboardWidthPercent)
        assertEquals(0, initial.floatingKeyboardOffsetXDp)
        assertEquals(0, initial.floatingKeyboardOffsetYDp)

        // Valid values round-trip faithfully.
        repo.update {
            it.copy(
                floatingKeyboardEnabled = true,
                floatingKeyboardWidthPercent = 72,
                floatingKeyboardOffsetXDp = -84,
                floatingKeyboardOffsetYDp = 128
            )
        }
        val persisted = repo.prefsFlow.first()
        assertTrue(persisted.floatingKeyboardEnabled)
        assertEquals(72, persisted.floatingKeyboardWidthPercent)
        assertEquals(-84, persisted.floatingKeyboardOffsetXDp)
        assertEquals(128, persisted.floatingKeyboardOffsetYDp)

        // Out-of-range writes are clamped on save.
        repo.update {
            it.copy(
                floatingKeyboardWidthPercent = 140,
                floatingKeyboardOffsetXDp = 2000,
                floatingKeyboardOffsetYDp = -100
            )
        }
        val clampedWrite = repo.prefsFlow.first()
        assertEquals(FLOATING_WIDTH_MAX_PERCENT, clampedWrite.floatingKeyboardWidthPercent)
        assertEquals(FLOATING_OFFSET_X_ABS_MAX_DP, clampedWrite.floatingKeyboardOffsetXDp)
        assertEquals(0, clampedWrite.floatingKeyboardOffsetYDp)

        // Out-of-range raw DataStore entries are clamped on read.
        dataStore.edit { mutable ->
            mutable[TapwingPreferencesRepository.Keys.FLOATING_KEYBOARD_WIDTH_PERCENT] = 12
            mutable[TapwingPreferencesRepository.Keys.FLOATING_KEYBOARD_OFFSET_X_DP] = -2000
            mutable[TapwingPreferencesRepository.Keys.FLOATING_KEYBOARD_OFFSET_Y_DP] = 9999
        }
        val clampedRead = repo.prefsFlow.first()
        assertEquals(FLOATING_WIDTH_MIN_PERCENT, clampedRead.floatingKeyboardWidthPercent)
        assertEquals(-FLOATING_OFFSET_X_ABS_MAX_DP, clampedRead.floatingKeyboardOffsetXDp)
        assertEquals(FLOATING_OFFSET_Y_MAX_DP, clampedRead.floatingKeyboardOffsetYDp)
    }

    private class NoOpKvStore : PersonalProfileStorage.KvStore {
        private val strings = mutableMapOf<String, String?>()
        private val booleans = mutableMapOf<String, Boolean>()
        override fun getString(key: String): String? = strings[key]
        override fun getBoolean(key: String, default: Boolean): Boolean = booleans[key] ?: default
        override fun putValues(strings: Map<String, String?>, booleans: Map<String, Boolean>) {
            strings.forEach { (k, v) -> if (v == null) this.strings.remove(k) else this.strings[k] = v }
            this.booleans.putAll(booleans)
        }
        override fun clearAll() {
            strings.clear()
            booleans.clear()
        }
    }

    private class NoOpCipherBackend : PersonalProfileStorage.CipherBackend {
        override fun encrypt(plainText: String): Pair<String, String> = plainText to "iv"
        override fun decrypt(cipherB64: String, ivB64: String): String = cipherB64
    }
}
