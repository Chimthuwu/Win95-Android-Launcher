package dev.win95.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Windows Update: checks the website for a newer APK and installs it over this one (see Updater).
 * Split from LauncherViewModel: the UI reaches it as vm.update.
 */
class WindowsUpdate(private val vm: LauncherViewModel, private val ctx: Context) {

    // What these need from the rest of the launcher.
    private val viewModelScope get() = vm.viewModelScope
    private val windows get() = vm.windows
    private fun closeMenus() = vm.closeMenus()
    private fun openWindow(kind: WinKind) = vm.openWindow(kind)
    private fun message(caption: String, text: String, icon: MsgIcon = MsgIcon.Info) = vm.message(caption, text, icon)
    private fun start(intent: Intent, name: String): Boolean = vm.start(intent, name)

    // ------------------------------------------------------------------ updates

    /** Build number of the newest APK on the website, once we've seen one newer than ours. */
    var latestVersionCode by mutableStateOf(0)
        private set
    /** null: idle; 0..100: downloading; 101: handing it to Android's installer. */
    var updateProgress by mutableStateOf<Int?>(null)
        private set
    private var lastUpdateCheck = 0L
    /** A version the user said "Later" to: not offered again, only newer ones. */
    private var declinedVersionCode = 0
    /** A version whose automatic update failed: said once, though it is tried again later. */
    private var failedVersionCode = 0
    /** The user went to allow "Install unknown apps"; carry on when they come back. */
    private var installAfterPermission = false

    /**
     * Each time the launcher comes to the front, at most every 5 minutes: is there a newer APK on the
     * website? If the launcher installed the current copy itself, the update goes in silently;
     * otherwise the Windows Update box asks. [manual]: from Start > Settings > Windows Update...
     */
    fun checkForUpdate(manual: Boolean = false) {
        if (installAfterPermission && Updater.allowed(ctx)) {
            installAfterPermission = false
            installUpdate()
            return
        }
        if (!manual && BuildConfig.VERSION_NAME.endsWith("-dev")) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastUpdateCheck < 5 * 60 * 1000L) return
        lastUpdateCheck = now
        if (manual) closeMenus()
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) {
                try {
                    UpdateDownload().info("$SITE_URL/version.json").versionCode
                } catch (e: Exception) {
                    -1
                }
            }
            when {
                latest > BuildConfig.VERSION_CODE && (manual || latest > declinedVersionCode) -> {
                    latestVersionCode = latest
                    if (!manual && updateProgress == null && Updater.canInstallSilently(ctx)) {
                        installUpdate(silent = true)
                    } else if (windows.none { it.kind == WinKind.Update }) {
                        openWindow(WinKind.Update)
                    }
                }
                !manual -> Unit
                latest < 0 -> message("Windows Update", "Could not reach the update server.\n\nCheck your connection and try again.", MsgIcon.Warning)
                else -> message("Windows Update", "You have the latest version of Win95 Launcher (${BuildConfig.VERSION_NAME}).", MsgIcon.Info)
            }
        }
    }

    fun declineUpdate() {
        declinedVersionCode = latestVersionCode
        windows.removeAll { it.kind == WinKind.Update }
    }

    /** Downloads the new APK and installs it over this one. The desktop and settings are kept. */
    fun installUpdate(silent: Boolean = false) {
        if (updateProgress != null) return
        if (!Updater.allowed(ctx)) {
            // Android needs "Install unknown apps" for the launcher once; checkForUpdate resumes after.
            installAfterPermission = true
            start(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)),
                "Windows Update",
            )
            return
        }
        Updater.onError = { why ->
            viewModelScope.launch {
                updateProgress = null
                message("Windows Update", "The update could not be installed.\n\n$why", MsgIcon.Error)
            }
        }
        updateProgress = 0
        viewModelScope.launch {
            try {
                val job = coroutineContext[Job]
                val done = withContext(Dispatchers.IO) {
                    Updater.update(ctx, SITE_URL, cancelled = { job?.isActive == false }) { pct ->
                        viewModelScope.launch { if (updateProgress != null) updateProgress = pct }
                    }
                }
                if (!done && !silent) message("Windows Update", "An update is already being installed.", MsgIcon.Info)
                if (done && !silent) windows.removeAll { it.kind == WinKind.Update }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.w("update to $latestVersionCode failed", e)
                val why = if (e is UpdateDownload.Refused) e.message else
                    if (e is IOException) "The connection was lost. Check it and try again." else "Android's installer didn't accept it."
                if (!silent || failedVersionCode != latestVersionCode) {
                    message("Windows Update", "The update was not installed. This version keeps working.\n\n$why", MsgIcon.Error)
                }
                failedVersionCode = latestVersionCode
            } finally {
                updateProgress = null
            }
        }
    }
}
