// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.SmartFillKind
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.ime.InlineAutofillCoordinator
import com.tapwing.keyboard.ime.InlineAutofillStripState
import com.tapwing.keyboard.ime.PowerEfficiencyPolicy
import com.tapwing.keyboard.settings.springPressScale
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.undo.UndoSnapshot
import com.tapwing.keyboard.voice.VoiceUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun View.tapHaptic(enabled: Boolean) {
    if (enabled) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

private fun View.confirmHaptic(enabled: Boolean) {
    if (!enabled) return
    val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.CONFIRM
    } else {
        HapticFeedbackConstants.KEYBOARD_TAP
    }
    performHapticFeedback(flag)
}

@Composable
fun SuggestionStrip(
    prefs: TapwingPrefs,
    suggestions: List<SuggestionChip>,
    proactiveUndo: UndoSnapshot?,
    recentScreenshot: RecentScreenshot?,
    activeCloudLabel: String? = null,

    clipboardPreview: String?,
    clipboardTimestamp: Long?,
    clipboardVerificationCode: Boolean,
    clipboardSensitive: Boolean = false,
    clipboardCategory: ClipboardCategory = ClipboardCategory.TEXT,
    onPasteClipboard: (Long) -> Unit,
    onDismissClipboard: (Long) -> Unit,
    inlineAutofillState: InlineAutofillStripState = InlineAutofillStripState(),
    suppressAutofillSurfaces: Boolean = false,
    isPasswordField: Boolean = false,
    onOpenPasswordManager: (() -> Unit)? = null,
    pendingVoiceDraft: String? = null,
    onRestoreVoiceDraft: () -> Unit = {},
    onDismissVoiceDraft: () -> Unit = {},
    voiceState: VoiceUiState,
    isTyping: Boolean,
    onOpenToolsHub: () -> Unit,
    onQuickAction: (QuickBarAction) -> Unit,
    onLongPressQuickBar: () -> Unit,
    onSelectSuggestion: (SuggestionChip) -> Unit,
    onLongPressSuggestion: (SuggestionChip) -> Unit = {},
    onTriggerUndo: () -> Unit,
    onDismissUndo: () -> Unit,
    onTapScreenshotChip: (RecentScreenshot) -> Unit,
    onTapScreenshotOcr: (RecentScreenshot) -> Unit,
    onDismissScreenshotChip: () -> Unit,

    onStartVoice: () -> Unit,
    onFinishVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onToggleVoiceMinimize: () -> Unit,
    onToggleVoicePause: () -> Unit = {},
    onToggleVoiceMultilingual: () -> Unit = {},
    onQuickVoicePolish: (WritingAction) -> Unit = {},
    onShowRawTranscript: () -> Unit = {},
    onDismissVoiceError: () -> Unit = {},
    onRetryVoice: () -> Unit = {},
    onOpenVoiceModelDownload: () -> Unit = {},
    inlineTranslateEnabled: Boolean = false,
    inlineTranslateTargetLocale: String = "en",
    inlineTranslatePreview: String = "",
    inlineTranslateLoading: Boolean = false,
    onApplyInlineTranslation: () -> Unit = {},
    onTriggerInlineTranslate: () -> Unit = {},
    onCloseInlineTranslate: () -> Unit = {},
    reduceAnimations: Boolean = false
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val density = LocalDensity.current

    val voiceActive = voiceState.isListening || voiceState.isProcessing
    val undoAvailable = proactiveUndo != null && prefs.proactiveUndo
    // Password manager inline suggestions (Bitwarden, Proton Pass, 1Password, etc.) ALWAYS
    // take top priority over lingering undo banners, smart-fill, paste chips, and predictions.
    val showAutofill = !inlineAutofillState.isEmpty && !voiceActive
    // Allow 2FA OTP clipboard chip to coexist beside pinned-only autofill vault icons
    // so users don't lose copied verification codes when a manager only shows its vault badge.
    val showOtpBesidePinnedAutofill = showAutofill &&
        inlineAutofillState.scrollableViews.isEmpty() &&
        clipboardVerificationCode &&
        !clipboardPreview.isNullOrBlank() &&
        clipboardTimestamp != null
    val showCloudStatus = !activeCloudLabel.isNullOrBlank() && !voiceActive && !showAutofill
    val showVoiceError = !showAutofill && !voiceActive && !voiceState.errorMessage.isNullOrBlank()
    val showVoiceDraft = !showAutofill && !voiceActive && !showCloudStatus && !showVoiceError &&
        !pendingVoiceDraft.isNullOrBlank()
    val hasSmartFill = suggestions.any { it.isSmartFill }
    val showNextWords = suggestions.any { it.isNextWord }
    val showUndo = !showCloudStatus && !showVoiceError && !showVoiceDraft && !showAutofill && undoAvailable && !showNextWords && !hasSmartFill
    val showClipboard = !showCloudStatus && !showVoiceError && !showVoiceDraft && !showAutofill && !undoAvailable &&
        (!hasSmartFill || clipboardSensitive || clipboardVerificationCode) && !clipboardPreview.isNullOrBlank()
    val showPasswordFallback = !showCloudStatus && !showVoiceError && !showVoiceDraft && !showAutofill &&
        !showClipboard && !showUndo && isPasswordField && !isTyping && prefs.inlineAutofillEnabled &&
        onOpenPasswordManager != null
    val showShot = !showCloudStatus && !showClipboard && !showVoiceError && !showVoiceDraft && !undoAvailable &&
        !showAutofill && !showPasswordFallback && !hasSmartFill &&
        recentScreenshot != null && prefs.screenshotSuggestionChip && !isTyping
    val showSuggestions = !showCloudStatus && !showVoiceError && !showVoiceDraft && !showUndo && !showShot &&
        !showAutofill && !showPasswordFallback && suggestions.isNotEmpty() &&
        (isTyping || showNextWords || hasSmartFill || suggestions.any { it.isMath || it.isShortcut || it.isGrammarFix })
    val showInlineTranslate = inlineTranslateEnabled && !voiceActive && !showAutofill && !isPasswordField && !showVoiceError && !showCloudStatus
    val middleKind = when {
        showInlineTranslate -> 5
        showCloudStatus || showVoiceError || showVoiceDraft || showUndo || showShot || showPasswordFallback -> 1
        showClipboard -> 4
        showAutofill -> 3
        showSuggestions -> 2
        else -> 0
    }
    val stripHeight = if (showAutofill) {
        InlineAutofillCoordinator.computeStripHeightDp(density.fontScale).dp
    } else {
        44.dp
    }

    // Avoid wrapping InlineAutofillStripHost in AnimatedContent/scaleIn(graphicsLayer), which
    // misaligns remote SurfaceView bounds & touch routing for third-party password managers.
    if (voiceActive) {
        Column(modifier = Modifier.fillMaxWidth()) {
            VoiceToolbarRow(
                prefs = prefs,
                voiceState = voiceState,
                activeCloudLabel = activeCloudLabel,
                reduceAnimations = reduceAnimations,
                onFinishVoice = onFinishVoice,
                onCancelVoice = onCancelVoice,
                onToggleMinimize = onToggleVoiceMinimize,
                onTogglePause = onToggleVoicePause,
                onToggleMultilingual = onToggleVoiceMultilingual
            )
            voiceState.missingModelNotice?.let { notice ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.voice_strip_missing_model_fmt,
                                notice.displayName.substringBefore(" ("),
                                notice.approxSizeMb
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button) {
                                    view.tapHaptic(prefs.hapticFeedback)
                                    onOpenVoiceModelDownload()
                                }
                        ) {
                            Text(
                                text = stringResource(R.string.voice_strip_download_btn),
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(stripHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FlatStripButton(
                icon = if (prefs.incognitoMode) Icons.Rounded.VisibilityOff else Icons.Rounded.GridView,
                contentDescription = stringResource(R.string.cd_tools_hub),
                hapticEnabled = prefs.hapticFeedback,
                onClick = onOpenToolsHub
            )

            if (showAutofill) {
                if (showOtpBesidePinnedAutofill && clipboardPreview != null && clipboardTimestamp != null) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InlineAutofillStripHost(
                            stripState = inlineAutofillState,
                            suppressSurfaces = suppressAutofillSurfaces,
                            modifier = Modifier.fillMaxHeight()
                        )
                        Surface(
                            color = kbColors.actionSurface.copy(alpha = 0.32f),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.clipboard_paste_suggestion),
                                    onClick = {
                                        view.tapHaptic(prefs.hapticFeedback)
                                        onPasteClipboard(clipboardTimestamp)
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 10.dp)
                                    .height(36.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                    tint = kbColors.keyText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.clipboard_verification_code, clipboardPreview),
                                    color = kbColors.keyText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    InlineAutofillStripHost(
                        stripState = inlineAutofillState,
                        suppressSurfaces = suppressAutofillSurfaces,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            } else {
                AnimatedContent(
                    targetState = middleKind,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        if (reduceAnimations) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            (fadeIn(TapwingMotion.fastEffects()) +
                                scaleIn(
                                    initialScale = 0.96f,
                                    animationSpec = TapwingMotion.fastSpatial()
                                )) togetherWith fadeOut(TapwingMotion.fastEffects())
                        }
                    },
                    label = "stripMiddle"
                ) { kind ->
                    when (kind) {
                        5 -> Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = kbColors.actionSurface.copy(alpha = 0.24f)
                            ) {
                                Text(
                                    text = "→ ${inlineTranslateTargetLocale.uppercase()}",
                                    color = kbColors.keyText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = kbColors.cardSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(enabled = !inlineTranslateLoading, role = Role.Button) {
                                        view.tapHaptic(prefs.hapticFeedback)
                                        if (inlineTranslatePreview.isNotBlank()) {
                                            onApplyInlineTranslation()
                                        } else {
                                            onTriggerInlineTranslate()
                                        }
                                    }
                            ) {
                                Text(
                                    text = when {
                                        inlineTranslateLoading -> stringResource(R.string.translate_inline_loading)
                                        inlineTranslatePreview.isNotBlank() -> inlineTranslatePreview
                                        else -> stringResource(R.string.translate_inline_tap_hint)
                                    },
                                    color = if (inlineTranslatePreview.isNotBlank()) kbColors.keyText else kbColors.keyHintText,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                            FlatStripButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close),
                                hapticEnabled = prefs.hapticFeedback,
                                onClick = onCloseInlineTranslate
                            )
                        }
                        4 -> if (clipboardPreview != null && clipboardTimestamp != null) {
                            val isProtectedChip = clipboardSensitive || clipboardVerificationCode
                            val chipIcon = when {
                                clipboardSensitive -> Icons.Rounded.Lock
                                clipboardVerificationCode -> Icons.Rounded.Key
                                clipboardCategory == ClipboardCategory.URL -> Icons.Rounded.Link
                                clipboardCategory == ClipboardCategory.EMAIL -> Icons.Rounded.Email
                                clipboardCategory == ClipboardCategory.PHONE -> Icons.Rounded.Phone
                                clipboardCategory == ClipboardCategory.ADDRESS -> Icons.Rounded.LocationOn
                                clipboardCategory == ClipboardCategory.CODE -> Icons.Rounded.Key
                                else -> Icons.Rounded.ContentPaste
                            }
                            val chipLabel = when {
                                clipboardSensitive -> stringResource(R.string.clipboard_sensitive_masked_chip, clipboardPreview)
                                clipboardVerificationCode -> stringResource(R.string.clipboard_verification_code, clipboardPreview)
                                else -> clipboardPreview
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = kbColors.actionSurface.copy(alpha = if (isProtectedChip) 0.32f else 0.24f),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f).clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.clipboard_paste_suggestion),
                                        onClick = {
                                            view.tapHaptic(prefs.hapticFeedback)
                                            onPasteClipboard(clipboardTimestamp)
                                        }
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp).height(36.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = chipIcon,
                                            contentDescription = null,
                                            tint = kbColors.keyText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = chipLabel,
                                            color = kbColors.keyText,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (isProtectedChip) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                FlatStripButton(
                                    icon = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.clipboard_dismiss_suggestion),
                                    hapticEnabled = prefs.hapticFeedback,
                                    onClick = { onDismissClipboard(clipboardTimestamp) }
                                )
                            }
                        }
                        2 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                SuggestionCells(
                                    suggestions = suggestions.take(3),
                                    hapticEnabled = prefs.hapticFeedback,
                                    onSelect = onSelectSuggestion,
                                    onLongPress = onLongPressSuggestion
                                )
                            }
                            if (showNextWords && undoAvailable) {
                                FlatStripButton(
                                    icon = Icons.AutoMirrored.Rounded.Undo,
                                    contentDescription = proactiveUndo.label,
                                    hapticEnabled = prefs.hapticFeedback,
                                    onClick = onTriggerUndo
                                )
                            }
                        }
                        1 -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (showCloudStatus && !activeCloudLabel.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = kbColors.actionSurface.copy(alpha = 0.28f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudUpload,
                                            contentDescription = null,
                                            tint = kbColors.keyText,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = activeCloudLabel,
                                            color = kbColors.keyText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (showVoiceError && !voiceState.errorMessage.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        modifier = Modifier.clickable {
                                            view.tapHaptic(prefs.hapticFeedback)
                                            onDismissVoiceError()
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.WarningAmber,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = voiceState.errorMessage,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = stringResource(R.string.cd_dismiss_message),
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    if (voiceState.canRetry) {
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = kbColors.actionSurface.copy(alpha = 0.24f),
                                            modifier = Modifier.clickable(role = Role.Button) {
                                                view.tapHaptic(prefs.hapticFeedback)
                                                onRetryVoice()
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = stringResource(R.string.btn_retry),
                                                    tint = kbColors.keyText,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.btn_retry),
                                                    color = kbColors.keyText,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (showVoiceDraft && !pendingVoiceDraft.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = kbColors.actionSurface.copy(alpha = 0.28f),
                                        modifier = Modifier.clickable(role = Role.Button) {
                                            view.tapHaptic(prefs.hapticFeedback)
                                            onRestoreVoiceDraft()
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Mic,
                                                contentDescription = null,
                                                tint = kbColors.keyText,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.voice_draft_restore_fmt, pendingVoiceDraft.take(36)),
                                                color = kbColors.keyText,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    FlatStripButton(
                                        icon = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.voice_draft_dismiss_cd),
                                        hapticEnabled = prefs.hapticFeedback,
                                        onClick = onDismissVoiceDraft
                                    )
                                }
                            }
                            if (showPasswordFallback && onOpenPasswordManager != null) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = kbColors.actionSurface.copy(alpha = 0.24f),
                                    modifier = Modifier.clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.autofill_open_password_manager_cd)
                                    ) {
                                        view.tapHaptic(prefs.hapticFeedback)
                                        onOpenPasswordManager()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Key,
                                            contentDescription = null,
                                            tint = kbColors.keyText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.autofill_open_password_manager),
                                            color = kbColors.keyText,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (proactiveUndo != null && showUndo) {
                                val undoInteraction = remember { MutableInteractionSource() }
                                Surface(
                                    shape = CircleShape,
                                    color = kbColors.cardAltSurface,
                                    modifier = Modifier
                                        .springPressScale(undoInteraction, pressedScale = 0.95f)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = undoInteraction,
                                            indication = ripple(),
                                            role = Role.Button
                                        ) {
                                            view.tapHaptic(prefs.hapticFeedback)
                                            onTriggerUndo()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                                            contentDescription = stringResource(R.string.btn_undo),
                                            tint = kbColors.keyText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = proactiveUndo.label,
                                            color = kbColors.keyText,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.cd_dismiss_undo),
                                            tint = kbColors.keyHintText,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable(role = Role.Button) {
                                                    view.tapHaptic(prefs.hapticFeedback)
                                                    onDismissUndo()
                                                }
                                        )
                                    }
                                }
                                if (proactiveUndo.reason == UndoReason.VOICE_INSERT && prefs.aiWritingToolsEnabled) {
                                    val quickActions = listOf(
                                        WritingAction.BULLET_LIST to stringResource(R.string.voice_quick_bullets),
                                        WritingAction.CONCISE to stringResource(R.string.voice_quick_shorter),
                                        WritingAction.PROFESSIONAL to stringResource(R.string.voice_quick_formal)
                                    )
                                    quickActions.forEach { (action, label) ->
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = kbColors.stripChipSurface,
                                            modifier = Modifier.clickable(role = Role.Button) {
                                                view.tapHaptic(prefs.hapticFeedback)
                                                onQuickVoicePolish(action)
                                            }
                                        ) {
                                            Text(
                                                text = label,
                                                color = kbColors.stripChipText,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                                if (proactiveUndo.reason == UndoReason.VOICE_INSERT &&
                                    proactiveUndo.rawTranscript.isNotBlank() &&
                                    proactiveUndo.rawTranscript != proactiveUndo.afterText
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = kbColors.stripChipSurface,
                                        modifier = Modifier.clickable(role = Role.Button) {
                                            view.tapHaptic(prefs.hapticFeedback)
                                            onShowRawTranscript()
                                        }
                                    ) {
                                        Text(
                                            text = stringResource(R.string.btn_raw_transcript),
                                            color = kbColors.stripChipText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            } else if (recentScreenshot != null && showShot) {
                                ScreenshotPreviewStripChip(
                                    shot = recentScreenshot,
                                    hapticEnabled = prefs.hapticFeedback,
                                    onPasteImage = { onTapScreenshotChip(recentScreenshot) },
                                    onPasteOcr = { onTapScreenshotOcr(recentScreenshot) },
                                    onDismiss = onDismissScreenshotChip
                                )
                            }
                        }
                        else -> QuickBarRow(
                            prefs = prefs,
                            onQuickAction = { action ->
                                view.tapHaptic(prefs.hapticFeedback)
                                onQuickAction(action)
                            },
                            onLongPressQuickBar = onLongPressQuickBar,
                            onHaptic = {
                                if (prefs.hapticFeedback) {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                }
                            }
                        )
                    }
                }
                }

                VoiceMicStripButton(
                    contentDescription = stringResource(R.string.cd_voice_mic),
                    hapticEnabled = prefs.hapticFeedback,
                    onTap = onStartVoice,
                    onHoldStart = onStartVoice,
                    onHoldRelease = onFinishVoice
                )
            }
        }
}

@Composable
private fun ScreenshotPreviewStripChip(
    shot: RecentScreenshot,
    hapticEnabled: Boolean,
    onPasteImage: () -> Unit,
    onPasteOcr: () -> Unit,
    onDismiss: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val context = LocalContext.current
    val view = LocalView.current
    val thumb by produceState<Bitmap?>(initialValue = null, shot.localImagePath, shot.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                if (!shot.localImagePath.isNullOrBlank()) {
                    BitmapFactory.decodeFile(shot.localImagePath, opts)
                } else {
                    context.contentResolver.openInputStream(shot.uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                }
            }.getOrNull()
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = kbColors.stripChipSurface,
            modifier = Modifier.clickable {
                view.tapHaptic(hapticEnabled)
                onPasteImage()
            }
        ) {
            Row(
                modifier = Modifier.padding(start = 5.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Screenshot,
                        contentDescription = null,
                        tint = kbColors.keyText,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.strip_paste_screenshot),
                    color = kbColors.stripChipText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = kbColors.cardAltSurface,
            modifier = Modifier.clickable {
                view.tapHaptic(hapticEnabled)
                onPasteOcr()
            }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = kbColors.keyText,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(R.string.strip_screenshot_ocr),
                    color = kbColors.keyText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = null,
            tint = kbColors.keyHintText,
            modifier = Modifier
                .size(16.dp)
                .clickable {
                    view.tapHaptic(hapticEnabled)
                    onDismiss()
                }
        )
    }
}

@Composable
private fun VoiceMicStripButton(
    contentDescription: String,
    hapticEnabled: Boolean,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldRelease: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(kbColors.modifierSurface)
            .pointerInput(hapticEnabled) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val quickUp = withTimeoutOrNull(260L) {
                        waitForUpOrCancellation()
                    }
                    if (quickUp != null) {
                        view.tapHaptic(hapticEnabled)
                        onTap()
                    } else {
                        if (hapticEnabled) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        onHoldStart()
                        waitForUpOrCancellation()
                        view.confirmHaptic(hapticEnabled)
                        onHoldRelease()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = contentDescription,
                tint = kbColors.keyText,
                modifier = Modifier.size(21.dp)
            )
            // Subtle 4-point sparkle accent beside the mic icon (M3 Expressive voice indicator)
            Canvas(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(9.dp)
            ) {
                val cx = size.width * 0.62f
                val cy = size.height * 0.36f
                val r = size.minDimension * 0.44f
                val inner = r * 0.32f
                val star = Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + inner, cy - inner)
                    lineTo(cx + r, cy)
                    lineTo(cx + inner, cy + inner)
                    lineTo(cx, cy + r)
                    lineTo(cx - inner, cy + inner)
                    lineTo(cx - r, cy)
                    lineTo(cx - inner, cy - inner)
                    close()
                }
                drawPath(path = star, color = kbColors.modifierText.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
private fun FlatStripButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    hapticEnabled: Boolean,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(38.dp)
            .springPressScale(interactionSource, pressedScale = 0.90f)
            .clip(CircleShape)
            .then(
                if (filled) Modifier.background(kbColors.modifierSurface) else Modifier
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = {
                    view.tapHaptic(hapticEnabled)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = kbColors.modifierText,
            modifier = Modifier.size(21.dp)
        )
    }
}

private fun SmartFillKind.icon() = when (this) {
    SmartFillKind.NAME -> Icons.Rounded.Person
    SmartFillKind.EMAIL -> Icons.Rounded.Email
    SmartFillKind.PHONE -> Icons.Rounded.Phone
    SmartFillKind.ADDRESS -> Icons.Rounded.LocationOn
    SmartFillKind.BIRTHDATE, SmartFillKind.AGE -> Icons.Rounded.Cake
    SmartFillKind.COMPANY -> Icons.Rounded.Business
    SmartFillKind.WEBSITE -> Icons.Rounded.Language
}

/** Suggestion strip cells with subtle vertical dividers, Smart-Fill badges, and long-press forget. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SuggestionCells(
    suggestions: List<SuggestionChip>,
    hapticEnabled: Boolean,
    onSelect: (SuggestionChip) -> Unit,
    onLongPress: (SuggestionChip) -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        suggestions.forEachIndexed { index, chip ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(kbColors.keyHintText.copy(alpha = 0.22f))
                )
            }
            val isSpecialPill = chip.isSmartFill || chip.isShortcut || chip.isMath
            val isStrongCandidate = chip.isCorrection || chip.isGrammarFix || isSpecialPill ||
                (suggestions.size >= 3 && index == 1)
            val label = when {
                chip.isShortcut -> "⚡ ${chip.text}"
                chip.isMath -> "🧮 ${chip.text}"
                else -> chip.text
            }
            val fillIcon = chip.smartFillKind?.icon()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 2.dp)
                    .clip(RoundedCornerShape(if (isSpecialPill) 18.dp else 12.dp))
                    .background(
                        when {
                            chip.isSmartFill -> kbColors.actionSurface.copy(alpha = 0.26f)
                            isSpecialPill -> kbColors.stripChipSurface
                            else -> Color.Transparent
                        }
                    )
                    .combinedClickable(
                        role = Role.Button,
                        onClick = {
                            view.tapHaptic(hapticEnabled)
                            onSelect(chip)
                        },
                        onLongClick = {
                            if (!chip.isSmartFill && !chip.isMath && !chip.isEmoji && !chip.isShortcut) {
                                if (hapticEnabled) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onLongPress(chip)
                            }
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (fillIcon != null) {
                        Icon(
                            imageVector = fillIcon,
                            contentDescription = null,
                            tint = kbColors.stripChipText.copy(alpha = 0.85f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = label,
                        color = if (isStrongCandidate) kbColors.keyText else kbColors.stripChipText.copy(alpha = 0.88f),
                        fontSize = if (chip.isSmartFill && label.length > 18) 13.5.sp else 15.sp,
                        fontWeight = if (isStrongCandidate) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickBarRow(
    prefs: TapwingPrefs,
    onQuickAction: (QuickBarAction) -> Unit,
    onLongPressQuickBar: () -> Unit,
    onHaptic: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val pinned = prefs.quickBarActions
    if (pinned.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = kbColors.modifierSurface.copy(alpha = 0.45f),
                modifier = Modifier.clickable(onClick = onLongPressQuickBar)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = kbColors.modifierText,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.strip_customize_bar),
                        color = kbColors.modifierText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        return
    }
    val rowModifier = if (pinned.size <= 5) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
    }
    Row(
        modifier = rowModifier,
        horizontalArrangement = if (pinned.size <= 5) Arrangement.SpaceEvenly else Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        pinned.forEach { action ->
            QuickIconPill(
                icon = action.icon(),
                contentDescription = action.title(),
                highlighted = action.isHighlighted(prefs),
                onClick = { onQuickAction(action) },
                onLongClick = {
                    onHaptic()
                    onLongPressQuickBar()
                }
            )
        }
    }
}

private val RAMBLER_BAR_MULTIPLIERS = floatArrayOf(0.45f, 0.72f, 0.96f, 0.68f, 1.0f, 0.76f, 0.48f)

@Composable
private fun RamblerWaveform(
    rmsDb: Float,
    isListening: Boolean,
    reduceAnimations: Boolean = false
) {
    val targetNormalized = (rmsDb / 12f).coerceIn(0.08f, 1f)
    val smoothedNormalizedState = animateFloatAsState(
        targetValue = targetNormalized,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "waveRms"
    )
    val animateWave = PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
        isListening = isListening,
        isPaused = false,
        isPowerSaveMode = reduceAnimations
    )
    val shimmerState = if (animateWave) {
        val transition = rememberInfiniteTransition(label = "ramblerWave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "wavePulse"
        )
    } else {
        null
    }
    val waveBrush = remember {
        Brush.verticalGradient(
            listOf(Color(0xFF4285F4), Color(0xFF9B72CB), Color(0xFFD96570))
        )
    }

    val barCount = RAMBLER_BAR_MULTIPLIERS.size
    val totalWidthDp = remember { (3f * barCount + 2.5f * (barCount - 1)).dp }

    Canvas(
        modifier = Modifier
            .width(totalWidthDp)
            .height(22.dp)
    ) {
        val shimmer = shimmerState?.value ?: 0.5f
        val normalized = smoothedNormalizedState.value
        val barWidthPx = 3.dp.toPx()
        val gapPx = 2.5.dp.toPx()
        val cornerPx = 1.5.dp.toPx()
        val cornerRadius = CornerRadius(cornerPx, cornerPx)
        val maxHeightPx = size.height

        for (idx in RAMBLER_BAR_MULTIPLIERS.indices) {
            val mult = RAMBLER_BAR_MULTIPLIERS[idx]
            val phase = if (idx % 2 == 0) shimmer else 1f - shimmer
            val fraction = if (isListening) {
                (0.22f + normalized * mult * (0.65f + 0.35f * phase)).coerceIn(0.2f, 1f)
            } else {
                (0.28f + 0.42f * phase).coerceIn(0.22f, 0.8f)
            }
            val barHeightPx = maxHeightPx * fraction
            val leftPx = idx * (barWidthPx + gapPx)
            val topPx = (maxHeightPx - barHeightPx) * 0.5f
            drawRoundRect(
                brush = waveBrush,
                topLeft = Offset(leftPx, topPx),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = cornerRadius
            )
        }
    }
}

@Composable
private fun VoiceToolbarRow(
    prefs: TapwingPrefs,
    voiceState: VoiceUiState,
    activeCloudLabel: String? = null,
    reduceAnimations: Boolean = false,
    onFinishVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onToggleMinimize: () -> Unit,
    onTogglePause: () -> Unit = {},
    onToggleMultilingual: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val pulseBg by animateColorAsState(
        targetValue = if (voiceState.isListening && !voiceState.isPaused) kbColors.actionSurface else kbColors.modifierSurface,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "voicePulseBg"
    )
    val animateDonePulse = PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
        isListening = voiceState.isListening,
        isPaused = voiceState.isPaused,
        isPowerSaveMode = reduceAnimations
    )
    val doneBreathState = if (animateDonePulse) {
        val pulseTransition = rememberInfiniteTransition(label = "voiceDonePulse")
        pulseTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.045f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "voiceDoneBreath"
        )
    } else {
        null
    }
    val cancelInteraction = remember { MutableInteractionSource() }
    val pauseInteraction = remember { MutableInteractionSource() }
    val minInteraction = remember { MutableInteractionSource() }
    val doneInteraction = remember { MutableInteractionSource() }
    val previewScroll = rememberScrollState()
    val badgeText = voiceState.engineLabel?.takeIf { it.isNotBlank() }
        ?: if (voiceState.isCloud) "Cloud" else stringResource(R.string.voice_badge_local)

    val timerText = if (voiceState.isListening) {
        val m = voiceState.elapsedSeconds / 60
        val s = voiceState.elapsedSeconds % 60
        "%02d:%02d · ".format(m, s)
    } else {
        ""
    }
    val statusText = when {
        voiceState.isPaused -> stringResource(R.string.voice_paused)
        !voiceState.processingLabel.isNullOrBlank() -> voiceState.processingLabel
        voiceState.partialText.isNotBlank() -> voiceState.partialText
        voiceState.isProcessing && voiceState.isLocalWhisper -> stringResource(R.string.voice_processing_local)
        voiceState.isProcessing -> stringResource(R.string.voice_tidying_up)
        else -> "$timerText${stringResource(R.string.voice_hint_finish)}"
    }

    LaunchedEffect(statusText, voiceState.partialText) {
        if (voiceState.partialText.isNotBlank()) {
            previewScroll.animateScrollTo(previewScroll.maxValue)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .springPressScale(cancelInteraction, pressedScale = 0.92f)
                .clip(CircleShape)
                .background(kbColors.keySurface)
                .clickable(interactionSource = cancelInteraction, indication = ripple()) {
                    view.tapHaptic(prefs.hapticFeedback)
                    onCancelVoice()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_voice_cancel),
                tint = kbColors.keyText,
                modifier = Modifier.size(18.dp)
            )
        }

        if (prefs.voiceMinimizeButton) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .springPressScale(minInteraction, pressedScale = 0.92f)
                    .clip(CircleShape)
                    .background(kbColors.keySurface)
                    .clickable(interactionSource = minInteraction, indication = ripple()) {
                        view.tapHaptic(prefs.hapticFeedback)
                        onToggleMinimize()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (voiceState.isMinimized) {
                        Icons.Rounded.KeyboardArrowUp
                    } else {
                        Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = stringResource(R.string.cd_voice_minimize),
                    tint = kbColors.keyText,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        RamblerWaveform(
            rmsDb = if (voiceState.isPaused) 0f else voiceState.rmsDb,
            isListening = voiceState.isListening && !voiceState.isPaused,
            reduceAnimations = reduceAnimations
        )

        if (voiceState.isLocalWhisper || voiceState.isCloud || voiceState.isAndroidOffline || !voiceState.engineLabel.isNullOrBlank() || !activeCloudLabel.isNullOrBlank()) {
            val resolvedBadge = if (!activeCloudLabel.isNullOrBlank() && voiceState.isCloud) {
                activeCloudLabel
            } else {
                badgeText
            }
            val usesCloudTransport = voiceState.isCloud || voiceState.isSystemCloudFallback || !activeCloudLabel.isNullOrBlank()
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (voiceState.isSystemCloudFallback) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    kbColors.actionSurface.copy(alpha = 0.22f)
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (usesCloudTransport) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            tint = if (voiceState.isSystemCloudFallback) MaterialTheme.colorScheme.onTertiaryContainer else kbColors.keyText,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    Text(
                        text = resolvedBadge,
                        color = if (voiceState.isSystemCloudFallback) MaterialTheme.colorScheme.onTertiaryContainer else kbColors.keyText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }

        val langPillText = if (prefs.voiceMultilingualCodeSwitching) {
            voiceState.multilingualLabel?.takeIf { it.isNotBlank() } ?: "DE+EN"
        } else {
            KeyboardLocales.baseLang(prefs.activeLocale).uppercase()
        }
        val langPillLabel = if (prefs.voiceMultilingualCodeSwitching) {
            stringResource(R.string.voice_lang_multilingual_on, langPillText)
        } else {
            stringResource(R.string.voice_lang_single, langPillText)
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (prefs.voiceMultilingualCodeSwitching) {
                kbColors.actionSurface.copy(alpha = 0.30f)
            } else {
                kbColors.modifierSurface.copy(alpha = 0.65f)
            },
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClickLabel = langPillLabel) {
                    view.tapHaptic(prefs.hapticFeedback)
                    onToggleMultilingual()
                }
        ) {
            Text(
                text = langPillText,
                color = kbColors.keyText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        if (voiceState.partialText.isNotBlank() && !voiceState.isPaused) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(previewScroll),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = statusText,
                    color = kbColors.keyText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        } else {
            Text(
                text = statusText,
                color = kbColors.keyText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        if (voiceState.canPause && voiceState.isListening) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .springPressScale(pauseInteraction, pressedScale = 0.92f)
                    .clip(CircleShape)
                    .background(if (voiceState.isPaused) kbColors.actionSurface.copy(alpha = 0.32f) else kbColors.modifierSurface)
                    .clickable(interactionSource = pauseInteraction, indication = ripple()) {
                        view.tapHaptic(prefs.hapticFeedback)
                        onTogglePause()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (voiceState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = stringResource(
                        if (voiceState.isPaused) R.string.cd_voice_resume else R.string.cd_voice_pause
                    ),
                    tint = kbColors.modifierText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Luminous glowing active voice pill (matching M3 Expressive glowing mic/finish pill)
        val glowPulse = ((doneBreathState?.value ?: 1.0f) - 1.0f) / 0.045f
        val rmsBoost = if (voiceState.isListening && !voiceState.isPaused) {
            (voiceState.rmsDb / 14f).coerceIn(0f, 0.45f)
        } else 0f
        val auraAlpha = if (voiceState.isListening && !voiceState.isPaused) {
            (0.32f + 0.16f * glowPulse + rmsBoost * 0.25f).coerceIn(0.20f, 0.65f)
        } else 0f
        val auraColor = kbColors.actionSurface
        Box(
            modifier = Modifier
                .drawBehind {
                    if (auraAlpha > 0.01f) {
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        val radius = size.width * (0.78f + 0.12f * glowPulse + rmsBoost * 0.14f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    auraColor.copy(alpha = auraAlpha),
                                    auraColor.copy(alpha = auraAlpha * 0.42f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = radius
                            ),
                            radius = radius,
                            center = center
                        )
                    }
                }
                .size(width = 48.dp, height = 34.dp)
                .graphicsLayer {
                    val scale = doneBreathState?.value ?: 1.0f
                    scaleX = scale
                    scaleY = scale
                }
                .springPressScale(doneInteraction, pressedScale = 0.92f)
                .clip(RoundedCornerShape(percent = 50))
                .background(pulseBg)
                .clickable(interactionSource = doneInteraction, indication = ripple()) {
                    view.confirmHaptic(prefs.hapticFeedback)
                    onFinishVoice()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (voiceState.isListening && !voiceState.isPaused) {
                    Icons.Rounded.Mic
                } else {
                    Icons.Rounded.Check
                },
                contentDescription = stringResource(R.string.cd_voice_done),
                tint = kbColors.actionText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickIconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(38.dp)
            .springPressScale(interactionSource, pressedScale = 0.94f)
            .clip(CircleShape)
            .background(
                if (highlighted) kbColors.actionSurface.copy(alpha = 0.24f)
                else Color.Transparent
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick,
                onLongClick = onLongClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (highlighted) kbColors.actionSurface else kbColors.keyText,
            modifier = Modifier.size(21.dp)
        )
    }
}
