package local.voice2text.stream

import java.io.PrintStream
import kotlin.system.exitProcess
import local.voice2text.core.ContinuousRecognizer
import local.voice2text.core.Corrections
import local.voice2text.core.SpeechStream
import local.voice2text.core.SpokenPunctuation

/**
 * Recognizes 16 kHz / 16-bit / mono PCM from stdin as it arrives, until stdin closes, and prints one JSON
 * object per line on stdout:
 *   {"interim":"…"}  the whole text so far, with the utterance in progress (for display)
 *   {"final":"…"}    the whole text so far, finals only
 *   {"done":"…"}     the whole text at the end (last line; exit 0), or {"error":"…"} (exit 1)
 * Spoken punctuation and corrections are applied as in the apps; a spoken Enter becomes a line break.
 *
 * Usage: stream [lang]   (default fa-IR)
 */
fun main(args: Array<String>) {
    val language = args.getOrNull(0) ?: "fa-IR"
    val out = PrintStream(System.out, true, "UTF-8")
    val lock = Any()
    fun emit(key: String, value: String) = synchronized(lock) { out.println("{\"" + key + "\":" + json(value) + "}") }

    var text = ""
    val done = java.util.concurrent.CountDownLatch(1)
    var failure: Throwable? = null
    val recognizer = ContinuousRecognizer(SpeechStream.DEFAULT_API_KEY, language)
    recognizer.log = { System.err.println(it) }
    recognizer.onInterim = { raw -> synchronized(lock) { emit("interim", join(text, format(raw, language))) } }
    recognizer.onFinal = { raw -> synchronized(lock) { text = join(text, format(raw, language)); emit("final", text) } }
    recognizer.onEnd = { error -> failure = error; done.countDown() }
    recognizer.start()

    val buf = ByteArray(3200)
    var carry: Byte? = null // PCM samples are 2 bytes: never split one between chunks
    while (true) {
        val n = System.`in`.read(buf)
        if (n < 0) break
        if (n == 0) continue
        var bytes = buf.copyOf(n)
        carry?.let { bytes = byteArrayOf(it) + bytes; carry = null }
        if (bytes.size % 2 == 1) { carry = bytes.last(); bytes = bytes.copyOf(bytes.size - 1) }
        if (bytes.isNotEmpty()) recognizer.send(bytes)
    }
    recognizer.finish()
    done.await()
    val error = failure
    if (error != null) { emit("error", error.message ?: error.toString()); exitProcess(1) }
    emit("done", text.trim())
    exitProcess(0)
}

private fun format(raw: String, language: String): String =
    SpokenPunctuation.apply(Corrections.apply(raw, language), language).replace(SpokenPunctuation.ENTER, '\n')

/** Appends [next] to [text], with a space between unless punctuation or a line break attaches them. */
private fun join(text: String, next: String): String {
    val b = next.trim(' ')
    if (b.isEmpty()) return text
    if (text.isEmpty()) return b.trimStart()
    val attached = SpokenPunctuation.attachesToPrevious(b) || SpokenPunctuation.attachesToNext(text) || text.last().isWhitespace()
    return if (attached) text + b else "$text $b"
}

private fun json(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) when {
        c == '"' -> sb.append("\\\"")
        c == '\\' -> sb.append("\\\\")
        c == '\n' -> sb.append("\\n")
        c == '\r' -> sb.append("\\r")
        c == '\t' -> sb.append("\\t")
        c < ' ' -> sb.append("\\u%04x".format(c.code))
        else -> sb.append(c)
    }
    return sb.append('"').toString()
}
