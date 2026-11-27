package app.vitals.pulse.data

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import app.vitals.pulse.PulseRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives the Fitbit OAuth 2.0 redirect (pulse://fitbit/callback?code=...), exchanges the code
 * for tokens, kicks off a refresh, and returns to the app. Registered for the `pulse` scheme in
 * the manifest so the browser can hand the result back.
 */
class FitbitCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val ok = uri != null && runCatching { Fitbit.finishSignIn(this, uri) }.getOrDefault(false)
        Toast.makeText(this, if (ok) "Fitbit connected" else "Fitbit sign-in failed", Toast.LENGTH_LONG).show()
        if (ok) {
            PulseRepo.init(this)
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { runCatching { PulseRepo.refresh() } }
        }
        finish()
    }
}
