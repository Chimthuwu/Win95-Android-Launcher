package dev.win95.launcher.remote

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.view.inputmethod.InputMethodManager
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import kotlin.concurrent.thread

private const val VIEWER = "file:///android_asset/remote/viewer.html"

/**
 * The PC's screen, full size. The page in assets/remote does the streaming and touch handling (the
 * WebView has WebRTC built in); this screen only does the signed set-up with the PC for it.
 */
class RemoteActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var host = ""
    private var port = PcLink.PORT
    private var code = ""
    /** Set if this PC can also be reached from away, through the service. */
    private var away: Anywhere? = null
    /** Android's speech box is on top: the session must still be there when it closes. */
    private var listening = false

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        listening = false
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        web.evaluateJavascript("window.onSpoken?.(${JSONObject.quote(said)})", null)
    }

    /** Goes up each time the page is (re)loaded, so a slow reply for an old page is dropped. */
    @Volatile private var generation = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        port = intent.getIntExtra(EXTRA_PORT, PcLink.PORT)
        code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        if (host.isEmpty()) return finish()
        val cloud = intent.getStringExtra(EXTRA_CLOUD).orEmpty()
        val pcKey = intent.getStringExtra(EXTRA_PC_KEY).orEmpty()
        if (cloud.isNotEmpty() && pcKey.isNotEmpty()) {
            away = try {
                Anywhere(cloud, pcKey, DeviceKey)
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            // Only the bundled page is ever shown: it can't be navigated anywhere else.
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            addJavascriptInterface(Bridge(), "Win95Pc")
        }

        // Keep the toolbar clear of the system bars, and the key rows above the keyboard.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        frame.addView(web)
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val i = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(frame)
    }

    override fun onStart() {
        super.onStart()
        if (host.isNotEmpty() && !listening) web.loadUrl(if (intent.getBooleanExtra(EXTRA_PAD, false)) "$VIEWER#pad" else VIEWER)
    }

    override fun onStop() {
        // Leaving the screen ends the session: nothing keeps controlling the PC from the background.
        generation++
        if (host.isNotEmpty() && !listening) web.loadUrl("about:blank")
        super.onStop()
    }

    /** The phone's volume buttons turn the PC's player up and down: no looking needed. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) web.evaluateJavascript("window.onVolumeKey?.($direction)", null)
        return true // and not the phone's own volume
    }

    override fun onDestroy() {
        if (host.isNotEmpty()) web.destroy()
        super.onDestroy()
    }

    /** What the page sees as window.Win95Pc. Called on a WebView thread. */
    private inner class Bridge {
        /** Before the offer is made: which STUN and relay servers WebRTC may use (none on Wi-Fi only). */
        @JavascriptInterface
        fun prepare() {
            reply("pc-prepare") {
                val servers = try {
                    away?.status()?.iceServers
                } catch (_: Exception) {
                    null // no internet, say: the Wi-Fi route doesn't need them
                }
                "window.onPrepared(${JSONObject.quote(servers ?: "[]")})"
            }
        }

        /** Wi-Fi first; if the PC isn't there, through the service. */
        @JavascriptInterface
        fun offer(sdp: String) {
            reply("pc-offer") {
                try {
                    var route = "lan"
                    val answer = try {
                        PcLink.offer(host, port, code, sdp)
                    } catch (lan: Exception) {
                        val service = away ?: throw lan
                        route = "internet"
                        service.connect(sdp)
                    }
                    "window.onAnswer(${JSONObject.quote(answer)}, '$route')"
                } catch (e: PcLink.Refused) {
                    "window.onFail(${JSONObject.quote(e.message)}, ${!e.retry})"
                } catch (e: Exception) {
                    val why = if (away == null) {
                        "Can't reach the PC. Check that it's on the same Wi-Fi and that remote control is switched on."
                    } else {
                        "Can't reach the PC. Check that this phone has internet and the PC is on."
                    }
                    "window.onFail(${JSONObject.quote(why)}, false)"
                }
            }
        }

        private fun reply(name: String, work: () -> String) {
            val mine = generation
            thread(name = name) {
                val script = work()
                runOnUiThread {
                    if (mine == generation && !isDestroyed) web.evaluateJavascript(script, null)
                }
            }
        }

        /** A tap landed in a text field on the PC: bring up the phone's keyboard. */
        @JavascriptInterface
        fun keyboard() {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                web.requestFocus()
                getSystemService(InputMethodManager::class.java).showSoftInput(web, 0)
            }
        }

        /** Speech to text by the phone's own recognizer, so this app needs no microphone permission. */
        @JavascriptInterface
        fun speak() {
            runOnUiThread {
                if (isDestroyed || listening) return@runOnUiThread
                val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Search YouTube")
                listening = true
                try {
                    speech.launch(ask)
                } catch (_: ActivityNotFoundException) {
                    listening = false
                    Toast.makeText(this@RemoteActivity, "No speech input on this phone. Use the keyboard's microphone.", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun keepAwake(on: Boolean) {
            runOnUiThread {
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        @JavascriptInterface
        fun close() {
            runOnUiThread { finish() }
        }
    }

    companion object {
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_PC_KEY = "pcKey"
        private const val EXTRA_CLOUD = "cloud"
        private const val EXTRA_PAD = "pad"

        fun intent(context: Context, host: String, port: Int, code: String, pcKey: String = "", cloud: String = "", pad: Boolean = false): Intent =
            Intent(context, RemoteActivity::class.java)
                .putExtra(EXTRA_HOST, host)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_CODE, code)
                .putExtra(EXTRA_PC_KEY, pcKey)
                .putExtra(EXTRA_CLOUD, cloud)
                .putExtra(EXTRA_PAD, pad)
    }
}
