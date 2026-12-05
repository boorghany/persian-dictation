// SPDX-License-Identifier: GPL-3.0-only
// Persian Dictation: asks for the microphone the first time the mic key is pressed (a keyboard can't ask itself).
package helium314.keyboard.latin.dictation

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MicPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // compat calls: checkSelfPermission/requestPermissions need API 23 (minSdk is 21; below 23 it's granted at install)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) finish()
        else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Toast.makeText(this, if (granted) "Microphone allowed: tap the mic key again" else "Voice typing needs the microphone",
            Toast.LENGTH_LONG).show()
        finish()
    }
}
