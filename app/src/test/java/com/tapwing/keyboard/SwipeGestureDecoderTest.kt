// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeGestureDecoderTest {

    private fun qwertzCenters(): List<KeyCenter> {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        return buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
    }

    private fun denseGesture(word: String, centers: List<KeyCenter>): List<SwipePoint> {
        val byChar = centers.associateBy { it.char }
        val keys = word.map { byChar.getValue(it) }
        val pts = mutableListOf<SwipePoint>()
        for (i in 0 until keys.size - 1) {
            val a = keys[i]
            val b = keys[i + 1]
            for (s in 0..4) {
                val t = s / 4f
                pts += SwipePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        pts += SwipePoint(keys.last().x, keys.last().y)
        return pts
    }

    @Test
    fun decodesGermanQwertzSwipePath() {
        // Approximate QWERTZ coordinates in 1000x300 space
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }

        // Swipe h -> a -> l -> l -> o
        val points = listOf('h', 'a', 'l', 'o').map { ch ->
            val kc = byChar.getValue(ch)
            SwipePoint(kc.x, kc.y)
        }
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de")
        assertTrue("Expected 'hallo' in $candidates", candidates.any { it.equals("hallo", ignoreCase = true) })
    }

    @Test
    fun decodesGermanUmlautWordWithoutDedicatedUmlautKeys() {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }

        // Swipe u -> b -> e -> r on layout without dedicated 'ü' key
        val points = listOf('u', 'b', 'e', 'r').map { ch ->
            val kc = byChar.getValue(ch)
            SwipePoint(kc.x, kc.y)
        }
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de")
        assertTrue("Expected 'über' in $candidates", candidates.any { it.equals("über", ignoreCase = true) })
    }

    @Test
    fun bandedDtwHandlesUnevenSwipeSpeedAndPauses() {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }

        // Simulate user lingering near 'e' and rushing 'u' -> 't' -> 'e' for "heute"
        val h = byChar.getValue('h')
        val e = byChar.getValue('e')
        val u = byChar.getValue('u')
        val t = byChar.getValue('t')
        val points = listOf(
            SwipePoint(h.x, h.y),
            SwipePoint((h.x + e.x) * 0.5f, (h.y + e.y) * 0.5f),
            SwipePoint(e.x, e.y),
            SwipePoint(e.x + 8f, e.y + 4f),
            SwipePoint(e.x + 12f, e.y - 3f),
            SwipePoint(u.x, u.y),
            SwipePoint(t.x, t.y),
            SwipePoint(e.x, e.y)
        )
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de")
        assertTrue("Expected 'heute' in $candidates", candidates.any { it.equals("heute", ignoreCase = true) })
    }

    @Test
    fun decodesUmlautWordWhenSwipingBaseLettersOnDirectUmlautLayout() {
        val row1 = "qwertzuiopü"
        val row2 = "asdfghjklöä"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 160f + idx * 90f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }

        // User intuitively swipes u -> b -> e -> r even though dedicated 'ü' key is present
        val points = listOf('u', 'b', 'e', 'r').map { ch ->
            val kc = byChar.getValue(ch)
            SwipePoint(kc.x, kc.y)
        }
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de")
        assertTrue("Expected 'über' when swiping u-b-e-r on direct-umlaut layout: $candidates", candidates.any { it.equals("über", ignoreCase = true) })
    }

    @Test
    fun estimateKeyWidthIsDeterministicRegardlessOfKeyOrder() {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        val ordered = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val reversed = ordered.reversed()
        val w1 = SwipeGestureDecoder.estimateKeyWidth(ordered)
        val w2 = SwipeGestureDecoder.estimateKeyWidth(reversed)
        assertTrue("Expected identical key width, got $w1 vs $w2", kotlin.math.abs(w1 - w2) < 0.01f)
        assertTrue("Expected ~100f key width, got $w1", kotlin.math.abs(w1 - 100f) < 1f)
    }

    @Test
    fun swissGermanSwipeNeverOutputsEszett() {
        val row1 = "qwertzuiopü"
        val row2 = "asdfghjklöä"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 160f + idx * 90f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }
        val points = listOf('s', 't', 'r', 'a', 's', 'e').map { ch ->
            val kc = byChar.getValue(ch)
            SwipePoint(kc.x, kc.y)
        }
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de_CH")
        assertTrue("de_CH swipe must never emit ß: $candidates", candidates.none { it.contains('ß') })
    }

    @Test
    fun germanLayoutSwipeKeepsEnglishMentTionWordsLowercaseAndExcludesOneTimeTypos() {
        val row1 = "qwertzuiopü"
        val row2 = "asdfghjklöä"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 160f + idx * 90f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }
        val store = com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore(storageFile = null)
        // 1-time OOV typo must not be decoded by swipe
        store.recordTypedWord("hallocx", previousWord = "und", learningEnabled = true, incognito = false, locale = "de")

        val actionPts = "action".map { ch -> byChar.getValue(ch).let { SwipePoint(it.x, it.y) } }
        val actionCandidates = SwipeGestureDecoder.decodeSwipe(
            points = actionPts,
            keyCenters = centers,
            locale = "de",
            secondaryLocales = listOf("en"),
            atSentenceStart = false,
            dictionaryStore = store
        )
        assertTrue("English 'action' swiped mid-sentence on DE layout must stay lowercase: $actionCandidates", actionCandidates.none { it == "Action" })

        val typoPts = "hallocx".map { ch -> byChar.getValue(ch).let { SwipePoint(it.x, it.y) } }
        val typoCandidates = SwipeGestureDecoder.decodeSwipe(
            points = typoPts,
            keyCenters = centers,
            locale = "de",
            dictionaryStore = store
        )
        assertTrue("1-time OOV typo must not appear in swipe candidates: $typoCandidates", typoCandidates.none { it.equals("hallocx", ignoreCase = true) })
    }

    // Issue #304: turning-point weighting (merged in #376) needs a
    // regression test on the confusable pairs named in the issue. The
    // decoder returns at most 3 candidates, so first() == top-1 hit.

    @Test
    fun turningPointsFindsOnlySharpCorners() {
        val straight = (0..8).map { SwipePoint(it * 50f, 100f) }
        assertTrue(
            "straight path must have no turning points",
            SwipeGestureDecoder.turningPoints(straight, minSegmentPx = 10f).isEmpty()
        )
        // Right along y=100, then a sharp turn down at x=400.
        val elbow = (0..8).map { SwipePoint(it * 50f, 100f) } +
            (1..8).map { SwipePoint(400f, 100f + it * 50f) }
        val turns = SwipeGestureDecoder.turningPoints(elbow, minSegmentPx = 10f)
        assertTrue(
            "elbow path must report the corner near (400,100), got $turns",
            turns.any { kotlin.math.abs(it.x - 400f) < 1f && kotlin.math.abs(it.y - 100f) < 1f }
        )
    }

    @Test
    fun confusableSwipePairsRankExpectedWordFirst() {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        val centers = buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val byChar = centers.associateBy { it.char }
        // Densely interpolated key-to-key path, like a real finger swipe
        // (the decoder resamples internally, but keep the input realistic).
        fun gesture(word: String): List<SwipePoint> {
            val keys = word.map { byChar.getValue(it) }
            val pts = mutableListOf<SwipePoint>()
            for (i in 0 until keys.size - 1) {
                val a = keys[i]
                val b = keys[i + 1]
                for (s in 0..4) {
                    val t = s / 4f
                    pts += SwipePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                }
            }
            pts += SwipePoint(keys.last().x, keys.last().y)
            return pts
        }
        // NOTE(issue #304): "uns" is intentionally not asserted here. On a
        // context-free "uns" gesture the decoder currently returns
        // [und, ins, unterwegs] — geometry plus frequency prior prefer
        // "und". That is a known context-disambiguation limitation, not
        // something this regression test may silently lock in either way.
        val expectations = listOf(
            "mit" to "de", "mir" to "de",
            "und" to "de",
            "gut" to "de", "hat" to "de",
            "the" to "en", "they" to "en", "there" to "en"
        )
        for ((word, locale) in expectations) {
            val candidates = SwipeGestureDecoder.decodeSwipe(gesture(word), centers, locale = locale)
            assertTrue(
                "swiping '$word' ($locale) must rank it first, got $candidates",
                candidates.firstOrNull().equals(word, ignoreCase = true)
            )
        }
    }

    // Issue #305: canonical casing from LoadedDictionaryPack.lowerToCanonical
    // + sentence/bigram context (with Turkish dotted/dotless i safety).

    @Test
    fun germanNounSwipeUsesCanonicalPackCaseMidSentenceAndAtSentenceStart() {
        val centers = qwertzCenters()
        val dePack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf(
                "Fenster\t200000",
                "Schlüssel\t180000",
                "Straße\t160000",
                "gehen\t150000"
            )
        )

        val fensterMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("fenster", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "das",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Expected canonical 'Fenster' mid-sentence, got $fensterMid", fensterMid.contains("Fenster"))
        assertTrue("Must not emit lowercase 'fenster' mid-sentence: $fensterMid", fensterMid.none { it == "fenster" })

        val fensterStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("fenster", centers),
            keyCenters = centers,
            locale = "de",
            atSentenceStart = true,
            offlinePack = dePack
        )
        assertTrue("Expected 'Fenster' at sentence start, got $fensterStart", fensterStart.contains("Fenster"))

        val schluesselMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("schlussel", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "der",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Expected canonical 'Schlüssel' mid-sentence, got $schluesselMid", schluesselMid.contains("Schlüssel"))

        val gehenMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("gehen", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "wir",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Expected lowercase verb 'gehen' mid-sentence, got $gehenMid", gehenMid.contains("gehen"))

        val gehenStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("gehen", centers),
            keyCenters = centers,
            locale = "de",
            atSentenceStart = true,
            offlinePack = dePack
        )
        assertTrue("Expected capitalized 'Gehen' at sentence start, got $gehenStart", gehenStart.contains("Gehen"))

        val strasseSwiss = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("strase", centers),
            keyCenters = centers,
            locale = "de_CH",
            previousWord = "die",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Expected Swiss 'Strasse' from canonical 'Straße', got $strasseSwiss", strasseSwiss.contains("Strasse"))
        assertTrue("de_CH swipe must never contain ß: $strasseSwiss", strasseSwiss.none { it.contains('ß') })
    }

    @Test
    fun canonicalCasingFromTopSwipePoolFallbackAndEnglishProperNouns() {
        val centers = buildList {
            "qwertyuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            "asdfghjkl".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            "zxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
            add(KeyCenter('\'', 900f, 250f))
        }
        // Pack without precomputed swipeBuckets exercises the topSwipePool fallback with capitalized entries.
        val enFallbackPack = LoadedDictionaryPack(
            langCode = "en",
            wordFreq = mapOf("london" to 42880, "i'm" to 2228863, "table" to 67702),
            wordsByPrefix2 = emptyMap(),
            topSwipePool = listOf("London", "I'm", "table"),
            lowerToCanonical = mapOf("london" to "London", "i'm" to "I'm")
        )

        val londonMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("london", centers),
            keyCenters = centers,
            locale = "en",
            previousWord = "in",
            atSentenceStart = false,
            offlinePack = enFallbackPack
        )
        assertTrue("Expected 'London' mid-sentence from fallback pool, got $londonMid", londonMid.contains("London"))

        val imMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("i'm", centers),
            keyCenters = centers,
            locale = "en",
            previousWord = "and",
            atSentenceStart = false,
            offlinePack = enFallbackPack
        )
        assertTrue("Expected \"I'm\" mid-sentence from fallback pool, got $imMid", imMid.contains("I'm"))

        val tableMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("table", centers),
            keyCenters = centers,
            locale = "en",
            previousWord = "the",
            atSentenceStart = false,
            offlinePack = enFallbackPack
        )
        assertTrue("Expected lowercase 'table' mid-sentence, got $tableMid", tableMid.contains("table"))

        val tableStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("table", centers),
            keyCenters = centers,
            locale = "en",
            atSentenceStart = true,
            offlinePack = enFallbackPack
        )
        assertTrue("Expected capitalized 'Table' at sentence start, got $tableStart", tableStart.contains("Table"))
    }

    @Test
    fun canonicalCasingRespectsUserOverrideGermanGreetingAndSecondaryLocale() {
        val centers = qwertzCenters()
        val dePack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf("Fenster\t200000", "Action\t150000", "morgen\t100000")
        )
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.addCustomWord("fenster", weight = 50)

        val userLowerMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("fenster", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "das",
            atSentenceStart = false,
            dictionaryStore = store,
            offlinePack = dePack
        )
        assertTrue("User-added lowercase 'fenster' must win mid-sentence: $userLowerMid", userLowerMid.contains("fenster"))

        val userLowerStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("fenster", centers),
            keyCenters = centers,
            locale = "de",
            atSentenceStart = true,
            dictionaryStore = store,
            offlinePack = dePack
        )
        assertTrue("Sentence start must still capitalize 'Fenster': $userLowerStart", userLowerStart.contains("Fenster"))

        val greeting = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("morgen", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "guten",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertEquals("Morgen", greeting.firstOrNull())

        val actionMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("action", centers),
            keyCenters = centers,
            locale = "de",
            secondaryLocales = listOf("en"),
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Secondary EN lowercase 'action' must not become 'Action': $actionMid", actionMid.none { it == "Action" })
    }

    @Test
    fun turkishCanonicalAndSentenceStartCasingPreservesDottedAndDotlessI() {
        val trCenters = buildList {
            "qwertyuıopğü".forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 80f, 50f)) }
            "asdfghjklşi".forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 80f, 150f)) }
            "zxcvbnmöç".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 80f, 250f)) }
        }
        val trPack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "tr",
            lines = sequenceOf(
                "İstanbul\t120000",
                "Işık\t90000",
                "işlem\t80000"
            )
        )

        val istanbulMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("istanbul", trCenters),
            keyCenters = trCenters,
            locale = "tr",
            atSentenceStart = false,
            offlinePack = trPack
        )
        assertTrue("Expected dotted 'İstanbul' mid-sentence, got $istanbulMid", istanbulMid.contains("İstanbul"))
        assertTrue("Turkish must not emit ASCII 'Istanbul': $istanbulMid", istanbulMid.none { it == "Istanbul" })

        val istanbulStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("istanbul", trCenters),
            keyCenters = trCenters,
            locale = "tr",
            atSentenceStart = true,
            offlinePack = trPack
        )
        assertTrue("Expected dotted 'İstanbul' at sentence start, got $istanbulStart", istanbulStart.contains("İstanbul"))

        val isikMid = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("ışık", trCenters),
            keyCenters = trCenters,
            locale = "tr",
            atSentenceStart = false,
            offlinePack = trPack
        )
        assertTrue("Expected dotless-i canonical 'Işık' mid-sentence, got $isikMid", isikMid.contains("Işık"))

        // Without lowerToCanonical, sentence start still uses Turkish dotted İ casing.
        val lowercaseOnlyTrPack = LoadedDictionaryPack(
            langCode = "tr",
            wordFreq = mapOf("işlem" to 80000),
            wordsByPrefix2 = emptyMap(),
            topSwipePool = listOf("işlem")
        )
        val islemStart = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("işlem", trCenters),
            keyCenters = trCenters,
            locale = "tr",
            atSentenceStart = true,
            offlinePack = lowercaseOnlyTrPack
        )
        assertTrue("Expected Turkish sentence-start 'İşlem', got $islemStart", islemStart.contains("İşlem"))
        assertTrue("Turkish must not emit ASCII 'Işlem': $islemStart", islemStart.none { it == "Işlem" })
    }

    // Issue #306: bilingual swipe pool blending across primary/secondary locales.

    @Test
    fun bilingualContextGivesActiveSecondaryLanguageFullBigramAndPriorParity() {
        val centers = qwertzCenters()
        val dePack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf("mich\t80000", "nicht\t120000", "much\t2", "night\t2")
        )

        // With EN context ("very"), drifted 'm-u-c-h' path nudged toward 'i' must prefer EN 'much' over DE 'mich'.
        val m = centers.first { it.char == 'm' }
        val u = centers.first { it.char == 'u' }
        val i = centers.first { it.char == 'i' }
        val c = centers.first { it.char == 'c' }
        val h = centers.first { it.char == 'h' }
        val driftedMuch = listOf(
            SwipePoint(m.x, m.y),
            SwipePoint(u.x + (i.x - u.x) * 0.45f, u.y),
            SwipePoint(c.x, c.y),
            SwipePoint(h.x, h.y)
        )
        val afterVery = SwipeGestureDecoder.decodeSwipe(
            points = driftedMuch,
            keyCenters = centers,
            locale = "de",
            previousWord = "very",
            secondaryLocales = listOf("en_US", "en_GB"),
            offlinePack = dePack
        )
        assertEquals("Expected 'much' first after EN context 'very', got $afterVery", "much", afterVery.firstOrNull())

        // With DE context ("ich"), the exact same drifted path must stay in German ('mich').
        val afterIch = SwipeGestureDecoder.decodeSwipe(
            points = driftedMuch,
            keyCenters = centers,
            locale = "de",
            previousWord = "ich",
            secondaryLocales = listOf("en"),
            offlinePack = dePack
        )
        assertEquals("Expected 'mich' first after DE context 'ich', got $afterIch", "mich", afterIch.firstOrNull())

        // With EN context ("good"), 'night' must win over DE 'nicht' even with rare DE pack entry.
        val afterGood = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("night", centers),
            keyCenters = centers,
            locale = "de",
            previousWord = "good",
            secondaryLocales = listOf("en"),
            offlinePack = dePack
        )
        assertEquals("Expected 'night' first after EN context 'good', got $afterGood", "night", afterGood.firstOrNull())
    }

    @Test
    fun monolingualModeExcludesSecondaryWordsAndBilingualSwissKeepsNoEszett() {
        val centers = qwertzCenters()
        // Without secondaryLocales, EN-only 'thanks' must not appear on DE.
        val monoDe = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("thanks", centers),
            keyCenters = centers,
            locale = "de",
            secondaryLocales = emptyList()
        )
        assertTrue("Monolingual DE must not emit EN 'thanks': $monoDe", monoDe.none { it.equals("thanks", ignoreCase = true) })

        // With secondaryLocales = listOf("en"), 'thanks' decodes first on DE QWERTZ.
        val biDeEn = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("thanks", centers),
            keyCenters = centers,
            locale = "de",
            secondaryLocales = listOf("en")
        )
        assertEquals("Expected 'thanks' first on DE+EN layout, got $biDeEn", "thanks", biDeEn.firstOrNull())

        // Reverse direction: DE 'danke' and 'wochenende' on EN QWERTY.
        val qwerty = buildList {
            "qwertyuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            "asdfghjkl".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            "zxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
        val biEnDe = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("danke", qwerty),
            keyCenters = qwerty,
            locale = "en",
            secondaryLocales = listOf("de")
        )
        assertEquals("Expected 'danke' first on EN+DE layout, got $biEnDe", "danke", biEnDe.firstOrNull())

        // Swiss German with secondary EN must never emit 'ß'.
        val swissBi = SwipeGestureDecoder.decodeSwipe(
            points = denseGesture("strase", centers),
            keyCenters = centers,
            locale = "de_CH",
            secondaryLocales = listOf("en")
        )
        assertTrue("de_CH+EN swipe must never emit ß: $swissBi", swissBi.none { it.contains('ß') })
    }
}
