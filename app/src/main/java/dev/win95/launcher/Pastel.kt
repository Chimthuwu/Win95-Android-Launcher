package dev.win95.launcher

import android.content.Context
import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.PixelArt
import dev.win95.launcher.ui.ResArt

/** The pastel icon set, converted from Icons/Pastel/ by tools/icons.py. */
object PastelArt {
    val p3dGraphicsFile = ResArt(R.drawable.w95_pastel_3d_graphics_file)
    val p3dGraphicsProgram = ResArt(R.drawable.w95_pastel_3d_graphics_program)
    val pAseprite = ResArt(R.drawable.w95_pastel_aseprite)
    val pAsepriteFile = ResArt(R.drawable.w95_pastel_aseprite_file)
    val pAudioEditor = ResArt(R.drawable.w95_pastel_audio_editor)
    val pAudioFile = ResArt(R.drawable.w95_pastel_audio_file)
    val pAudioMusicFile = ResArt(R.drawable.w95_pastel_audio_music_file)
    val pBriefcase = ResArt(R.drawable.w95_pastel_briefcase)
    val pCalculator = ResArt(R.drawable.w95_pastel_calculator)
    val pCalendar = ResArt(R.drawable.w95_pastel_calendar)
    val pCamera = ResArt(R.drawable.w95_pastel_camera)
    val pCdDrive = ResArt(R.drawable.w95_pastel_cd_drive)
    val pChrome = ResArt(R.drawable.w95_pastel_chrome)
    val pClock = ResArt(R.drawable.w95_pastel_clock)
    val pContactBook = ResArt(R.drawable.w95_pastel_contact_book)
    val pDiscord = ResArt(R.drawable.w95_pastel_discord)
    val pDrive = ResArt(R.drawable.w95_pastel_drive)
    val pFirefox = ResArt(R.drawable.w95_pastel_firefox)
    val pFlopDrive = ResArt(R.drawable.w95_pastel_flop_drive)
    val pFolderClosed = ResArt(R.drawable.w95_pastel_folder_closed)
    val pFolderDark = ResArt(R.drawable.w95_pastel_folder_dark)
    val pFolderOpen = ResArt(R.drawable.w95_pastel_folder_open)
    val pGames = ResArt(R.drawable.w95_pastel_games)
    val pGithub = ResArt(R.drawable.w95_pastel_github)
    val pImageEditor = ResArt(R.drawable.w95_pastel_image_editor)
    val pImageFile = ResArt(R.drawable.w95_pastel_image_file)
    val pMail = ResArt(R.drawable.w95_pastel_mail)
    val pMicrophone = ResArt(R.drawable.w95_pastel_microphone)
    val pMinecraft = ResArt(R.drawable.w95_pastel_minecraft)
    val pMovies = ResArt(R.drawable.w95_pastel_movies)
    val pMusic = ResArt(R.drawable.w95_pastel_music)
    val pNews = ResArt(R.drawable.w95_pastel_news)
    val pNotepad = ResArt(R.drawable.w95_pastel_notepad)
    val pPaint = ResArt(R.drawable.w95_pastel_paint)
    val pPaintAlt = ResArt(R.drawable.w95_pastel_paint_alt)
    val pParsec = ResArt(R.drawable.w95_pastel_parsec)
    val pPasswordManager = ResArt(R.drawable.w95_pastel_password_manager)
    val pPhone = ResArt(R.drawable.w95_pastel_phone)
    val pPrinter = ResArt(R.drawable.w95_pastel_printer)
    val pProgram = ResArt(R.drawable.w95_pastel_program)
    val pRecycleBin = ResArt(R.drawable.w95_pastel_recycle_bin)
    val pRecycleBinEmpty = ResArt(R.drawable.w95_pastel_recycle_bin_empty)
    val pRecycleBinFull = ResArt(R.drawable.w95_pastel_recycle_bin_full)
    val pRichTextFile = ResArt(R.drawable.w95_pastel_rich_text_file)
    val pScriptFile = ResArt(R.drawable.w95_pastel_script_file)
    val pSearch = ResArt(R.drawable.w95_pastel_search)
    val pSlack = ResArt(R.drawable.w95_pastel_slack)
    val pSounds = ResArt(R.drawable.w95_pastel_sounds)
    val pSpreadsheetFile = ResArt(R.drawable.w95_pastel_spreadsheet_file)
    val pSpreadsheetProgram = ResArt(R.drawable.w95_pastel_spreadsheet_program)
    val pStardewValley = ResArt(R.drawable.w95_pastel_stardew_valley)
    val pSteam = ResArt(R.drawable.w95_pastel_steam)
    val pStickyNote = ResArt(R.drawable.w95_pastel_sticky_note)
    val pTextEditor = ResArt(R.drawable.w95_pastel_text_editor)
    val pTextFile = ResArt(R.drawable.w95_pastel_text_file)
    val pTextFile2 = ResArt(R.drawable.w95_pastel_text_file_2)
    val pThisComputer = ResArt(R.drawable.w95_pastel_this_computer)
    val pTools = ResArt(R.drawable.w95_pastel_tools)
    val pVideoEditor = ResArt(R.drawable.w95_pastel_video_editor)
    val pVideoFile = ResArt(R.drawable.w95_pastel_video_file)
    val pVideoMovieEditor = ResArt(R.drawable.w95_pastel_video_movie_editor)
    val pVlc = ResArt(R.drawable.w95_pastel_vlc)
    val pWebpageFile = ResArt(R.drawable.w95_pastel_webpage_file)
    val pWorkspace = ResArt(R.drawable.w95_pastel_workspace)
    val pWorld = ResArt(R.drawable.w95_pastel_world)

    /** Every one of them, for a folder's Change Icon... list. */
    val all: List<Pair<String, PixelArt>> by lazy {
        listOf(
            "pastel_3d_graphics_file" to p3dGraphicsFile,
            "pastel_3d_graphics_program" to p3dGraphicsProgram,
            "pastel_aseprite" to pAseprite,
            "pastel_aseprite_file" to pAsepriteFile,
            "pastel_audio_editor" to pAudioEditor,
            "pastel_audio_file" to pAudioFile,
            "pastel_audio_music_file" to pAudioMusicFile,
            "pastel_briefcase" to pBriefcase,
            "pastel_calculator" to pCalculator,
            "pastel_calendar" to pCalendar,
            "pastel_camera" to pCamera,
            "pastel_cd_drive" to pCdDrive,
            "pastel_chrome" to pChrome,
            "pastel_clock" to pClock,
            "pastel_contact_book" to pContactBook,
            "pastel_discord" to pDiscord,
            "pastel_drive" to pDrive,
            "pastel_firefox" to pFirefox,
            "pastel_flop_drive" to pFlopDrive,
            "pastel_folder_closed" to pFolderClosed,
            "pastel_folder_dark" to pFolderDark,
            "pastel_folder_open" to pFolderOpen,
            "pastel_games" to pGames,
            "pastel_github" to pGithub,
            "pastel_image_editor" to pImageEditor,
            "pastel_image_file" to pImageFile,
            "pastel_mail" to pMail,
            "pastel_microphone" to pMicrophone,
            "pastel_minecraft" to pMinecraft,
            "pastel_movies" to pMovies,
            "pastel_music" to pMusic,
            "pastel_news" to pNews,
            "pastel_notepad" to pNotepad,
            "pastel_paint" to pPaint,
            "pastel_paint_alt" to pPaintAlt,
            "pastel_parsec" to pParsec,
            "pastel_password_manager" to pPasswordManager,
            "pastel_phone" to pPhone,
            "pastel_printer" to pPrinter,
            "pastel_program" to pProgram,
            "pastel_recycle_bin" to pRecycleBin,
            "pastel_recycle_bin_empty" to pRecycleBinEmpty,
            "pastel_recycle_bin_full" to pRecycleBinFull,
            "pastel_rich_text_file" to pRichTextFile,
            "pastel_script_file" to pScriptFile,
            "pastel_search" to pSearch,
            "pastel_slack" to pSlack,
            "pastel_sounds" to pSounds,
            "pastel_spreadsheet_file" to pSpreadsheetFile,
            "pastel_spreadsheet_program" to pSpreadsheetProgram,
            "pastel_stardew_valley" to pStardewValley,
            "pastel_steam" to pSteam,
            "pastel_sticky_note" to pStickyNote,
            "pastel_text_editor" to pTextEditor,
            "pastel_text_file" to pTextFile,
            "pastel_text_file_2" to pTextFile2,
            "pastel_this_computer" to pThisComputer,
            "pastel_tools" to pTools,
            "pastel_video_editor" to pVideoEditor,
            "pastel_video_file" to pVideoFile,
            "pastel_video_movie_editor" to pVideoMovieEditor,
            "pastel_vlc" to pVlc,
            "pastel_webpage_file" to pWebpageFile,
            "pastel_workspace" to pWorkspace,
            "pastel_world" to pWorld,
        )
    }
}

/** Apps that have a pastel icon (package -> art), used by the "Pastel" icon style. */
fun appPastelOverrides(ctx: Context): Map<String, PixelArt> {
    val map = HashMap<String, PixelArt>()
    // Wherever a Windows 95 stand-in has a pastel twin, the same apps (default phone, camera...) get it.
    val twins = mapOf(
        Art.appPhone to PastelArt.pPhone, Art.appCamera to PastelArt.pCamera, Art.appGmail to PastelArt.pMail,
        Art.appSoundcloud to PastelArt.pMusic, Art.appSpotify to PastelArt.pMusic, Art.appBrowser to PastelArt.pWorld,
        Art.appBrave to PastelArt.pWorld, Art.appCalculator to PastelArt.pCalculator, Art.appCalendar to PastelArt.pCalendar,
        Art.appClock to PastelArt.pClock, Art.appContacts to PastelArt.pContactBook, Art.appFind to PastelArt.pSearch,
        Art.appNotes to PastelArt.pStickyNote, Art.appSettings to PastelArt.pTools, Art.appRecorder to PastelArt.pMicrophone,
        Art.appGallery to PastelArt.pImageFile, Art.folder to PastelArt.pFolderClosed,
    )
    appIconOverrides(ctx).forEach { (pkg, art) -> twins[art]?.let { map[pkg] = it } }
    fun put(art: PixelArt, vararg pkgs: String) = pkgs.forEach { map[it] = art }
    put(PastelArt.pChrome, "com.android.chrome")
    put(PastelArt.pFirefox, "org.mozilla.firefox")
    put(PastelArt.pDiscord, "com.discord")
    put(PastelArt.pGithub, "com.github.android")
    put(PastelArt.pSlack, "com.Slack")
    put(PastelArt.pVlc, "org.videolan.vlc")
    put(PastelArt.pSteam, "com.valvesoftware.android.steam.community")
    put(PastelArt.pMinecraft, "com.mojang.minecraftpe")
    put(PastelArt.pStardewValley, "com.chucklefish.stardewvalley")
    put(PastelArt.pParsec, "tv.parsec.client")
    put(PastelArt.pPasswordManager, "com.x8bit.bitwarden", "com.onepassword.android")
    put(PastelArt.pDrive, "com.google.android.apps.docs")
    put(PastelArt.pTextEditor, "com.google.android.apps.docs.editors.docs")
    put(PastelArt.pSpreadsheetProgram, "com.google.android.apps.docs.editors.sheets")
    put(PastelArt.pWorld, "com.google.android.apps.maps")
    put(PastelArt.pNews, "com.google.android.apps.magazines")
    put(PastelArt.pGames, "com.google.android.play.games")
    put(PastelArt.pMovies, "com.google.android.youtube", "com.netflix.mediaclient")
    return map
}
