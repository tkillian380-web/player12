package de.example.smbplayer

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {

    private val vm: MainVm by viewModels()

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Absturz-Protokoll: wird beim nächsten Start angezeigt, damit man den Fehler lesen kann.
        val prefs = getSharedPreferences("crash", MODE_PRIVATE)
        val lastCrash = prefs.getString("trace", null)
        prefs.edit().remove("trace").apply()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                prefs.edit().putString("trace", Log.getStackTraceString(error).take(4000)).commit()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }

        LookStore.init(this)

        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = LookStore.look.scheme()) {
                var crash by remember { mutableStateOf(lastCrash) }
                val c = crash
                if (c != null) {
                    AlertDialog(
                        onDismissRequest = { crash = null },
                        title = { Text("Absturz beim letzten Start") },
                        text = {
                            Text(
                                c,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.verticalScroll(rememberScrollState())
                            )
                        },
                        confirmButton = { TextButton({ crash = null }) { Text("Weiter") } }
                    )
                } else {
                    App(vm)
                }
            }
        }
    }
}
