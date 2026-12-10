// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

import java.io.BufferedReader
import java.io.InputStreamReader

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

    private data class LoadedCatalog(
        val categories: List<EmojiCategory>,
        val skinToneBases: Set<String>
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
        return LoadedCatalog(cats, skinBases)
    }

    private fun foldDiacritics(raw: String): String = raw.lowercase()
        .replace('ä', 'a')
        .replace('ö', 'o')
        .replace('ü', 'u')
        .replace("ß", "ss")

    fun search(query: String): List<String> {
        val q = foldDiacritics(query.trim())
        if (q.isEmpty()) return categories.flatMap { cat -> cat.emojis.map { it.first } }
        val exact = ArrayList<String>(32)
        val prefix = ArrayList<String>(64)
        val contains = ArrayList<String>(64)
        for (cat in categories) {
            for ((emoji, keywords) in cat.emojis) {
                if (emoji == q) {
                    exact += emoji
                    continue
                }
                val folded = foldDiacritics(keywords)
                val tokens = folded.split(' ')
                when {
                    tokens.any { it == q } -> exact += emoji
                    tokens.any { it.startsWith(q) } -> prefix += emoji
                    folded.contains(q) -> contains += emoji
                }
            }
        }
        return (exact + prefix + contains).distinct()
    }

    private val SKIN_TONE_MODIFIERS = listOf(
        "\uD83C\uDFFB", // light
        "\uD83C\uDFFC", // medium-light
        "\uD83C\uDFFD", // medium
        "\uD83C\uDFFE", // medium-dark
        "\uD83C\uDFFF"  // dark
    )

    fun skinToneVariantsFor(emoji: String): List<String> {
        val bases = loaded.skinToneBases
        if (emoji !in bases && emoji.removeSuffix("\uFE0F") !in bases) return emptyList()
        val baseWithoutVs16 = emoji.removeSuffix("\uFE0F")
        return listOf(emoji) + SKIN_TONE_MODIFIERS.map { mod -> baseWithoutVs16 + mod }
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
