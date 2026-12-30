package dev.win95.launcher

import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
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
    }

    override fun onPause() {
        vm.saveNotepad()
        super.onPause()
    }

    override fun onDestroy() {
        Diag.d("MainActivity onDestroy (process up ${Diag.uptime()})")
        vm.requestHomeRole = null
        vm.layout.pickExport = null
        vm.layout.pickImport = null
        vm.files.pickFiles = null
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
