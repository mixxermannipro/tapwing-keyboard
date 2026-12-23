// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

data class EmojiCategory(
    val id: String,
    val icon: String,
    val titleDe: String,
    val titleEn: String,
    val emojis: List<Pair<String, String>> // emoji to search keywords
)

object EmojiCatalog {

    private data class CategoryMeta(
        val id: String,
        val icon: String,
        val titleDe: String,
        val titleEn: String
    )

    private val CATEGORY_META = listOf(
        CategoryMeta("smileys", "😀", "Smileys & Gefühle", "Smileys & Emotions"),
        CategoryMeta("people", "👋", "Personen & Gesten", "People & Gestures"),
        CategoryMeta("animals", "🐻", "Tiere & Natur", "Animals & Nature"),
        CategoryMeta("food", "🍔", "Essen & Trinken", "Food & Drink"),
        CategoryMeta("travel", "🚗", "Reisen & Orte", "Travel & Places"),
        CategoryMeta("activities", "⚽", "Aktivitäten & Sport", "Activities & Sports"),
        CategoryMeta("objects", "💡", "Objekte & Tech", "Objects & Tech"),
        CategoryMeta("symbols", "❤️", "Symbole & Herzen", "Symbols & Hearts"),
        CategoryMeta("flags", "🏳️", "Flaggen", "Flags")
    )

    private data class SearchEntry(
        val emoji: String,
        val foldedKeywords: String,
        val tokens: List<String>
    )

    private data class LoadedCatalog(
        val categories: List<EmojiCategory>,
        val skinToneBases: Set<String>,
        val searchEntries: List<SearchEntry>
    )

    private val loaded: LoadedCatalog by lazy { loadCatalogFromResource() }

    val categories: List<EmojiCategory>
        get() = loaded.categories

    val totalEmojiCount: Int
        get() = loaded.categories.sumOf { it.emojis.size }

    val quickSearchTagsDe: List<Pair<String, String>> = listOf(
        "❤️" to "liebe",
        "😂" to "lachen",
        "👍" to "ok",
        "🎉" to "party",
        "🔥" to "feuer",
        "🙏" to "danke",
        "☕" to "kaffee",
        "🎄" to "weihnachten",
        "✈️" to "reise"
    )

    val quickSearchTagsEn: List<Pair<String, String>> = listOf(
        "❤️" to "love",
        "😂" to "happy",
        "👍" to "ok",
        "🎉" to "party",
        "🔥" to "fire",
        "🙏" to "thanks",
        "☕" to "coffee",
        "🎄" to "christmas",
        "✈️" to "travel"
    )

    private fun loadCatalogFromResource(): LoadedCatalog {
        val grouped = LinkedHashMap<String, MutableList<Pair<String, String>>>(CATEGORY_META.size)
        CATEGORY_META.forEach { grouped[it.id] = ArrayList(256) }
        val skinBases = HashSet<String>(192)
        val seen = HashSet<String>(2048)

        val stream = EmojiCatalog::class.java.getResourceAsStream("/emoji_catalog_v16.tsv")
            ?: EmojiCatalog::class.java.classLoader?.getResourceAsStream("emoji_catalog_v16.tsv")

        if (stream != null) {
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (line.isNotEmpty()) {
                        val t1 = line.indexOf('\t')
                        val t2 = if (t1 >= 0) line.indexOf('\t', t1 + 1) else -1
                        val t3 = if (t2 >= 0) line.indexOf('\t', t2 + 1) else -1
                        if (t1 > 0 && t2 > t1 && t3 > t2) {
                            val catId = line.substring(0, t1)
                            val emoji = line.substring(t1 + 1, t2)
                            val isSkinBase = line.substring(t2 + 1, t3) == "1"
                            val keywords = line.substring(t3 + 1)
                            val bucket = grouped[catId]
                            if (bucket != null && seen.add(emoji)) {
                                bucket.add(emoji to keywords)
                                if (isSkinBase) {
                                    skinBases.add(emoji)
                                }
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
        }

        // Minimal safety fallback if resource stream is ever absent
        if (seen.isEmpty()) {
            grouped["smileys"]?.addAll(FALLBACK_SMILEYS)
            grouped["people"]?.addAll(FALLBACK_PEOPLE)
            grouped["symbols"]?.addAll(FALLBACK_SYMBOLS)
            skinBases.addAll(FALLBACK_SKIN_TONE_BASES)
        }

        val cats = CATEGORY_META.map { meta ->
            EmojiCategory(
                id = meta.id,
                icon = meta.icon,
                titleDe = meta.titleDe,
                titleEn = meta.titleEn,
                emojis = grouped[meta.id].orEmpty()
            )
        }
        val entries = ArrayList<SearchEntry>(seen.size.coerceAtLeast(32))
        for (cat in cats) {
            for ((emoji, keywords) in cat.emojis) {
                val folded = foldDiacritics(keywords)
                val tokens = folded.split(' ').filter { it.isNotEmpty() }
                entries += SearchEntry(emoji = emoji, foldedKeywords = folded, tokens = tokens)
            }
        }
        return LoadedCatalog(cats, skinBases, entries)
    }

    private val SYNONYM_MAP: Map<String, List<String>> = mapOf(
        "prost" to listOf("🍻", "🥂", "🍺"),
        "bier" to listOf("🍺", "🍻"),
        "bierchen" to listOf("🍺", "🍻"),
        "geil" to listOf("🔥", "👍", "🙌", "🤩"),
        "mega" to listOf("🔥", "🤩", "🙌", "🚀"),
        "spitze" to listOf("👍", "🤩", "⭐"),
        "top" to listOf("👍", "🔝", "✅"),
        "applaus" to listOf("👏", "🙌"),
        "klatschen" to listOf("👏"),
        "mude" to listOf("😴", "🥱", "💤"),
        "schlafen" to listOf("😴", "💤", "🛏️"),
        "krank" to listOf("🤒", "🤧", "😷", "🤮"),
        "fieber" to listOf("🤒", "🤧"),
        "wutend" to listOf("😠", "😡", "🤬"),
        "sauer" to listOf("😠", "😡", "🍋"),
        "arger" to listOf("😠", "😤"),
        "weinen" to listOf("😢", "😭", "🥹"),
        "traurig" to listOf("😢", "😭", "😔"),
        "idee" to listOf("💡", "🧠"),
        "gluhbirne" to listOf("💡"),
        "urlaub" to listOf("🏖️", "🌴", "☀️", "✈️"),
        "strand" to listOf("🏖️", "🌊", "☀️"),
        "lecker" to listOf("😋", "🤤", "🍕", "🍔"),
        "hunger" to listOf("😋", "🍕", "🍔", "🍝"),
        "geburtstag" to listOf("🎂", "🎉", "🎁", "🎈"),
        "torte" to listOf("🎂", "🍰"),
        "arbeit" to listOf("💻", "💼", "🏢"),
        "buro" to listOf("🏢", "💼", "💻"),
        "daumen" to listOf("👍", "👎"),
        "danke" to listOf("🙏", "🤝", "❤️"),
        "bitte" to listOf("🙏", "🥺"),
        "tschuss" to listOf("👋"),
        "winken" to listOf("👋"),
        "herz" to listOf("❤️", "🧡", "💛", "💚", "💙", "💜", "🥰", "😍"),
        "liebe" to listOf("❤️", "😍", "🥰", "😘"),
        "kaffee" to listOf("☕", "🧋"),
        "coffee" to listOf("☕", "🧋"),
        "lachen" to listOf("😂", "🤣", "😄", "😁"),
        "laugh" to listOf("😂", "🤣", "😄", "😁"),
        "cool" to listOf("😎", "🆒"),
        "rakete" to listOf("🚀"),
        "haken" to listOf("✅", "✔️"),
        "hakchen" to listOf("✅", "✔️"),
        "thumbs" to listOf("👍", "👎"),
        "vacation" to listOf("🏖️", "🌴", "✈️"),
        "sleep" to listOf("😴", "🥱", "💤")
    )

    private fun isWithinEditDistanceOne(a: String, b: String): Boolean {
        val lenA = a.length
        val lenB = b.length
        val diff = kotlin.math.abs(lenA - lenB)
        if (diff > 1) return false
        if (lenA == lenB) {
            var i = 0
            var edits = 0
            while (i < lenA) {
                if (a[i] != b[i]) {
                    if (edits > 0) return false
                    if (i + 1 < lenA && a[i] == b[i + 1] && a[i + 1] == b[i]) {
                        edits++
                        i += 2
                        continue
                    }
                    edits++
                }
                i++
            }
            return true
        }
        val shorter = if (lenA < lenB) a else b
        val longer = if (lenA < lenB) b else a
        var sIdx = 0
        var lIdx = 0
        var skipped = false
        while (sIdx < shorter.length && lIdx < longer.length) {
            if (shorter[sIdx] != longer[lIdx]) {
                if (skipped) return false
                skipped = true
                lIdx++
            } else {
                sIdx++
                lIdx++
            }
        }
        return true
    }

    /**
     * Diacritic folding across all supported scripts (Issue #244): NFD
     * decomposition + combining-mark stripping covers Latin (ä→a, ñ→n, ç→c),
     * Greek tonos (ά→α), Cyrillic (ё→е) and Arabic harakat (ًٌٍَُِّْ → nothing).
     * Letters that do not decompose get explicit folds (ß→ss, ł→l, ø→o,
     * æ→ae, œ→oe, þ→th, Arabic أإآ→ا, ة→ه, ى→ي, ؤ→و, ئ→ي, tatweel removal,
     * Greek final sigma ς→σ). Keeps the previous German behaviour
     * (ä→a, ö→o, ü→u, ß→ss) exactly.
     */
    private fun foldDiacritics(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                sb.append(ch)
            }
        }
        return sb.toString()
            .replace("ß", "ss")
            .replace("æ", "ae")
            .replace("œ", "oe")
            .replace('ø', 'o')
            .replace('ł', 'l')
            .replace('đ', 'd')
            .replace('ð', 'd')
            .replace("þ", "th")
            .replace('ı', 'i')
            .replace('ς', 'σ')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .replace('ؤ', 'و')
            .replace('ئ', 'ي')
            .replace("\u0640", "")
    }

    // Localized CLDR keywords (Issue #244), loaded lazily per base language
    // and cached for the process lifetime. Keys are the FE0F-stripped emoji
    // (CLDR annotation codepoints ship without U+FE0F), values are the
    // diacritic-folded keywords plus their token list. DE/EN need no file:
    // the base catalog already carries German + English keywords.
    private data class LocalizedKeywords(
        val folded: String,
        val tokens: List<String>
    )

    private val localizedKeywordsCache = ConcurrentHashMap<String, Map<String, LocalizedKeywords>>()

    private fun baseLangOf(locale: String): String =
        locale.trim().lowercase().replace('-', '_').substringBefore('_')

    private fun localizedKeywordsFor(baseLang: String): Map<String, LocalizedKeywords> {
        if (baseLang == "de" || baseLang == "en" || baseLang.isEmpty()) return emptyMap()
        return localizedKeywordsCache.computeIfAbsent(baseLang) { lang ->
            val map = HashMap<String, LocalizedKeywords>(1536)
            val stream = EmojiCatalog::class.java.classLoader?.getResourceAsStream("emoji_kw_$lang.tsv")
                ?: EmojiCatalog::class.java.getResourceAsStream("/emoji_kw_$lang.tsv")
            if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val key = line.substring(0, tab).replace("\uFE0F", "")
                            val folded = foldDiacritics(line.substring(tab + 1))
                            map[key] = LocalizedKeywords(
                                folded = folded,
                                tokens = folded.split(' ').filter { it.isNotEmpty() }
                            )
                        }
                        line = reader.readLine()
                    }
                }
            }
            map
        }
    }

    /** 0 = no hit, 1 = contains, 2 = token prefix, 3 = exact token. */
    private fun localizedTier(
        emoji: String,
        maps: List<Map<String, LocalizedKeywords>>,
        q: String
    ): Int {
        if (maps.isEmpty()) return 0
        val key = emoji.replace("\uFE0F", "")
        var best = 0
        for (map in maps) {
            val localized = map[key] ?: continue
            val tier = when {
                localized.tokens.any { it == q } -> 3
                localized.tokens.any { it.startsWith(q) } -> 2
                localized.folded.contains(q) -> 1
                else -> 0
            }
            if (tier > best) {
                best = tier
                if (best == 3) break
            }
        }
        return best
    }

    fun search(query: String): List<String> = search(query, emptyList())

    /**
     * Search with optional localized CLDR keywords for the user's active
     * keyboard locales (Issue #244). Only locales passed here load their
     * `emoji_kw_<lang>.tsv` (lazily, cached); DE/EN are always covered by
     * the base catalog. EmojiPanel wiring of active locales is a follow-up;
     * the default empty list preserves the previous behaviour exactly.
     */
    fun search(query: String, activeLocales: List<String>): List<String> {
        val q = foldDiacritics(query.trim())
        if (q.isEmpty()) return categories.flatMap { cat -> cat.emojis.map { it.first } }

        val synonymHits = ArrayList<String>(16)
        SYNONYM_MAP[q]?.let { synonymHits.addAll(it) }
        if (q.length >= 3) {
            for ((key, emojis) in SYNONYM_MAP) {
                if (key != q && (key.startsWith(q) || (q.length >= 4 && isWithinEditDistanceOne(q, key)))) {
                    synonymHits.addAll(emojis)
                }
            }
        }

        val exact = ArrayList<String>(32)
        val prefix = ArrayList<String>(64)
        val contains = ArrayList<String>(64)
        val localizedMaps = activeLocales
            .map { baseLangOf(it) }
            .filter { it != "de" && it != "en" && it.isNotEmpty() }
            .distinct()
            .map { localizedKeywordsFor(it) }
            .filter { it.isNotEmpty() }
        val entries = loaded.searchEntries
        for (entry in entries) {
            if (entry.emoji == q) {
                exact += entry.emoji
                continue
            }
            val baseTier = when {
                entry.tokens.any { it == q } -> 3
                entry.tokens.any { it.startsWith(q) } -> 2
                entry.foldedKeywords.contains(q) -> 1
                else -> 0
            }
            val tier = maxOf(baseTier, localizedTier(entry.emoji, localizedMaps, q))
            when (tier) {
                3 -> exact += entry.emoji
                2 -> prefix += entry.emoji
                1 -> contains += entry.emoji
            }
        }

        val directCount = synonymHits.size + exact.size + prefix.size
        val fuzzy = if (q.length >= 4 && directCount < 8) {
            val hits = ArrayList<String>(24)
            for (entry in entries) {
                if (entry.tokens.any { tok ->
                        kotlin.math.abs(tok.length - q.length) <= 1 && isWithinEditDistanceOne(q, tok)
                    }
                ) {
                    hits += entry.emoji
                }
            }
            hits
        } else {
            emptyList()
        }

        return (synonymHits + exact + prefix + contains + fuzzy).distinct()
    }

    private val SKIN_TONE_MODIFIERS = listOf(
        "\uD83C\uDFFB", // light
        "\uD83C\uDFFC", // medium-light
        "\uD83C\uDFFD", // medium
        "\uD83C\uDFFE", // medium-dark
        "\uD83C\uDFFF"  // dark
    )

    fun stripSkinTone(emoji: String): String {
        var cleaned = emoji
        for (mod in SKIN_TONE_MODIFIERS) {
            if (cleaned.contains(mod)) {
                cleaned = cleaned.replace(mod, "")
            }
        }
        return cleaned
    }

    fun applyPreferredSkinTone(baseEmoji: String, preferences: Map<String, String>): String {
        if (preferences.isEmpty()) return baseEmoji
        val rawBase = stripSkinTone(baseEmoji)
        return preferences[rawBase]
            ?: preferences[rawBase.removeSuffix("\uFE0F")]
            ?: baseEmoji
    }

    fun skinToneVariantsFor(emoji: String): List<String> {
        val rawBase = stripSkinTone(emoji)
        val bases = loaded.skinToneBases
        val canonicalBase = when {
            rawBase in bases -> rawBase
            rawBase.removeSuffix("\uFE0F") in bases -> rawBase.removeSuffix("\uFE0F")
            "$rawBase\uFE0F" in bases -> "$rawBase\uFE0F"
            else -> return emptyList()
        }
        val baseWithoutVs16 = canonicalBase.removeSuffix("\uFE0F")
        return listOf(canonicalBase) + SKIN_TONE_MODIFIERS.map { mod -> baseWithoutVs16 + mod }
    }

    private val FALLBACK_SMILEYS = listOf(
        "😀" to "lachen smile happy grinsen",
        "😂" to "lachen tränen funny lol haha",
        "😍" to "liebe herzaugen love",
        "🎉" to "party feiern"
    )

    private val FALLBACK_PEOPLE = listOf(
        "👋" to "hallo winken wave",
        "👍" to "daumen hoch ok gut like",
        "🙏" to "danke bitte thanks"
    )

    private val FALLBACK_SYMBOLS = listOf(
        "❤️" to "herz liebe rot love heart",
        "🔥" to "feuer heiß fire",
        "☕" to "kaffee coffee",
        "✈️" to "flugzeug reise travel"
    )

    private val FALLBACK_SKIN_TONE_BASES = setOf("👋", "👍", "🙏")
}
