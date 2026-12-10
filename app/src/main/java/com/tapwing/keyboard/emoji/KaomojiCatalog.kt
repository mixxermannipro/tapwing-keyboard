// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

data class KaomojiCategory(
    val id: String,
    val titleDe: String,
    val titleEn: String,
    val items: List<String>
)

data class EmojiCombo(
    val id: String,
    val text: String,
    val keywords: String
)

/**
 * Curated offline Kaomoji (Emoticons), expressive Emoji Combos, and quick Symbols
 * matching the Material 3 Expressive emoji panel mode tabs.
 */
object KaomojiCatalog {

    val categories: List<KaomojiCategory> = listOf(
        KaomojiCategory(
            id = "classic",
            titleDe = "Klassiker",
            titleEn = "Classic",
            items = listOf(
                ":-)", ":-)", "^_^", "^-^",
                ";-)", "8-)", "B-)", "o:-)",
                ":-D", "}:-)", ";-*", ":-P",
                ":-*", ":-/", ":-\\", ":-$",
                ":-X", ":-|", ":-!", ":-[",
                ":-(", ":'(", "(TT)", "=_=",
                ">.<", "(+_+)", "(*_*)", "O_o",
                "¯\\_(ツ)_/¯", "ಠ_ಠ", "(¬_¬)", "(•_•)"
            ).distinct()
        ),
        KaomojiCategory(
            id = "smile",
            titleDe = "Lächeln",
            titleEn = "Smiling",
            items = listOf(
                "(◕‿◕)", "(◠‿◠)", "(｡◕‿◕｡)", "(✿◠‿◠)",
                "(^▽^)", "(≧◡≦)", "(^‿^)", "(´• ω •`)",
                "(✧ω✧)", "(☆▽☆)", "(★‿★)", "(●'◡'●)",
                "(o^▽^o)", "(⌒‿⌒)", "(^o^)", "(´∀`)",
                "(^人^)", "(*^▽^*)", "(｡•̀ᴗ-)✧", "(◠﹏◠)"
            )
        ),
        KaomojiCategory(
            id = "love",
            titleDe = "Liebe",
            titleEn = "Love",
            items = listOf(
                "(♥‿♥)", "(´▽`ʃ♡ƪ)", "(♡˙︶˙♡)", "(灬º‿º灬)♡",
                "( ˘ ³˘)♥", "(｡♥‿♥｡)", "(๑♡3♡๑)", "(づ￣ ³￣)づ",
                "(♡°▽°♡)", "(*˘︶˘*).｡.:*♡", "(っ˘з(˘⌣˘ )", "( ˘ ³˘)❤",
                "♡(ŐωŐ人)", "(´ε｀ )♡", "ヽ(♡‿♡)ノ", "(●´з`)♡"
            )
        ),
        KaomojiCategory(
            id = "hug",
            titleDe = "Umarmen",
            titleEn = "Hugging",
            items = listOf(
                "(づ｡◕‿‿◕｡)づ", "(っ´▽`)っ", "(つ✧ω✧)つ", "(⊃｡•́‿•̀｡)⊃",
                "⊂(・▽・⊂)", "ʕっ•ᴥ•ʔっ", "(つ≧▽≦)つ", "(づ￣ ³￣)づ",
                "(っ˘̩╭╮˘̩)っ", "⊂(◉‿◉)つ", "ლ(◕ω◕ლ)", "(っ.❛ ᴗ ❛.)っ"
            )
        ),
        KaomojiCategory(
            id = "happy",
            titleDe = "Freude",
            titleEn = "Happy",
            items = listOf(
                "\\(^o^)/", "ヽ(^o^)ノ", "ヾ(≧▽≦*)o", "♪(´▽｀)",
                "(*≧∀≦*)", "٩(◕‿◕｡)۶", "ヽ(*・ω・)ﾉ", "(ﾉ◕ヮ◕)ﾉ*:･ﾟ✧",
                "✧*｡٩(ˊᗜˋ*)و✧*｡", "٩(ˊᗜˋ*)و", "(ノ^∇^)", "╰(*°▽°*)╯"
            )
        ),
        KaomojiCategory(
            id = "shrug",
            titleDe = "Schulterzucken",
            titleEn = "Shrug",
            items = listOf(
                "¯\\_(ツ)_/¯", "¯\\_(⊙_ʖ⊙)_/¯", "¯\\(°_o)/¯", "┐(￣ー￣)┌",
                "╮(╯▽╰)╭", "┐(´ー｀)┌", "乁( •_• )ㄏ", "乁( ⁰͡ Ĺ̯ ⁰͡ ) ㄏ",
                "¯\\_( ͠° ͟ʖ °͠ )_/¯", "┐( ˘_˘)┌", "╮(︶▽︶)╭", "¯\\(◉‿◉)/¯"
            )
        ),
        KaomojiCategory(
            id = "sad",
            titleDe = "Traurig",
            titleEn = "Sad",
            items = listOf(
                "(╥_╥)", "(T_T)", "(;_;)", "(ಥ﹏ಥ)",
                "(｡•́︿•̀｡)", "(╯︵╰,)", "(´;︵;`)", "(っ- ‸ – ς)",
                "(个_个)", "(μ_μ)", "(｡╯︵╰｡)", "(｡ŏ﹏ŏ)"
            )
        ),
        KaomojiCategory(
            id = "angry",
            titleDe = "Wütend",
            titleEn = "Angry",
            items = listOf(
                "(╯°□°)╯︵ ┻━┻", "┻━┻ ︵ヽ(`Д´)ﾉ︵ ┻━┻", "┬─┬ノ( º _ ºノ)", "(ಠ_ಠ)",
                "(╬ಠ益ಠ)", "(ノಠ益ಠ)ノ", "(¬_¬)", "(ง'̀-'́)ง",
                "ლ(ಠ益ಠლ)", "(눈_눈)", "(>_<)", "(`皿´＃)"
            )
        ),
        KaomojiCategory(
            id = "surprised",
            titleDe = "Überrascht",
            titleEn = "Surprised",
            items = listOf(
                "(⊙_⊙)", "(°o°)", "(O_O)", "Σ(°△°|||)",
                "(ﾟДﾟ;)", "(◎_◎;)", "w(°ｏ°)w", "∑(O_O;)",
                "(・o・)", "(゜o゜;", "ლ(⁰⊖⁰ლ)", "(°ロ°)!"
            )
        ),
        KaomojiCategory(
            id = "animals",
            titleDe = "Tiere",
            titleEn = "Animals",
            items = listOf(
                "(=^･ω･^=)", "(=^･ｪ･^=)", "ʕ•ᴥ•ʔ", "ʕ·ᴥ·ʔ",
                "▼・ᴥ・▼", "(U・x・U)", "(^._.^)ﾉ", "/ᐠ｡ꞈ｡ᐟ\\",
                "(・⊝・)", "(・∀・)", "(=｀ω´=)", "くコ:彡"
            )
        )
    )

    val quickSymbols: List<String> = listOf(
        "★", "☆", "✦", "✧", "❖", "◆", "◇", "●",
        "○", "■", "□", "▲", "▼", "◀", "▶", "✓",
        "✔", "✕", "✖", "➜", "➔", "➤", "←", "→",
        "↑", "↓", "↔", "↕", "⇒", "⇐", "⇔", "∞",
        "±", "×", "÷", "≠", "≈", "≤", "≥", "√",
        "π", "∑", "∆", "Ω", "μ", "°", "‰", "€",
        "£", "¥", "¢", "₿", "§", "©", "®", "™",
        "•", "·", "…", "—", "–", "«", "»", "„",
        "“", "”", "‚", "‘", "’", "†", "‡", "№",
        "♡", "♥", "♠", "♣", "♦", "♪", "♫", "♬"
    )

    val emojiCombos: List<EmojiCombo> = listOf(
        EmojiCombo("party", "🎉🥳🎊", "party feiern geburtstag celebrate"),
        EmojiCombo("love", "🥰❤️✨", "liebe love herz heart"),
        EmojiCombo("fire", "🔥💯🚀", "feuer krass lit fire rocket"),
        EmojiCombo("laugh", "😂🤣💀", "lachen funny lol haha"),
        EmojiCombo("coffee", "☕🥐☀️", "kaffee frühstück morgen coffee morning"),
        EmojiCombo("xmas", "🎄🎅🎁❄️", "weihnachten christmas advent"),
        EmojiCombo("thanks", "🙏💐❤️", "danke thanks blumen"),
        EmojiCombo("ok", "👍✅🎯", "ok perfekt erledigt done"),
        EmojiCombo("sleep", "🌙😴💤", "gute nacht schlafen sleep night"),
        EmojiCombo("music", "🎧🎵🔥", "musik music song"),
        EmojiCombo("travel", "✈️🏖️🌴", "urlaub reise strand travel beach"),
        EmojiCombo("cheer", "🍻🥂🎉", "prost cheers anstoßen bier"),
        EmojiCombo("work", "💻☕🚀", "arbeit code arbeit laptop"),
        EmojiCombo("sad", "🥺💔🌧️", "traurig sad regen"),
        EmojiCombo("mindblown", "🤯✨👀", "wow krass mindblown"),
        EmojiCombo("food", "🍕🍔🍟", "essen pizza burger food")
    )
}
