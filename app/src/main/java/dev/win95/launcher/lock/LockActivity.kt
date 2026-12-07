package dev.win95.launcher.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.text.BasicText
import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.IconRes
import dev.win95.launcher.ui.PixelIcon
import dev.win95.launcher.ui.W95
import dev.win95.launcher.ui.W95Button
import dev.win95.launcher.ui.W95Text
import dev.win95.launcher.ui.W95Window
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * The Windows 95 "Welcome to Windows" screen, shown over Android's lock screen when the phone wakes.
 * OK hands over to Android's own unlock (PIN, pattern, fingerprint...); it can't replace that.
 */
class LockActivity : ComponentActivity() {

    companion object {
        fun show(ctx: Context) {
            try {
                ctx.startActivity(
                    Intent(ctx, LockActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            } catch (e: Exception) {
                // Android refused (permission withdrawn): the normal lock screen shows instead.
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        IconRes.resources = resources
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        // Back does nothing here, as on a real logon screen.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })
        // The lock wallpaper as the window background: drawn from the first frame, before Compose,
        // and the same picture Android's lock screen shows underneath, so nothing flashes.
        val sky = LockWallpaper.cached(this)
        if (sky != null) {
            window.setBackgroundDrawable(android.graphics.drawable.BitmapDrawable(resources, sky).apply {
                gravity = android.view.Gravity.FILL
            })
        }
        setContent { LogonScreen(onSky = sky != null, onOk = ::unlock) }
    }

    override fun onResume() {
        super.onResume()
        // Already unlocked (e.g. by fingerprint on the way in, or no lock at all on a screen wake
        // that didn't lock): nothing to stand in front of.
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) finish()
    }

    private fun unlock() {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            finish()
            return
        }
        km.requestDismissKeyguard(this as Activity, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                finish()
            }
        })
    }
}

@Composable
private fun LogonScreen(onSky: Boolean, onOk: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val shadow = TextStyle(shadow = Shadow(Color.Black, Offset(3f, 3f), 0f))
    // On the sky picture, the window sits above its flag; on plain teal, in the middle.
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .then(if (onSky) Modifier else Modifier.background(Color(0xFF008080)))
    ) {
        val fullHeight = maxHeight
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(
            Modifier.fillMaxWidth().padding(top = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)),
                style = shadow.copy(color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Bold, fontFamily = W95.Font),
            )
            BasicText(
                DateFormat.getDateInstance(DateFormat.FULL).format(Date(now)),
                style = shadow.copy(color = Color.White, fontSize = 18.sp, fontFamily = W95.Font),
            )
        }

        W95Window(
            title = "Welcome to Windows",
            icon = Art.logonKey,
            active = true,
            onClose = onOk,
            onMinimize = {},
            onTitleDrag = {},
            modifier = (if (onSky) {
                Modifier.align(Alignment.TopCenter).padding(top = fullHeight * 0.22f)
            } else {
                Modifier.align(Alignment.Center)
            }).widthIn(max = 380.dp).fillMaxWidth(0.92f),
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
                PixelIcon(Art.logonKey, 48.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    W95Text("Welcome back.", size = 16.sp, bold = true)
                    Spacer(Modifier.height(6.dp))
                    W95Text("Press OK to log on to Windows.", maxLines = 4)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                W95Button(onClick = onOk, isDefault = true) { W95Text("OK") }
            }
        }

        // The sky picture already has the flag and "Windows 95".
        if (!onSky) Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(Art.flag, 28.dp)
            Spacer(Modifier.width(8.dp))
            BasicText("Windows 95", style = shadow.copy(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = W95.Font))
        }
        }
    }
}
