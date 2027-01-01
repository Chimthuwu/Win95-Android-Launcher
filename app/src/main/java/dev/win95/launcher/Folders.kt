package dev.win95.launcher

import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.PixelArt
import dev.win95.launcher.ui.ResArt

/** Desktop folders use ids "folder:<random>"; they sit in desktop slots like any shortcut. */
const val FOLDER_PREFIX = "folder:"

fun isFolderId(id: String): Boolean = id.startsWith(FOLDER_PREFIX)

/**
 * A folder on the desktop holding app shortcuts, e.g. "Games". [items] are app ids in the order
 * they were added. [icon] is a key of [FOLDER_ICONS]; a picture set from the PC (config icons)
 * wins over it.
 */
data class DesktopFolder(
    val id: String,
    val name: String,
    val items: List<String> = emptyList(),
    val icon: String = DEFAULT_FOLDER_ICON,
)

const val DEFAULT_FOLDER_ICON = "folder"

/** The icons Change Icon... offers for a folder, in the order shown. */
val FOLDER_ICONS: List<Pair<String, PixelArt>> by lazy {
    listOf(
        "folder" to Art.folder,
        "open" to ResArt(R.drawable.w95_folder_open),
        "programs" to ResArt(R.drawable.w95_folder_programs),
        "docs" to Art.doc,
        "books" to ResArt(R.drawable.w95_folder_books),
        "tools" to ResArt(R.drawable.w95_folder_tools),
        "dialup" to ResArt(R.drawable.w95_folder_dialup),
        "web" to ResArt(R.drawable.w95_folder_web),
        "fonts" to ResArt(R.drawable.w95_folder_fonts),
        "printers" to ResArt(R.drawable.w95_folder_printers),
        "games" to ResArt(R.drawable.w95_folder_games),
        "movies" to ResArt(R.drawable.w95_folder_movies),
        "music" to ResArt(R.drawable.w95_folder_music),
        "pictures" to Art.appGallery,
        "camera" to Art.appCamera,
        "mail" to Art.appMessages,
        "internet" to Art.appBrowser,
        "briefcase" to ResArt(R.drawable.w95_folder_briefcase),
        "book" to ResArt(R.drawable.w95_folder_book),
        "notes" to Art.appNotes,
        "money" to Art.appWallet,
        "health" to Art.appHealth,
        "home" to Art.appSmartthings,
        "settings" to Art.appSettings,
        "computer" to Art.computer,
        "network" to Art.network,
        "store" to Art.appStore,
        "find" to Art.find,
    ) + PastelArt.all
}

fun folderArt(key: String): PixelArt = FOLDER_ICONS.firstOrNull { it.first == key }?.second ?: Art.folder

/** "New Folder", or "New Folder (2)" and so on if that name is taken, like Windows does it. */
fun newFolderName(taken: Collection<String>): String {
    val lower = taken.map { it.lowercase() }.toSet()
    if ("new folder" !in lower) return "New Folder"
    var n = 2
    while ("new folder ($n)" in lower) n++
    return "New Folder ($n)"
}
