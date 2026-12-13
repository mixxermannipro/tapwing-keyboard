// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.content.Context
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore

/**
 * Central privacy wipe helper: erases all locally stored user data (profile, dictionary,
 * clipboard history, typing statistics, encrypted API keys + escrow, cloud log, and cloud consents).
 */
object LocalDataWiper {

    fun wipeAllLocalData(
        context: Context,
        dictionaryStore: AdaptiveDictionaryStore?,
        statsStore: TypingStatsStore?,
        secureKeyStorage: SecureKeyStorage?,
        transparencyLog: CloudTransparencyLog? = CloudTransparencyLog.instanceOrNull(),
        onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
    ) {
        val appCtx = context.applicationContext
        val profileStorage = PersonalProfileStorage.getInstance(appCtx)
        wipeStores(
            profileStorage = profileStorage,
            dictionaryStore = dictionaryStore,
            clearClipboard = { ClipboardStore.clearPersistedHistory(appCtx) },
            statsStore = statsStore,
            secureKeyStorage = secureKeyStorage,
            transparencyLog = transparencyLog,
            onUpdatePrefs = onUpdatePrefs
        )
    }

    internal fun wipeStores(
        profileStorage: PersonalProfileStorage?,
        dictionaryStore: AdaptiveDictionaryStore?,
        clearClipboard: () -> Unit,
        statsStore: TypingStatsStore?,
        secureKeyStorage: SecureKeyStorage?,
        transparencyLog: CloudTransparencyLog?,
        onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
    ) {
        runCatching { profileStorage?.clear() }
        runCatching { dictionaryStore?.clearAllData() }
        runCatching { clearClipboard() }
        runCatching { statsStore?.reset() }
        runCatching { secureKeyStorage?.clearAllKeys() }
        runCatching { transparencyLog?.clear() }
        onUpdatePrefs { prefs ->
            prefs.copy(
                personalProfile = PersonalProfile(),
                consentedCloudProviders = emptySet(),
                aiCustomEndpoint = "",
                quickSearchEngineChosen = false
            )
        }
    }
}
