// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.settings.springPressScale
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.voice.VoiceUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

private val VOICE_WAVEFORM_BAR_MULTIPLIERS = floatArrayOf(0.45f, 0.72f, 0.96f, 0.68f, 1.0f, 0.76f, 0.48f)

/**
 * Voice state without the 20 Hz `rmsDb` level. Callers project the voice
 * flow through this function into a `stateIn(..., distinctUntilChanged())`
 * StateFlow, so rms-only emissions never invalidate them (or KeyboardGrid).
 * Only the waveform / glow leaf reads the raw rmsDb.
 */
internal fun structuralVoiceState(state: VoiceUiState): VoiceUiState = state.copy(rmsDb = 0f)

internal const val HOLD_TO_TALK_THRESHOLD_MS = 260L

internal enum class InitialMicPressOutcome {
    QUICK_TAP,
    HOLD_TRIGGERED,
    CANCELLED
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.awaitInitialPressOutcome(
    pointerId: PointerId,
    buttonSize: IntSize,
    timeoutMs: Long = HOLD_TO_TALK_THRESHOLD_MS
): InitialMicPressOutcome {
    val result = withTimeoutOrNull<InitialMicPressOutcome>(timeoutMs) {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == pointerId }
                ?: return@withTimeoutOrNull InitialMicPressOutcome.CANCELLED
            if (!change.pressed) {
                return@withTimeoutOrNull if (change.isConsumed) {
                    InitialMicPressOutcome.CANCELLED
                } else {
                    change.consume()
                    InitialMicPressOutcome.QUICK_TAP
                }
            }
            if (change.isConsumed) {
                return@withTimeoutOrNull InitialMicPressOutcome.CANCELLED
            }
            val pos = change.position
            val outOfBounds = pos.x < 0f || pos.y < 0f ||
                pos.x > buttonSize.width.toFloat() || pos.y > buttonSize.height.toFloat()
            if (outOfBounds) {
                return@withTimeoutOrNull InitialMicPressOutcome.CANCELLED
            }
        }
        InitialMicPressOutcome.CANCELLED
    }
    return result ?: InitialMicPressOutcome.HOLD_TRIGGERED
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.awaitPointerRelease(
    pointerId: PointerId
): Boolean {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return false
        if (!change.pressed) {
            change.consume()
            return true
        }
    }
}

@Composable
internal fun VoiceMicStripButton(
    contentDescription: String,
    hapticEnabled: Boolean,
    onTap: () -> Unit,
    onHoldStart: () -> Boolean,
    onHoldRelease: () -> Unit,
    visible: Boolean = true,
    isVoiceActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val currentHapticEnabled by rememberUpdatedState(hapticEnabled)
    val currentVoiceActive by rememberUpdatedState(isVoiceActive)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldRelease by rememberUpdatedState(onHoldRelease)

    val containerModifier = modifier
        .size(40.dp)
        .clip(CircleShape)
        .then(if (visible) Modifier.background(kbColors.keySurface) else Modifier)
        .testTag("voice_mic_button")
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (currentVoiceActive) return@awaitEachGesture
                val outcome = awaitInitialPressOutcome(
                    pointerId = down.id,
                    buttonSize = size,
                    timeoutMs = HOLD_TO_TALK_THRESHOLD_MS
                )
                when (outcome) {
                    InitialMicPressOutcome.QUICK_TAP -> {
                        view.tapHaptic(currentHapticEnabled)
                        currentOnTap()
                    }
                    InitialMicPressOutcome.CANCELLED -> Unit
                    InitialMicPressOutcome.HOLD_TRIGGERED -> {
                        if (currentHapticEnabled) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        val started = currentOnHoldStart()
                        val released = awaitPointerRelease(down.id)
                        if (started) {
                            if (released) {
                                view.confirmHaptic(currentHapticEnabled)
                            }
                            currentOnHoldRelease()
                        }
                    }
                }
            }
        }

    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        if (visible) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = contentDescription,
                    tint = kbColors.keyText,
                    modifier = Modifier.size(21.dp)
                )
                // Subtle 4-point sparkle accent beside the mic icon (M3 Expressive voice indicator)
                val sparkleColorState = rememberUpdatedState(kbColors.modifierText)
                Spacer(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(9.dp)
                        .drawWithCache {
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
                            onDrawBehind {
                                drawPath(path = star, color = sparkleColorState.value.copy(alpha = 0.85f))
                            }
                        }
                )
            }
        }
    }
}

@Composable
internal fun VoiceWaveform(
    rmsDb: Float,
    isListening: Boolean,
    allowAnimation: Boolean
) {
    val latestRmsDb by rememberUpdatedState(rmsDb)
    VoiceWaveform(
        rmsDbProvider = { latestRmsDb },
        isListening = isListening,
        allowAnimation = allowAnimation
    )
}

@Composable
internal fun VoiceWaveform(
    rmsDbProvider: () -> Float,
    isListening: Boolean,
    allowAnimation: Boolean
) {
    val smoothedNormalizedAnim = remember { Animatable(0.08f) }
    LaunchedEffect(rmsDbProvider) {
        snapshotFlow { (rmsDbProvider() / 12f).coerceIn(0.08f, 1f) }
            .collectLatest { target ->
                smoothedNormalizedAnim.animateTo(
                    targetValue = target,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium)
                )
            }
    }
    val shimmerState = if (allowAnimation) {
        val transition = rememberInfiniteTransition(label = "voiceWave")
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

    val barCount = VOICE_WAVEFORM_BAR_MULTIPLIERS.size
    val totalWidthDp = remember { (3f * barCount + 2.5f * (barCount - 1)).dp }

    Spacer(
        modifier = Modifier
            .width(totalWidthDp)
            .height(22.dp)
            .drawWithCache {
                val barWidthPx = 3.dp.toPx()
                val gapPx = 2.5.dp.toPx()
                val cornerPx = 1.5.dp.toPx()
                val cornerRadius = CornerRadius(cornerPx, cornerPx)
                val maxHeightPx = size.height
                onDrawBehind {
                    val shimmer = shimmerState?.value ?: 0.5f
                    val normalized = smoothedNormalizedAnim.value

                    for (idx in VOICE_WAVEFORM_BAR_MULTIPLIERS.indices) {
                        val mult = VOICE_WAVEFORM_BAR_MULTIPLIERS[idx]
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
    )
}

@Composable
internal fun VoiceToolbarRow(
    prefs: TapwingPrefs,
    voiceState: VoiceUiState,
    voiceStateFlow: StateFlow<VoiceUiState>,
    activeCloudLabel: String? = null,
    allowWaveAnimation: Boolean,
    allowDonePulse: Boolean,
    onFinishVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onToggleMinimize: () -> Unit,
    onTogglePause: () -> Unit = {},
    onToggleMultilingual: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    // Only draw/layout lambdas read rawVoiceStateState.value.rmsDb so 20 Hz
    // rms emissions never recompose VoiceToolbarRow; structural callers above
    // collect structuralVoiceState and never invalidate on rms changes.
    val rawVoiceStateState = voiceStateFlow.collectAsState()
    val rmsDbProvider: () -> Float = remember(rawVoiceStateState, voiceState.isPaused) {
        { if (voiceState.isPaused) 0f else rawVoiceStateState.value.rmsDb }
    }
    val pulseBgState = animateColorAsState(
        targetValue = if (voiceState.isListening && !voiceState.isPaused) kbColors.actionSurface else kbColors.modifierSurface,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "voicePulseBg"
    )
    val doneBreathState = if (allowDonePulse) {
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

        VoiceWaveform(
            rmsDbProvider = rmsDbProvider,
            isListening = voiceState.isListening && !voiceState.isPaused,
            allowAnimation = allowWaveAnimation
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
        val isActiveListening = voiceState.isListening && !voiceState.isPaused
        val auraColor = kbColors.actionSurface
        Box(
            modifier = Modifier
                .drawBehind {
                    if (isActiveListening) {
                        val glowPulse = ((doneBreathState?.value ?: 1.0f) - 1.0f) / 0.045f
                        val rmsBoost = (rawVoiceStateState.value.rmsDb / 14f).coerceIn(0f, 0.45f)
                        val auraAlpha = (0.32f + 0.16f * glowPulse + rmsBoost * 0.25f)
                            .coerceIn(0.20f, 0.65f)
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
                }
                .size(width = 48.dp, height = 34.dp)
                .graphicsLayer {
                    val scale = doneBreathState?.value ?: 1.0f
                    scaleX = scale
                    scaleY = scale
                }
                .springPressScale(doneInteraction, pressedScale = 0.92f)
                .clip(RoundedCornerShape(percent = 50))
                .drawBehind {
                    drawRect(pulseBgState.value)
                }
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
