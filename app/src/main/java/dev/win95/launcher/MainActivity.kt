package dev.win95.launcher

import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import dev.win95.launcher.saver.SaverKind
import dev.win95.launcher.ui.LauncherApp

/** Sent by the Quick Settings tile. */
const val ACTION_REMOTE = "dev.win95.launcher.REMOTE"

class MainActivity : ComponentActivity() {

    private val vm: LauncherViewModel by viewModels()

    // Android's own "Set as default Home app" dialog. If it was dismissed, or the system no longer
    // shows it (after "don't ask again"), fall back to the Home app list in Settings.
    private val homeRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!vm.isDefaultHome()) vm.openHomeSettings()
    }

    // Backing up and restoring the desktop layout: Android's own file picker.
    private val exportLayout = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { vm.layout.exportTo(it) }
    private val importLayout = registerForActivityResult(ActivityResultContracts.OpenDocument()) { vm.layout.importFrom(it) }

    // Add Files... in My Briefcase.
    private val addFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.files.addPicked(it) }

    private val pickSound = registerForActivityResult(ActivityResultContracts.OpenDocument()) { vm.soundPicked(it) }

    // Adding a widget: Android asks whether the launcher may show it.
    private val bindWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.pages.host.onBound(it.resultCode == RESULT_OK) }

    // A widget's own settings screen answers here: Android offers no newer way to open it.
    @Deprecated("needed for AppWidgetHost")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!vm.pages.host.onResult(requestCode, resultCode)) super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onStart() {
        super.onStart()
        vm.pages.host.listen(true)
    }

    override fun onStop() {
        vm.pages.host.listen(false)
        super.onStop()
    }

    // The screen saver: after the desktop has been left alone while charging.
    private val idle = Handler(Looper.getMainLooper())
    private val showSaver = object : Runnable {
        override fun run() {
            val charging = getSystemService(BatteryManager::class.java)?.isCharging == true
            if (charging && vm.saverKind != SaverKind.None && vm.screen == ScreenMode.Desktop) vm.saverShown = true
            else waitForIdle()
        }
    }

    private fun waitForIdle() {
        idle.removeCallbacks(showSaver)
        idle.postDelayed(showSaver, vm.saverWait * 60_000L)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        waitForIdle()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        Diag.d("MainActivity onCreate (process up ${Diag.uptime()})")
        super.onCreate(savedInstanceState)
        dev.win95.launcher.ui.IconRes.resources = resources

        // Draw behind the system bars: the wallpaper runs under the status bar and the
        // taskbar's grey runs under the nav bar.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        vm.requestHomeRole = ::requestHomeRole
        vm.layout.pickExport = { name -> exportLayout.launch(name) }
        // Any kind of file: many apps don't know .json. What is in it is checked anyway.
        vm.layout.pickImport = { importLayout.launch(arrayOf("*/*")) }
        vm.files.pickFiles = { addFiles.launch(arrayOf("*/*")) }
        vm.pickSound = { pickSound.launch(arrayOf("audio/*")) }
        vm.pages.host.activity = this
        vm.pages.host.askToBind = { bindWidget.launch(it) }
        setContent { LauncherApp(vm) }
        if (savedInstanceState == null && intent?.action == ACTION_REMOTE) vm.openRemote()
    }

    override fun onResume() {
        super.onResume()
        vm.checkDefaultHome()
        vm.update.checkForUpdate()
        vm.files.refreshFileAccess()
        vm.refreshLockScreen()
        vm.nudgeBridge()
        vm.refreshBadgeAccess()
        vm.checkStillPaired()
        waitForIdle()
    }

    override fun onPause() {
        vm.saveNotepad()
        idle.removeCallbacks(showSaver)
        vm.saverShown = false
        super.onPause()
    }

    override fun onDestroy() {
        Diag.d("MainActivity onDestroy (process up ${Diag.uptime()})")
        vm.requestHomeRole = null
        vm.layout.pickExport = null
        vm.layout.pickImport = null
        vm.files.pickFiles = null
        vm.pickSound = null
        vm.pages.host.activity = null
        vm.pages.host.askToBind = null
        idle.removeCallbacks(showSaver)
        super.onDestroy()
    }

    private fun requestHomeRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                homeRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                return
            }
        }
        vm.openHomeSettings()
    }

    /** Pressing Home while we're already on top lands here (launchMode = singleTask). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_REMOTE) vm.openRemote() else vm.onHomePressed()
    }
}
