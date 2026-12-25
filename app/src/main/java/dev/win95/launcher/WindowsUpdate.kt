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
    private val log get() = vm.copying.log
    private val running get() = log[Transfers.UPDATE]?.active == true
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
                    if (running) {
                        if (manual) vm.copying.show(Transfers.UPDATE)
                    } else if (!manual && Updater.canInstallSilently(ctx)) {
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

    /**
     * Downloads the new APK and hands it to Android to install over this one. The desktop and settings
     * are kept. Asked for, it shows its Copying... window; a [silent] one can be found under Windows Update.
     */
    fun installUpdate(silent: Boolean = false) {
        if (running) return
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
                message("Windows Update", "The update could not be installed.\n\n$why", MsgIcon.Error)
            }
        }
        val id = Transfers.UPDATE
        log.begin(Transfer(id, TransferKind.App, name = "Win95 Launcher 0.1.$latestVersionCode", canCancel = true))
        vm.copying.refresh()
        if (!silent) {
            windows.removeAll { it.kind == WinKind.Update }
            vm.copying.show(id)
        }
        viewModelScope.launch {
            try {
                val job = coroutineContext[Job]
                val done = withContext(Dispatchers.IO) {
                    Updater.update(
                        ctx, SITE_URL,
                        cancelled = { job?.isActive == false || log[id]?.cancelling == true },
                        progress = { phase, bytes, total -> log.update(id) { it.copy(phase = phase, bytes = bytes, totalBytes = total, totalFiles = 1) } },
                        commit = { log.pointOfNoReturn(id) },
                    )
                }
                // Not "installed": that is up to Android, which may ask first, and restarts us after.
                if (done) log.finish(id, TransferPhase.Done, "The update was downloaded and checked.\n\nAndroid installs it now, and may ask you first. The launcher restarts when that is done.")
                else log.finish(id, TransferPhase.Failed, "An update is already being installed.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (log[id]?.cancelling == true) {
                    log.finish(id, TransferPhase.Cancelled, "The update was cancelled. This version keeps working.")
                    return@launch
                }
                Diag.w("update to $latestVersionCode failed", e)
                val why = if (e is UpdateDownload.Refused) e.message else
                    if (e is IOException) "The connection was lost. Check it and try again." else "Android's installer didn't accept it."
                val text = "The update was not installed. This version keeps working.\n\n$why"
                log.finish(id, TransferPhase.Failed, text)
                // Its window says it, if that is open.
                if (windows.none { it.kind == WinKind.Copying(id) } && (!silent || failedVersionCode != latestVersionCode)) {
                    message("Windows Update", text, MsgIcon.Error)
                }
                failedVersionCode = latestVersionCode
            }
        }
    }
}
