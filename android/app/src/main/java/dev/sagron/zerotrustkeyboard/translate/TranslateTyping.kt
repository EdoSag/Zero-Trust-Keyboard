// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.translate

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.ExtractedTextRequest
import dev.sagron.zerotrustkeyboard.assist.AssistClient
import dev.sagron.zerotrustkeyboard.assist.AssistWriting
import dev.sagron.zerotrustkeyboard.voice.VoiceTyping
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity2
import helium314.keyboard.settings.SettingsDestination

/**
 * The Translate key: translates what is written in the text field (or the selected part
 * of it) between the user's two languages, in place. The bar that appears offers Undo.
 * The translation is worked out on the phone; the text is not sent anywhere.
 *
 * The Proofread key works the same way, with the language model on the phone
 * (dev.sagron.zerotrustkeyboard.lm) fixing spelling and grammar instead of translating.
 * Where ZT Assist is on the phone, its larger model does that instead
 * (dev.sagron.zerotrustkeyboard.assist), and the Rewrite key has it reword the text.
 */
class TranslateTyping(private val ime: LatinIME) : TranslateBarView.Listener {
    private enum class State { IDLE, WORKING, DONE }

    /** What was translated (or proofread), and where it sits in the text field. */
    private class Job(val start: Int, val original: String, val working: (Int) -> String, val done: String) {
        var translated: String? = null
    }

    private var state = State.IDLE
    private var job: Job? = null
    private var engineId = 0
    private val assist by lazy { AssistClient(ime) }
    private var askedAssist = false
    private var bar: TranslateBarView? = null
    private var containerVisibility: Int? = null

    /** Raised whenever work is abandoned, so a late answer is not typed. */
    private var session = 0

    // While the translation is worked out the bar counts the seconds, so a long first
    // run (the engine and the model are loaded) is not taken for a keyboard that hangs.
    private val handler = Handler(Looper.getMainLooper())
    private var workingSince = 0L
    private val tick = object : Runnable {
        override fun run() {
            val current = job
            if (state != State.WORKING || current == null) return
            bar?.showWorking(current.working(((SystemClock.elapsedRealtime() - workingSince) / 1000).toInt()))
            handler.postDelayed(this, 1000)
        }
    }

    /** Called when the keyboard's views are (re)created. */
    fun attach(bar: TranslateBarView?) {
        this.bar = bar
        bar?.listener = this
        val current = job
        if (state == State.IDLE || current == null) return
        showBar()
        if (state == State.WORKING) tick.run() else bar?.showDone(current.done)
    }

    /** The Translate key was pressed. */
    fun onTranslateKey() = onKey { start() }

    /** The Proofread key was pressed. */
    fun onProofreadKey() = onKey { if (assistProofreads()) startAssist(AssistWriting.Task.PROOFREAD) else startProofread() }

    /** The Rewrite key was pressed. */
    fun onRewriteKey() = onKey { startAssist(AssistWriting.Task.REWRITE) }

    private fun onKey(start: () -> Unit) {
        when (state) {
            State.WORKING -> Unit
            State.DONE -> {
                // A second press on a finished job starts over with what is there now.
                close()
                start()
            }
            State.IDLE -> start()
        }
    }

    /**
     * Something else was typed: the text is changing, so a translation in progress no longer
     * fits and a finished one can no longer be undone. Not for what the keyboard types itself.
     */
    fun onOtherInput() {
        if (state != State.IDLE && !typing) close()
    }

    /** The keyboard is closing or moving to another text field. */
    fun cancel() {
        if (state != State.IDLE) close()
    }

    private fun close() {
        session++
        if (state == State.WORKING) {
            TranslateEngine.cancel(engineId)
            dev.sagron.zerotrustkeyboard.lm.LanguageModelEngine.cancel()
            if (askedAssist) assist.cancel()
        }
        state = State.IDLE
        job = null
        handler.removeCallbacks(tick)
        hideBar()
    }

    private fun start() {
        if (!TranslateEngine.available) {
            toast(R.string.zt_translate_not_in_edition)
            return
        }
        if (Settings.getValues().mInputAttributes.mIsPasswordField) {
            toast(R.string.zt_translate_not_here)
            return
        }
        val source = source()
        if (source == null || source.text.isBlank()) {
            toast(R.string.zt_translate_nothing)
            return
        }
        if (source.text.length > TranslateText.MAX_CHARS) {
            toast(R.string.zt_translate_too_long)
            return
        }
        val (mine, other) = TranslateModels.languages(ime)
        val keyboard = TranslateCatalog.code(RichInputMethodManager.getInstance().currentSubtypeLocale.toLanguageTag())
        val (from, to) = TranslateText.direction(source.text, mine, other, keyboard)
        if (TranslateCatalog.route(TranslateModels.installed(ime), from, to) == null) {
            toast(R.string.zt_translate_needs_languages)
            openSettings(SettingsDestination.Translate)
            return
        }
        val pieces = TranslateText.pieces(source.text)
        val languages = ime.getString(R.string.zt_translate_from_to, TranslateCatalog.name(from), TranslateCatalog.name(to))
        val current = Job(source.start, source.text, { seconds ->
            if (seconds < 2) ime.getString(R.string.zt_translate_working, languages)
            else ime.getString(R.string.zt_translate_working_time, languages, seconds)
        }, languages)
        job = current
        state = State.WORKING
        workingSince = SystemClock.elapsedRealtime()
        showBar()
        handler.removeCallbacks(tick)
        tick.run()
        val mySession = ++session
        engineId = TranslateEngine.translate(ime, bar, from, to, pieces.map { it.text }.filter { it.isNotEmpty() }) { out ->
            if (mySession != session) return@translate
            handler.removeCallbacks(tick)
            if (out == null) {
                close()
                toast(R.string.zt_translate_failed)
                return@translate
            }
            // The text may have changed without the keyboard typing it (cut or paste from the
            // app's own menu, a hardware keyboard): then the translation no longer belongs there.
            if (!holds(current.start, current.original)) {
                close()
                toast(R.string.zt_translate_text_changed)
                return@translate
            }
            finish(current, TranslateText.join(pieces, out))
        }
    }

    /** Puts the finished text in place of the original and offers Undo. */
    private fun finish(current: Job, translated: String) {
        // Typing the translation is itself input; it must not close the bar.
        current.translated = translated
        typing = true
        val replaced = try {
            ime.ztReplaceText(current.start, current.start + current.original.length, translated)
        } finally {
            typing = false
        }
        if (!replaced) {
            // The text field would not select the original, so nothing was put in its place.
            close()
            toast(R.string.zt_translate_not_replaced)
            return
        }
        state = State.DONE
        bar?.showDone(current.done)
    }

    /** Proofreads [given], or else the selected text or the whole field. */
    private fun startProofread(given: Source? = null) {
        val model = dev.sagron.zerotrustkeyboard.lm.LanguageModels.installed(ime)
        if (!dev.sagron.zerotrustkeyboard.lm.LanguageModels.available || model == null) {
            toast(R.string.zt_proofread_needs_model)
            openSettings(SettingsDestination.WritingHelp)
            return
        }
        if (Settings.getValues().mInputAttributes.mIsPasswordField) {
            toast(R.string.zt_proofread_not_here)
            return
        }
        val source = given ?: source()
        if (source == null || source.text.isBlank()) {
            toast(R.string.zt_proofread_nothing)
            return
        }
        if (source.text.length > dev.sagron.zerotrustkeyboard.lm.WritingPrompts.MAX_PROOFREAD_CHARS) {
            toast(R.string.zt_proofread_too_long)
            return
        }
        val current = Job(source.start, source.text, { seconds ->
            if (seconds < 2) ime.getString(R.string.zt_proofread_working)
            else ime.getString(R.string.zt_proofread_working_time, seconds)
        }, ime.getString(R.string.zt_proofread_done))
        job = current
        state = State.WORKING
        workingSince = SystemClock.elapsedRealtime()
        showBar()
        handler.removeCallbacks(tick)
        tick.run()
        val mySession = ++session
        ime.ztCancelSentenceCompletion()
        val prompts = dev.sagron.zerotrustkeyboard.lm.WritingPrompts
        dev.sagron.zerotrustkeyboard.lm.LanguageModelEngine.generate(
            model, prompts.proofreadPrompt(source.text), prompts.proofreadTokens(source.text), false
        ) { answer ->
            if (mySession != session) return@generate
            handler.removeCallbacks(tick)
            val fixed = prompts.cleanProofread(source.text, answer)
            if (fixed == null) {
                close()
                toast(R.string.zt_proofread_failed)
                return@generate
            }
            if (!holds(current.start, current.original)) {
                close()
                toast(R.string.zt_translate_text_changed)
                return@generate
            }
            if (fixed == current.original) {
                close()
                toast(R.string.zt_proofread_nothing_to_fix)
                return@generate
            }
            finish(current, fixed)
        }
    }

    /**
     * Whether the Proofread key goes to ZT Assist: when it is on the phone, signed with the
     * keyboard's key, and the user did not turn that off. Not in incognito mode, where the
     * text stays inside the keyboard.
     */
    private fun assistProofreads(): Boolean =
        ime.prefs().getBoolean(AssistWriting.PREF_USE_ASSIST, AssistWriting.DEFAULT_USE_ASSIST) &&
            !Settings.getValues().mIncognitoModeEnabled &&
            assist.presence() == AssistWriting.Presence.READY

    /** The keyboard's own model, when this build has the engine and a model was added. */
    private fun ownModel() = dev.sagron.zerotrustkeyboard.lm.LanguageModels.installed(ime)
        ?.takeIf { dev.sagron.zerotrustkeyboard.lm.LanguageModels.available }

    /** Has ZT Assist proofread or rewrite the text in the field, or the selected part. */
    private fun startAssist(task: AssistWriting.Task) {
        val rewrite = task == AssistWriting.Task.REWRITE
        val settings = Settings.getValues()
        if (settings.mInputAttributes.mIsPasswordField) {
            toast(if (rewrite) R.string.zt_rewrite_not_here else R.string.zt_proofread_not_here)
            return
        }
        // Only the Rewrite key gets here without the checks of assistProofreads().
        if (rewrite && settings.mIncognitoModeEnabled) {
            toast(R.string.zt_rewrite_not_incognito)
            return
        }
        if (rewrite && assist.presence() != AssistWriting.Presence.READY) {
            toast(R.string.zt_rewrite_needs_assist)
            openSettings(SettingsDestination.WritingHelp)
            return
        }
        val source = source()
        if (source == null || source.text.isBlank()) {
            toast(if (rewrite) R.string.zt_rewrite_nothing else R.string.zt_proofread_nothing)
            return
        }
        if (source.text.length > AssistWriting.MAX_CHARS) {
            toast(if (rewrite) R.string.zt_rewrite_too_long else R.string.zt_proofread_too_long)
            return
        }
        val current = Job(source.start, source.text, { seconds ->
            when {
                rewrite && seconds < 2 -> ime.getString(R.string.zt_rewrite_working)
                rewrite -> ime.getString(R.string.zt_rewrite_working_time, seconds)
                seconds < 2 -> ime.getString(R.string.zt_proofread_working)
                else -> ime.getString(R.string.zt_proofread_working_time, seconds)
            }
        }, ime.getString(if (rewrite) R.string.zt_rewrite_done else R.string.zt_proofread_done))
        job = current
        state = State.WORKING
        workingSince = SystemClock.elapsedRealtime()
        showBar()
        handler.removeCallbacks(tick)
        tick.run()
        val mySession = ++session
        ime.ztCancelSentenceCompletion()
        askedAssist = true
        assist.ask(task, source.text) { result ->
            if (mySession != session) return@ask
            handler.removeCallbacks(tick)
            if (result is AssistWriting.Result.Failed) {
                close()
                // ZT Assist cannot do it (no model in it yet, too old): the keyboard's own
                // model proofreads as it did before, when there is one.
                if (!rewrite && result.failure.ownModelCanTry && ownModel() != null) {
                    // The same text the user asked about, never a new reading of the field:
                    // the selection may have changed or gone while ZT Assist was loading.
                    if (holds(current.start, current.original)) startProofread(source)
                    else toast(R.string.zt_translate_text_changed)
                } else {
                    toast(assistFailureText(result.failure, rewrite))
                }
                return@ask
            }
            val answer = (result as AssistWriting.Result.Answer).text
            val fixed = AssistWriting.clean(task, source.text, answer)
            if (fixed == null) {
                close()
                toast(if (rewrite) R.string.zt_rewrite_failed else R.string.zt_proofread_failed)
                return@ask
            }
            if (!holds(current.start, current.original)) {
                close()
                toast(R.string.zt_translate_text_changed)
                return@ask
            }
            if (fixed == current.original) {
                close()
                toast(if (rewrite) R.string.zt_rewrite_nothing_to_change else R.string.zt_proofread_nothing_to_fix)
                return@ask
            }
            finish(current, fixed)
        }
    }

    private fun assistFailureText(failure: AssistWriting.Failure, rewrite: Boolean): Int = when (failure) {
        AssistWriting.Failure.NOT_INSTALLED -> R.string.zt_assist_not_installed
        AssistWriting.Failure.NO_MODEL -> R.string.zt_assist_no_model
        AssistWriting.Failure.LOAD_FAILED -> R.string.zt_assist_load_failed
        AssistWriting.Failure.NEEDS_UPDATE -> R.string.zt_assist_needs_update
        AssistWriting.Failure.STOPPED -> R.string.zt_assist_stopped
        AssistWriting.Failure.FAILED -> if (rewrite) R.string.zt_rewrite_failed else R.string.zt_proofread_failed
    }

    /** True while the keyboard types a translation (or its undo) itself. */
    private var typing = false

    private class Source(val text: String, val start: Int)

    /** The selected text, or else everything in the text field, with its position there. */
    private fun source(): Source? {
        try {
            // The word being typed is part of the text: let it stand as typed first.
            ime.ztFinishWord()
            val connection = ime.currentInputConnection ?: return null
            val extracted = connection.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
            val whole = extracted?.text?.toString()
            if (extracted != null && whole != null) {
                val offset = maxOf(extracted.startOffset, 0)
                val a = minOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, whole.length)
                val b = maxOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, whole.length)
                return if (a != b) Source(whole.substring(a, b), offset + a) else Source(whole, offset)
            }
            // Some apps do not hand out their text that way: take it from around the cursor.
            val selection = ime.ztSelection()
            val selected = connection.getSelectedText(0)?.toString()
            if (!selected.isNullOrEmpty()) return Source(selected, minOf(selection[0], selection[1]))
            val before = connection.getTextBeforeCursor(TranslateText.MAX_CHARS + 1, 0)?.toString().orEmpty()
            val after = connection.getTextAfterCursor(TranslateText.MAX_CHARS + 1, 0)?.toString().orEmpty()
            val start = selection[0] - before.length
            return if (start < 0) null else Source(before + after, start)
        } catch (e: Exception) {
            Log.w(TAG, "could not read the text field", e)
            return null
        }
    }

    /** True when the text field still has [expected] at [start], so it is safe to replace it. */
    private fun holds(start: Int, expected: String): Boolean {
        try {
            val connection = ime.currentInputConnection ?: return false
            val extracted = connection.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
            val whole = extracted?.text?.toString()
            if (extracted != null && whole != null) {
                return TranslateText.holds(whole, maxOf(extracted.startOffset, 0), start, expected)
            }
            // No whole text from this app: read around the cursor instead.
            val cursor = connection.getTextBeforeCursor(100_000, 0)?.toString() ?: return false
            val after = connection.getTextAfterCursor(100_000, 0)?.toString() ?: return false
            val selected = connection.getSelectedText(0)?.toString().orEmpty()
            val selection = ime.ztSelection()
            val offset = minOf(selection[0], selection[1]) - cursor.length
            return offset >= 0 && TranslateText.holds(cursor + selected + after, offset, start, expected)
        } catch (e: Exception) {
            Log.w(TAG, "could not read the text field", e)
            return false
        }
    }

    // TranslateBarView.Listener
    override fun onTranslateCancel() = close()

    override fun onTranslateDone() = close()

    override fun onTranslateUndo() {
        val current = job
        val translated = current?.translated
        if (state == State.DONE && current != null && translated != null) {
            if (!holds(current.start, translated)) {
                // Edited since, in a way the keyboard did not see: leave it as it is now.
                close()
                toast(R.string.zt_translate_text_changed)
                return
            }
            typing = true
            val replaced = try {
                ime.ztReplaceText(current.start, current.start + translated.length, current.original)
            } finally {
                typing = false
            }
            if (!replaced) toast(R.string.zt_translate_not_replaced)
        }
        close()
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

    private fun openSettings(screen: String) {
        val intent = Intent(ime, SettingsActivity2::class.java)
            .putExtra(VoiceTyping.EXTRA_SCREEN, screen)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try {
            ime.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "could not open the settings", e)
        }
    }

    private fun toast(text: Int) = KeyboardSwitcher.getInstance().showToast(ime.getString(text), true)

    companion object {
        private const val TAG = "TranslateTyping"
    }
}
