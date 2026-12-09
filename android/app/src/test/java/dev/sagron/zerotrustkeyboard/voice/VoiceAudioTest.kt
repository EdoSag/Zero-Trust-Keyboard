// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

class VoiceAudioTest {
    /** A tenth of a second of a 220 Hz tone, [amplitude] 0..32767. */
    private fun tone(amplitude: Int): ShortArray = ShortArray(1600) {
        (amplitude * sin(2 * PI * 220 * it / VoiceAudio.SAMPLE_RATE)).toInt().toShort()
    }

    private fun feed(detector: SpeechEndDetector, amplitude: Int, tenths: Int): SpeechEndDetector.State {
        var state = SpeechEndDetector.State.LISTENING
        repeat(tenths) {
            state = detector.add(tone(amplitude), 1600)
            if (state != SpeechEndDetector.State.LISTENING) return state
        }
        return state
    }

    @Test fun samplesAreScaledToMinusOneToOne() {
        val floats = VoiceAudio.toFloats(shortArrayOf(0, 16384, -32768, 32767, 5), 4)
        assertEquals(4, floats.size)
        assertEquals(0f, floats[0], 0f)
        assertEquals(0.5f, floats[1], 0f)
        assertEquals(-1f, floats[2], 0f)
        assertTrue(floats[3] < 1f && floats[3] > 0.999f)
    }

    @Test fun shortSpeechUsesASmallPartOfTheWindow() {
        val second = VoiceAudio.SAMPLE_RATE
        // Three seconds of speech and two to spare: 250 fiftieths, never under 300.
        assertEquals(300, VoiceAudio.audioContext(3 * second))
        assertEquals(350, VoiceAudio.audioContext(5 * second))
        assertEquals(600, VoiceAudio.audioContext(10 * second))
        // Always enough for the speech and the two spare seconds.
        for (tenths in 5..250) {
            val samples = tenths * second / 10
            val context = VoiceAudio.audioContext(samples)
            assertTrue("$tenths", context >= tenths * 5 + 100)
            assertTrue("$tenths", context < 1500)
        }
    }

    @Test fun longSpeechUsesTheWholeWindow() {
        val second = VoiceAudio.SAMPLE_RATE
        assertEquals(0, VoiceAudio.audioContext(26 * second))
        assertEquals(0, VoiceAudio.audioContext(30 * second))
        assertEquals(0, VoiceAudio.audioContext(600 * second))
    }

    @Test fun threadsAreTheFastCores() {
        // One very fast, five fast and two slow cores.
        assertEquals(6, VoiceAudio.threads(listOf(1_900L, 1_900L, 2_600L, 2_600L, 2_600L, 2_600L, 2_600L, 3_100L)))
        // Four slow and four fast.
        assertEquals(4, VoiceAudio.threads(listOf(1_800L, 1_800L, 1_800L, 1_800L, 2_400L, 2_400L, 2_400L, 2_400L)))
        // All alike, or unknown: half of them.
        assertEquals(4, VoiceAudio.threads(List(8) { 2_000L }))
        assertEquals(4, VoiceAudio.threads(List(8) { 0L }))
        // Never under two, never over six.
        assertEquals(2, VoiceAudio.threads(listOf(1_000L, 2_000L)))
        assertEquals(2, VoiceAudio.threads(listOf(0L)))
        assertEquals(6, VoiceAudio.threads(List(4) { 1_000L } + List(12) { 3_000L }))
    }

    @Test fun loudnessOfSilenceAndOfATone() {
        assertEquals(0f, VoiceAudio.loudness(ShortArray(1600), 1600), 0f)
        assertEquals(0f, VoiceAudio.loudness(ShortArray(0), 0), 0f)
        // The root mean square of a sine wave is its amplitude divided by the square root of two.
        assertEquals(7071f, VoiceAudio.loudness(tone(10000), 1600), 30f)
    }

    @Test fun keyboardLanguageToWhisperLanguage() {
        assertEquals("he", VoiceAudio.language(Locale.forLanguageTag("he-IL")))
        assertEquals("he", VoiceAudio.language(Locale("iw")))
        assertEquals("en", VoiceAudio.language(Locale.US))
        assertEquals("no", VoiceAudio.language(Locale.forLanguageTag("nb")))
        assertEquals("auto", VoiceAudio.language(Locale.ROOT))
    }

    @Test fun heardTextIsCleanedAndSpaced() {
        assertEquals("Hello there.", VoiceAudio.textToType(" Hello there.", null))
        assertEquals(" Hello there.", VoiceAudio.textToType(" Hello there.", 'd'))
        assertEquals("Hello there.", VoiceAudio.textToType(" Hello there.", ' '))
        assertEquals("Hello there.", VoiceAudio.textToType(" Hello there.", '\n'))
        assertEquals("yes", VoiceAudio.textToType("yes", '('))
        assertEquals(" שלום, מה שלומך?", VoiceAudio.textToType(" שלום, מה שלומך?", '.'))
        assertEquals("one two", VoiceAudio.textToType(" one\n two ", null))
        assertEquals("", VoiceAudio.textToType(" [BLANK_AUDIO]", 'a'))
        assertEquals("", VoiceAudio.textToType(" (music) ♪♪", null))
        assertEquals("so yes", VoiceAudio.textToType("so [laughter] yes", null))
    }

    @Test fun pauseAfterSpeechEndsTheDictation() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 10))   // room noise
        assertFalse(detector.heardSpeech)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 8000, 20)) // two seconds of speech
        assertTrue(detector.heardSpeech)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 24))   // 2.4 s pause: not yet
        assertEquals(SpeechEndDetector.State.FINISHED, feed(detector, 60, 1))
    }

    @Test fun shortPausesBetweenSentencesDoNotEndIt() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        repeat(5) {
            assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 8000, 15))
            assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 15))
        }
    }

    @Test fun silenceFromTheStartIsNothingHeard() {
        val detector = SpeechEndDetector(nothingHeardMillis = 8000)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 79))
        assertEquals(SpeechEndDetector.State.NOTHING_HEARD, feed(detector, 60, 1))
        assertFalse(detector.heardSpeech)
    }

    @Test fun steadyBackgroundNoiseIsNotSpeech() {
        // A loud fan from the start: nothing rises above it.
        val detector = SpeechEndDetector(nothingHeardMillis = 8000)
        assertEquals(SpeechEndDetector.State.NOTHING_HEARD, feed(detector, 1500, 80))
        // Speech over the same fan is heard.
        val second = SpeechEndDetector()
        feed(second, 1500, 10)
        feed(second, 9000, 10)
        assertTrue(second.heardSpeech)
    }

    @Test fun speakingFromTheFirstMomentIsHeard() {
        // No quiet moment before the first word: the room is only known afterwards.
        val detector = SpeechEndDetector(pauseMillis = 2500, nothingHeardMillis = 8000)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 8000, 20))
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 1))
        assertTrue(detector.heardSpeech)
        // The pause is counted from the end of the speech, not from the start.
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 23))
        assertEquals(SpeechEndDetector.State.FINISHED, feed(detector, 60, 1))
    }

    @Test fun levelFollowsTheVoice() {
        val detector = SpeechEndDetector()
        detector.add(tone(60), 1600)
        assertTrue(detector.level < 0.05f)
        detector.add(tone(8000), 1600)
        assertTrue(detector.level > 0.8f)
    }

    @Test fun listensForTheKeyboardLanguageUnlessAnotherWasPicked() {
        val languages = VoiceAudio.languages(
            listOf(Locale.forLanguageTag("he-IL"), Locale.US, Locale.UK, Locale("iw"), Locale.ROOT)
        )
        assertEquals(listOf("he", "en"), languages)
        // English speech on the Hebrew keyboard used to be written as Hebrew: only a pick changes that.
        assertEquals("he", VoiceAudio.listeningLanguage("he", null, languages))
        assertEquals("en", VoiceAudio.listeningLanguage("he", "en", languages))
        assertEquals("en", VoiceAudio.listeningLanguage("en", null, languages))
        // A pick for a language that was removed from the keyboard no longer counts.
        assertEquals("he", VoiceAudio.listeningLanguage("he", "ru", languages))
        assertEquals("he", VoiceAudio.listeningLanguage("he", "en", listOf("he")))
    }

    @Test fun aTapMovesToTheNextKeyboardLanguage() {
        assertEquals("en", VoiceAudio.nextLanguage("he", listOf("he", "en")))
        assertEquals("he", VoiceAudio.nextLanguage("en", listOf("he", "en")))
        assertEquals("ru", VoiceAudio.nextLanguage("en", listOf("he", "en", "ru")))
        assertEquals("he", VoiceAudio.nextLanguage("he", listOf("he")))
        assertEquals("he", VoiceAudio.nextLanguage("he", emptyList()))
        // A language that is not on the keyboard moves to the first one.
        assertEquals("he", VoiceAudio.nextLanguage("fr", listOf("he", "en")))
    }

    @Test fun languagesAreNamedInTheirOwnLanguage() {
        assertEquals("English", VoiceAudio.languageName("en"))
        assertEquals("עברית", VoiceAudio.languageName("he"))
        assertEquals("Français", VoiceAudio.languageName("fr"))
    }

    @Test fun aBreathBetweenSentencesIsABreak() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        feed(detector, 60, 5)                 // the room
        feed(detector, 8000, 20)              // a sentence
        assertFalse(detector.atBreak)
        feed(detector, 60, 8)                 // 0.8 s: a gap between words
        assertFalse(detector.atBreak)
        feed(detector, 60, 1)                 // 0.9 s: a breath
        assertTrue(detector.atBreak)
        assertTrue(detector.newSpeech)
        detector.cut()
        // Nothing new was said: the same quiet is not a second break.
        assertFalse(detector.atBreak)
        assertFalse(detector.newSpeech)
        feed(detector, 60, 5)
        assertFalse(detector.atBreak)
        // The next sentence and its breath are.
        feed(detector, 8000, 15)
        assertTrue(detector.newSpeech)
        assertFalse(detector.atBreak)
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 9))
        assertTrue(detector.atBreak)
        assertEquals(900, detector.quietFor)
    }

    @Test fun aQuickWordAfterABreathIsNotTakenForSilence() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        feed(detector, 60, 5)
        feed(detector, 8000, 20)
        feed(detector, 60, 9)
        detector.cut()
        feed(detector, 60, 5)
        assertFalse(detector.newSound)
        feed(detector, 8000, 2)               // "no", a fifth of a second
        feed(detector, 60, 10)
        assertFalse(detector.newSpeech)
        assertTrue(detector.newSound)
    }

    @Test fun aSingleWordIsNotCutOffAtABreath() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        feed(detector, 60, 5)
        feed(detector, 8000, 6)               // "yes"
        feed(detector, 60, 12)
        assertTrue(detector.newSpeech)
        assertFalse(detector.atBreak)
    }

    @Test fun cuttingAtBreaksDoesNotChangeWhenTheDictationEnds() {
        val detector = SpeechEndDetector(pauseMillis = 2500)
        feed(detector, 60, 5)
        feed(detector, 8000, 20)
        feed(detector, 60, 9)
        detector.cut()
        assertEquals(SpeechEndDetector.State.LISTENING, feed(detector, 60, 15))
        assertEquals(SpeechEndDetector.State.FINISHED, feed(detector, 60, 1))
    }
}
