// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.ui.keyboard.RichHapticsEngine
import java.util.function.Consumer

internal const val LIQUID_GLASS_SURFACE_BLUR_DP = 18f
internal const val LIQUID_GLASS_WINDOW_BLUR_DP = 24f

@Immutable
internal data class LiquidGlassBlurState(
    val hardwareBlurEnabled: Boolean,
    val surfaceBlurRadiusDp: Float,
    val windowBlurRadiusDp: Float
)

/**
 * Pure blur decision for Liquid Glass surfaces (Issue #291).
 * Delegates strictly to [RichHapticsEngine.shouldUseHardwareBlur] so API < 31,
 * power-save mode, and high-contrast mode always fall back to the static glass look.
 */
internal fun resolveLiquidGlassBlurState(
    appleLiquidGlass: Boolean,
    apiLevel: Int,
    powerSaveMode: Boolean,
    highContrast: Boolean,
    crossWindowBlurEnabled: Boolean = false
): LiquidGlassBlurState {
    val enabled = appleLiquidGlass && RichHapticsEngine.shouldUseHardwareBlur(
        apiLevel = apiLevel,
        powerSaveMode = powerSaveMode,
        highContrast = highContrast
    )
    return LiquidGlassBlurState(
        hardwareBlurEnabled = enabled,
        surfaceBlurRadiusDp = if (enabled) LIQUID_GLASS_SURFACE_BLUR_DP else 0f,
        windowBlurRadiusDp = if (enabled && crossWindowBlurEnabled) LIQUID_GLASS_WINDOW_BLUR_DP else 0f
    )
}

internal fun Modifier.liquidGlassBlurLayer(
    blurState: LiquidGlassBlurState
): Modifier {
    if (!blurState.hardwareBlurEnabled ||
        blurState.surfaceBlurRadiusDp <= 0f ||
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S
    ) {
        return this
    }
    return this.graphicsLayer {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radiusPx = blurState.surfaceBlurRadiusDp.dp.toPx()
            if (radiusPx > 0f) {
                renderEffect = RenderEffect
                    .createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            }
        }
    }
}

@Composable
private fun rememberPowerSaveMode(context: Context): Boolean {
    val isEditMode = LocalView.current.isInEditMode
    val appContext = remember(context) { context.applicationContext ?: context }
    var powerSave by remember(appContext, isEditMode) {
        mutableStateOf(
            if (isEditMode) false
            else runCatching {
                appContext.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            }.getOrDefault(false)
        )
    }
    if (!isEditMode) {
        DisposableEffect(appContext) {
            val powerManager = runCatching {
                appContext.getSystemService(PowerManager::class.java)
            }.getOrNull()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    powerSave = powerManager?.isPowerSaveMode == true
                }
            }
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            val registered = runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                true
            }.getOrDefault(false)
            powerSave = powerManager?.isPowerSaveMode == true
            onDispose {
                if (registered) {
                    try {
                        appContext.unregisterReceiver(receiver)
                    } catch (_: IllegalArgumentException) {
                        // Already unregistered.
                    }
                }
            }
        }
    }
    return powerSave
}

@Composable
private fun rememberCrossWindowBlurEnabled(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val isEditMode = LocalView.current.isInEditMode
    if (isEditMode) return false
    val appContext = remember(context) { context.applicationContext ?: context }
    val windowManager = remember(appContext) {
        runCatching { appContext.getSystemService(WindowManager::class.java) }.getOrNull()
    }
    var enabled by remember(windowManager) {
        mutableStateOf(
            runCatching { windowManager?.isCrossWindowBlurEnabled == true }.getOrDefault(false)
        )
    }
    DisposableEffect(windowManager) {
        val wm = windowManager ?: return@DisposableEffect onDispose {}
        val listener = Consumer<Boolean> { blurEnabled -> enabled = blurEnabled }
        val registered = runCatching {
            wm.addCrossWindowBlurEnabledListener(ContextCompat.getMainExecutor(appContext), listener)
            true
        }.getOrDefault(false)
        enabled = runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
        onDispose {
            if (registered) {
                try {
                    wm.removeCrossWindowBlurEnabledListener(listener)
                } catch (_: RuntimeException) {
                    // WindowManager listener no longer registered or service tearing down.
                }
            }
        }
    }
    return enabled
}

@Immutable
data class TapwingKeyboardColors(
    val isDark: Boolean,
    val appleLiquidGlass: Boolean,
    val boardBackground: Color,
    val boardGradientBottom: Color,
    val keySurface: Color,
    val keyPressed: Color,
    val keyText: Color,
    val keyHintText: Color,
    val keyBorder: Color,
    val keyGlassHighlight: Color,
    val modifierSurface: Color,
    val modifierText: Color,
    val spacebarSurface: Color,
    val actionSurface: Color,
    val actionText: Color,
    val accentForeground: Color = actionSurface,
    val stripChipSurface: Color,
    val stripChipText: Color,
    val cardSurface: Color,
    val cardAltSurface: Color,
    val enterKeySurface: Color = modifierSurface,
    val enterKeyText: Color = modifierText,
    val emojiPanelBackground: Color = boardBackground,
    val toolsTileSurface: Color = cardSurface,
    val hardwareBlurEnabled: Boolean = false,
    val hardwareBlurRadiusDp: Float = 0f,
    val windowBlurRadiusDp: Float = 0f
)

val LocalTapwingKeyboardColors = staticCompositionLocalOf {
    TapwingKeyboardColors(
        isDark = true,
        appleLiquidGlass = false,
        boardBackground = Color(0xFF18191E),
        boardGradientBottom = Color(0xFF18191E),
        keySurface = Color(0xFF292C33),
        keyPressed = Color(0xFF3E4352),
        keyText = Color(0xFFE8EBF2),
        keyHintText = Color(0xFF9BA1B5),
        keyBorder = Color(0x00000000),
        keyGlassHighlight = Color(0x20FFFFFF),
        modifierSurface = Color(0xFF353B4B),
        modifierText = Color(0xFFE0E4F0),
        spacebarSurface = Color(0xFF292C33),
        actionSurface = Color(0xFFB0BEE6),
        actionText = Color(0xFF1B233B),
        stripChipSurface = Color(0xFF292C33),
        stripChipText = Color(0xFFE8EBF2),
        cardSurface = Color(0xFF24262F),
        cardAltSurface = Color(0xFF2E313C),
        enterKeySurface = Color(0xFF353B4B),
        enterKeyText = Color(0xFFE0E4F0),
        emojiPanelBackground = Color(0xFF18191E),
        toolsTileSurface = Color(0xFF22242C)
    )
}

val LocalTapwingIsDark = staticCompositionLocalOf { false }

/**
 * Pixel / Android 16 Material 3 Expressive canvas color:
 * subtle tonal surface in light mode so white cards pop cleanly, deep true surface in dark mode.
 */
@Composable
fun pixelCanvasColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (LocalTapwingIsDark.current) scheme.surface else scheme.surfaceContainer
}

/**
 * Pixel / Android 16 Material 3 Expressive card color:
 * crisp elevated white in light mode, elevated tonal container in dark mode.
 */
@Composable
fun pixelCardColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (LocalTapwingIsDark.current) scheme.surfaceContainerLow else scheme.surfaceContainerLowest
}

/**
 * Official Material 3 Expressive spring physics tokens for spatial movement and smooth effects.
 *
 * Tuned "buttery" pass: higher damping ratios with brisk
 * stiffness give a tiny, controlled settle instead of a jelly bounce, and
 * effects springs keep a hint of life (0.92-0.95) rather than dead critically
 * damped snaps — fast, but never abrupt.
 */
object TapwingMotion {
    fun <T> fastSpatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.85f, stiffness = 950f)

    fun <T> defaultSpatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.85f, stiffness = 520f)

    fun <T> slowSpatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.88f, stiffness = 300f)

    fun <T> fastEffects(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.92f, stiffness = 4200f)

    fun <T> defaultEffects(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.92f, stiffness = 2000f)

    fun <T> slowEffects(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.95f, stiffness = 1100f)

    /** Key-cap press/release morph: near-immediate yet soft, minimal overshoot. */
    fun <T> keyPress(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.84f, stiffness = 1350f)
}

private val TapwingExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val TapwingExpressiveTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 36.sp,
        lineHeight = 44.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.8).sp
    ),
    headlineLarge = TextStyle(
        fontSize = 32.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.6).sp
    ),
    headlineMedium = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.15.sp
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp
    )
)

private val SlateLightScheme = lightColorScheme(
    primary = Color(0xFF3B5998),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E3F8),
    onPrimaryContainer = Color(0xFF112244),
    secondary = Color(0xFF566074),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E8F2),
    onSecondaryContainer = Color(0xFF1A2334),
    tertiary = Color(0xFF6A538C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDDCFF),
    onTertiaryContainer = Color(0xFF250F44),
    background = Color(0xFFEEF1F6),
    onBackground = Color(0xFF16181D),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF16181D),
    surfaceVariant = Color(0xFFE1E6EF),
    onSurfaceVariant = Color(0xFF50596A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F5FA),
    surfaceContainer = Color(0xFFEEF1F6),
    surfaceContainerHigh = Color(0xFFE6EAF2),
    surfaceContainerHighest = Color(0xFFDDE2EC),
    outline = Color(0xFF747C8C),
    outlineVariant = Color(0xFFC4CAD6)
)

private val SlateDarkScheme = darkColorScheme(
    primary = Color(0xFFB0BEE6),
    onPrimary = Color(0xFF1B233B),
    primaryContainer = Color(0xFF363B4C),
    onPrimaryContainer = Color(0xFFECEEF4),
    secondary = Color(0xFFBCC4DC),
    onSecondary = Color(0xFF272E42),
    secondaryContainer = Color(0xFF2A2C33),
    onSecondaryContainer = Color(0xFFD6DCF0),
    tertiary = Color(0xFFD3BCEE),
    onTertiary = Color(0xFF392654),
    tertiaryContainer = Color(0xFF503B6C),
    onTertiaryContainer = Color(0xFFEDDCFF),
    background = Color(0xFF18191E),
    onBackground = Color(0xFFE8EBF2),
    surface = Color(0xFF18191E),
    onSurface = Color(0xFFE8EBF2),
    surfaceVariant = Color(0xFF292C33),
    onSurfaceVariant = Color(0xFF9BA1B5),
    surfaceContainerLowest = Color(0xFF121318),
    surfaceContainerLow = Color(0xFF1E2027),
    surfaceContainer = Color(0xFF24262F),
    surfaceContainerHigh = Color(0xFF292C33),
    surfaceContainerHighest = Color(0xFF353B4B),
    outline = Color(0xFF8B92A8),
    outlineVariant = Color(0xFF3E4354)
)

private val AppleLightScheme = lightColorScheme(
    primary = Color(0xFF007AFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6EAFF),
    onPrimaryContainer = Color(0xFF002B5C),
    secondary = Color(0xFF34C759),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE5E5EA),
    onSecondaryContainer = Color(0xFF1C1C1E),
    tertiary = Color(0xFF5856D6),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE6E5FF),
    onTertiaryContainer = Color(0xFF19175E),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFF9F9FB),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFE9E9EF),
    onSurfaceVariant = Color(0xFF636366),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F6FA),
    surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFE8E8EE),
    surfaceContainerHighest = Color(0xFFDFDFE6),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFC7C7CC)
)

private val AppleDarkScheme = darkColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1C3A5E),
    onPrimaryContainer = Color(0xFFD6EAFF),
    secondary = Color(0xFF30D158),
    onSecondary = Color(0xFF00290C),
    secondaryContainer = Color(0xFF2C2C2E),
    onSecondaryContainer = Color(0xFFE5E5EA),
    tertiary = Color(0xFF7D7AFF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF2E2C5E),
    onTertiaryContainer = Color(0xFFE5E4FF),
    background = Color(0xFF0B0B0D),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF0B0B0D),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF98989F),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF242426),
    surfaceContainerHigh = Color(0xFF2C2C2F),
    surfaceContainerHighest = Color(0xFF3A3A3D),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFF38383A)
)

private val LavenderLightScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    background = Color(0xFFF3EDF7),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FA),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0)
)

private val LavenderDarkScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    background = Color(0xFF141218),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F)
)

private val CobaltLightScheme = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF535F70),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3EBF6),
    onSecondaryContainer = Color(0xFF121C2B),
    tertiary = Color(0xFF0B7E74),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC3F2EB),
    onTertiaryContainer = Color(0xFF00201C),
    background = Color(0xFFEFF3FA),
    onBackground = Color(0xFF101828),
    surface = Color(0xFFF8FAFE),
    onSurface = Color(0xFF101828),
    surfaceVariant = Color(0xFFE2E8F2),
    onSurfaceVariant = Color(0xFF444F5E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F6FC),
    surfaceContainer = Color(0xFFEFF3FA),
    surfaceContainerHigh = Color(0xFFE6ECF6),
    surfaceContainerHighest = Color(0xFFDCE4F0),
    outline = Color(0xFF727C8C),
    outlineVariant = Color(0xFFC2CCD9)
)

private val CobaltDarkScheme = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF002D6B),
    primaryContainer = Color(0xFF174EA6),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFBDC7D8),
    onSecondary = Color(0xFF263041),
    secondaryContainer = Color(0xFF243042),
    onSecondaryContainer = Color(0xFFD9E3F3),
    tertiary = Color(0xFF7CD9CF),
    onTertiary = Color(0xFF003731),
    tertiaryContainer = Color(0xFF005048),
    onTertiaryContainer = Color(0xFFC3F2EB),
    background = Color(0xFF0F1217),
    onBackground = Color(0xFFF3F5F8),
    surface = Color(0xFF0F1217),
    onSurface = Color(0xFFF3F5F8),
    surfaceVariant = Color(0xFF202834),
    onSurfaceVariant = Color(0xFFAAB3C0),
    surfaceContainerLowest = Color(0xFF0A0C10),
    surfaceContainerLow = Color(0xFF171C24),
    surfaceContainer = Color(0xFF1D232D),
    surfaceContainerHigh = Color(0xFF272E3B),
    surfaceContainerHighest = Color(0xFF323B4A),
    outline = Color(0xFF8B95A7),
    outlineVariant = Color(0xFF3E4757)
)

private val AmoledDarkScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF26125A),
    primaryContainer = Color(0xFF4A3485),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF2D273B),
    secondaryContainer = Color(0xFF272432),
    onSecondaryContainer = Color(0xFFE9E2F5),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF5D3542),
    onTertiaryContainer = Color(0xFFFFD8E4),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F5),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F5),
    surfaceVariant = Color(0xFF191920),
    onSurfaceVariant = Color(0xFFB4B4C2),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF121216),
    surfaceContainer = Color(0xFF18181E),
    surfaceContainerHigh = Color(0xFF22222A),
    surfaceContainerHighest = Color(0xFF2D2D36),
    outline = Color(0xFF8E8D9B),
    outlineVariant = Color(0xFF343440)
)

@Composable
fun TapwingTheme(
    themeMode: ThemeMode = ThemeMode.SLATE,
    darkModePreference: DarkModePreference = DarkModePreference.DARK,
    appleModeEnabled: Boolean = false,
    highContrast: Boolean = false,
    animateThemeTransitions: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (darkModePreference) {
        DarkModePreference.SYSTEM -> systemDark || themeMode == ThemeMode.AMOLED_DARK
        DarkModePreference.LIGHT -> false
        DarkModePreference.DARK -> true
    }

    val context = LocalContext.current
    val baseColorScheme: ColorScheme = remember(context, themeMode, useDark, appleModeEnabled) {
        if (appleModeEnabled) {
            if (useDark) AppleDarkScheme else AppleLightScheme
        } else {
            when (themeMode) {
                ThemeMode.DYNAMIC -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                    } else {
                        if (useDark) SlateDarkScheme else SlateLightScheme
                    }
                }
                ThemeMode.SLATE -> if (useDark) SlateDarkScheme else SlateLightScheme
                ThemeMode.EXPRESSIVE_LAVENDER -> if (useDark) LavenderDarkScheme else LavenderLightScheme
                ThemeMode.COBALT -> if (useDark) CobaltDarkScheme else CobaltLightScheme
                ThemeMode.AMOLED_DARK -> if (useDark) AmoledDarkScheme else SlateLightScheme
            }
        }
    }

    val targetColorScheme: ColorScheme = remember(baseColorScheme, highContrast, useDark) {
        if (!highContrast) baseColorScheme
        else if (useDark) baseColorScheme.copy(
            primary = Color(0xFF4DA3FF),
            onPrimary = Color(0xFF000000),
            surface = Color(0xFF000000),
            onSurface = Color(0xFFFFFFFF),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF121212),
            surfaceContainer = Color(0xFF1A1A1A),
            surfaceContainerHigh = Color(0xFF242424),
            surfaceContainerHighest = Color(0xFF2E2E2E),
            surfaceVariant = Color(0xFF1A1A1A),
            onSurfaceVariant = Color(0xFFE0E0E0)
        ) else baseColorScheme.copy(
            primary = Color(0xFF004BB5),
            onPrimary = Color(0xFFFFFFFF),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF000000),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF2F2F2),
            surfaceContainer = Color(0xFFEAEAEA),
            surfaceContainerHigh = Color(0xFFE0E0E0),
            surfaceContainerHighest = Color(0xFFD6D6D6),
            surfaceVariant = Color(0xFFE6E6E6),
            onSurfaceVariant = Color(0xFF1A1A1A)
        )
    }

    val effectiveScheme: ColorScheme = if (animateThemeTransitions) {
        val motionSpec = TapwingMotion.defaultEffects<Color>()
        val primary = animateColorAsState(targetColorScheme.primary, motionSpec, label = "themePrimary").value
        val onPrimary = animateColorAsState(targetColorScheme.onPrimary, motionSpec, label = "themeOnPrimary").value
        val primaryContainer = animateColorAsState(targetColorScheme.primaryContainer, motionSpec, label = "themePrimaryCont").value
        val onPrimaryContainer = animateColorAsState(targetColorScheme.onPrimaryContainer, motionSpec, label = "themeOnPrimaryCont").value
        val secondary = animateColorAsState(targetColorScheme.secondary, motionSpec, label = "themeSecondary").value
        val secondaryContainer = animateColorAsState(targetColorScheme.secondaryContainer, motionSpec, label = "themeSecCont").value
        val tertiary = animateColorAsState(targetColorScheme.tertiary, motionSpec, label = "themeTertiary").value
        val background = animateColorAsState(targetColorScheme.background, motionSpec, label = "themeBg").value
        val onBackground = animateColorAsState(targetColorScheme.onBackground, motionSpec, label = "themeOnBg").value
        val surface = animateColorAsState(targetColorScheme.surface, motionSpec, label = "themeSurface").value
        val onSurface = animateColorAsState(targetColorScheme.onSurface, motionSpec, label = "themeOnSurface").value
        val onSurfaceVariant = animateColorAsState(targetColorScheme.onSurfaceVariant, motionSpec, label = "themeOnSurfaceVar").value
        val surfaceContainerLowest = animateColorAsState(targetColorScheme.surfaceContainerLowest, motionSpec, label = "themeSCLowest").value
        val surfaceContainerLow = animateColorAsState(targetColorScheme.surfaceContainerLow, motionSpec, label = "themeSCLow").value
        val surfaceContainer = animateColorAsState(targetColorScheme.surfaceContainer, motionSpec, label = "themeSC").value
        val surfaceContainerHigh = animateColorAsState(targetColorScheme.surfaceContainerHigh, motionSpec, label = "themeSCHigh").value
        val surfaceContainerHighest = animateColorAsState(targetColorScheme.surfaceContainerHighest, motionSpec, label = "themeSCHighest").value
        val outlineVariant = animateColorAsState(targetColorScheme.outlineVariant, motionSpec, label = "themeOutlineVar").value
        targetColorScheme.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            secondaryContainer = secondaryContainer,
            tertiary = tertiary,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = surfaceContainerLowest,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            outlineVariant = outlineVariant
        )
    } else {
        targetColorScheme
    }

    val powerSaveMode = rememberPowerSaveMode(context)
    val crossWindowBlurEnabled = rememberCrossWindowBlurEnabled(context)
    val blurState = remember(
        appleModeEnabled,
        powerSaveMode,
        highContrast,
        crossWindowBlurEnabled
    ) {
        resolveLiquidGlassBlurState(
            appleLiquidGlass = appleModeEnabled,
            apiLevel = Build.VERSION.SDK_INT,
            powerSaveMode = powerSaveMode,
            highContrast = highContrast,
            crossWindowBlurEnabled = crossWindowBlurEnabled
        )
    }

    val keyboardColors = remember(themeMode, useDark, appleModeEnabled, effectiveScheme, highContrast, blurState) {
        val base = buildKeyboardColors(themeMode, useDark, appleModeEnabled, effectiveScheme)
        val themed = if (highContrast) applyHighContrast(base) else base
        themed.copy(
            hardwareBlurEnabled = themed.appleLiquidGlass && blurState.hardwareBlurEnabled,
            hardwareBlurRadiusDp = if (themed.appleLiquidGlass) blurState.surfaceBlurRadiusDp else 0f,
            windowBlurRadiusDp = if (themed.appleLiquidGlass) blurState.windowBlurRadiusDp else 0f
        )
    }

    CompositionLocalProvider(
        LocalTapwingIsDark provides useDark,
        LocalTapwingKeyboardColors provides keyboardColors
    ) {
        MaterialTheme(
            colorScheme = effectiveScheme,
            shapes = TapwingExpressiveShapes,
            typography = TapwingExpressiveTypography,
            content = content
        )
    }
}

private fun applyHighContrast(base: TapwingKeyboardColors): TapwingKeyboardColors {
    return if (base.isDark) {
        base.copy(
            appleLiquidGlass = false,
            boardBackground = Color(0xFF000000),
            boardGradientBottom = Color(0xFF000000),
            keySurface = Color(0xFF171717),
            keyPressed = Color(0xFF3A3A3A),
            keyText = Color(0xFFFFFFFF),
            keyHintText = Color(0xFFE0E0E0),
            keyBorder = Color(0xCCFFFFFF),
            modifierSurface = Color(0xFF262626),
            modifierText = Color(0xFFFFFFFF),
            spacebarSurface = Color(0xFF171717),
            actionSurface = Color(0xFF4DA3FF),
            actionText = Color(0xFF000000),
            stripChipSurface = Color(0xFF202020),
            stripChipText = Color(0xFFFFFFFF),
            cardSurface = Color(0xFF121212),
            cardAltSurface = Color(0xFF222222),
            enterKeySurface = Color(0xFF4DA3FF),
            enterKeyText = Color(0xFF000000),
            emojiPanelBackground = Color(0xFF000000),
            toolsTileSurface = Color(0xFF161616)
        )
    } else {
        base.copy(
            appleLiquidGlass = false,
            boardBackground = Color(0xFFE6E6E6),
            boardGradientBottom = Color(0xFFE6E6E6),
            keySurface = Color(0xFFFFFFFF),
            keyPressed = Color(0xFFC8D6F0),
            keyText = Color(0xFF000000),
            keyHintText = Color(0xFF262626),
            keyBorder = Color(0xCC000000),
            modifierSurface = Color(0xFFD0D0D0),
            modifierText = Color(0xFF000000),
            spacebarSurface = Color(0xFFFFFFFF),
            actionSurface = Color(0xFF004BB5),
            actionText = Color(0xFFFFFFFF),
            stripChipSurface = Color(0xFFFFFFFF),
            stripChipText = Color(0xFF000000),
            cardSurface = Color(0xFFFFFFFF),
            cardAltSurface = Color(0xFFE0E0E0),
            enterKeySurface = Color(0xFF004BB5),
            enterKeyText = Color(0xFFFFFFFF),
            emojiPanelBackground = Color(0xFFE6E6E6),
            toolsTileSurface = Color(0xFFFFFFFF)
        )
    }
}

private fun buildKeyboardColors(
    themeMode: ThemeMode,
    useDark: Boolean,
    appleModeEnabled: Boolean,
    scheme: ColorScheme
): TapwingKeyboardColors {
    if (appleModeEnabled) {
        return if (useDark) {
            TapwingKeyboardColors(
                isDark = true,
                appleLiquidGlass = true,
                boardBackground = Color(0xEB151822),
                boardGradientBottom = Color(0xF50B0D14),
                keySurface = Color(0xB8323644),
                keyPressed = Color(0xE04A5166),
                keyText = Color(0xFFF7F9FC),
                keyHintText = Color(0xFFAAB2C5),
                keyBorder = Color(0x28FFFFFF),
                keyGlassHighlight = Color(0x45FFFFFF),
                modifierSurface = Color(0x9E262B38),
                modifierText = Color(0xFFE7ECF8),
                spacebarSurface = Color(0xB8343948),
                actionSurface = Color(0xCC0A84FF),
                actionText = Color(0xFFFFFFFF),
                stripChipSurface = Color(0xA6292E3C),
                stripChipText = Color(0xFFF0F4FC),
                cardSurface = Color(0xD61F232E),
                cardAltSurface = Color(0xBA2A3040),
                enterKeySurface = Color(0xCC0A84FF),
                enterKeyText = Color(0xFFFFFFFF),
                emojiPanelBackground = Color(0xEB10121A),
                toolsTileSurface = Color(0xC0242936)
            )
        } else {
            TapwingKeyboardColors(
                isDark = false,
                appleLiquidGlass = true,
                boardBackground = Color(0xE8E5EAF3),
                boardGradientBottom = Color(0xF5D7DFEC),
                keySurface = Color(0xD9FFFFFF),
                keyPressed = Color(0xFFD4DFEE),
                keyText = Color(0xFF111318),
                keyHintText = Color(0xFF687082),
                keyBorder = Color(0x66FFFFFF),
                keyGlassHighlight = Color(0xD9FFFFFF),
                modifierSurface = Color(0xB8CDD6E6),
                modifierText = Color(0xFF1D2230),
                spacebarSurface = Color(0xDEFFFFFF),
                actionSurface = Color(0xE6007AFF),
                actionText = Color(0xFFFFFFFF),
                stripChipSurface = Color(0xC7F3F6FB),
                stripChipText = Color(0xFF151924),
                cardSurface = Color(0xE8FFFFFF),
                cardAltSurface = Color(0xCCDDE4F0),
                enterKeySurface = Color(0xE6007AFF),
                enterKeyText = Color(0xFFFFFFFF),
                emojiPanelBackground = Color(0xE8DFE5F0),
                toolsTileSurface = Color(0xE8FFFFFF)
            )
        }
    }

    return when {
        themeMode == ThemeMode.SLATE && useDark -> TapwingKeyboardColors(
            isDark = true,
            appleLiquidGlass = false,
            boardBackground = Color(0xFF18191E),
            boardGradientBottom = Color(0xFF18191E),
            keySurface = Color(0xFF292C33),
            keyPressed = Color(0xFF3E4352),
            keyText = Color(0xFFE8EBF2),
            keyHintText = Color(0xFF9BA1B5),
            keyBorder = Color(0x00000000),
            keyGlassHighlight = Color(0x20FFFFFF),
            modifierSurface = Color(0xFF353B4B),
            modifierText = Color(0xFFE0E4F0),
            spacebarSurface = Color(0xFF292C33),
            actionSurface = Color(0xFFB0BEE6),
            actionText = Color(0xFF1B233B),
            stripChipSurface = Color(0xFF292C33),
            stripChipText = Color(0xFFE8EBF2),
            cardSurface = Color(0xFF24262F),
            cardAltSurface = Color(0xFF2E313C),
            enterKeySurface = Color(0xFF353B4B),
            enterKeyText = Color(0xFFE0E4F0),
            emojiPanelBackground = Color(0xFF18191E),
            toolsTileSurface = Color(0xFF22242C)
        )
        themeMode == ThemeMode.SLATE -> TapwingKeyboardColors(
            isDark = false,
            appleLiquidGlass = false,
            boardBackground = Color(0xFFEEF1F6),
            boardGradientBottom = Color(0xFFEEF1F6),
            keySurface = Color(0xFFFFFFFF),
            keyPressed = Color(0xFFDCE2ED),
            keyText = Color(0xFF191C22),
            keyHintText = Color(0xFF5D6472),
            keyBorder = Color(0x14000000),
            keyGlassHighlight = Color(0x55FFFFFF),
            modifierSurface = Color(0xFFD8E0EE),
            modifierText = Color(0xFF1A2233),
            spacebarSurface = Color(0xFFFFFFFF),
            actionSurface = Color(0xFF3B5998),
            actionText = Color(0xFFFFFFFF),
            stripChipSurface = Color(0xFFE2E7F0),
            stripChipText = Color(0xFF191C22),
            cardSurface = Color(0xFFFFFFFF),
            cardAltSurface = Color(0xFFE5EAF2),
            enterKeySurface = Color(0xFFD3E3FD),
            enterKeyText = Color(0xFF062E6F),
            emojiPanelBackground = Color(0xFFE8ECF4),
            toolsTileSurface = Color(0xFFFFFFFF)
        )
        themeMode == ThemeMode.AMOLED_DARK -> TapwingKeyboardColors(
            isDark = true,
            appleLiquidGlass = false,
            boardBackground = Color(0xFF000000),
            boardGradientBottom = Color(0xFF000000),
            keySurface = Color(0xFF18181D),
            keyPressed = Color(0xFF2D283A),
            keyText = Color(0xFFF3F3F7),
            keyHintText = Color(0xFF9E9CB0),
            keyBorder = Color(0x1FFFFFFF),
            keyGlassHighlight = Color(0x22FFFFFF),
            modifierSurface = Color(0xFF24222D),
            modifierText = Color(0xFFE7E0F4),
            spacebarSurface = Color(0xFF1C1C23),
            actionSurface = Color(0xFFD0BCFF),
            actionText = Color(0xFF26125A),
            stripChipSurface = Color(0xFF211F29),
            stripChipText = Color(0xFFEDE7F8),
            cardSurface = Color(0xFF111116),
            cardAltSurface = Color(0xFF1B1923),
            enterKeySurface = Color(0xFF2E293C),
            enterKeyText = Color(0xFFEDE7F8),
            emojiPanelBackground = Color(0xFF000000),
            toolsTileSurface = Color(0xFF15151B)
        )
        themeMode == ThemeMode.COBALT && useDark -> TapwingKeyboardColors(
            isDark = true,
            appleLiquidGlass = false,
            boardBackground = Color(0xFF11151C),
            boardGradientBottom = Color(0xFF11151C),
            keySurface = Color(0xFF232934),
            keyPressed = Color(0xFF334157),
            keyText = Color(0xFFF3F5F8),
            keyHintText = Color(0xFF9AA4B4),
            keyBorder = Color(0x1AFFFFFF),
            keyGlassHighlight = Color(0x22FFFFFF),
            modifierSurface = Color(0xFF1B222D),
            modifierText = Color(0xFFD6E2F5),
            spacebarSurface = Color(0xFF262D39),
            actionSurface = Color(0xFF8AB4F8),
            actionText = Color(0xFF062E6F),
            stripChipSurface = Color(0xFF1D2634),
            stripChipText = Color(0xFFE8F0FE),
            cardSurface = Color(0xFF171D26),
            cardAltSurface = Color(0xFF202A38),
            enterKeySurface = Color(0xFF27344A),
            enterKeyText = Color(0xFFD6E2F5),
            emojiPanelBackground = Color(0xFF0D1016),
            toolsTileSurface = Color(0xFF1A202B)
        )
        themeMode == ThemeMode.COBALT -> TapwingKeyboardColors(
            isDark = false,
            appleLiquidGlass = false,
            boardBackground = Color(0xFFEDF2FA),
            boardGradientBottom = Color(0xFFEDF2FA),
            keySurface = Color(0xFFFFFFFF),
            keyPressed = Color(0xFFDDE7F9),
            keyText = Color(0xFF101828),
            keyHintText = Color(0xFF637082),
            keyBorder = Color(0x140F172A),
            keyGlassHighlight = Color(0x55FFFFFF),
            modifierSurface = Color(0xFFD8E4F7),
            modifierText = Color(0xFF172B4D),
            spacebarSurface = Color(0xFFFFFFFF),
            actionSurface = Color(0xFF1A73E8),
            actionText = Color(0xFFFFFFFF),
            stripChipSurface = Color(0xFFE1EBFC),
            stripChipText = Color(0xFF0F2C59),
            cardSurface = Color(0xFFFFFFFF),
            cardAltSurface = Color(0xFFE6EFFB),
            enterKeySurface = Color(0xFFD3E3FD),
            enterKeyText = Color(0xFF062E6F),
            emojiPanelBackground = Color(0xFFE7EDF7),
            toolsTileSurface = Color(0xFFFFFFFF)
        )
        themeMode == ThemeMode.EXPRESSIVE_LAVENDER && !useDark -> TapwingKeyboardColors(
            isDark = false,
            appleLiquidGlass = false,
            boardBackground = Color(0xFFF3EDF9),
            boardGradientBottom = Color(0xFFF3EDF9),
            keySurface = Color(0xFFFFFFFF),
            keyPressed = Color(0xFFE4DAF3),
            keyText = Color(0xFF1D1B20),
            keyHintText = Color(0xFF6B6575),
            keyBorder = Color(0x121D1B20),
            keyGlassHighlight = Color(0x66FFFFFF),
            modifierSurface = Color(0xFFE3DAF0),
            modifierText = Color(0xFF261C38),
            spacebarSurface = Color(0xFFFFFFFF),
            actionSurface = Color(0xFF5E41A8),
            actionText = Color(0xFFFFFFFF),
            stripChipSurface = Color(0xFFE8DFF6),
            stripChipText = Color(0xFF231937),
            cardSurface = Color(0xFFFFFFFF),
            cardAltSurface = Color(0xFFECE4F7),
            enterKeySurface = Color(0xFFE3DAF0),
            enterKeyText = Color(0xFF261C38),
            emojiPanelBackground = Color(0xFFEDE6F5),
            toolsTileSurface = Color(0xFFFFFFFF)
        )
        themeMode == ThemeMode.EXPRESSIVE_LAVENDER && useDark -> TapwingKeyboardColors(
            isDark = true,
            appleLiquidGlass = false,
            boardBackground = Color(0xFF17141D),
            boardGradientBottom = Color(0xFF17141D),
            keySurface = Color(0xFF292433),
            keyPressed = Color(0xFF3E3550),
            keyText = Color(0xFFF2ECF8),
            keyHintText = Color(0xFFABA3B8),
            keyBorder = Color(0x18FFFFFF),
            keyGlassHighlight = Color(0x28FFFFFF),
            modifierSurface = Color(0xFF362E44),
            modifierText = Color(0xFFE5DCF4),
            spacebarSurface = Color(0xFF292433),
            actionSurface = Color(0xFFD0BCFF),
            actionText = Color(0xFF381E72),
            stripChipSurface = Color(0xFF272133),
            stripChipText = Color(0xFFEDE5FA),
            cardSurface = Color(0xFF1F1B26),
            cardAltSurface = Color(0xFF2A2336),
            enterKeySurface = Color(0xFF362E44),
            enterKeyText = Color(0xFFE5DCF4),
            emojiPanelBackground = Color(0xFF121017),
            toolsTileSurface = Color(0xFF211C2A)
        )
        else -> TapwingKeyboardColors(
            isDark = useDark,
            appleLiquidGlass = false,
            boardBackground = if (useDark) scheme.surfaceContainerLowest else scheme.surfaceContainer,
            boardGradientBottom = if (useDark) scheme.surfaceContainerLowest else scheme.surfaceContainer,
            keySurface = if (useDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
            keyPressed = scheme.surfaceContainerHighest,
            keyText = scheme.onSurface,
            keyHintText = scheme.onSurfaceVariant,
            keyBorder = Color(if (useDark) 0x16FFFFFF else 0x12000000),
            keyGlassHighlight = Color(0x28FFFFFF),
            modifierSurface = scheme.secondaryContainer,
            modifierText = scheme.onSecondaryContainer,
            spacebarSurface = if (useDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
            actionSurface = if (useDark) scheme.primary else scheme.primaryContainer,
            actionText = if (useDark) scheme.onPrimary else scheme.onPrimaryContainer,
            accentForeground = if (useDark) scheme.primary else scheme.onPrimaryContainer,
            stripChipSurface = if (useDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLow,
            stripChipText = scheme.onSurface,
            cardSurface = if (useDark) scheme.surfaceContainerLow else scheme.surfaceContainerLowest,
            cardAltSurface = if (useDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLow,
            enterKeySurface = scheme.secondaryContainer,
            enterKeyText = scheme.onSecondaryContainer,
            emojiPanelBackground = if (useDark) scheme.surface else scheme.surfaceContainerHigh,
            toolsTileSurface = if (useDark) scheme.surfaceContainer else scheme.surfaceContainerLowest
        )
    }
}
