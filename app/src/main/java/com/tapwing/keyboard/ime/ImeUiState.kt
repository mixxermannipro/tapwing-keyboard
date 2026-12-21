// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import androidx.compose.runtime.Immutable
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel
import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.undo.UndoSnapshot

/**
 * Consolidated immutable UI state snapshot for the Tapwing IME surface.
 */
@Immutable
data class ImeUiState(
    val panelMode: KeyboardPanelMode = KeyboardPanelMode.KEYS,
    val layoutPage: KeyboardLayoutPage = KeyboardLayoutPage.LETTERS,
    val shiftState: ShiftState = ShiftState.ONCE,
    val imeActionLabel: KeyActionLabel = KeyActionLabel.ENTER,
    val suggestions: List<SuggestionChip> = emptyList(),
    val isTyping: Boolean = false,
    val proactiveUndo: UndoSnapshot? = null,
    val privateEditor: Boolean = true,
    val smartFieldType: SmartFieldType = SmartFieldType.NONE,
    val isPasswordField: Boolean = false,
    val fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT,
    val textEditSelectionActive: Boolean = false,
    val writingSourceText: String = "",
    val writingOutput: WritingToolsOutput? = null,
    val writingLoading: Boolean = false,
    val writingAction: WritingAction? = null,
    val activeCloudLabel: String? = null,
    val recentScreenshot: RecentScreenshot? = null,
    val clipboardPreview: String? = null,
    val clipboardTimestamp: Long? = null,
    val clipboardVerificationCode: Boolean = false,
    val snippets: List<TextSnippet> = emptyList(),
    val recentEmojis: List<String> = emptyList(),
    val emojiSkinTones: Map<String, String> = emptyMap(),
    val isPowerSaveMode: Boolean = false,
    val pendingVoiceDraft: String? = null,
    val inlineTranslateEnabled: Boolean = false,
    val inlineTranslateTargetLocale: String = "en",
    val inlineTranslatePreview: String = "",
    val inlineTranslateLoading: Boolean = false,
    val editorGeneration: Long = 0L
)
