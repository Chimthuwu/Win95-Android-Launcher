package dev.win95.launcher.widgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.win95.launcher.Diag

private const val HOST_ID = 0x0951
private const val REQUEST_CONFIGURE = 9501

/**
 * Android's side of widgets. Adding one takes up to two screens of Android's own: permission to show
 * widgets (asked once), and the widget's own settings, if it has any.
 */
class WidgetHost(context: Context) {
    private val app = context.applicationContext
    val host = AppWidgetHost(app, HOST_ID)
    val manager: AppWidgetManager = AppWidgetManager.getInstance(app)

    /** Set by MainActivity while it exists. */
    var activity: Activity? = null
    var askToBind: ((Intent) -> Unit)? = null

    private var adding: Pair<Int, AppWidgetProviderInfo>? = null
    private var ready: ((Int, AppWidgetProviderInfo) -> Unit)? = null

    fun providers(): List<AppWidgetProviderInfo> = try {
        manager.installedProviders
    } catch (e: Exception) {
        Diag.w("widgets not listed", e)
        emptyList()
    }

    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)

    /** Makes a widget of [provider]; [done] is told once it is allowed and set up. */
    fun add(provider: AppWidgetProviderInfo, done: (Int, AppWidgetProviderInfo) -> Unit) {
        cancel() // an earlier one that never came back
        val id = host.allocateAppWidgetId()
        adding = id to provider
        ready = done
        if (manager.bindAppWidgetIdIfAllowed(id, provider.profile, provider.provider, null)) {
            configure()
        } else {
            val ask = askToBind ?: return cancel()
            ask(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, provider.profile)
            )
        }
    }

    fun onBound(ok: Boolean) = if (ok) configure() else cancel()

    private fun configure() {
        val (id, provider) = adding ?: return
        val optional = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            provider.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        val screen = activity
        if (provider.configure == null || optional || screen == null) return finish()
        try {
            host.startAppWidgetConfigureActivityForResult(screen, id, 0, REQUEST_CONFIGURE, null)
        } catch (e: Exception) {
            Diag.w("widget settings not opened", e)
            finish()
        }
    }

    /** True if the result was ours. */
    fun onResult(request: Int, result: Int): Boolean {
        if (request != REQUEST_CONFIGURE) return false
        if (result == Activity.RESULT_OK) finish() else cancel()
        return true
    }

    private fun finish() {
        val (id, provider) = adding ?: return
        val done = ready
        adding = null
        ready = null
        done?.invoke(id, provider)
    }

    private fun cancel() {
        adding?.let { remove(it.first) }
        adding = null
        ready = null
    }

    fun remove(id: Int) = host.deleteAppWidgetId(id)

    fun listen(on: Boolean) {
        try {
            if (on) host.startListening() else host.stopListening()
        } catch (e: Exception) {
            Diag.w("widgets not listening", e)
        }
    }
}
