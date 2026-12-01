// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import androidx.compose.runtime.Immutable
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel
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
    val textEditSelectionActive: Boolean = false,
    val writingSourceText: String = "",
    val writingOutput: WritingToolsOutput? = null,
    val writingLoading: Boolean = false,
    val writingAction: WritingAction? = null,
    val activeCloudLabel: String? = null
)
