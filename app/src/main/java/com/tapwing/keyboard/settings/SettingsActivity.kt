// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.sync.LanSyncManager
import com.tapwing.keyboard.ui.theme.LocalTapwingIsDark
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.ui.theme.pixelCanvasColor
import kotlinx.coroutines.launch

class SettingsActivity : ComponentActivity() {

    private lateinit var modelManager: LocalModelManager
    private lateinit var packManager: OfflineDictionaryPackManager
    private var requestedRoute by mutableStateOf(SettingsRoute.HOME)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestedRoute = parseRoute(intent)

        val prefsRepo = TapwingPreferencesRepository.getInstance(this)
        val secureKeyStorage = SecureKeyStorage.getInstance(this)
        com.tapwing.keyboard.data.CloudTransparencyLog.init(this)
        val dictionaryStore = AdaptiveDictionaryStore.createForContext(this)
        modelManager = LocalModelManager.getInstance(this)
        packManager = OfflineDictionaryPackManager(this)
        val statsStore = TypingStatsStore.createForContext(this)

        setContent {
            val prefsState by prefsRepo.prefsFlow.collectAsState(initial = null)
            val scope = rememberCoroutineScope()
            val prefs = prefsState
            if (prefs == null) {
                TapwingTheme {
                    Box(modifier = Modifier.fillMaxSize().background(pixelCanvasColor()))
                }
                return@setContent
            }
            val baseCtx = LocalContext.current
            val localizedCtx = remember(baseCtx, prefs.appUiLocale) {
                KeyboardLocales.localizedContext(baseCtx, prefs.appUiLocale)
            }

            CompositionLocalProvider(LocalContext provides localizedCtx) {
                TapwingTheme(
                    themeMode = prefs.themeMode,
                    darkModePreference = prefs.darkMode,
                    appleModeEnabled = prefs.appleModeEnabled,
                    highContrast = prefs.highContrastKeys,
                    animateThemeTransitions = true
                ) {
                    val isDark = LocalTapwingIsDark.current
                    val hostView = LocalView.current
                    if (!hostView.isInEditMode) {
                        SideEffect {
                            val controller = WindowCompat.getInsetsController(window, hostView)
                            controller.isAppearanceLightStatusBars = !isDark
                            controller.isAppearanceLightNavigationBars = !isDark
                        }
                    }
                    TapwingSettingsApp(
                        prefs = prefs,
                        secureKeyStorage = secureKeyStorage,
                        dictionaryStore = dictionaryStore,
                        modelManager = modelManager,
                        packManager = packManager,
                        statsStore = statsStore,
                        initialRoute = requestedRoute,
                        onUpdatePrefs = { transform ->
                            scope.launch {
                                var updated: TapwingPrefs? = null
                                prefsRepo.update { current ->
                                    transform(current).also { updated = it }
                                }
                                updated?.let { LanSyncManager.getInstance(applicationContext).onLocalPrefsUpdated(it) }
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedRoute = parseRoute(intent)
    }

    override fun onDestroy() {
        if (::packManager.isInitialized) packManager.close()
        super.onDestroy()
    }

    private fun parseRoute(intent: Intent?): SettingsRoute {
        val raw = intent?.getStringExtra(EXTRA_INITIAL_ROUTE) ?: return SettingsRoute.HOME
        return runCatching { SettingsRoute.valueOf(raw) }.getOrDefault(SettingsRoute.HOME)
    }

    companion object {
        const val EXTRA_INITIAL_ROUTE = "com.tapwing.keyboard.extra.INITIAL_ROUTE"
    }
}
