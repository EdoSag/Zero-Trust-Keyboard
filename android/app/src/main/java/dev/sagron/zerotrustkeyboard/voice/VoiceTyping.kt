// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.voice

import android.Manifest
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.permissions.PermissionsUtil
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity2
import helium314.keyboard.settings.SettingsDestination

/**
 * Voice typing in the keyboard: the microphone key starts listening, a second press (or
 * Done, or a pause in speech) stops, and the words are typed where the cursor is.
 * Recording and recognition happen on the phone; the sound is never stored or sent.
 *
 * It listens for the keyboard's language, or for another of the keyboard's languages that
 * the speaker picked on the bar: Whisper writes what it hears in the language it is told,
 * so English speech heard as Hebrew comes out as wrong Hebrew words.
 *
 * With "Write while I speak" each sentence is written at the speaker's next breath, while
 * the listening goes on.
 */
class VoiceTyping(private val ime: LatinIME) : VoiceBarView.Listener, VoiceRecorder.Listener {
    private enum class State { IDLE, LISTENING, WORKING }

    private var state = State.IDLE
    private var recorder: VoiceRecorder? = null
    private var bar: VoiceBarView? = null
    private var containerVisibility: Int? = null

    /** Raised whenever work is abandoned, so a late result is not typed. */
    private var session = 0

    // One dictation: the stretches of speech still being worked on, and what came of it.
    private var waiting = 0
    private var typedAny = false
    private var failed = false

    // While the words are worked out, the bar counts the seconds, so a long wait is not
    // taken for a keyboard that hangs.
    private val handler = Handler(Looper.getMainLooper())
    private var workingSince = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (state != State.WORKING) return
            bar?.showWorking(((SystemClock.elapsedRealtime() - workingSince) / 1000).toInt())
            handler.postDelayed(this, 1000)
        }
    }

    /** Called when the keyboard's views are (re)created. */
    fun attach(bar: VoiceBarView?) {
        this.bar = bar
        bar?.listener = this
        if (state != State.IDLE) showBar()
        if (state == State.LISTENING) showLanguage()
        if (state == State.WORKING) {
            bar?.showWorking(((SystemClock.elapsedRealtime() - workingSince) / 1000).toInt())
        }
    }

    /** The microphone key was pressed. */
    fun onVoiceKey() {
        when (state) {
            State.LISTENING -> finishListening()
            State.WORKING -> Unit
            State.IDLE -> start()
        }
    }

    /** The keyboard is closing or moving to another text field. */
    fun cancel() {
        if (state == State.IDLE) return
        session++
        recorder?.cancel()
        recorder = null
        if (state == State.WORKING || waiting > 0) VoiceEngine.cancel()
        waiting = 0
        state = State.IDLE
        handler.removeCallbacks(tick)
        hideBar()
    }

    private fun start() {
        if (!VoiceEngine.available) {
            toast(R.string.zt_voice_not_supported)
            return
        }
        if (!VoiceModels.any(ime)) {
            toast(R.string.zt_voice_needs_model)
            openScreen(Intent(ime, SettingsActivity2::class.java).putExtra(EXTRA_SCREEN, SettingsDestination.VoiceTyping))
            return
        }
        if (!PermissionsUtil.checkAllPermissionsGranted(ime, Manifest.permission.RECORD_AUDIO)) {
            openScreen(Intent(ime, VoicePermissionActivity::class.java))
            return
        }
        val prefs = ime.prefs()
        val stopOnPause = prefs.getBoolean(VoiceModels.PREF_STOP_ON_PAUSE, VoiceModels.DEFAULT_STOP_ON_PAUSE)
        val whileSpeaking = prefs.getBoolean(VoiceModels.PREF_WHILE_SPEAKING, VoiceModels.DEFAULT_WHILE_SPEAKING)
        val newRecorder = VoiceRecorder(stopOnPause, whileSpeaking, this)
        if (!newRecorder.start()) {
            toast(R.string.zt_voice_no_microphone)
            return
        }
        recorder = newRecorder
        state = State.LISTENING
        session++
        waiting = 0
        typedAny = false
        failed = false
        showBar()
        showLanguage()
        bar?.showListening(0, 0f, false)
    }

    /** The keyboard's language now, as Whisper names it. */
    private fun keyboardLanguage() = VoiceAudio.language(RichInputMethodManager.getInstance().currentSubtypeLocale)

    /** The languages of the keyboard, as Whisper names them. */
    private fun languages(): List<String> = try {
        VoiceAudio.languages(SubtypeSettings.getEnabledSubtypes(true).map { it.locale() })
    } catch (e: Exception) {
        emptyList()
    }

    /** The language to listen for: the keyboard's, or the one picked on the bar for it. */
    private fun language(): String {
        val keyboard = keyboardLanguage()
        val picked = ime.prefs().getString(VoiceModels.PREF_LANGUAGE + keyboard, null)
        return VoiceAudio.listeningLanguage(keyboard, picked, languages())
    }

    private fun showLanguage() {
        val language = language()
        if (language == "auto") {
            bar?.showLanguage("", false)
            return
        }
        bar?.showLanguage(VoiceAudio.languageName(language), languages().any { it != language })
    }

    private fun finishListening() {
        val stretches = recorder?.stop() ?: emptyList()
        recorder = null
        state = State.WORKING
        for (samples in stretches) work(samples)
        if (waiting == 0) {
            finishDictation()
            return
        }
        workingSince = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        tick.run()
    }

    /** Has a stretch of speech written down. The words are typed in the order they were said. */
    private fun work(samples: FloatArray) {
        // Under half a second there is no word to find.
        if (samples.size < VoiceAudio.SAMPLE_RATE / 2) return
        val language = language()
        val model = VoiceModels.forLanguage(ime, language) ?: return
        val mine = session
        waiting++
        VoiceEngine.transcribe(model, samples, language) { heard, timing ->
            if (timing != null) {
                ime.prefs().edit().putString(
                    VoiceModels.PREF_LAST_TIMING,
                    "${timing.speechMillis} ${timing.loadMillis} ${timing.workMillis} ${timing.model}",
                ).apply()
            }
            if (mine != session) return@transcribe
            waiting--
            if (heard == null) failed = true else type(heard)
            if (waiting == 0 && state == State.WORKING) finishDictation()
        }
    }

    /** Everything that was said has been worked on. */
    private fun finishDictation() {
        state = State.IDLE
        handler.removeCallbacks(tick)
        hideBar()
        if (failed) {
            toast(R.string.zt_voice_failed)
        } else if (!typedAny) {
            toast(R.string.zt_voice_nothing_heard)
        }
    }

    private fun type(heard: String) {
        val before = try {
            ime.currentInputConnection?.getTextBeforeCursor(1, 0)?.lastOrNull()
        } catch (e: Exception) {
            null
        }
        val text = VoiceAudio.textToType(heard, before)
        if (text.isEmpty()) return
        typedAny = true
        ime.onTextInput(text)
    }

    // VoiceBarView.Listener
    override fun onDone() {
        if (state == State.LISTENING) finishListening()
    }

    override fun onCancel() = cancel()

    override fun onLanguage() {
        if (state != State.LISTENING) return
        val languages = languages()
        val keyboard = keyboardLanguage()
        val next = VoiceAudio.nextLanguage(language(), languages)
        val prefs = ime.prefs().edit()
        if (next == keyboard) prefs.remove(VoiceModels.PREF_LANGUAGE + keyboard)
        else prefs.putString(VoiceModels.PREF_LANGUAGE + keyboard, next)
        prefs.apply()
        showLanguage()
    }

    // VoiceRecorder.Listener
    override fun onLevel(level: Float, seconds: Int, heardSpeech: Boolean) {
        if (state == State.LISTENING) bar?.showListening(seconds, level, heardSpeech)
    }

    override fun onPiece(samples: FloatArray) {
        if (state == State.LISTENING) work(samples)
    }

    override fun onShouldStop(nothingHeard: Boolean) {
        if (state != State.LISTENING) return
        if (nothingHeard) {
            cancel()
            toast(R.string.zt_voice_nothing_heard)
        } else {
            finishListening()
        }
    }

    override fun onError() {
        if (state != State.LISTENING) return
        cancel()
        toast(R.string.zt_voice_no_microphone)
    }

    private fun showBar() {
        val bar = bar ?: return
        bar.applyColors()
        // The bar lives in the suggestion strip's place; show that place if it is hidden.
        val container = bar.parent as? View
        if (container != null && container.visibility != View.VISIBLE) {
            containerVisibility = container.visibility
            container.visibility = View.VISIBLE
        }
        bar.visibility = View.VISIBLE
    }

    private fun hideBar() {
        val bar = bar ?: return
        bar.visibility = View.GONE
        containerVisibility?.let { (bar.parent as? View)?.visibility = it }
        containerVisibility = null
    }

    private fun openScreen(intent: Intent) {
        try {
            ime.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (e: Exception) {
            Log.w(TAG, "could not open ${intent.component}", e)
        }
    }

    private fun toast(text: Int) = KeyboardSwitcher.getInstance().showToast(ime.getString(text), true)

    companion object {
        private const val TAG = "VoiceTyping"

        /** Intent extra of the settings activity: the screen to open. */
        const val EXTRA_SCREEN = "zt_screen"
    }
}
