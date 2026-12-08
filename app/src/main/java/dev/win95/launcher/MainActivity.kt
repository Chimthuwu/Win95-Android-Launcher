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

class MainActivity : ComponentActivity() {

    private val vm: LauncherViewModel by viewModels()
    /** The PC's live view of this window, and its taps and typing (bridge/RemoteScreen). */
    private val remote = dev.win95.launcher.bridge.RemoteScreen(this)

    // Android's own "Set as default Home app" dialog. If it was dismissed, or the system no longer
    // shows it (after "don't ask again"), fall back to the Home app list in Settings.
    private val homeRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!vm.isDefaultHome()) vm.openHomeSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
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
        vm.remoteScreen = remote
        setContent { LauncherApp(vm) }
    }

    override fun onStart() {
        super.onStart()
        remote.visible = true
        vm.launcherVisible = true
    }

    override fun onStop() {
        remote.visible = false
        vm.launcherVisible = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        vm.checkDefaultHome()
        vm.update.checkForUpdate()
        vm.files.refreshFileAccess()
        vm.refreshLockScreen()
    }

    override fun onDestroy() {
        vm.requestHomeRole = null
        if (vm.remoteScreen === remote) vm.remoteScreen = null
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
        vm.onHomePressed()
    }
}
