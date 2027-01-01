"""Converts the chosen original Windows 95 .ico files into PNGs the app bundles.

Run from the repo root:  python tools/icons.py [--sheet out.png]
Each icon's 32x32 frame with the most colours is used (falling back to the largest frame),
written to app/src/main/res/drawable-nodpi/w95_<name>.png. Edit MAP to change an icon.
"""
import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
CAT = ROOT / "Icons" / "Sort by Category [Without duplicates]"
RND = ROOT / "Icons" / "Random"
OUT = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"

MAP = {
    "flag": CAT / "Windows" / "Windows logo (without text).ico",
    "computer": CAT / "Computers" / "My Computer.ico",
    "shutdown": CAT / "Computers" / "Turn Off Computer (full).ico",
    "bin": CAT / "Recycle Bins" / "Empty Recycle Bin.ico",
    "bin_full": CAT / "Recycle Bins" / "Recycle Bin with paper.ico",
    "folder": CAT / "Folders" / "Folder.ico",
    "doc": CAT / "Folders" / "Documents Folder.ico",
    "control_panel": CAT / "Folders" / "Controls Folder.ico",
    "find": CAT / "Computers" / "Search on computer.ico",
    "run": RND / "RUNNER.ICO",
    "programs": CAT / "Programs" / "Programs.ico",
    "dos": CAT / "Windows" / "MS-DOS logo.ico",
    "floppy": CAT / "Drives" / "Deskette Drive.ico",
    "drive": CAT / "Drives" / "Drive.ico",
    "network": CAT / "Network" / "Network Neighborhood (16x16px & 32x32px).ico",
    "help": CAT / "Dialog icons" / "Question.ico",
    "info": CAT / "Dialog icons" / "Info.ico",
    "error": CAT / "Dialog icons" / "Cross.ico",
    "warning": CAT / "Dialog icons" / "Warning.ico",
    # Replacements for the icons of common Android apps (see appIconOverrides in Data.kt)
    "app_phone": RND / "PHONE5.ICO",
    "app_messages": RND / "MAIL7.ICO",
    "app_gmail": RND / "MAIL10.ICO",
    "app_camera": RND / "CAMERA1.ICO",
    "app_store": RND / "BAG.ICO",
    "app_soundcloud": RND / "MUSIC8.ICO",
    "app_spotify": RND / "MUSIC11.ICO",
    "app_gallery": RND / "FRAME.ICO",
    "app_brave": ROOT / "Icons" / "Internet-explorer-brave.png",
    "logon_key": CAT / "Locks & Keys" / "Windows Key (32x32).ico",
    # Common phone apps (Samsung and Google)
    "app_browser": CAT / "Earths" / "Earth (16 colors).ico",
    "app_calculator": RND / "CALC2.ICO",
    "app_calendar": RND / "CALEND.ICO",
    "app_clock": CAT / "Clocks" / "Alarm (1 of 8).ico",
    "app_contacts": RND / "CARDFILE.ICO",
    "app_find": CAT / "Earths" / "Search on Earth.ico",
    "app_health": RND / "HEART1.ICO",
    "app_members": CAT / "People" / "People.ico",
    "app_notes": RND / "NOTEPAD.ICO",
    "app_settings": CAT / "Settings" / "Settings.ico",
    "app_smartswitch": RND / "COPY1.ICO",
    "app_smartthings": RND / "HOUSE1.ICO",
    "app_recorder": RND / "TAPE1.ICO",
    "app_wallet": CAT / "Credit Cards" / "Visa.ico",
    # Icons a desktop folder can wear (Change Icon...; FOLDER_ICONS in Folders.kt)
    "folder_open": CAT / "Folders" / "Opened Folder.ico",
    "folder_programs": CAT / "Folders" / "Program Folder (16x16px & 32x32px).ico",
    "folder_books": CAT / "Folders" / "Books folder.ico",
    "folder_tools": CAT / "Folders" / "Controls Folder.ico",
    "folder_dialup": CAT / "Folders" / "Dial-Up Folder.ico",
    "folder_web": CAT / "Folders" / "Web-documents folder.ico",
    "folder_fonts": CAT / "Folders" / "Folt Folder.ico",
    "folder_printers": CAT / "Folders" / "Printers folder.ico",
    "folder_games": CAT / "Joys" / "Joy.ico",
    "folder_movies": CAT / "Media" / "Movie Frame (3-2-1).ico",
    "folder_music": CAT / "Discs" / "Music Disc.ico",
    "folder_briefcase": CAT / "Briefcases" / "Briefcase.ico",
    "folder_book": CAT / "Books" / "Book.ico",
    # My Computer's Remote PC, and the games
    "remote_pc": RND / "NETWORK2.ICO",
    "mine": RND / "MINE2.ICO",
    "cards": RND / "CARDS.ICO",
    # File types in Explorer
    "file_image": CAT / "Sheets" / "Color triangle sheet (white).ico",
    "file_video": CAT / "Sheets" / "Movie sheet.ico",
    "file_audio": CAT / "Sheets" / "Music sheet (black).ico",
    "file_text": CAT / "Notepads & Writing" / "Notepad document.ico",
    "file_zip": RND / "3DZIP.ICO",
    "file_apk": CAT / "Programs" / "Installation program.ico",
    "file_blank": CAT / "Sheets" / "Blank sheet.ico",
}

# The pastel set (Icons/Pastel/): the "Pastel" icon style and extra folder icons.
MAP.update({f"pastel_{p.stem}": p for p in sorted((ROOT / "Icons" / "Pastel").glob("*.png"))})


def best_frame(path: Path) -> Image.Image:
    if path.suffix.lower() == ".png":
        # An upscaled pixel icon: pad to a square, then sample it back down to 32x32.
        img = Image.open(path).convert("RGBA")
        side = max(img.size)
        square = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        square.paste(img, ((side - img.width) // 2, (side - img.height) // 2))
        return square.resize((32, 32), Image.NEAREST)
    ico = Image.open(path)
    sizes = sorted(ico.info.get("sizes", {ico.size}), key=lambda s: (s != (32, 32), -s[0]))
    ico.size = sizes[0]
    img = ico.convert("RGBA")
    if img.size != (32, 32):
        img = img.resize((32, 32), Image.NEAREST)
    return img


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    imgs = []
    for name, src in MAP.items():
        img = best_frame(src)
        img.save(OUT / f"w95_{name}.png")
        imgs.append(img)
        print(f"w95_{name}.png  <-  {src.relative_to(ROOT)}")
    if "--sheet" in sys.argv:
        sheet_path = Path(sys.argv[sys.argv.index("--sheet") + 1])
        scale, cols = 4, 6
        rows = (len(imgs) + cols - 1) // cols
        sheet = Image.new("RGBA", (cols * 34 * scale, rows * 34 * scale), (0, 128, 128, 255))
        for i, img in enumerate(imgs):
            big = img.resize((32 * scale, 32 * scale), Image.NEAREST)
            sheet.alpha_composite(big, ((i % cols) * 34 * scale, (i // cols) * 34 * scale))
        sheet.save(sheet_path)


if __name__ == "__main__":
    main()
