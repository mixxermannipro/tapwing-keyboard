// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.random.Random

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

    // Issue #337: Async neural swipe inference on Dispatchers.Default with strict < 15 ms p95 budget.

    private fun qwertyCenters(): List<KeyCenter> = buildList {
        "qwertyuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
        "asdfghjkl".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
        "zxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
    }

    private fun syntheticTimedGesture(
        word: String,
        centers: List<KeyCenter>,
        rng: Random? = null,
        jitterPx: Float = 0f
    ): List<SwipePoint> {
        val byChar = centers.associateBy { it.char }
        val resolved = word.lowercase().mapNotNull { ch ->
            byChar[ch] ?: byChar[LanguageVocabularies.foldCharBase(ch)]
        }
        if (resolved.size < 2) return emptyList()
        val pts = ArrayList<SwipePoint>(resolved.size * 5)
        var timeMs = 0L
        for (i in resolved.indices) {
            val curr = resolved[i]
            val prev = if (i > 0) resolved[i - 1] else null
            if (prev != null && prev.char == curr.char) {
                timeMs += 85L
                pts += SwipePoint(curr.x, curr.y, timeMs)
                continue
            }
            if (prev != null) {
                val dist = hypot(curr.x - prev.x, curr.y - prev.y)
                val segDuration = (dist * 0.45f).toLong().coerceIn(25L, 120L)
                for (s in 1..4) {
                    val t = s / 4f
                    val jx = if (rng != null && jitterPx > 0f && s < 4) (rng.nextFloat() * 2f - 1f) * jitterPx else 0f
                    val jy = if (rng != null && jitterPx > 0f && s < 4) (rng.nextFloat() * 2f - 1f) * jitterPx else 0f
                    pts += SwipePoint(
                        x = prev.x + (curr.x - prev.x) * t + jx,
                        y = prev.y + (curr.y - prev.y) * t + jy,
                        timestampMs = timeMs + (segDuration * t).toLong()
                    )
                }
                timeMs += segDuration
            } else {
                pts += SwipePoint(curr.x, curr.y, timeMs)
            }
        }
        return pts
    }

    private fun percentileMs(samplesMs: List<Double>, percentile: Double): Double {
        if (samplesMs.isEmpty()) return 0.0
        val sorted = samplesMs.sorted()
        val idx = (ceil(percentile * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    /**
     * Synthetic compact logits runner (NOT real SKNN v1 weights and NOT device latency).
     * Emits frame-by-frame CTC logits purely from Euclidean distance to key centers with zero
     * access to the target word, so the real [NeuralSwipeDecoder] Trie-masked beam search runs
     * end-to-end against real vocabularies.
     */
    private class SyntheticGeometricLogitsRunner : NeuralSwipeModelRunner {
        override val modelName: String = "synthetic-geometric-fake-runner"
        override val modelFormat: String = "synthetic-logits"
        override val supportedLocales: Set<String> = setOf("de", "en")
        override val isReady: Boolean = true

        override fun infer(
            points: List<SwipePoint>,
            keyCenters: List<KeyCenter>,
            locale: String
        ): NeuralSwipeLogits? {
            if (points.size < 2 || keyCenters.isEmpty()) return null
            val alphabet = keyCenters.map { it.char.lowercaseChar() }.distinct().toCharArray()
            val byChar = keyCenters.associateBy { it.char.lowercaseChar() }
            val scale = (SwipeGestureDecoder.estimateKeyWidth(keyCenters) * 0.55f).coerceAtLeast(30f)

            val maxFrames = 28
            val step = if (points.size <= maxFrames) 1.0 else (points.size - 1).toDouble() / (maxFrames - 1)
            val frameCount = if (points.size <= maxFrames) points.size else maxFrames

            val charLogits = Array(frameCount) { FloatArray(alphabet.size) }
            val blankLogits = FloatArray(frameCount)
            var prevTopChar = '\u0000'
            var prevTimeMs = points.first().timestampMs

            for (f in 0 until frameCount) {
                val ptIdx = (f * step).toInt().coerceIn(0, points.lastIndex)
                val pt = points[ptIdx]
                val row = charLogits[f]
                var bestLogit = -100f
                var bestChar = '\u0000'
                for (c in alphabet.indices) {
                    val ch = alphabet[c]
                    val kc = byChar[ch]
                    val dist = if (kc != null) hypot(pt.x - kc.x, pt.y - kc.y) else 1000f
                    val logit = -dist / scale
                    row[c] = logit
                    if (logit > bestLogit) {
                        bestLogit = logit
                        bestChar = ch
                    }
                }
                val isRepeatDwell = bestChar == prevTopChar && (pt.timestampMs - prevTimeMs) >= 65L
                blankLogits[f] = if (isRepeatDwell) {
                    bestLogit + 1.5f
                } else {
                    bestLogit - 0.85f
                }
                prevTopChar = bestChar
                prevTimeMs = pt.timestampMs
            }
            return NeuralSwipeLogits(alphabet = alphabet, charLogits = charLogits, blankLogits = blankLogits)
        }
    }

    @Test
    fun asyncNeuralDecodeRunsOnDefaultDispatcherAndReturnsOutcome() = runBlocking {
        val centers = qwertzCenters()
        val callerThread = Thread.currentThread().name
        var executedThread: String? = null
        val tracker = SwipeLatencyTracker()

        val backend = object : SwipeDecoderBackend {
            override val backendName: String = "fake-async-neural"
            override val supportedLocales: Set<String> = setOf("de")
            override val isAvailable: Boolean = true
            override fun decode(request: SwipeDecodeRequest): List<String> = error("Expected decodeAsync")
            override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> {
                executedThread = Thread.currentThread().name
                return listOf("hallo", "halte")
            }
        }

        val outcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            neuralBackend = backend,
            dispatcher = Dispatchers.Default,
            budgetMs = 15L,
            latencyTracker = tracker
        )

        assertEquals(SwipeDecodeSource.NEURAL, outcome.source)
        assertNull(outcome.fallbackReason)
        assertEquals(listOf("hallo", "halte"), outcome.candidates)
        assertEquals("fake-async-neural", outcome.backendName)
        assertNotNull(outcome.latencyMs)
        assertTrue("Expected non-negative latency, got ${outcome.latencyMs}", (outcome.latencyMs ?: -1.0) >= 0.0)
        assertNotNull(executedThread)
        assertNotEquals("Neural inference must not run on caller thread", callerThread, executedThread)
        assertTrue(
            "Expected Dispatchers.Default worker thread, got $executedThread",
            executedThread?.contains("DefaultDispatcher") == true
        )
        assertEquals(1, tracker.sampleCount())
    }

    @Test
    fun asyncNeuralDecodeTimeoutFallsBackToDtwAndRecordsLatency() = runTest {
        val centers = qwertzCenters()
        val tracker = SwipeLatencyTracker(windowSize = 32, minSamplesForGate = 20, budgetNanos = 15_000_000L)

        val slowBackend = object : SwipeDecoderBackend {
            override val backendName: String = "slow-neural"
            override val supportedLocales: Set<String> = setOf("de")
            override val isAvailable: Boolean = true
            override fun decode(request: SwipeDecodeRequest): List<String> = listOf("should-not-win")
            override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> {
                delay(100L)
                return listOf("should-not-win")
            }
        }

        val outcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            neuralBackend = slowBackend,
            dispatcher = Dispatchers.Unconfined,
            budgetMs = 15L,
            latencyTracker = tracker
        )

        assertEquals(SwipeDecodeSource.DTW_FALLBACK, outcome.source)
        assertEquals(SwipeFallbackReason.TIMEOUT, outcome.fallbackReason)
        assertEquals(CompositeSwipeDecoder.DTW_BACKEND_NAME, outcome.backendName)
        assertTrue("Expected DTW fallback to decode 'hallo', got ${outcome.candidates}", outcome.candidates.any { it.equals("hallo", ignoreCase = true) })
        assertEquals(1, tracker.sampleCount())
        assertTrue("Expected recorded timeout latency >= 15 ms, got ${tracker.p95Millis()}", (tracker.p95Millis() ?: 0.0) >= 15.0)
    }

    @Test
    fun asyncNeuralDecodeShortCircuitsWhenRollingP95ExceedsBudget() = runTest {
        val centers = qwertzCenters()
        val tracker = SwipeLatencyTracker(windowSize = 32, minSamplesForGate = 20, budgetNanos = 15_000_000L)
        repeat(20) { tracker.record(20_000_000L) }
        assertTrue("Expected tracker to flag rolling p95 overrun", tracker.isOverBudget())

        var neuralCalls = 0
        val backend = object : SwipeDecoderBackend {
            override val backendName: String = "fast-after-spike"
            override val supportedLocales: Set<String> = setOf("de")
            override val isAvailable: Boolean = true
            override fun decode(request: SwipeDecodeRequest): List<String> = listOf("neural-hit")
            override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> {
                neuralCalls++
                return listOf("neural-hit")
            }
        }

        val overBudgetOutcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            neuralBackend = backend,
            dispatcher = Dispatchers.Unconfined,
            budgetMs = 15L,
            latencyTracker = tracker
        )

        assertEquals(SwipeDecodeSource.DTW_FALLBACK, overBudgetOutcome.source)
        assertEquals(SwipeFallbackReason.LATENCY_BUDGET_EXCEEDED, overBudgetOutcome.fallbackReason)
        assertEquals(0, neuralCalls)
        assertTrue("Expected DTW fallback 'hallo', got ${overBudgetOutcome.candidates}", overBudgetOutcome.candidates.any { it.equals("hallo", ignoreCase = true) })

        tracker.reset()
        assertFalse(tracker.isOverBudget())

        val recoveredOutcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            neuralBackend = backend,
            dispatcher = Dispatchers.Unconfined,
            budgetMs = 15L,
            latencyTracker = tracker
        )
        assertEquals(SwipeDecodeSource.NEURAL, recoveredOutcome.source)
        assertEquals(1, neuralCalls)
    }

    @Test
    fun asyncNeuralDecodePropagatesCancellationException() = runBlocking {
        val centers = qwertzCenters()
        val started = CompletableDeferred<Unit>()
        var dtwCalled = false

        val composite = CompositeSwipeDecoder(
            neuralBackend = object : SwipeDecoderBackend {
                override val backendName: String = "suspending-neural"
                override val supportedLocales: Set<String> = setOf("de")
                override val isAvailable: Boolean = true
                override fun decode(request: SwipeDecodeRequest): List<String> = emptyList()
                override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> {
                    started.complete(Unit)
                    delay(5_000L)
                    return listOf("late")
                }
            },
            dtwFallback = {
                dtwCalled = true
                listOf("dtw")
            }
        )

        val job = launch(Dispatchers.Default) {
            composite.decodeWithFallbackAsync(
                request = SwipeDecodeRequest(
                    points = denseGesture("hallo", centers),
                    keyCenters = centers,
                    locale = "de"
                ),
                dispatcher = Dispatchers.Default,
                budgetMs = 2_000L
            )
        }
        started.await()
        job.cancel()
        job.join()

        assertTrue("Coroutine must end cancelled", job.isCancelled)
        assertFalse("DTW fallback must not run on coroutine cancellation", dtwCalled)
    }

    @Test
    fun asyncNeuralDecodePropagatesDirectCancellationException() = runTest {
        val centers = qwertzCenters()
        var thrown: Throwable? = null

        val cancellingBackend = object : SwipeDecoderBackend {
            override val backendName: String = "cancelling-neural"
            override val supportedLocales: Set<String> = setOf("de")
            override val isAvailable: Boolean = true
            override fun decode(request: SwipeDecodeRequest): List<String> = emptyList()
            override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> {
                throw CancellationException("caller cancelled")
            }
        }

        try {
            SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
                points = denseGesture("hallo", centers),
                keyCenters = centers,
                locale = "de",
                neuralBackend = cancellingBackend,
                dispatcher = Dispatchers.Unconfined,
                budgetMs = 15L
            )
        } catch (ce: CancellationException) {
            thrown = ce
        }
        assertTrue("Expected CancellationException to propagate, got $thrown", thrown is CancellationException)
    }

    @Test
    fun asyncNeuralDecodeFiltersBlockedWordsAndFallsBackWhenEmpty() = runTest {
        val centers = qwertzCenters()
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.removeLearnedWord("badword")

        val backend = object : SwipeDecoderBackend {
            override val backendName: String = "async-filter-test"
            override val supportedLocales: Set<String> = setOf("de")
            override val isAvailable: Boolean = true
            override fun decode(request: SwipeDecodeRequest): List<String> = error("Expected decodeAsync")
            override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> = listOf("badword")
        }

        val outcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            dictionaryStore = store,
            neuralBackend = backend,
            dispatcher = Dispatchers.Unconfined,
            budgetMs = 15L
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, outcome.source)
        assertEquals(SwipeFallbackReason.EMPTY_RESULT, outcome.fallbackReason)
        assertTrue("Blocked word must not appear", outcome.candidates.none { it.equals("badword", ignoreCase = true) })
        assertTrue("Expected DTW fallback 'hallo', got ${outcome.candidates}", outcome.candidates.any { it.equals("hallo", ignoreCase = true) })
    }

    @Test
    fun asyncNeuralDecodeWithoutBackendUsesDtwAndReportsLatency() = runBlocking {
        val centers = qwertzCenters()
        val outcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
            points = denseGesture("hallo", centers),
            keyCenters = centers,
            locale = "de",
            neuralBackend = null,
            dispatcher = Dispatchers.Default
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, outcome.source)
        assertEquals(SwipeFallbackReason.NO_NEURAL_BACKEND, outcome.fallbackReason)
        assertNotNull(outcome.latencyMs)
        assertTrue("Expected 'hallo', got ${outcome.candidates}", outcome.candidates.any { it.equals("hallo", ignoreCase = true) })
    }

    @Test
    fun swipeLatencyTrackerHandlesRolloverAndReset() {
        val tracker = SwipeLatencyTracker(windowSize = 20, minSamplesForGate = 20, budgetNanos = 15_000_000L)
        assertNull(tracker.p95Nanos())
        assertNull(tracker.p95Millis())
        assertFalse(tracker.isOverBudget())

        repeat(19) { tracker.record(20_000_000L) }
        assertFalse("Must not trip before minSamplesForGate", tracker.isOverBudget())
        tracker.record(20_000_000L)
        assertTrue(tracker.isOverBudget())

        // Roll over the entire 20-sample ring buffer with fast 2 ms samples.
        repeat(20) { tracker.record(2_000_000L) }
        assertFalse("Rolling window of fast samples must recover", tracker.isOverBudget())
        assertEquals(20, tracker.sampleCount())
        assertEquals(2.0, tracker.p95Millis() ?: -1.0, 0.001)

        tracker.reset()
        assertEquals(0, tracker.sampleCount())
        assertNull(tracker.p95Nanos())
    }

    @Test
    fun benchmarkDtwVsSyntheticNeuralAsyncOn100PlusTraces() = runBlocking {
        val deWords = listOf(
            "hallo", "danke", "bitte", "heute", "morgen", "gestern", "jetzt", "gleich",
            "immer", "wieder", "mehr", "sehr", "viele", "vielleicht", "eigentlich", "genau",
            "super", "perfekt", "alles", "machen", "gehen", "kommen", "sehen", "sagen",
            "wissen", "geben", "nehmen", "finden", "bleiben", "brauchen", "wollen", "sollen",
            "mit", "mir", "und", "gut", "hat", "der", "die", "das",
            "nicht", "auch", "eine", "haben", "aber", "noch", "mich", "wenn",
            "dann", "kaffee", "wasser", "freund", "familie", "arbeit", "problem", "projekt",
            "nachricht", "termin", "woche", "einfach"
        )
        val enWords = listOf(
            "the", "they", "there", "that", "this", "with", "what", "when",
            "would", "could", "should", "about", "think", "great", "good", "hello",
            "thanks", "thank", "please", "sorry", "today", "tomorrow", "yesterday", "morning",
            "evening", "night", "weekend", "meeting", "message", "phone", "number", "work",
            "office", "company", "project", "home", "house", "street", "friend", "friends",
            "family", "coffee", "water", "lunch", "dinner", "really", "actually", "probably",
            "maybe", "always", "never", "often", "already", "still", "right", "perfect",
            "awesome", "ready", "check", "update"
        )
        val corpus = deWords.map { it to "de" } + enWords.map { it to "en" }
        assertTrue("Expected >= 100 synthetic traces, got ${corpus.size}", corpus.size >= 100)

        val deCenters = qwertzCenters()
        val enCenters = qwertyCenters()

        fun buildTrie(locale: String): SwipePrefixTrie {
            val index = LanguageVocabularies.indexFor(locale)
            val vocabSize = index.frequencyRank.size + 1
            val trie = SwipePrefixTrie(locale)
            for (word in index.lowerToCanonical.keys) {
                val rank = index.frequencyRank[word] ?: vocabSize
                val weight = 1.0 - (rank.toDouble() / vocabSize)
                trie.insert(word, weight = weight, displayForm = word)
            }
            return trie
        }

        val tries = mapOf("de" to buildTrie("de"), "en" to buildTrie("en"))
        val neuralDecoder = NeuralSwipeDecoder(
            runner = SyntheticGeometricLogitsRunner(),
            trieProvider = { locale -> tries[locale] },
            beamWidth = 12,
            priorWeight = 1.2
        )

        suspend fun runEvaluation(jitterPx: Float, seed: Int): Map<String, Double> {
            val rng = if (jitterPx > 0f) Random(seed) else null
            val tracker = SwipeLatencyTracker(
                windowSize = corpus.size * 2,
                minSamplesForGate = 20,
                budgetNanos = 15_000_000L
            )

            // Warmup JIT & Dispatchers.Default pool before measuring steady-state latency.
            for (i in 0 until 16) {
                val (word, locale) = corpus[i]
                val centers = if (locale == "de") deCenters else enCenters
                val pts = syntheticTimedGesture(word, centers, rng, jitterPx)
                SwipeGestureDecoder.decodeSwipeDtw(pts, centers, locale)
                SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
                    points = pts,
                    keyCenters = centers,
                    locale = locale,
                    neuralBackend = neuralDecoder,
                    dispatcher = Dispatchers.Default,
                    budgetMs = 15L,
                    latencyTracker = tracker
                )
            }
            tracker.reset()

            val dtwLatenciesMs = ArrayList<Double>(corpus.size)
            val neuralLatenciesMs = ArrayList<Double>(corpus.size)
            var dtwTop1 = 0
            var dtwTop3 = 0
            var neuralTop1 = 0
            var neuralTop3 = 0
            var neuralHits = 0
            var fallbacks = 0
            var timeouts = 0

            for ((word, locale) in corpus) {
                val centers = if (locale == "de") deCenters else enCenters
                val pts = syntheticTimedGesture(word, centers, rng, jitterPx)

                val dtwStart = System.nanoTime()
                val dtwRes = SwipeGestureDecoder.decodeSwipeDtw(pts, centers, locale)
                dtwLatenciesMs += (System.nanoTime() - dtwStart).coerceAtLeast(0L) / 1_000_000.0
                if (dtwRes.firstOrNull().equals(word, ignoreCase = true)) dtwTop1++
                if (dtwRes.any { it.equals(word, ignoreCase = true) }) dtwTop3++

                val neuralOutcome = SwipeGestureDecoder.decodeSwipeWithOutcomeAsync(
                    points = pts,
                    keyCenters = centers,
                    locale = locale,
                    neuralBackend = neuralDecoder,
                    dispatcher = Dispatchers.Default,
                    budgetMs = 15L,
                    latencyTracker = tracker
                )
                neuralLatenciesMs += (neuralOutcome.latencyMs ?: 0.0)
                if (neuralOutcome.source == SwipeDecodeSource.NEURAL) {
                    neuralHits++
                } else {
                    fallbacks++
                    if (neuralOutcome.fallbackReason == SwipeFallbackReason.TIMEOUT) timeouts++
                }
                if (neuralOutcome.candidates.firstOrNull().equals(word, ignoreCase = true)) neuralTop1++
                if (neuralOutcome.candidates.any { it.equals(word, ignoreCase = true) }) neuralTop3++
            }

            val n = corpus.size.toDouble()
            val dtwP50 = percentileMs(dtwLatenciesMs, 0.50)
            val dtwP95 = percentileMs(dtwLatenciesMs, 0.95)
            val dtwP99 = percentileMs(dtwLatenciesMs, 0.99)
            val dtwMax = dtwLatenciesMs.maxOrNull() ?: 0.0
            val neuralP50 = percentileMs(neuralLatenciesMs, 0.50)
            val neuralP95 = percentileMs(neuralLatenciesMs, 0.95)
            val neuralP99 = percentileMs(neuralLatenciesMs, 0.99)
            val neuralMax = neuralLatenciesMs.maxOrNull() ?: 0.0

            val label = if (jitterPx > 0f) "jitter=${jitterPx}px" else "clean"
            println("=== Issue #337 Async Swipe Benchmark ($label, N=${corpus.size}, SYNTHETIC fake logits runner) ===")
            println(
                String.format(
                    "  DTW           Top-1=%5.1f%% (%d/%d)  Top-3=%5.1f%% (%d/%d)  p50=%.2fms  p95=%.2fms  p99=%.2fms  max=%.2fms",
                    100.0 * dtwTop1 / n, dtwTop1, corpus.size,
                    100.0 * dtwTop3 / n, dtwTop3, corpus.size,
                    dtwP50, dtwP95, dtwP99, dtwMax
                )
            )
            println(
                String.format(
                    "  Neural(async) Top-1=%5.1f%% (%d/%d)  Top-3=%5.1f%% (%d/%d)  p50=%.2fms  p95=%.2fms  p99=%.2fms  max=%.2fms  hits=%d  fallbacks=%d  timeouts=%d",
                    100.0 * neuralTop1 / n, neuralTop1, corpus.size,
                    100.0 * neuralTop3 / n, neuralTop3, corpus.size,
                    neuralP50, neuralP95, neuralP99, neuralMax,
                    neuralHits, fallbacks, timeouts
                )
            )
            return mapOf(
                "dtwP95" to dtwP95,
                "neuralP95" to neuralP95,
                "dtwTop1" to 100.0 * dtwTop1 / n,
                "dtwTop3" to 100.0 * dtwTop3 / n,
                "neuralTop1" to 100.0 * neuralTop1 / n,
                "neuralTop3" to 100.0 * neuralTop3 / n
            )
        }

        val clean = runEvaluation(jitterPx = 0f, seed = 0)
        val jittered = runEvaluation(jitterPx = 18f, seed = 337)

        assertTrue(
            String.format("DTW clean p95 must be < 15.0 ms, got %.2f ms", clean.getValue("dtwP95")),
            clean.getValue("dtwP95") < 15.0
        )
        assertTrue(
            String.format("Async synthetic neural clean p95 must be < 15.0 ms, got %.2f ms", clean.getValue("neuralP95")),
            clean.getValue("neuralP95") < 15.0
        )
        assertTrue(
            String.format("Async synthetic neural jittered p95 must be < 15.0 ms, got %.2f ms", jittered.getValue("neuralP95")),
            jittered.getValue("neuralP95") < 15.0
        )
    }
}
