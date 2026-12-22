// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import androidx.compose.runtime.Immutable
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.emoji.LocalSticker

/**
 * Immutable callback group for typing, swipe, cursor, suggestion, emoji, and text-edit input.
 */
@Immutable
data class KeyboardInputCallbacks(
    val onKeyPress: (KeySpec, String) -> Unit,
    val onSwipeWord: (List<SwipePoint>, List<KeyCenter>) -> Unit,
    val onSwipePreview: ((List<SwipePoint>, List<KeyCenter>) -> Unit)? = null,
    val onCursorMove: (Int, Int) -> Unit,
    val onDeletePreviousWord: () -> Unit,
    val onSwipeBackspaceEnd: () -> Unit = {},
    val onSwipeBackspaceSelectDelta: ((Int) -> Unit)? = null,
    val onSwipeBackspaceCommit: (() -> Unit)? = null,
    val onSwipeBackspaceCancel: (() -> Unit)? = null,
    val onHoldBackspaceChar: (() -> Boolean)? = null,
    val onBackspace: () -> Unit,
    val onSwitchLanguage: () -> Unit,
    val onSelectSuggestion: (SuggestionChip) -> Unit,
    val onLongPressSuggestion: (SuggestionChip) -> Unit = {},
    val onTriggerUndo: () -> Unit,
    val onEditorUndo: () -> Unit,
    val onDismissUndo: () -> Unit,
    val onInsertEmoji: (String) -> Unit,
    val onInsertSticker: (LocalSticker) -> Unit = {},
    val onInsertSnippet: (TextSnippet, String) -> Unit = { _, _ -> },
    val onToggleTextEditSelection: () -> Unit,
    val onTextEditAction: (TextEditAction) -> Unit
)

/**
 * Immutable callback group for clipboard strip chips, screenshot OCR, and clipboard manager actions.
 */
@Immutable
data class ClipboardCallbacks(
    val onPasteClipboard: (Long) -> Unit,
    val onDismissClipboard: (Long) -> Unit,
    val onTapScreenshotChip: (RecentScreenshot) -> Unit,
    val onTapScreenshotOcr: (RecentScreenshot) -> Unit,
    val onDismissScreenshotChip: () -> Unit,
    val onToggleClipboardEnabled: ((Boolean) -> Unit)? = null,
    val onPasteClip: (ClipboardClip) -> Unit,
    val onPasteClipboardRawText: ((String, Boolean) -> Unit)? = null,
    val onPasteClipOcr: (ClipboardClip) -> Unit,
    val onTogglePinClip: (ClipboardClip) -> Unit,
    val onDeleteClip: (ClipboardClip) -> Unit,
    val onClearUnpinnedClips: () -> Unit,
    val onEditClip: (ClipboardClip, String) -> Boolean = { _, _ -> false },
    val onAddManualClip: (String, Boolean) -> Boolean = { _, _ -> false },
    val onBatchSetPinnedClips: (Set<String>, Boolean) -> Unit = { _, _ -> },
    val onBatchDeleteClips: (Set<String>) -> List<ClipboardClip> = { emptyList() },
    val onDeleteClipWithUndo: ((ClipboardClip) -> ClipboardClip?)? = null,
    val onClearUnpinnedWithUndo: (() -> List<ClipboardClip>)? = null,
    val onRestoreClips: (List<ClipboardClip>) -> Unit = {}
)

/**
 * Immutable callback group for voice dictation, model download banner, and draft recovery.
 */
@Immutable
data class VoiceCallbacks(
    val onStartVoice: () -> Unit,
    val onVoiceOnboardingGetStarted: () -> Unit,
    val onFinishVoice: () -> Unit,
    val onHoldStartVoice: () -> Boolean = {
        onStartVoice()
        true
    },
    val onHoldReleaseVoice: () -> Unit = onFinishVoice,
    val onCancelVoice: () -> Unit,
    val onToggleVoiceMinimize: () -> Unit,
    val onToggleVoicePause: () -> Unit = {},
    val onToggleVoiceMultilingual: () -> Unit = {},
    val onQuickVoicePolish: (WritingAction) -> Unit = {},
    val onShowRawTranscript: () -> Unit = {},
    val onDismissVoiceError: () -> Unit = {},
    val onRetryVoice: () -> Unit = {},
    val onOpenVoiceModelDownload: () -> Unit = {},
    val onStartVoiceModelDownload: (String) -> Unit = {},
    val onCancelVoiceModelDownload: (String) -> Unit = {},
    val onDismissVoiceBanner: (String) -> Unit = {},
    val onRestoreVoiceDraft: () -> Unit = {},
    val onDismissVoiceDraft: () -> Unit = {}
)

/**
 * Immutable callback group for keyboard panel navigation, quick-bar actions, resize, writing aid, and settings.
 */
@Immutable
data class PanelNavigationCallbacks(
    val onOpenToolsHub: () -> Unit,
    val onOpenCustomizeBar: () -> Unit,
    val onQuickAction: (QuickBarAction) -> Unit,
    val onUpdateQuickBar: (List<QuickBarAction>) -> Unit,
    val onResetQuickBar: () -> Unit,
    val onCloseSubPanel: () -> Unit,
    val onOpenWritingTools: () -> Unit,
    val onOpenTranslate: () -> Unit = {},
    val onTranslateText: suspend (String, String) -> WritingToolsOutput = { _, _ -> WritingToolsOutput("", "On-Device") },
    val onCommitTranslatedText: (String) -> Unit = {},
    val onWritingOnboardingContinue: () -> Unit,
    val onRunWritingAction: (WritingAction) -> Unit,
    val onApplyWritingResult: (String) -> Unit,
    val onOpenClipboard: () -> Unit,
    val onOpenSnippets: () -> Unit = {},
    val onOpenResize: () -> Unit,
    val onUpdateScalePercent: (Int) -> Unit,
    val onUpdateBottomLiftDp: (Int) -> Unit,
    val onResetResize: () -> Unit,
    val onOpenTextEdit: () -> Unit,
    val onOpenEmoji: () -> Unit,
    val onCycleOneHanded: () -> Unit,
    val onSetOneHandedMode: (OneHandedMode) -> Unit = {},
    val onToggleOneHandedSide: () -> Unit,
    val onExitOneHanded: () -> Unit,
    val onToggleIncognito: () -> Unit,
    val onToggleAppleMode: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenPasswordManager: (() -> Unit)? = null,
    val onEnableInlineTranslate: (String) -> Unit = {},
    val onApplyInlineTranslation: () -> Unit = {},
    val onTriggerInlineTranslate: () -> Unit = {},
    val onCloseInlineTranslate: () -> Unit = {},
    val onHideKeyboard: () -> Unit
)
