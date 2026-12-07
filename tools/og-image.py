"""Draws web/og.png, the 1200x630 preview shown when the site's link is shared (Discord, X, etc.).

    python tools/og-image.py

Uses the launcher's own Windows 95 icons (app/src/main/res/drawable-nodpi) and Windows' Tahoma font.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
ICONS = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"
OUT = ROOT / "web" / "og.png"
FONTS = Path("C:/Windows/Fonts")

TEAL = (0, 128, 128)
FACE = (192, 192, 192)
LIGHT = (223, 223, 223)
SHADOW = (128, 128, 128)
WHITE = (255, 255, 255)
BLACK = (0, 0, 0)
NAVY = (0, 0, 128)
BLUE = (16, 132, 208)


def font(size, bold=False):
    return ImageFont.truetype(str(FONTS / ("tahomabd.ttf" if bold else "tahoma.ttf")), size)


def icon(name, size):
    img = Image.open(ICONS / f"w95_{name}.png").convert("RGBA")
    return img.resize((size, size), Image.NEAREST)


def bevel(d, box, raised=True, fill=FACE):
    x0, y0, x1, y1 = box
    d.rectangle(box, fill=fill)
    outer_tl, outer_br = (LIGHT, BLACK) if raised else (SHADOW, WHITE)
    inner_tl, inner_br = (WHITE, SHADOW) if raised else (BLACK, LIGHT)
    for i, (tl, br) in enumerate(((outer_tl, outer_br), (inner_tl, inner_br))):
        s = i * 2
        d.rectangle((x0 + s, y0 + s, x1 - s, y0 + s + 1), fill=tl)
        d.rectangle((x0 + s, y0 + s, x0 + s + 1, y1 - s), fill=tl)
        d.rectangle((x0 + s, y1 - s - 1, x1 - s, y1 - s), fill=br)
        d.rectangle((x1 - s - 1, y0 + s, x1 - s, y1 - s), fill=br)


def title_bar(img, d, box, text, ico):
    x0, y0, x1, y1 = box
    w = x1 - x0
    for i in range(w):  # navy to blue, like Windows 95
        t = i / max(w - 1, 1)
        c = tuple(int(NAVY[k] + (BLUE[k] - NAVY[k]) * t) for k in range(3))
        d.line((x0 + i, y0, x0 + i, y1), fill=c)
    h = y1 - y0
    img.alpha_composite(icon(ico, h - 8), (x0 + 6, y0 + 4))
    d.text((x0 + h + 6, y0 + h // 2), text, font=font(int(h * 0.55), bold=True), fill=WHITE, anchor="lm")
    # close button
    b = h - 8
    bx = x1 - b - 6
    bevel(d, (bx, y0 + 4, bx + b, y0 + 4 + b))
    m = b // 4
    for o in (0, 1, 2):
        d.line((bx + m + o, y0 + 4 + m, bx + b - m + o - 2, y0 + 4 + b - m), fill=BLACK, width=1)
        d.line((bx + m + o, y0 + 4 + b - m, bx + b - m + o - 2, y0 + 4 + m), fill=BLACK, width=1)


def desktop_icon(img, d, x, y, name, label, size, fsize):
    img.alpha_composite(icon(name, size), (x - size // 2, y))
    d.text((x, y + size + 6), label, font=font(fsize), fill=WHITE, anchor="ma")


def main():
    img = Image.new("RGBA", (1200, 630), TEAL + (255,))
    d = ImageDraw.Draw(img)

    # ---- left: the info window
    win = (48, 56, 742, 574)
    bevel(d, win)
    title_bar(img, d, (win[0] + 6, win[1] + 6, win[2] - 6, win[1] + 50), "Win95 Launcher", "flag")
    x, y = win[0] + 34, win[1] + 78
    d.text((x, y), "Windows 95", font=font(64, bold=True), fill=BLACK)
    d.text((x, y + 76), "for your Android phone", font=font(38), fill=BLACK)
    rows = [
        ("computer", "A real home-screen launcher"),
        ("programs", "Start menu, Explorer and My Computer"),
        ("folder", "The original Windows 95 icons"),
        ("network", "Arrange your desktop from your PC"),
    ]
    ry = y + 150
    for name, text in rows:
        img.alpha_composite(icon(name, 48), (x, ry))
        d.text((x + 66, ry + 24), text, font=font(28), fill=BLACK, anchor="lm")
        ry += 62
    # status bar with the address
    bevel(d, (win[0] + 10, win[3] - 52, win[2] - 10, win[3] - 10), raised=False)
    d.text((win[0] + 26, win[3] - 31), "Free download:  windows-95.pages.dev", font=font(24, bold=True), fill=NAVY, anchor="lm")

    # ---- right: a phone running it
    px0, py0, px1, py1 = 820, 24, 1150, 606
    d.rounded_rectangle((px0, py0, px1, py1), radius=40, fill=(24, 24, 24))
    d.rounded_rectangle((px0 + 4, py0 + 4, px1 - 4, py1 - 4), radius=36, outline=(70, 70, 70), width=2)
    sx0, sy0, sx1, sy1 = px0 + 16, py0 + 40, px1 - 16, py1 - 30
    d.rectangle((sx0, sy0, sx1, sy1), fill=TEAL)
    d.ellipse(((px0 + px1) // 2 - 6, py0 + 16, (px0 + px1) // 2 + 6, py0 + 28), fill=(60, 60, 60))
    col = (sx0 + 40, sx0 + 113, sx0 + 186, sx0 + 258)
    for i, (n, l) in enumerate((("computer", "My Computer"), ("folder", "My Documents"), ("bin", "Recycle Bin"))):
        desktop_icon(img, d, col[0], sy0 + 18 + i * 96, n, l, 46, 13)
    bottom = sy1 - 44 - 86
    for c, (n, l) in zip(col, (("app_phone", "Phone"), ("app_messages", "Messages"), ("app_brave", "Brave"), ("app_camera", "Camera"))):
        desktop_icon(img, d, c, bottom, n, l, 46, 13)
    # taskbar
    tb = sy1 - 40
    d.rectangle((sx0, tb, sx1, sy1), fill=FACE)
    d.line((sx0, tb + 1, sx1, tb + 1), fill=WHITE)
    bevel(d, (sx0 + 4, tb + 6, sx0 + 92, sy1 - 4))
    img.alpha_composite(icon("flag", 22), (sx0 + 10, tb + 9))
    d.text((sx0 + 37, tb + 20), "Start", font=font(16, bold=True), fill=BLACK, anchor="lm")
    bevel(d, (sx1 - 84, tb + 6, sx1 - 4, sy1 - 4), raised=False)
    d.text((sx1 - 44, tb + 20), "12:00 PM", font=font(13), fill=BLACK, anchor="mm")

    img.convert("RGB").save(OUT, optimize=True)
    print(f"Wrote {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
