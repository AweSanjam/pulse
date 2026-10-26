package app.vitals.pulse.data

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Hosts Mobvoi's passport login so the user signs in themselves; the app only keeps
 * the resulting `ww_token` session cookie (in the WebView cookie store) to call the
 * data API. The web login only takes Mobvoi email/phone + password (no Google button),
 * so accounts created with "Sign in with Google" first need a password set through
 * "Forgot password" using the Gmail address.
 */
class MobvoiLoginActivity : ComponentActivity() {
    private lateinit var hint: TextView
    private var checking = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hint = TextView(this).apply {
            text = "Log in with your Mobvoi email + password. Signed up with Google? Tap \"Forgot password?\", " +
                "enter your Gmail, set a password from the emailed code, then log in. This closes by itself once connected."
            setPadding(32, 24, 32, 12)
        }
        WebView.setWebContentsDebuggingEnabled(true)
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // h.mobvoi.com is a desktop dashboard; present as desktop Chrome rather than an Android WebView.
            settings.userAgentString = DESKTOP_UA
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                    Log.i(TAG, "nav ${req.url.scheme}://${req.url.host}${req.url.path}")
                    // Custom app schemes (intent://, mobvoi://) render as a blank error page in a WebView.
                    return req.url.scheme != "http" && req.url.scheme != "https"
                }
                override fun onPageFinished(view: WebView, url: String) {
                    Log.i(TAG, "loaded ${url.substringBefore('?')}")
                    checkSignedIn()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    Log.i(TAG, "console ${m.messageLevel()}: ${m.message().take(200)}")
                    return true
                }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        val done = Button(this).apply {
            text = "Done"
            setOnClickListener { CookieManager.getInstance().flush(); setResult(RESULT_OK); finish() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(hint); addView(web); addView(done)
        })
        web.loadUrl(LOGIN_URL)
    }

    /** Closes the screen as soon as the session cookie actually works against the data API. */
    private fun checkSignedIn() {
        val cm = CookieManager.getInstance()
        // Passport sets ww_token on its own host; copy it to the dashboard host if it didn't land there.
        if (MobvoiCloud.cookie()?.contains("ww_token=") != true) {
            val token = cm.getCookie("https://passport.mobvoi.com")?.split("; ")
                ?.firstOrNull { it.startsWith("ww_token=") } ?: return
            cm.setCookie("https://h.mobvoi.com", "$token; path=/")
        }
        Log.i(TAG, "session cookie present, verifying")
        if (checking) return
        checking = true
        lifecycleScope.launch {
            if (MobvoiCloud.signedIn()) {
                CookieManager.getInstance().flush()
                setResult(RESULT_OK)
                finish()
            } else {
                hint.text = "Logged in, but Mobvoi didn't return a watch data source yet. Open the Mobvoi Health app once to sync, then tap Done."
            }
            checking = false
        }
    }

    private companion object {
        const val TAG = "PulseLogin"
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        const val LOGIN_URL = "https://passport.mobvoi.com/pages/login?from=voiceplatform" +
            "&redirect_url=https%3A%2F%2Fh.mobvoi.com&lang=en-us"
    }
}
