package dev.win95.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Self-update: downloads the APK from the website and hands it to Android's PackageInstaller.
 *
 * The first update asks the user to confirm (and to allow "Install unknown apps" for the launcher).
 * From then on the launcher is the app's "installer of record", so on Android 12+ later updates
 * install without any prompt.
 */
object Updater {
    private const val ACTION = "dev.win95.launcher.INSTALL_STATUS"

    /** Told about failures, so the launcher can show a message box. */
    @Volatile
    var onError: ((String) -> Unit)? = null

    /** May the launcher install APKs at all? ("Install unknown apps" for this app.) */
    fun allowed(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** True when an update can go in without asking: we installed the current copy ourselves. */
    fun canInstallSilently(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !allowed(ctx)) return false
        return try {
            ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName == ctx.packageName
        } catch (e: Exception) {
            false
        }
    }

    /** One update at a time in the whole app, also when the launcher's screen has been recreated. */
    private val one = OneUpdate()

    /**
     * Blocking: downloads the newest APK from [site], checks it and hands it to Android's installer.
     * False if another update is being done already. [progress]: what it is doing, with the bytes that
     * are in and those there will be. [commit] is asked right before installing: false stops it.
     */
    fun update(
        ctx: Context, site: String, cancelled: () -> Boolean,
        progress: (TransferPhase, Long, Long) -> Unit, commit: () -> Boolean,
    ): Boolean {
        val dir = File(ctx.cacheDir, "updates")
        return one.run(
            cancelled,
            download = {
                // Nobody else is using these: leftovers of a run that was killed, and of older versions.
                dir.deleteRecursively()
                File(ctx.cacheDir, "update.apk").delete()
                val http = UpdateDownload()
                // Asked again right before downloading, so the two belong together.
                val info = http.info("$site/version.json")
                if (info.versionCode <= BuildConfig.VERSION_CODE) throw UpdateDownload.Refused("There is no newer version.")
                http.apk("$site/win95-launcher.apk", info, dir, cancelled) { progress(TransferPhase.Transferring, it, info.size) } to info
            },
            check = { (apk, info) ->
                progress(TransferPhase.Verifying, info.size, info.size)
                check(ctx, apk, info)
            },
            install = { (apk, _) ->
                if (!commit()) throw UpdateDownload.Refused("The download was stopped.")
                install(ctx, apk)
            },
            cleanUp = { dir.deleteRecursively() }, // the installer has its own copy by now
        )
    }

    private fun check(ctx: Context, apk: File, info: UpdateInfo) {
        val pm = ctx.packageManager
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        fun read(flags: Int): Pair<PackageInfo?, PackageInfo> =
            pm.getPackageArchiveInfo(apk.path, flags) to pm.getPackageInfo(ctx.packageName, flags)

        var (new, installed) = read(if (modern) PackageManager.GET_SIGNING_CERTIFICATES else legacySignatures)
        // Some versions of Android 9 and later leave the certificates of a file out: ask the old way, for both.
        if (modern && new != null && new.signingInfo == null) {
            val old = read(legacySignatures)
            new = old.first
            installed = old.second
        }
        if (new == null) throw UpdateDownload.Refused("The downloaded file is damaged. Try again.")
        UpdateDownload.problem(facts(new), facts(installed), info)?.let { throw UpdateDownload.Refused(it) }
    }

    @Suppress("DEPRECATION")
    private val legacySignatures = PackageManager.GET_SIGNATURES

    private fun facts(p: PackageInfo): ApkFacts {
        fun prints(list: Array<out android.content.pm.Signature>?) = list.orEmpty().mapTo(HashSet()) { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.signingInfo?.let { s ->
                val signers = prints(s.apkContentsSigners)
                val history = if (s.hasMultipleSigners()) signers else signers + prints(s.signingCertificateHistory)
                return ApkFacts(p.packageName, p.longVersionCode, signers, history)
            }
        }
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p.longVersionCode else p.versionCode.toLong()
        @Suppress("DEPRECATION")
        return ApkFacts(p.packageName, code, prints(p.signatures))
    }

    /** Blocking: writes [apk] into an install session and commits it. Android takes it from there. */
    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session -> fill(ctx, session, id, apk) }
        } catch (e: Exception) {
            // Half-filled sessions would stay on the phone.
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun fill(ctx: Context, session: PackageInstaller.Session, id: Int, apk: File) {
        session.openWrite("base.apk", 0, apk.length()).use { out ->
            apk.inputStream().use { it.copyTo(out) }
            session.fsync(out)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val status = PendingIntent.getBroadcast(
            ctx, id, Intent(ctx, InstallReceiver::class.java).setAction(ACTION), flags,
        )
        session.commit(status.intentSender)
    }
}

/** Gets the install session's result: shows Android's confirmation when needed, reports failures. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // we're replaced and restarted
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit // the user pressed Cancel
            else -> {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error $status"
                Updater.onError?.invoke(why)
            }
        }
    }
}
