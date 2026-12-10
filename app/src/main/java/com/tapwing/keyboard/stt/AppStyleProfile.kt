// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.util.Locale

/**
 * Automatic app-style profiles for dictation cleanup (spec §2.4). The
 * profile is resolved from the existing field category (which already
 * encodes package heuristics in `DictationContextPolicy`) and injected as
 * a short hint into cleanup/direct-audio prompts.
 */
enum class AppStyleProfile(val promptHint: String) {
    CASUAL_CHAT("Casual chat style: natural and friendly, short readable sentences, no formal letter structure."),
    FORMAL_EMAIL("Formal email style: polite and complete sentences, clear greeting/closing where suitable, no slang."),
    NOTES_STRUCTURED("Structured notes: organize content into short paragraphs and bullet lists where the speech enumerates points."),
    CODE_TECHNICAL("Technical/code style: preserve identifiers, casing, symbols and keywords verbatim; no prose punctuation or bullet lists."),
    DEFAULT("Default style: clear, natural written text faithful to the spoken words.")
}

object AppStyleProfiles {

    /** Maps a `DictationFieldCategory` name to its style profile. */
    fun fromCategory(categoryName: String): AppStyleProfile =
        when (categoryName.trim().uppercase(Locale.ROOT)) {
            "EMAIL" -> AppStyleProfile.FORMAL_EMAIL
            "CHAT" -> AppStyleProfile.CASUAL_CHAT
            "NOTE" -> AppStyleProfile.NOTES_STRUCTURED
            "CODE" -> AppStyleProfile.CODE_TECHNICAL
            else -> AppStyleProfile.DEFAULT
        }
}
