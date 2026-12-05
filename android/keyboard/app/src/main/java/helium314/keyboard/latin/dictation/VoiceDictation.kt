// SPDX-License-Identifier: GPL-3.0-only
// Persian Dictation: the mic key of the full keyboard. Ported from the voice-only keyboard
// (android/app VoiceInputService): Google's speech engine in android/core, interim text as composing
// text, finals committed with one space to the neighbouring words, keys pressed while listening leave the
// utterance in place and listening goes on.
package helium314.keyboard.latin.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.core.content.ContextCompat
import local.voice2text.core.ContinuousRecognizer
import local.voice2text.core.Corrections
import local.voice2text.core.SpeechStream
import local.voice2text.core.SpokenPunctuation
import kotlin.concurrent.thread

/** What the dictation needs from the keyboard service. */
interface DictationHost {
    val context: Context
    fun inputConnection(): InputConnection?
    fun editorInfo(): EditorInfo?
    /** Ends the keyboard's own composing word (typing/suggestions) before dictation writes text. */
    fun finishKeyboardComposing()
    /** The field's action (send, search…), or Enter. */
    fun performEditorActionOrEnter()
    /** Shows listening / not listening on the mic key. */
    fun showListening(listening: Boolean)
}

class VoiceDictation(private val host: DictationHost) {
    private enum class State { IDLE, LISTENING, FINISHING }

    private val main = Handler(Looper.getMainLooper())
    private var state = State.IDLE
    private var recognizer: ContinuousRecognizer? = null
    private var mic: Mic? = null
    private var finishTimeout: Runnable? = null
    private var lastInterim = ""
    private var composingGap: Gap? = null
    private var composingShown: String? = null
    /** Leading words of the utterance in progress that are already in the field (see [detachComposing]). */
    private var sentWords = 0

    val isActive get() = state != State.IDLE
    /** Our interim text is in the field as composing text: the keyboard must not touch the composing region. */
    val isComposing get() = composingShown != null

    fun toggle() = when (state) {
        State.IDLE -> start()
        State.LISTENING -> stop()
        State.FINISHING -> {}
    }

    /** Password and similar fields: no voice (a password must never go to Google). */
    fun allowedIn(info: EditorInfo?): Boolean {
        val type = info?.inputType ?: return true
        val variation = type and android.text.InputType.TYPE_MASK_VARIATION
        val cls = type and android.text.InputType.TYPE_MASK_CLASS
        if (cls == android.text.InputType.TYPE_CLASS_TEXT && variation in setOf(
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
                android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return false
        if (cls == android.text.InputType.TYPE_CLASS_NUMBER &&
            variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD) return false
        return true
    }

    private fun start() {
        val ctx = host.context
        if (!allowedIn(host.editorInfo())) {
            Toast.makeText(ctx, "Voice input is off in password fields", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { // API 21-safe
            ctx.startActivity(Intent(ctx, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        host.finishKeyboardComposing()
        val r = ContinuousRecognizer(SpeechStream.DEFAULT_API_KEY, LANGUAGE).apply {
            log = { Log.i(TAG, it) } // never contains dictated text unless verbose (dev mode, not in this build)
            verbose = false
            onInterim = { text -> main.post { showInterim(text) } }
            onFinal = { text -> main.post { commitFinal(text) } }
            onEnd = { error -> main.post { ended(error) } }
        }
        // Test hook (as in the voice-only app): Android/data/<package>/files/test-input.wav is played instead of the
        // microphone. Only adb or the app itself can put a file there.
        val testInput = ctx.getExternalFilesDir(null)?.let { java.io.File(it, "test-input.wav") }?.takeIf { it.exists() }
        val m = Mic(testInput) { pcm -> r.send(pcm) }
        try {
            m.start()
        } catch (e: Exception) {
            Log.w(TAG, "mic start failed", e)
            Toast.makeText(ctx, "Could not start the microphone", Toast.LENGTH_SHORT).show()
            return
        }
        recognizer = r
        mic = m
        endComposing()
        sentWords = 0
        lastInterim = ""
        r.start()
        state = State.LISTENING
        host.showListening(true)
    }

    /** Stop the microphone; the last result is still typed in when Google sends it. */
    fun stop() {
        if (state != State.LISTENING) return
        state = State.FINISHING
        mic?.stop()
        mic = null
        recognizer?.finish()
        host.showListening(false)
        val timeout = Runnable { if (state == State.FINISHING) { recognizer?.cancel(); ended(null) } }
        finishTimeout = timeout
        main.postDelayed(timeout, 6_000)
    }

    /** The field is going away: keep what is shown, stop at once. */
    fun cancel() {
        if (state == State.IDLE) return
        finishTimeout?.let { main.removeCallbacks(it) }
        finishTimeout = null
        mic?.stop()
        mic = null
        recognizer?.cancel()
        recognizer = null
        state = State.IDLE
        host.inputConnection()?.finishComposingText()
        endComposing()
        host.showListening(false)
    }

    /**
     * A key, gesture or suggestion is about to edit the text: the utterance in progress stays where it is as plain
     * text and its shown words are skipped in its later results, so nothing is typed twice; listening goes on.
     */
    fun beforeKeyboardEdit() {
        if (composingShown == null) return
        host.inputConnection()?.finishComposingText()
        sentWords = maxOf(sentWords, words(lastInterim).size)
        endComposing()
    }

    private fun ended(error: Throwable?) {
        finishTimeout?.let { main.removeCallbacks(it) }
        finishTimeout = null
        mic?.stop()
        mic = null
        recognizer = null
        val wasListening = state == State.LISTENING
        state = State.IDLE
        host.inputConnection()?.finishComposingText()
        endComposing()
        sentWords = 0
        host.showListening(false)
        if (error != null && wasListening)
            Toast.makeText(host.context, "Can't reach Google: check internet/VPN", Toast.LENGTH_LONG).show()
    }

    private fun format(raw: String): String {
        val w = if (sentWords > 0) words(raw).drop(sentWords).joinToString(" ") else raw
        return SpokenPunctuation.apply(Corrections.apply(w, LANGUAGE), LANGUAGE)
    }

    private fun showInterim(raw: String) {
        if (state == State.IDLE) return
        if (composingShown != null && !composingStillThere()) composingRemovedByApp()
        lastInterim = raw
        val ic = host.inputConnection() ?: return
        val preview = format(raw).replace(Regex("[\\n\r]+"), " ").trim()
        if (preview.isEmpty()) {
            if (composingShown != null) { ic.setComposingText("", 1); composingShown = "" }
            return
        }
        val gap = composingGap ?: gapAtCursor(ic, preview).also { composingGap = it }
        val shown = gap.fit(preview)
        ic.setComposingText(shown, 1)
        composingShown = shown
    }

    private fun commitFinal(raw: String) {
        if (composingShown != null && !composingStillThere()) composingRemovedByApp()
        lastInterim = ""
        val text = format(raw)
        sentWords = 0
        val ic = host.inputConnection() ?: return
        text.split(SpokenPunctuation.ENTER).forEachIndexed { i, part ->
            if (i > 0) host.performEditorActionOrEnter() // spoken «اینتر»
            if (part.isEmpty()) {
                if (composingShown != null) ic.commitText("", 1)
            } else {
                ic.commitText((composingGap ?: gapAtCursor(ic, part)).fit(part), 1)
            }
            endComposing()
        }
    }

    private fun endComposing() {
        composingGap = null
        composingShown = null
    }

    private fun gapAtCursor(ic: InputConnection, text: String): Gap {
        var before = ic.getTextBeforeCursor(GAP_WINDOW, 0)?.toString().orEmpty()
        if (SpokenPunctuation.attachesToPrevious(text)) {
            val spaces = before.length - before.trimEnd { isSpace(it) }.length
            if (spaces in 1 until before.length) {
                ic.deleteSurroundingText(spaces, 0)
                before = before.dropLast(spaces)
            }
        }
        val prev = before.lastOrNull()
        val next = ic.getTextAfterCursor(1, 0)?.firstOrNull()
        return Gap(
            wordBefore = prev != null && !prev.isWhitespace() && prev != '(',
            wordAfter = next != null && !next.isWhitespace() && next !in SpokenPunctuation.SYMBOLS,
        )
    }

    private class Gap(val wordBefore: Boolean, val wordAfter: Boolean) {
        fun fit(text: String): String {
            val lead = wordBefore && !SpokenPunctuation.attachesToPrevious(text)
            val trail = wordAfter && !SpokenPunctuation.attachesToNext(text) && !text.last().isWhitespace()
            return (if (lead) " " else "") + text + (if (trail) " " else "")
        }
    }

    private fun composingStillThere(): Boolean {
        val shown = composingShown ?: return true
        if (shown.isEmpty()) return true
        val ic = host.inputConnection() ?: return true
        val before = ic.getTextBeforeCursor(shown.length, 0) ?: return true
        if (before.toString() == shown) return true
        val all = ic.getExtractedText(ExtractedTextRequest(), 0)?.text
            ?: ((ic.getTextBeforeCursor(SEARCH_WINDOW, 0) ?: "").toString() + (ic.getTextAfterCursor(SEARCH_WINDOW, 0) ?: ""))
        return all.contains(shown)
    }

    /** The app took the composing text (e.g. its Send button): skip what was shown of this utterance. */
    private fun composingRemovedByApp() {
        sentWords = maxOf(sentWords, words(lastInterim).size)
        endComposing()
    }

    /** 16 kHz mono 16-bit microphone audio in 100 ms chunks, as Google's endpoint wants it. */
    private class Mic(private val testInput: java.io.File?, private val onAudio: (ByteArray) -> Unit) {
        @Volatile private var running = false
        private var record: AudioRecord? = null

        @Suppress("MissingPermission") // checked in start()
        fun start() {
            if (testInput != null) return startTestInput(testInput)
            val rate = SpeechStream.SAMPLE_RATE
            val chunk = rate / 10 * 2
            val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, chunk * 4))
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("AudioRecord not initialized") }
            record = r
            running = true
            r.startRecording()
            thread(name = "dictation-mic") {
                while (running) {
                    val buffer = ByteArray(chunk)
                    var filled = 0
                    while (running && filled < chunk) {
                        val n = r.read(buffer, filled, chunk - filled)
                        if (n <= 0) break
                        filled += n
                    }
                    if (filled > 0) onAudio(if (filled == chunk) buffer else buffer.copyOf(filled))
                }
                r.stop()
                r.release()
            }
        }

        /** Plays the WAV in real time, then silence. */
        private fun startTestInput(file: java.io.File) {
            val bytes = file.readBytes()
            val pcm = if (bytes.size > 44 && String(bytes, 0, 4) == "RIFF") bytes.copyOfRange(44, bytes.size) else bytes
            val chunk = SpeechStream.SAMPLE_RATE / 10 * 2
            running = true
            thread(name = "dictation-test-input") {
                var offset = 0
                val start = System.nanoTime() / 1_000_000
                while (running) {
                    onAudio(if (offset < pcm.size) pcm.copyOfRange(offset, minOf(offset + chunk, pcm.size)) else ByteArray(chunk))
                    offset += chunk
                    val wait = start + offset * 1000L / (SpeechStream.SAMPLE_RATE * 2) - System.nanoTime() / 1_000_000
                    if (wait > 0) Thread.sleep(wait)
                }
            }
        }

        fun stop() { running = false }
    }

    companion object {
        private const val TAG = "VoiceDictation"
        const val LANGUAGE = "fa-IR"
        private const val GAP_WINDOW = 64
        private const val SEARCH_WINDOW = 2000
        private val WHITESPACE = Regex("\\s+")
        private fun words(s: String) = s.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        private fun isSpace(c: Char) = c == ' ' || c == '\t' || c == ' '
    }
}
