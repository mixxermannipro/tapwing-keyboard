// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.tapwing.keyboard.ime.AutofillEnvironmentState
import com.tapwing.keyboard.ime.AutofillProviderInspector
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.IntOffset
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.ui.theme.pixelCanvasColor
import com.tapwing.keyboard.ui.theme.pixelCardColor
import kotlinx.coroutines.CancellationException
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tapwing.keyboard.BuildConfig
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.data.TypingStats
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.ui.keyboard.icon
import com.tapwing.keyboard.ui.keyboard.title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsRoute {
    HOME,
    LANGUAGES,
    PREFERENCES,
    APPEARANCE,
    CORRECTIONS,
    GLIDE_TYPING,
    VOICE,
    DICTIONARY,
    CLIPBOARD,
    EMOJI,
    QUICK_BAR,
    WRITING_TOOLS,
    API_KEYS,
    AUTOFILL,
    STATS,
    PRIVACY,
    LICENSES,
    ABOUT
}

/**
 * Material 3 window-width size classes for settings (Issue #356).
 *
 * Breakpoints follow Material 3: compact < 600dp, medium 600–839dp,
 * expanded >= 840dp. The adaptive-layout artifact that ships
 * `WindowSizeClass` is not a project dependency and adding one is outside
 * this issue's file list, so the breakpoint decision is kept as a pure
 * function here and fed with the real available width at runtime.
 */
internal enum class SettingsWindowSizeClass { COMPACT, MEDIUM, EXPANDED }

internal fun settingsWindowSizeClassForWidthDp(widthDp: Int): SettingsWindowSizeClass = when {
    widthDp >= 840 -> SettingsWindowSizeClass.EXPANDED
    widthDp >= 600 -> SettingsWindowSizeClass.MEDIUM
    else -> SettingsWindowSizeClass.COMPACT
}

/** Two-pane (list + detail) from medium (sw >= 600dp) upwards. */
internal fun isTwoPaneSettingsLayout(widthDp: Int): Boolean =
    settingsWindowSizeClassForWidthDp(widthDp) != SettingsWindowSizeClass.COMPACT

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TapwingSettingsApp(
    prefs: TapwingPrefs,
    secureKeyStorage: SecureKeyStorage,
    dictionaryStore: AdaptiveDictionaryStore,
    modelManager: LocalModelManager,
    packManager: OfflineDictionaryPackManager,
    statsStore: TypingStatsStore,
    initialRoute: SettingsRoute = SettingsRoute.HOME,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    var backStack by rememberSaveable(stateSaver = listSaver(
        save = { stack: List<SettingsRoute> -> stack.map { it.name } },
        restore = { saved ->
            val restored = saved.mapNotNull { name ->
                runCatching { SettingsRoute.valueOf(name) }.getOrNull()
            }
            if (restored.isEmpty()) listOf(initialRoute) else restored
        }
    )) { mutableStateOf(listOf(initialRoute)) }
    LaunchedEffect(initialRoute) {
        if (initialRoute != SettingsRoute.HOME && backStack.lastOrNull() != initialRoute) {
            backStack = listOf(SettingsRoute.HOME, initialRoute)
        }
    }
    val stateHolder = rememberSaveableStateHolder()
    val route = backStack.last()
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var navigatingBack by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var testInputText by remember { mutableStateOf("") }
    var dictRevision by remember { mutableIntStateOf(0) }

    var imeEnabled by remember { mutableStateOf(false) }
    var imeSelected by remember { mutableStateOf(false) }
    var autofillEnv by remember {
        mutableStateOf(AutofillProviderInspector.inspect(context))
    }
    val hasAutofillProvider = autofillEnv.hasActiveProvider

    fun navigateTo(target: SettingsRoute) {
        if (route != target) {
            navigatingBack = false
            backStack = backStack + target
        }
    }

    fun navigateBack() {
        if (backStack.size > 1) {
            navigatingBack = true
            backStack = backStack.dropLast(1)
        } else if (searchQuery.isNotEmpty()) {
            focusManager.clearFocus()
            searchQuery = ""
        }
    }

    val backAnim = remember { Animatable(0f) }
    var backSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler(
        enabled = !imeVisible && (backStack.size > 1 || searchQuery.isNotEmpty())
    ) { progressFlow ->
        try {
            progressFlow.collect { backEvent ->
                backSwipeEdge = backEvent.swipeEdge
                backAnim.snapTo(backEvent.progress)
            }
            backAnim.snapTo(0f)
            navigateBack()
        } catch (_: CancellationException) {
            backAnim.animateTo(
                targetValue = 0f,
                animationSpec = androidx.compose.animation.core.spring(
                    dampingRatio = 0.8f,
                    stiffness = 450f
                )
            )
        }
    }

    fun refreshImeStatus() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        val pkg = context.packageName
        imeEnabled = imm?.enabledInputMethodList?.any { it.packageName == pkg } == true
        val defaultIme = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        ).orEmpty()
        imeSelected = defaultIme.startsWith("$pkg/")
        autofillEnv = AutofillProviderInspector.inspect(context)
    }

    val ioScope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        refreshImeStatus()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshImeStatus()
                ioScope.launch(Dispatchers.IO) {
                    dictionaryStore.reloadIfModifiedOnDisk()
                    statsStore.reloadIfModifiedOnDisk()
                    packManager.refreshStates()
                    withContext(Dispatchers.Main) {
                        dictRevision++
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val liveStats by statsStore.stats.collectAsState()
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = pixelCanvasColor()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Issue #356: two-pane (list + detail) from sw >= 600dp (Material 3
            // medium). Onboarding stays full-screen single-pane on every size.
            val useTwoPaneSettings = prefs.initialOnboardingCompleted &&
                isTwoPaneSettingsLayout(maxWidth.value.toInt())
            Box(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                if (useTwoPaneSettings) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(320.dp).fillMaxHeight()) {
                            HomeSettingsScreen(
                                prefs = prefs,
                                stats = liveStats,
                                imeEnabled = imeEnabled,
                                imeSelected = imeSelected,
                                hasAutofillProvider = hasAutofillProvider,
                                searchQuery = searchQuery,
                                onSearchQueryChange = { searchQuery = it },
                                testInputText = testInputText,
                                onTestInputChange = { testInputText = it },
                                onOpenImeSystemSettings = {
                                    context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                                },
                                onShowImePicker = {
                                    val imm = context.getSystemService(InputMethodManager::class.java)
                                    imm?.showInputMethodPicker()
                                },
                                onNavigate = { navigateTo(it) }
                            )
                        }
                        VerticalDivider()
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (route == SettingsRoute.HOME) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .statusBarsPadding()
                                        .padding(24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Keyboard,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.app_name),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            } else {
                                stateHolder.SaveableStateProvider(route.name) {
                                    SettingsDetailScreen(
                                        activeRoute = route,
                                        prefs = prefs,
                                        secureKeyStorage = secureKeyStorage,
                                        dictionaryStore = dictionaryStore,
                                        modelManager = modelManager,
                                        packManager = packManager,
                                        statsStore = statsStore,
                                        liveStats = liveStats,
                                        hasAutofillProvider = hasAutofillProvider,
                                        autofillEnv = autofillEnv,
                                        dictRevision = dictRevision,
                                        onDictionaryChanged = { dictRevision++ },
                                        onBack = { navigateBack() },
                                        onNavigate = { navigateTo(it) },
                                        onOpenImeSystemSettings = {
                                            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                                        },
                                        onShowImePicker = {
                                            val imm = context.getSystemService(InputMethodManager::class.java)
                                            imm?.showInputMethodPicker()
                                        },
                                        onRestartOnboarding = {
                                            onUpdatePrefs { it.copy(initialOnboardingCompleted = false) }
                                            backStack = listOf(SettingsRoute.HOME)
                                        },
                                        onUpdatePrefs = onUpdatePrefs
                                    )
                                }
                            }
                        }
                    }
                } else {
            AnimatedContent(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = backAnim.value
                        if (p > 0f) {
                            val s = 1f - p * 0.08f
                            scaleX = s
                            scaleY = s
                            val dir = if (backSwipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                            translationX = dir * p * size.width * 0.05f
                            shape = RoundedCornerShape((p * 28f).dp)
                            clip = true
                        }
                    },
                targetState = route,
                transitionSpec = {
                    val direction = if (navigatingBack) -1 else 1
                    val spatialOffset = TapwingMotion.defaultSpatial<IntOffset>()
                    val spatialScale = TapwingMotion.defaultSpatial<Float>()
                    val effectsFade = TapwingMotion.fastEffects<Float>()
                    (slideInHorizontally(spatialOffset) { direction * it / 6 } +
                        scaleIn(initialScale = 0.96f, animationSpec = spatialScale) +
                        fadeIn(effectsFade)) togetherWith
                        (slideOutHorizontally(spatialOffset) { -direction * it / 10 } +
                            scaleOut(targetScale = 0.96f, animationSpec = spatialScale) +
                            fadeOut(effectsFade))
                },
                label = "settingsNavigation"
            ) { activeRoute ->
                stateHolder.SaveableStateProvider(activeRoute.name) {
                    if (activeRoute == SettingsRoute.HOME && !prefs.initialOnboardingCompleted) {
                        OnboardingWizardScreen(
                            prefs = prefs,
                            imeEnabled = imeEnabled,
                            imeSelected = imeSelected,
                            modelManager = modelManager,
                            onOpenImeSystemSettings = {
                                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                            },
                            onShowImePicker = {
                                val imm = context.getSystemService(InputMethodManager::class.java)
                                imm?.showInputMethodPicker()
                            },
                            onUpdatePrefs = onUpdatePrefs,
                            onFinish = {
                                onUpdatePrefs { it.copy(initialOnboardingCompleted = true) }
                            }
                        )
                    } else if (activeRoute == SettingsRoute.HOME) {
                        HomeSettingsScreen(
                            prefs = prefs,
                            stats = liveStats,
                            imeEnabled = imeEnabled,
                            imeSelected = imeSelected,
                            hasAutofillProvider = hasAutofillProvider,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            testInputText = testInputText,
                            onTestInputChange = { testInputText = it },
                            onOpenImeSystemSettings = {
                                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                            },
                            onShowImePicker = {
                                val imm = context.getSystemService(InputMethodManager::class.java)
                                imm?.showInputMethodPicker()
                            },
                            onNavigate = { navigateTo(it) }
                        )
                    } else {
                        SettingsDetailScreen(
                            activeRoute = activeRoute,
                            prefs = prefs,
                            secureKeyStorage = secureKeyStorage,
                            dictionaryStore = dictionaryStore,
                            modelManager = modelManager,
                            packManager = packManager,
                            statsStore = statsStore,
                            liveStats = liveStats,
                            hasAutofillProvider = hasAutofillProvider,
                            autofillEnv = autofillEnv,
                            dictRevision = dictRevision,
                            onDictionaryChanged = { dictRevision++ },
                            onBack = { navigateBack() },
                            onNavigate = { navigateTo(it) },
                            onOpenImeSystemSettings = {
                                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                            },
                            onShowImePicker = {
                                val imm = context.getSystemService(InputMethodManager::class.java)
                                imm?.showInputMethodPicker()
                            },
                            onRestartOnboarding = {
                                onUpdatePrefs { it.copy(initialOnboardingCompleted = false) }
                                backStack = listOf(SettingsRoute.HOME)
                            },
                            onUpdatePrefs = onUpdatePrefs
                        )
                    }
                }
            }
                }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDetailScreen(
    activeRoute: SettingsRoute,
    prefs: TapwingPrefs,
    secureKeyStorage: SecureKeyStorage,
    dictionaryStore: AdaptiveDictionaryStore,
    modelManager: LocalModelManager,
    packManager: OfflineDictionaryPackManager,
    statsStore: TypingStatsStore,
    liveStats: TypingStats,
    hasAutofillProvider: Boolean,
    autofillEnv: AutofillEnvironmentState,
    dictRevision: Int,
    onDictionaryChanged: () -> Unit,
    onBack: () -> Unit,
    onNavigate: (SettingsRoute) -> Unit,
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onRestartOnboarding: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val subScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(subScrollBehavior.nestedScrollConnection),
        containerColor = pixelCanvasColor(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            SettingsHeader(
                route = activeRoute,
                scrollBehavior = subScrollBehavior,
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            when (activeRoute) {
                SettingsRoute.PREFERENCES -> PreferencesScreen(
                    prefs = prefs,
                    onOpenQuickBar = { onNavigate(SettingsRoute.QUICK_BAR) },
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.APPEARANCE -> AppearanceScreen(prefs, onUpdatePrefs)
                SettingsRoute.GLIDE_TYPING -> GlideTypingScreen(prefs, onUpdatePrefs)
                SettingsRoute.QUICK_BAR -> QuickBarSettingsScreen(prefs, onUpdatePrefs)
                SettingsRoute.AUTOFILL -> AutofillSettingsScreen(
                    prefs = prefs,
                    hasAutofillProvider = hasAutofillProvider,
                    autofillEnv = autofillEnv,
                    dictionaryStore = dictionaryStore,
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.LANGUAGES -> LanguagesScreen(
                    prefs = prefs,
                    onOpenImeSystemSettings = onOpenImeSystemSettings,
                    onShowImePicker = onShowImePicker,
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.DICTIONARY -> DictionaryLearningScreen(
                    prefs = prefs,
                    dictionaryStore = dictionaryStore,
                    packManager = packManager,
                    externalRevision = dictRevision,
                    onDictionaryChanged = onDictionaryChanged,
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.CORRECTIONS -> CorrectionsScreen(
                    prefs = prefs,
                    onOpenQuickBar = { onNavigate(SettingsRoute.QUICK_BAR) },
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.VOICE -> VoiceSettingsScreen(
                    prefs = prefs,
                    modelManager = modelManager,
                    secureKeyStorage = secureKeyStorage,
                    onOpenWritingTools = { onNavigate(SettingsRoute.WRITING_TOOLS) },
                    onOpenApiKeys = { onNavigate(SettingsRoute.API_KEYS) },
                    onOpenLanguages = { onNavigate(SettingsRoute.LANGUAGES) },
                    onOpenDictionary = { onNavigate(SettingsRoute.DICTIONARY) },
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.WRITING_TOOLS -> WritingToolsSettingsScreen(
                    prefs = prefs,
                    secureKeyStorage = secureKeyStorage,
                    modelManager = modelManager,
                    onOpenApiKeys = { onNavigate(SettingsRoute.API_KEYS) },
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.API_KEYS -> ApiKeysVaultScreen(
                    prefs = prefs,
                    secureKeyStorage = secureKeyStorage,
                    onUpdatePrefs = onUpdatePrefs
                )
                SettingsRoute.CLIPBOARD -> ClipboardSettingsScreen(prefs, onUpdatePrefs)
                SettingsRoute.EMOJI -> EmojiSettingsScreen(prefs, onUpdatePrefs)
                SettingsRoute.STATS -> TypingStatsScreen(
                    stats = liveStats,
                    onReset = { statsStore.reset() }
                )
                SettingsRoute.PRIVACY -> PrivacySettingsScreen(
                    prefs = prefs,
                    secureKeyStorage = secureKeyStorage,
                    dictionaryStore = dictionaryStore,
                    statsStore = statsStore,
                    onUpdatePrefs = onUpdatePrefs,
                    onOpenDictionary = { onNavigate(SettingsRoute.DICTIONARY) },
                    onOpenLicenses = { onNavigate(SettingsRoute.LICENSES) }
                )
                SettingsRoute.LICENSES -> LicensesScreen()
                SettingsRoute.ABOUT -> AboutSettingsScreen(
                    onOpenImeSystemSettings = onOpenImeSystemSettings,
                    onShowImePicker = onShowImePicker,
                    onRestartOnboarding = onRestartOnboarding,
                    onOpenPrivacy = { onNavigate(SettingsRoute.PRIVACY) },
                    onOpenLicenses = { onNavigate(SettingsRoute.LICENSES) }
                )
                SettingsRoute.HOME -> Unit
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsHeader(
    route: SettingsRoute,
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior,
    onBack: () -> Unit
) {
    val backInteraction = remember { MutableInteractionSource() }
    val canvasColor = pixelCanvasColor()
    MediumTopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = canvasColor,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        scrollBehavior = scrollBehavior,
        title = {
            Text(
                text = stringResource(route.label()),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        navigationIcon = {
            Surface(
                shape = CircleShape,
                color = pixelCardColor(),
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(40.dp)
                    .springPressScale(backInteraction, pressedScale = 0.90f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = androidx.compose.material3.ripple(),
                        onClick = onBack
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        windowInsets = TopAppBarDefaults.windowInsets
    )
}
internal fun SettingsRoute.label(): Int = when (this) {
    SettingsRoute.HOME -> R.string.settings_title
    SettingsRoute.LANGUAGES -> R.string.nav_languages_short
    SettingsRoute.PREFERENCES -> R.string.nav_preferences
    SettingsRoute.APPEARANCE -> R.string.nav_theme_short
    SettingsRoute.CORRECTIONS -> R.string.nav_text_correction
    SettingsRoute.GLIDE_TYPING -> R.string.nav_glide_typing
    SettingsRoute.VOICE -> R.string.nav_voice_typing
    SettingsRoute.DICTIONARY -> R.string.nav_dictionary_short
    SettingsRoute.CLIPBOARD -> R.string.nav_clipboard_short
    SettingsRoute.EMOJI -> R.string.nav_emojis_short
    SettingsRoute.QUICK_BAR -> R.string.nav_quick_bar
    SettingsRoute.WRITING_TOOLS -> R.string.nav_writing_tools
    SettingsRoute.API_KEYS -> R.string.nav_api_keys
    SettingsRoute.AUTOFILL -> R.string.nav_autofill
    SettingsRoute.STATS -> R.string.nav_typing_stats
    SettingsRoute.PRIVACY -> R.string.nav_privacy
    SettingsRoute.LICENSES -> R.string.nav_licenses
    SettingsRoute.ABOUT -> R.string.nav_about
}
private fun SettingsRoute.icon(): ImageVector = when (this) {
    SettingsRoute.HOME -> Icons.Rounded.Keyboard
    SettingsRoute.LANGUAGES -> Icons.Rounded.Language
    SettingsRoute.PREFERENCES -> Icons.Rounded.Tune
    SettingsRoute.APPEARANCE -> Icons.Rounded.Palette
    SettingsRoute.CORRECTIONS -> Icons.Rounded.Spellcheck
    SettingsRoute.GLIDE_TYPING -> Icons.Rounded.Gesture
    SettingsRoute.VOICE -> Icons.Rounded.Mic
    SettingsRoute.DICTIONARY -> Icons.Rounded.Book
    SettingsRoute.CLIPBOARD -> Icons.Rounded.ContentPaste
    SettingsRoute.EMOJI -> Icons.Rounded.EmojiEmotions
    SettingsRoute.QUICK_BAR -> Icons.Rounded.DashboardCustomize
    SettingsRoute.WRITING_TOOLS -> Icons.Rounded.AutoAwesome
    SettingsRoute.API_KEYS -> Icons.Rounded.Key
    SettingsRoute.AUTOFILL -> Icons.Rounded.Badge
    SettingsRoute.STATS -> Icons.Rounded.BarChart
    SettingsRoute.PRIVACY -> Icons.Rounded.Lock
    SettingsRoute.LICENSES -> Icons.Rounded.Description
    SettingsRoute.ABOUT -> Icons.Rounded.Info
}
@Composable
private fun SettingsRoute.iconTint(): Color {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        SettingsRoute.LANGUAGES, SettingsRoute.PREFERENCES, SettingsRoute.APPEARANCE -> scheme.primary
        SettingsRoute.CORRECTIONS, SettingsRoute.GLIDE_TYPING, SettingsRoute.VOICE, SettingsRoute.DICTIONARY -> scheme.tertiary
        SettingsRoute.CLIPBOARD, SettingsRoute.EMOJI, SettingsRoute.QUICK_BAR -> scheme.secondary
        SettingsRoute.WRITING_TOOLS, SettingsRoute.API_KEYS -> scheme.primary
        SettingsRoute.AUTOFILL -> scheme.tertiary
        SettingsRoute.STATS, SettingsRoute.PRIVACY, SettingsRoute.LICENSES, SettingsRoute.ABOUT, SettingsRoute.HOME -> scheme.secondary
    }
}
private fun themePreviewAccent(mode: ThemeMode, fallback: Color): Color = when (mode) {
    ThemeMode.SLATE -> Color(0xFFB0BEE6)
    ThemeMode.EXPRESSIVE_LAVENDER -> Color(0xFF6750A4)
    ThemeMode.DYNAMIC -> fallback
    ThemeMode.COBALT -> Color(0xFF1A73E8)
    ThemeMode.AMOLED_DARK -> Color(0xFF2B2B33)
}
@Composable
private fun SettingsRoute.liveSummary(
    prefs: TapwingPrefs,
    stats: TypingStats,
    hasAutofillProvider: Boolean
): String = when (this) {
    SettingsRoute.LANGUAGES -> {
        val active = KeyboardLocales.specFor(prefs.activeLocale).nativeLabel.substringBefore(" ")
        val count = prefs.enabledLocales.size
        if (count > 1) "$active · +${count - 1}" else active
    }
    SettingsRoute.PREFERENCES -> {
        val haptic = stringResource(if (prefs.hapticFeedback) R.string.summary_haptics_on else R.string.summary_haptics_off)
        "${prefs.keyboardScalePercent}% · $haptic"
    }
    SettingsRoute.APPEARANCE -> {
        val preset = AppearancePreset.fromPrefs(prefs)
        val presetName = stringResource(preset.labelRes())
        if (!preset.supportsDarkModeSwitch || preset == AppearancePreset.LIQUID_GLASS || preset == AppearancePreset.HIGH_CONTRAST) {
            presetName
        } else {
            val mode = when (prefs.darkMode) {
                DarkModePreference.SYSTEM -> stringResource(R.string.summary_mode_auto)
                DarkModePreference.LIGHT -> stringResource(R.string.appearance_dark_light)
                DarkModePreference.DARK -> stringResource(R.string.appearance_dark_dark)
            }
            "$presetName · $mode"
        }
    }
    SettingsRoute.CORRECTIONS -> {
        val parts = buildList {
            if (prefs.autoCorrect) add(stringResource(R.string.summary_autocorrect))
            if (prefs.smartBackspaceUndo || prefs.proactiveUndo) add(stringResource(R.string.summary_undo))
        }
        if (parts.isEmpty()) stringResource(R.string.summary_manual) else parts.joinToString(" · ")
    }
    SettingsRoute.GLIDE_TYPING -> {
        stringResource(if (prefs.glideTypingEnabled) R.string.summary_glide_on else R.string.summary_glide_off)
    }
    SettingsRoute.VOICE -> {
        val processingLabel = when (prefs.voiceProcessingMode) {
            VoiceProcessingMode.AUTOMATIC -> stringResource(R.string.voice_proc_auto_title)
            VoiceProcessingMode.OFFLINE_ONLY -> stringResource(R.string.voice_proc_offline_title)
            VoiceProcessingMode.BEST_QUALITY -> stringResource(R.string.voice_proc_best_title)
        }
        val styleLabel = when (prefs.voiceMode) {
            VoiceDictationMode.NATURAL_CLEANUP -> stringResource(R.string.voice_mode_natural_title)
            VoiceDictationMode.VERBATIM -> stringResource(R.string.voice_mode_verbatim_title)
            VoiceDictationMode.CONCISE -> stringResource(R.string.voice_mode_concise_title)
        }
        "$processingLabel · $styleLabel"
    }
    SettingsRoute.DICTIONARY -> {
        stringResource(if (prefs.learningEnabled) R.string.summary_dict_adaptive else R.string.summary_dict_personal)
    }
    SettingsRoute.CLIPBOARD -> {
        stringResource(if (prefs.clipboardEnabled) R.string.summary_clipboard_on else R.string.summary_clipboard_off)
    }
    SettingsRoute.EMOJI -> {
        if (prefs.candidateEmojiSuggestions) {
            stringResource(R.string.summary_emoji_on_fmt, prefs.emojiScale)
        } else {
            stringResource(R.string.summary_emoji_size_fmt, prefs.emojiScale)
        }
    }
    SettingsRoute.QUICK_BAR -> {
        stringResource(R.string.summary_quickbar_fmt, prefs.quickBarActions.size)
    }
    SettingsRoute.WRITING_TOOLS -> {
        if (!prefs.aiWritingToolsEnabled) {
            stringResource(R.string.basics_off)
        } else {
            when (prefs.aiProvider) {
                AiProviderType.LOCAL_LLM -> {
                    val spec = LocalModelCatalog.findById(prefs.selectedLlmModelId)
                    val label = spec?.shortEngineLabel ?: "Local AI"
                    stringResource(R.string.summary_local_ai_fmt, label)
                }
                AiProviderType.LOCAL_RULES -> stringResource(R.string.wa_mode_instant)
                AiProviderType.GEMINI_NANO -> "Gemini Nano"
                else -> stringResource(R.string.summary_cloud_fmt, prefs.aiProvider.localizedLabel())
            }
        }
    }
    SettingsRoute.API_KEYS -> {
        stringResource(R.string.summary_apikeys)
    }
    SettingsRoute.AUTOFILL -> {
        val count = prefs.personalProfile.filledFieldCount
        when {
            count > 0 && prefs.smartFillEnabled -> stringResource(R.string.summary_autofill_profile_fmt, count)
            prefs.smartFillEnabled && prefs.smartProfileAutoLearn -> stringResource(R.string.summary_autofill_autodetect)
            hasAutofillProvider && prefs.inlineAutofillEnabled -> stringResource(R.string.summary_autofill_pwman)
            else -> stringResource(R.string.summary_autofill_setup)
        }
    }
    SettingsRoute.STATS -> {
        if (stats.estimatedWpm > 0) {
            stringResource(R.string.summary_stats_wpm_fmt, stats.estimatedWpm, stats.wordsTyped)
        } else {
            stringResource(R.string.summary_stats_default)
        }
    }
    SettingsRoute.PRIVACY -> {
        val cloudCount = prefs.consentedCloudProviders.size
        val base = if (cloudCount == 0) {
            stringResource(R.string.summary_privacy_offline)
        } else {
            stringResource(R.string.summary_privacy_cloud_fmt, cloudCount)
        }
        if (prefs.incognitoMode) {
            "${stringResource(R.string.summary_incognito_active)} · $base"
        } else {
            base
        }
    }
    SettingsRoute.LICENSES -> stringResource(R.string.summary_licenses)
    SettingsRoute.ABOUT -> "Version ${BuildConfig.VERSION_NAME} · Tapwing"
    SettingsRoute.HOME -> ""
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeSettingsScreen(
    prefs: TapwingPrefs,
    stats: TypingStats,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    hasAutofillProvider: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    testInputText: String,
    onTestInputChange: (String) -> Unit,
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onNavigate: (SettingsRoute) -> Unit
) {
    val context = LocalContext.current
    val search = searchQuery.trim()
    val searchMatches = remember(search, prefs.appUiLocale) {
        if (search.isEmpty()) emptyList()
        else SettingsCatalog.search(search) { r -> context.getString(r.label()) }
    }
    var showMoreSettings by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val canvasColor = pixelCanvasColor()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = canvasColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LargeTopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = canvasColor,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                scrollBehavior = scrollBehavior,
                windowInsets = TopAppBarDefaults.windowInsets,
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Keyboard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Tapwing",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 6.dp,
                bottom = 32.dp
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item(key = "search_bar") {
                AppleSearchPill(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    placeholder = stringResource(R.string.settings_search_placeholder)
                )
            }

            if (search.isNotEmpty()) {
                item(key = "search_results") {
                    if (searchMatches.isEmpty()) {
                        AppleSectionFooter(stringResource(R.string.settings_no_results))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            searchMatches.forEachIndexed { index, target ->
                                ExpressiveNavCard(
                                    icon = target.icon(),
                                    iconTint = target.iconTint(),
                                    title = stringResource(target.label()),
                                    subtitle = target.liveSummary(prefs, stats, hasAutofillProvider),
                                    shape = expressiveItemShape(index, searchMatches.size),
                                    swatchColor = if (target == SettingsRoute.APPEARANCE) {
                                        themePreviewAccent(prefs.themeMode, MaterialTheme.colorScheme.primary)
                                    } else null,
                                    onClick = { onNavigate(target) }
                                )
                            }
                        }
                    }
                }
            } else {
                // Setup Hero Card (when not enabled/active) OR Live Keyboard Test Pill (when ready)
                item(key = "setup_or_test") {
                    AnimatedContent(
                        targetState = imeEnabled to imeSelected,
                        transitionSpec = {
                            (fadeIn(TapwingMotion.fastEffects()) +
                                scaleIn(initialScale = 0.97f, animationSpec = TapwingMotion.defaultSpatial())) togetherWith
                                fadeOut(TapwingMotion.fastEffects())
                        },
                        label = "setupStatus"
                    ) { (enabled, selected) ->
                        if (enabled && selected) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = pixelCardColor(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                AppleInlineField(
                                    value = testInputText,
                                    onValueChange = onTestInputChange,
                                    placeholder = stringResource(R.string.settings_test_placeholder),
                                    leadingIcon = Icons.Rounded.Keyboard,
                                    containerAlpha = 0f,
                                    fieldHeight = 56.dp
                                )
                            }
                        } else {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val currentStep = if (!enabled) 1 else 2
                                val ctaInteraction = remember { MutableInteractionSource() }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Keyboard,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.settings_setup_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            val stepAction = stringResource(if (currentStep == 1) R.string.setup_step_enable else R.string.setup_step_select)
                                            Text(
                                                text = stringResource(R.string.setup_step_fmt, currentStep, stepAction),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        repeat(2) { idx ->
                                            val active = idx < currentStep
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(4.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (active) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.22f)
                                                    )
                                            )
                                        }
                                    }
                                    Text(
                                        text = stringResource(
                                            if (!enabled) R.string.setup_enable_tapwing else R.string.setup_select_tapwing
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.92f)
                                    )
                                    if (!enabled) {
                                        Text(
                                            text = stringResource(R.string.setup_android_warning_note),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                        )
                                    }
                                    Button(
                                        onClick = if (!enabled) onOpenImeSystemSettings else onShowImePicker,
                                        shape = CircleShape,
                                        interactionSource = ctaInteraction,
                                        modifier = Modifier.springPressScale(ctaInteraction, pressedScale = 0.96f)
                                    ) {
                                        Text(stringResource(if (!enabled) R.string.settings_enable else R.string.settings_select))
                                    }
                                }
                            }
                        }
                    }
                }

                // Active Incognito status banner (jumps directly to the single toggle in Privacy)
                if (prefs.incognitoMode) {
                    item(key = "incognito_banner") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onNavigate(SettingsRoute.PRIVACY) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VisibilityOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.summary_incognito_active),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Text(
                                        text = stringResource(R.string.home_incognito_tap_privacy),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }
                    }
                }

                // Beginner-friendly primary sections first; advanced AI & system tools expand on demand.
                SettingsSection.primarySections.forEach { section ->
                    settingsSectionGroup(
                        section = section,
                        prefs = prefs,
                        stats = stats,
                        hasAutofillProvider = hasAutofillProvider,
                        onNavigate = onNavigate
                    )
                }

                item(key = "more_settings_toggle") {
                    ExpressiveNavCard(
                        icon = if (showMoreSettings) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        title = stringResource(R.string.settings_more_title),
                        subtitle = stringResource(R.string.settings_more_subtitle),
                        shape = expressiveItemShape(0, 1),
                        onClick = { showMoreSettings = !showMoreSettings }
                    )
                }

                if (showMoreSettings) {
                    SettingsSection.moreSections.forEach { section ->
                        settingsSectionGroup(
                            section = section,
                            prefs = prefs,
                            stats = stats,
                            hasAutofillProvider = hasAutofillProvider,
                            onNavigate = onNavigate
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.settingsSectionGroup(
    section: SettingsSection,
    prefs: TapwingPrefs,
    stats: TypingStats,
    hasAutofillProvider: Boolean,
    onNavigate: (SettingsRoute) -> Unit
) {
    item(key = "section_${section.name}") {
        Column {
            AppleSectionHeader(stringResource(section.titleRes))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                section.routes.forEachIndexed { index, target ->
                    ExpressiveNavCard(
                        icon = target.icon(),
                        iconTint = target.iconTint(),
                        title = stringResource(target.label()),
                        subtitle = target.liveSummary(prefs, stats, hasAutofillProvider),
                        shape = expressiveItemShape(index, section.routes.size),
                        swatchColor = if (target == SettingsRoute.APPEARANCE) {
                            themePreviewAccent(prefs.themeMode, MaterialTheme.colorScheme.primary)
                        } else null,
                        onClick = { onNavigate(target) }
                    )
                }
            }
        }
    }
}
