// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard

import android.content.Context
import android.graphics.Typeface
import android.widget.TextView
import androidx.compose.ui.text.font.FontFamily
import helium314.keyboard.latin.common.isEmoji
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log

object KeyboardTypeface {
    private val lock = Any()

    private var cachedCustomTypeface: Typeface? = null
    private var cachedCustomFontFamily: FontFamily? = null
    @Volatile
    private var customTypefaceLoaded = false

    private var cachedEmojiTypeface: Typeface? = null
    @Volatile
    private var emojiTypefaceLoaded = false

    // Persian Dictation: Vazirmatn (SIL OFL 1.1, assets/fonts) is the default keyboard font. It never changes at
    // runtime, so it is cached for the life of the process; a failed load is not cached and is tried again.
    private const val TAG = "KeyboardTypeface"
    private val bundledCache = arrayOfNulls<Typeface>(3) // Regular, Medium, Bold
    @Volatile
    private var bundledLoadLogged = false

    private fun bundled(index: Int): Typeface? {
        bundledCache[index]?.let { return it }
        val context = Settings.getCurrentContext() ?: return null
        synchronized(lock) {
            bundledCache[index]?.let { return it }
            val file = BUNDLED_FILES[index]
            val typeface = runCatching { Typeface.createFromAsset(context.assets, "fonts/$file") }
                .onFailure { Log.w(TAG, "could not load bundled font $file", it) }
                .getOrNull()
            if (!bundledLoadLogged) {
                bundledLoadLogged = true
                Log.i(TAG, if (typeface != null) "Vazirmatn asset loaded ($file)" else "Vazirmatn asset not loaded ($file)")
            }
            bundledCache[index] = typeface
            return typeface
        }
    }

    private val BUNDLED_FILES = arrayOf("Vazirmatn-Regular.ttf", "Vazirmatn-Medium.ttf", "Vazirmatn-Bold.ttf")

    /** Persian Dictation: the bundled Vazirmatn, Regular or Bold; null if it can't be loaded. */
    @JvmStatic
    fun bundledTypeface(bold: Boolean): Typeface? = bundled(if (bold) 2 else 0)

    /** Persian Dictation: the bundled Vazirmatn Medium; null if it can't be loaded. */
    @JvmStatic
    fun bundledMedium(): Typeface? = bundled(1)

    private fun loadCustomTypeface(context: Context): Typeface? {
        return runCatching {
            Typeface.createFromFile(Settings.getCustomFontFile(context))
        }.getOrNull()
    }

    private fun loadCustomEmojiTypeface(context: Context): Typeface? {
        return runCatching {
            Typeface.createFromFile(Settings.getCustomEmojiFontFile(context))
        }.getOrNull()
    }

    @JvmStatic
    fun customTypeface(): Typeface? {
        if (customTypefaceLoaded) return cachedCustomTypeface
        val context = Settings.getCurrentContext() ?: return null
        synchronized(lock) {
            if (!customTypefaceLoaded) {
                cachedCustomTypeface = loadCustomTypeface(context)
                cachedCustomFontFamily = cachedCustomTypeface?.let(::FontFamily)
                customTypefaceLoaded = true
            }
            return cachedCustomTypeface
        }
    }

    @JvmStatic
    fun emojiTypeface(): Typeface? {
        if (emojiTypefaceLoaded) return cachedEmojiTypeface
        val context = Settings.getCurrentContext() ?: return null
        synchronized(lock) {
            if (!emojiTypefaceLoaded) {
                cachedEmojiTypeface = loadCustomEmojiTypeface(context)
                emojiTypefaceLoaded = true
            }
            return cachedEmojiTypeface
        }
    }

    @JvmStatic
    fun customFontFamily(): FontFamily? {
        if (!customTypefaceLoaded) customTypeface()
        return cachedCustomFontFamily
    }

    @JvmStatic
    fun resolve(
        text: CharSequence?,
        defaultTypeface: Typeface = Typeface.DEFAULT,
    ): Typeface {
        val emojiTypeface = emojiTypeface()
        return if (emojiTypeface != null && text != null && isEmoji(text)) {
            emojiTypeface
        } else {
            // Persian Dictation: the user's font wins, mono-space keys stay mono-space, else Vazirmatn
            customTypeface()
                ?: (if (defaultTypeface == Typeface.MONOSPACE) defaultTypeface else null)
                ?: bundledTypeface(defaultTypeface.isBold)
                ?: defaultTypeface
        }
    }

    /** Persian Dictation: like [resolve], but Vazirmatn Medium (key preview, the typed word in the strip). */
    @JvmStatic
    fun resolveMedium(text: CharSequence?): Typeface {
        val emojiTypeface = emojiTypeface()
        return if (emojiTypeface != null && text != null && isEmoji(text)) {
            emojiTypeface
        } else {
            customTypeface() ?: bundledMedium() ?: Typeface.DEFAULT_BOLD
        }
    }

    @JvmStatic
    fun applyToTextView(textView: TextView) {
        applyToTextView(textView, textView.text, Typeface.DEFAULT)
    }

    @JvmStatic
    fun applyToTextView(textView: TextView, text: CharSequence?, defaultTypeface: Typeface) {
        textView.typeface = resolve(text, defaultTypeface = defaultTypeface)
    }

    // Persian Dictation: the bundled font is not reset here; it never changes.
    @JvmStatic
    fun clearCache() {
        synchronized(lock) {
            cachedCustomTypeface = null
            cachedCustomFontFamily = null
            customTypefaceLoaded = false
            cachedEmojiTypeface = null
            emojiTypefaceLoaded = false
        }
    }
}
