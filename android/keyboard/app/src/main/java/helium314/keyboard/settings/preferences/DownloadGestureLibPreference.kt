// SPDX-License-Identifier: GPL-3.0-only
// Persian Dictation: turn on swipe typing in one step. The gesture library is Google's closed-source
// libjni_latinimegoogle.so, which we may not ship, so after the person agrees it is downloaded from a fixed
// commit of a public repository (with mirrors), checked against the SHA-256 HeliBoard pins, and installed the
// same way as "Load gesture typing library" does. Nothing else is asked of the person.
package helium314.keyboard.settings.preferences

import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ChecksumCalculator
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.InfoDialog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "DownloadGestureLib"
private const val COMMIT = "46fdf2b550035ca69299ce312fa158e7ade36967"
private const val PATH = "app/src/main/jniLibs/arm64-v8a/libjni_latinimegoogle.so"

/** Tried in order; all serve the same file, which must match the pinned checksum. Only arm64 is known. */
private val SOURCES = mapOf(
    "arm64-v8a" to listOf(
        "https://raw.githubusercontent.com/erkserkserks/openboard/$COMMIT/$PATH",
        "https://cdn.jsdelivr.net/gh/erkserkserks/openboard@$COMMIT/$PATH",
        "https://github.com/erkserkserks/openboard/raw/$COMMIT/$PATH",
    ),
)

fun gestureLibDownloadAvailable() = SOURCES.containsKey(Build.SUPPORTED_ABIS[0])

/** State of the swipe-library download, shared by the settings entry and the setup wizard. */
class GestureLibDownload {
    var asking by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var failed by mutableStateOf(false)
    fun ask() { if (!busy) asking = true }
}

@Composable
fun rememberGestureLibDownload() = remember { GestureLibDownload() }

/** The consent dialog and, if the download fails, the error; on success the settings reopen with swipe on. */
@Composable
fun GestureLibDownloadDialogs(d: GestureLibDownload) {
    val ctx = LocalContext.current
    if (d.asking) {
        ConfirmationDialog(
            onDismissRequest = { d.asking = false },
            onConfirmed = {
                d.asking = false
                d.busy = true
                val main = Handler(Looper.getMainLooper())
                Thread {
                    val ok = runCatching { downloadAndInstall(ctx.filesDir) }.onFailure { Log.w(TAG, "download failed: $it") }.isSuccess
                    main.post {
                        if (ok) {
                            ctx.prefs().edit(commit = true) { putBoolean(Settings.PREF_GESTURE_INPUT, true) }
                            ctx.protectedPrefs().edit(commit = true) { putString(Settings.PREF_LIBRARY_CHECKSUM, JniUtils.expectedDefaultChecksum()) }
                            // Reopen the settings in a fresh process, which loads the library (the manual loader only exits).
                            val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.component
                            if (launch != null) ctx.startActivity(Intent.makeRestartActivityTask(launch))
                            Runtime.getRuntime().exit(0)
                        } else {
                            d.busy = false
                            d.failed = true
                        }
                    }
                }.start()
            },
            title = { Text(stringResource(R.string.pd_swipe_enable)) },
            content = { Text(stringResource(R.string.pd_swipe_consent)) },
            confirmButtonText = stringResource(R.string.pd_swipe_download),
        )
    }
    if (d.failed) InfoDialog(stringResource(R.string.pd_swipe_failed)) { d.failed = false }
}

@Composable
fun DownloadGestureLibPreference(setting: Setting) {
    val d = rememberGestureLibDownload()
    Preference(
        name = setting.title,
        description = if (d.busy) stringResource(R.string.pd_swipe_downloading) else setting.description,
        onClick = { d.ask() }
    )
    GestureLibDownloadDialogs(d)
}

/** Downloads from the first source that answers with the pinned file and installs it read-only. */
private fun downloadAndInstall(filesDir: File) {
    val expected = JniUtils.expectedDefaultChecksum()
    val tmp = File(filesDir, "tmplib-download")
    for (url in SOURCES[Build.SUPPORTED_ABIS[0]].orEmpty()) {
        try {
            tmp.setWritable(true)
            tmp.delete()
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            try {
                if (conn.responseCode != 200) { Log.w(TAG, "HTTP ${conn.responseCode} from ${URL(url).host}"); continue }
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            } finally {
                conn.disconnect()
            }
            if (ChecksumCalculator.checksum(tmp) != expected) { Log.w(TAG, "checksum mismatch from ${URL(url).host}"); continue }
            val lib = File(filesDir, JniUtils.JNI_LIB_IMPORT_FILE_NAME)
            lib.setWritable(true)
            lib.delete()
            tmp.copyTo(lib)
            lib.setReadOnly()
            tmp.delete()
            return
        } catch (e: Exception) {
            Log.w(TAG, "download from ${URL(url).host} failed: $e")
        }
    }
    tmp.delete()
    throw IllegalStateException("no source gave the expected library")
}
