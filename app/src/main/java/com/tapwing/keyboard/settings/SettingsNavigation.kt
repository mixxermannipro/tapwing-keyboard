// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import androidx.annotation.StringRes
import com.tapwing.keyboard.R

/**
 * Top-level settings sections ordered for immediate beginner clarity:
 * - Primary everyday sections:
 *   1. Keyboard & look (Languages, Keys & behavior, Look & colors)
 *   2. Typing & voice (Typing & corrections, Swipe typing, Voice typing, Words & shortcuts)
 *   3. Everyday helpers (Clipboard, Emojis, Passwords & autofill)
 * - Advanced & system sections (collapsed under "More settings", always searchable):
 *   4. AI & extras (Top bar shortcuts, Writing assistant, Provider keys, Quick search)
 *   5. Privacy & system (Privacy, Typing stats, Backup & sync, Licenses, About Tapwing)
 */
internal enum class SettingsSection(
    @get:StringRes val titleRes: Int,
    val routes: List<SettingsRoute>,
    val isAdvanced: Boolean = false
) {
    BASICS(
        titleRes = R.string.settings_section_basics,
        routes = listOf(
            SettingsRoute.LANGUAGES,
            SettingsRoute.PREFERENCES,
            SettingsRoute.APPEARANCE
        )
    ),
    TYPING(
        titleRes = R.string.settings_section_typing,
        routes = listOf(
            SettingsRoute.CORRECTIONS,
            SettingsRoute.GLIDE_TYPING,
            SettingsRoute.VOICE,
            SettingsRoute.DICTIONARY
        )
    ),
    CONTENT(
        titleRes = R.string.settings_section_content,
        routes = listOf(
            SettingsRoute.CLIPBOARD,
            SettingsRoute.EMOJI,
            SettingsRoute.AUTOFILL
        )
    ),
    SMART_AI(
        titleRes = R.string.settings_section_ai,
        routes = listOf(
            SettingsRoute.QUICK_BAR,
            SettingsRoute.WRITING_TOOLS,
            SettingsRoute.API_KEYS,
            SettingsRoute.QUICK_SEARCH
        ),
        isAdvanced = true
    ),
    SYSTEM(
        titleRes = R.string.settings_section_system,
        routes = listOf(
            SettingsRoute.PRIVACY,
            SettingsRoute.STATS,
            SettingsRoute.PROFILES_SYNC,
            SettingsRoute.LICENSES,
            SettingsRoute.ABOUT
        ),
        isAdvanced = true
    );

    companion object {
        val primarySections: List<SettingsSection> = entries.filterNot { it.isAdvanced }
        val moreSections: List<SettingsSection> = entries.filter { it.isAdvanced }

        fun forRoute(route: SettingsRoute): SettingsSection? =
            entries.firstOrNull { route in it.routes }
    }
}

/**
 * Centralized bilingual search index for Tapwing's Gboard/Pixel-style Settings.
 * Supports multi-token queries across both localized route labels and sub-setting keywords.
 */
internal object SettingsCatalog {

    val allRoutes: List<SettingsRoute> = SettingsSection.entries.flatMap { it.routes }

    private val QUERY_SPLIT_REGEX = Regex("\\s+")

    private val keywordsByRoute: Map<SettingsRoute, String> = mapOf(
        SettingsRoute.LANGUAGES to "languages sprachen sprache qwertz qwerty azerty layout multilingual zweisprachig deutsch english swiss schweiz umlaut umlaute ä ö ü",
        SettingsRoute.PREFERENCES to "preferences einstellungen keyboard tastatur layout height höhe size größe offset abstand bottom haptic haptik vibration sound ton klick long press haltedauer one handed einhand split geteilt tablet foldable enter newline zeile zahlenreihe number row umlaut",
        SettingsRoute.APPEARANCE to "theme design look colors aussehen farben farbschema color farbe dark dunkel light hell system amoled slate cobalt schiefer kobalt lavender material you borders umrandung pill capsule tasten glass mode glas kontrast contrast barrierefreiheit accessibility large labels große tasten",
        SettingsRoute.CORRECTIONS to "text correction textkorrektur schreibhilfe autocorrect autokorrektur undo rückgängig backspace double space doppeltipp punkt period grammar grammatik spell rechtschreibung chips math taschenrechner",
        SettingsRoute.GLIDE_TYPING to "glide typing swipe wischen wisch schreiben tippen gesture geste delete word wort löschen cursor trackpad spacebar leertaste verschieben",
        SettingsRoute.VOICE to "voice typing spracheingabe sprechen diktat diktieren dictation speech mikrofon mic whisper sherpa nvidia nemotron fastconformer parakeet tdt kroko canary natural cleanup streaming live local offline android cloud gemini audio multilingual mehrsprachig stichpunkte bullet lists",
        SettingsRoute.DICTIONARY to "dictionary wörterbuch eigene wörter personal persönlich words wörter learn lernen adaptive per app pro app pack paket offline 50k import export zip snippets textbausteine kürzel shortcuts",
        SettingsRoute.CLIPBOARD to "clipboard zwischenablage kopierte texte copy kopieren paste einfügen history verlauf retention aufbewahrung screenshot ocr scan kamera camera",
        SettingsRoute.EMOJI to "emoji emojis smileys stickers scale größe suggestions vorschläge",
        SettingsRoute.QUICK_BAR to "quick bar schnellleiste leiste oben anpassen toolbar leiste shortcuts kurzbefehle order reihenfolge customize anpassen",
        SettingsRoute.WRITING_TOOLS to "writing tools text assistent schreibhilfe ai ki proofread korrigieren rewrite umformulieren summarize zusammenfassen bullet stichpunkte translate übersetzen tone tonfall local model llm gguf lfm qwen gemma ollama",
        SettingsRoute.API_KEYS to "api keys schlüssel anbieter cloud dienst tresor provider anbieter openai groq gemini grok openrouter anthropic claude ollama",
        SettingsRoute.QUICK_SEARCH to "quick search schnellsuche web browser google duckduckgo bing startpage brave ecosia",
        SettingsRoute.AUTOFILL to "autofill passwords passwörter passkeys bitwarden google password manager login anmelden credentials 2fa otp inline profil profile vorname nachname name first last telefon telefonnummer handy phone email mail adresse address strasse street plz zip stadt city geburtsdatum birthday alter age firma company website smart fill",
        SettingsRoute.STATS to "statistics statistik tipp statistik stats wpm speed tempo words wörter saved gespart keystrokes",
        SettingsRoute.PROFILES_SYNC to "profiles profile geräte abgleichen sync wlan wifi lan qr pairing backup sichern export import mehrgeräte device",
        SettingsRoute.PRIVACY to "privacy datenschutz consent einwilligung cloud revoke widerruf incognito inkognito privat private direct boot storage speicher local lokal learning lernen backup sicherung export import",
        SettingsRoute.LICENSES to "licenses lizenzen open source oss modelle models third party drittanbieter apache mit cc-by attribution",
        SettingsRoute.ABOUT to "about über tapwing version license lizenz privacy datenschutz local lokal system enable aktivieren"
    )

    fun keywordsFor(route: SettingsRoute): String = keywordsByRoute[route].orEmpty()

    fun search(
        query: String,
        labelProvider: (SettingsRoute) -> String
    ): List<SettingsRoute> {
        val tokens = query.trim().lowercase().split(QUERY_SPLIT_REGEX).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return allRoutes
        return allRoutes.filter { route ->
            val haystack = "${labelProvider(route).lowercase()} ${keywordsFor(route)}"
            tokens.all { token -> haystack.contains(token) }
        }
    }
}
