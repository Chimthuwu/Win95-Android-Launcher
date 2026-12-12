package dev.win95.launcher.remote

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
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

    /** Goes up each time the page is (re)loaded, so a slow reply for an old page is dropped. */
    @Volatile private var generation = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        port = intent.getIntExtra(EXTRA_PORT, PcLink.PORT)
        code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        if (host.isEmpty()) return finish()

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
        if (host.isNotEmpty()) web.loadUrl(VIEWER)
    }

    override fun onStop() {
        // Leaving the screen ends the session: nothing keeps controlling the PC from the background.
        generation++
        if (host.isNotEmpty()) web.loadUrl("about:blank")
        super.onStop()
    }

    override fun onDestroy() {
        if (host.isNotEmpty()) web.destroy()
        super.onDestroy()
    }

    /** What the page sees as window.Win95Pc. Called on a WebView thread. */
    private inner class Bridge {
        @JavascriptInterface
        fun offer(sdp: String) {
            val mine = generation
            thread(name = "pc-offer") {
                val script = try {
                    "window.onAnswer(${JSONObject.quote(PcLink.offer(host, port, code, sdp))})"
                } catch (e: PcLink.Refused) {
                    "window.onFail(${JSONObject.quote(e.message)}, ${!e.retry})"
                } catch (e: Exception) {
                    val why = "Can't reach the PC. Check that it's on the same Wi-Fi and that remote control is switched on."
                    "window.onFail(${JSONObject.quote(why)}, false)"
                }
                runOnUiThread {
                    if (mine == generation && !isDestroyed) web.evaluateJavascript(script, null)
                }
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

        fun intent(context: Context, host: String, port: Int, code: String): Intent =
            Intent(context, RemoteActivity::class.java)
                .putExtra(EXTRA_HOST, host)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_CODE, code)
    }
}
