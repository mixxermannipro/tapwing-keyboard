// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

enum class StickerPackCategory(
    val titleDe: String,
    val titleEn: String
) {
    REACTIONS("Reaktionen", "Reactions"),
    DAILY("Alltag", "Daily"),
    WORK("Arbeit", "Work"),
    CELEBRATION("Feiern", "Celebrate"),
    CUSTOM("Eigene", "Custom")
}

data class LocalSticker(
    val id: String,
    val pack: StickerPackCategory,
    val titleDe: String,
    val titleEn: String,
    val badgeText: String,
    val artwork: String,
    val accentHex: Long,
    val bgStartHex: Long,
    val bgEndHex: Long,
    val keywords: List<String>,
    val customImagePath: String? = null,
    val mimeType: String = "image/png"
) {
    fun localizedBadge(isGerman: Boolean): String =
        if (isGerman) badgeText else ENGLISH_BADGE_MAP[badgeText] ?: badgeText
}

private val ENGLISH_BADGE_MAP: Map<String, String> = mapOf(
    "DANKE!" to "THANKS!",
    "DRÜCK DICH" to "BIG HUG",
    "MORGEN!" to "MORNING!",
    "GUTE NACHT" to "GOOD NIGHT",
    "KAFFEE!" to "COFFEE!",
    "BIN UNTERWEGS" to "ON MY WAY",
    "ESSEN?" to "FOOD?",
    "BIS SPÄTER" to "SEE YOU!",
    "ZUHAUSE" to "HOME",
    "ERLEDIGT ✓" to "DONE ✓",
    "GUTE IDEE!" to "GOOD IDEA!",
    "IM TERMIN" to "IN A MEETING",
    "FOKUS" to "FOCUS",
    "ABFAHRT!" to "LET'S GO!",
    "KURZ PAUSE" to "BREAK",
    "GLÜCKWUNSCH!" to "CONGRATS!",
    "ALLES GUTE!" to "HAPPY BDAY!",
    "PROST!" to "CHEERS!",
    "URLAUB!" to "VACATION!"
)

/**
 * Privacy-first offline sticker catalog bundled inside Tapwing.
 * Zero remote searches, zero third-party SDKs, zero accounts required.
 */
object StickerCatalog {

    val builtInStickers: List<LocalSticker> = listOf(
        // --- REACTIONS ---
        LocalSticker(
            id = "stk_react_thanks",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Danke",
            titleEn = "Thanks",
            badgeText = "DANKE!",
            artwork = "🙏",
            accentHex = 0xFFFFD54F,
            bgStartHex = 0xFF1E2A47,
            bgEndHex = 0xFF283C66,
            keywords = listOf("danke", "thanks", "thank you", "merci", "gracias", "thx", "bitte")
        ),
        LocalSticker(
            id = "stk_react_ok",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Alles klar",
            titleEn = "Sounds good",
            badgeText = "TOP!",
            artwork = "👌",
            accentHex = 0xFF69F0AE,
            bgStartHex = 0xFF12352C,
            bgEndHex = 0xFF1B4D3E,
            keywords = listOf("ok", "okay", "alles klar", "top", "super", "passt", "sounds good")
        ),
        LocalSticker(
            id = "stk_react_thumbsup",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Daumen hoch",
            titleEn = "Thumbs up",
            badgeText = "NICE!",
            artwork = "👍",
            accentHex = 0xFF64B5F6,
            bgStartHex = 0xFF15293E,
            bgEndHex = 0xFF1F3E5E,
            keywords = listOf("daumen", "thumbs up", "nice", "good", "gut", "einverstanden", "yes", "ja")
        ),
        LocalSticker(
            id = "stk_react_love",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Liebe",
            titleEn = "Love",
            badgeText = "LOVE YOU",
            artwork = "❤️",
            accentHex = 0xFFFF8A80,
            bgStartHex = 0xFF3E1522,
            bgEndHex = 0xFF5D2033,
            keywords = listOf("liebe", "love", "herz", "heart", "mag dich", "bussi", "kuss")
        ),
        LocalSticker(
            id = "stk_react_laugh",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Lachen",
            titleEn = "Haha",
            badgeText = "HAHA!",
            artwork = "😂",
            accentHex = 0xFFFFD166,
            bgStartHex = 0xFF352814,
            bgEndHex = 0xFF4F3B1D,
            keywords = listOf("lachen", "haha", "lol", "lustig", "funny", "witzig", "rofl", "smile")
        ),
        LocalSticker(
            id = "stk_react_sorry",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Entschuldigung",
            titleEn = "Sorry",
            badgeText = "SORRY!",
            artwork = "😅",
            accentHex = 0xFFFFB74D,
            bgStartHex = 0xFF352418,
            bgEndHex = 0xFF4B3221,
            keywords = listOf("sorry", "entschuldigung", "tut mir leid", "oops", "ups", "verzeihung")
        ),
        LocalSticker(
            id = "stk_react_fire",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Mega",
            titleEn = "Fire",
            badgeText = "MEGA!",
            artwork = "🔥",
            accentHex = 0xFFFF7043,
            bgStartHex = 0xFF3A1A14,
            bgEndHex = 0xFF56251C,
            keywords = listOf("feuer", "fire", "mega", "lit", "geil", "stark", "awesome", "wow")
        ),
        LocalSticker(
            id = "stk_react_mindblown",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Krass",
            titleEn = "Mind blown",
            badgeText = "WOW!",
            artwork = "🤯",
            accentHex = 0xFFCE93D8,
            bgStartHex = 0xFF2B193D,
            bgEndHex = 0xFF41255C,
            keywords = listOf("krass", "wow", "mind blown", "wahnsinn", "omg", "unglaublich")
        ),
        LocalSticker(
            id = "stk_react_hug",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Umarmung",
            titleEn = "Big hug",
            badgeText = "DRÜCK DICH",
            artwork = "🫂",
            accentHex = 0xFFF48FB1,
            bgStartHex = 0xFF331A2D,
            bgEndHex = 0xFF4A2541,
            keywords = listOf("umarmung", "hug", "drück", "trost", "miss you", "vermiss")
        ),
        LocalSticker(
            id = "stk_react_clap",
            pack = StickerPackCategory.REACTIONS,
            titleDe = "Applaus",
            titleEn = "Bravo",
            badgeText = "BRAVO!",
            artwork = "👏",
            accentHex = 0xFFA5D6A7,
            bgStartHex = 0xFF1A3122,
            bgEndHex = 0xFF284A33,
            keywords = listOf("applaus", "bravo", "clap", "respekt", "respect", "super gemacht")
        ),

        // --- DAILY ---
        LocalSticker(
            id = "stk_daily_morning",
            pack = StickerPackCategory.DAILY,
            titleDe = "Guten Morgen",
            titleEn = "Good morning",
            badgeText = "MORGEN!",
            artwork = "☀️",
            accentHex = 0xFFFFE082,
            bgStartHex = 0xFF2D2716,
            bgEndHex = 0xFF463C20,
            keywords = listOf("morgen", "good morning", "guten morgen", "sonne", "wach", "hello")
        ),
        LocalSticker(
            id = "stk_daily_night",
            pack = StickerPackCategory.DAILY,
            titleDe = "Gute Nacht",
            titleEn = "Good night",
            badgeText = "GUTE NACHT",
            artwork = "🌙",
            accentHex = 0xFF90CAF9,
            bgStartHex = 0xFF10192D,
            bgEndHex = 0xFF1B2947,
            keywords = listOf("nacht", "good night", "gute nacht", "schlaf gut", "sleep", "mond")
        ),
        LocalSticker(
            id = "stk_daily_coffee",
            pack = StickerPackCategory.DAILY,
            titleDe = "Kaffee",
            titleEn = "Coffee time",
            badgeText = "KAFFEE!",
            artwork = "☕",
            accentHex = 0xFFD7CCC8,
            bgStartHex = 0xFF2C201B,
            bgEndHex = 0xFF44322A,
            keywords = listOf("kaffee", "coffee", "espresso", "wach", "pause", "trinken")
        ),
        LocalSticker(
            id = "stk_daily_omw",
            pack = StickerPackCategory.DAILY,
            titleDe = "Unterwegs",
            titleEn = "On my way",
            badgeText = "BIN UNTERWEGS",
            artwork = "🚶",
            accentHex = 0xFF80CBC4,
            bgStartHex = 0xFF152E2C,
            bgEndHex = 0xFF214542,
            keywords = listOf("unterwegs", "omw", "on my way", "komme", "gleich da", "los")
        ),
        LocalSticker(
            id = "stk_daily_food",
            pack = StickerPackCategory.DAILY,
            titleDe = "Essen",
            titleEn = "Lunch time",
            badgeText = "ESSEN?",
            artwork = "🍕",
            accentHex = 0xFFFFAB91,
            bgStartHex = 0xFF382018,
            bgEndHex = 0xFF543023,
            keywords = listOf("essen", "food", "hunger", "mittag", "pizza", "lunch", "dinner")
        ),
        LocalSticker(
            id = "stk_daily_later",
            pack = StickerPackCategory.DAILY,
            titleDe = "Bis später",
            titleEn = "See you later",
            badgeText = "BIS SPÄTER",
            artwork = "👋",
            accentHex = 0xFFFFF59D,
            bgStartHex = 0xFF222938,
            bgEndHex = 0xFF333D54,
            keywords = listOf("später", "bye", "tschüss", "ciao", "later", "winken", "hallo", "hi")
        ),
        LocalSticker(
            id = "stk_daily_home",
            pack = StickerPackCategory.DAILY,
            titleDe = "Zuhause",
            titleEn = "Home sweet home",
            badgeText = "ZUHAUSE",
            artwork = "🏡",
            accentHex = 0xFFC5E1A5,
            bgStartHex = 0xFF1E2D1B,
            bgEndHex = 0xFF2E4429,
            keywords = listOf("zuhause", "home", "daheim", "angekommen", "feierabend")
        ),
        LocalSticker(
            id = "stk_daily_sport",
            pack = StickerPackCategory.DAILY,
            titleDe = "Training",
            titleEn = "Workout",
            badgeText = "SPORT!",
            artwork = "💪",
            accentHex = 0xFF81D4FA,
            bgStartHex = 0xFF172B38,
            bgEndHex = 0xFF244356,
            keywords = listOf("sport", "gym", "training", "workout", "stark", "fitness", "lauf")
        ),

        // --- WORK ---
        LocalSticker(
            id = "stk_work_done",
            pack = StickerPackCategory.WORK,
            titleDe = "Erledigt",
            titleEn = "Done",
            badgeText = "ERLEDIGT ✓",
            artwork = "✅",
            accentHex = 0xFF69F0AE,
            bgStartHex = 0xFF143326,
            bgEndHex = 0xFF1E4D39,
            keywords = listOf("erledigt", "done", "fertig", "check", "abgehakt", "passt")
        ),
        LocalSticker(
            id = "stk_work_idea",
            pack = StickerPackCategory.WORK,
            titleDe = "Gute Idee",
            titleEn = "Great idea",
            badgeText = "GUTE IDEE!",
            artwork = "💡",
            accentHex = 0xFFFFE57F,
            bgStartHex = 0xFF2D2814,
            bgEndHex = 0xFF473F1E,
            keywords = listOf("idee", "idea", "geistesblitz", "kreativ", "smart", "lösung")
        ),
        LocalSticker(
            id = "stk_work_meeting",
            pack = StickerPackCategory.WORK,
            titleDe = "Im Termin",
            titleEn = "In a meeting",
            badgeText = "IM TERMIN",
            artwork = "📅",
            accentHex = 0xFF82B1FF,
            bgStartHex = 0xFF19253F,
            bgEndHex = 0xFF26385F,
            keywords = listOf("termin", "meeting", "call", "besprechung", "gleich zurück")
        ),
        LocalSticker(
            id = "stk_work_focus",
            pack = StickerPackCategory.WORK,
            titleDe = "Fokus",
            titleEn = "Deep work",
            badgeText = "FOKUS",
            artwork = "💻",
            accentHex = 0xFF80D8FF,
            bgStartHex = 0xFF172738,
            bgEndHex = 0xFF223B54,
            keywords = listOf("arbeit", "work", "code", "fokus", "focus", "laptop", "projekt")
        ),
        LocalSticker(
            id = "stk_work_ship",
            pack = StickerPackCategory.WORK,
            titleDe = "Live / Start",
            titleEn = "Let's ship",
            badgeText = "ABFAHRT!",
            artwork = "🚀",
            accentHex = 0xFFB388FF,
            bgStartHex = 0xFF221A3D,
            bgEndHex = 0xFF33265C,
            keywords = listOf("rakete", "rocket", "launch", "start", "ship", "release", "los gehts")
        ),
        LocalSticker(
            id = "stk_work_break",
            pack = StickerPackCategory.WORK,
            titleDe = "Pause",
            titleEn = "Break time",
            badgeText = "KURZ PAUSE",
            artwork = "⏸️",
            accentHex = 0xFFFFCC80,
            bgStartHex = 0xFF2F2319,
            bgEndHex = 0xFF473526,
            keywords = listOf("pause", "break", "auszeit", "kurz weg", "afk")
        ),

        // --- CELEBRATION ---
        LocalSticker(
            id = "stk_cel_party",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Feiern",
            titleEn = "Party",
            badgeText = "PARTY!",
            artwork = "🥳",
            accentHex = 0xFFFF80AB,
            bgStartHex = 0xFF361932,
            bgEndHex = 0xFF51244B,
            keywords = listOf("party", "feiern", "jubel", "yay", "wochenende", "friday")
        ),
        LocalSticker(
            id = "stk_cel_congrats",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Glückwunsch",
            titleEn = "Congrats",
            badgeText = "GLÜCKWUNSCH!",
            artwork = "🎉",
            accentHex = 0xFFFFD54F,
            bgStartHex = 0xFF242442,
            bgEndHex = 0xFF363663,
            keywords = listOf("glückwunsch", "gratulation", "congrats", "geburtstag", "happy birthday")
        ),
        LocalSticker(
            id = "stk_cel_cake",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Geburtstag",
            titleEn = "Birthday",
            badgeText = "ALLES GUTE!",
            artwork = "🎂",
            accentHex = 0xFFF48FB1,
            bgStartHex = 0xFF351B2E,
            bgEndHex = 0xFF4F2845,
            keywords = listOf("geburtstag", "birthday", "kuchen", "torte", "alles gute", "bday")
        ),
        LocalSticker(
            id = "stk_cel_trophy",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Gewonnen",
            titleEn = "Champion",
            badgeText = "CHAMPION!",
            artwork = "🏆",
            accentHex = 0xFFFFE082,
            bgStartHex = 0xFF2F2815,
            bgEndHex = 0xFF473C1F,
            keywords = listOf("sieg", "gewonnen", "win", "champion", "pokal", "trophy", "bester")
        ),
        LocalSticker(
            id = "stk_cel_cheers",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Prost",
            titleEn = "Cheers",
            badgeText = "PROST!",
            artwork = "🥂",
            accentHex = 0xFFFFECB3,
            bgStartHex = 0xFF2D251A,
            bgEndHex = 0xFF443827,
            keywords = listOf("prost", "cheers", "anstoßen", "wochenende", "drink", "feier")
        ),
        LocalSticker(
            id = "stk_cel_vacation",
            pack = StickerPackCategory.CELEBRATION,
            titleDe = "Urlaub",
            titleEn = "Vacation",
            badgeText = "URLAUB!",
            artwork = "🌴",
            accentHex = 0xFF80CBC4,
            bgStartHex = 0xFF143032,
            bgEndHex = 0xFF1E484B,
            keywords = listOf("urlaub", "ferien", "vacation", "strand", "meer", "sommer", "reise")
        )
    )

    fun allStickers(customStickers: List<LocalSticker> = emptyList()): List<LocalSticker> =
        customStickers + builtInStickers

    fun search(
        query: String,
        customStickers: List<LocalSticker> = emptyList(),
        packFilter: StickerPackCategory? = null
    ): List<LocalSticker> {
        val pool = allStickers(customStickers).filter { packFilter == null || it.pack == packFilter }
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return pool
        val terms = clean.split(' ').filter { it.isNotBlank() }
        return pool.filter { sticker ->
            terms.all { t ->
                sticker.titleDe.lowercase().contains(t) ||
                    sticker.titleEn.lowercase().contains(t) ||
                    sticker.badgeText.lowercase().contains(t) ||
                    sticker.keywords.any { kw -> kw.lowercase().contains(t) }
            }
        }
    }
}
