package dev.win95.launcher.saver

import android.content.Context
import android.service.dreams.DreamService

const val KEY_SAVER_KIND = "saver_kind"

fun savedSaver(context: Context): SaverKind {
    val name = context.getSharedPreferences("win95", Context.MODE_PRIVATE).getString(KEY_SAVER_KIND, null)
    return SaverKind.entries.firstOrNull { it.name == name } ?: SaverKind.Windows
}

/**
 * The same savers for Android's own "Screen saver" setting, which runs them over everything while
 * the phone charges. (Not every phone still offers that setting.)
 */
class SaverDream : DreamService() {
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        setContentView(SaverView(this, savedSaver(this).takeIf { it != SaverKind.None } ?: SaverKind.Windows))
    }
}
