"""Build desktop/suitcase.ico (the My Briefcase desktop-shortcut icon) from the
Android briefcase artwork. Needs Pillow: pip install pillow

    python tools/make-suitcase-icon.py

The source is 32x32 pixel art; entries are nearest-neighbour scales of it, so it
stays crisp pixel art at desktop sizes instead of turning into a blurry photo.
"""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/res/drawable-nodpi/w95_folder_briefcase.png"
OUT = ROOT / "desktop/suitcase.ico"
SIZES = [(16, 16), (20, 20), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)]

src = Image.open(SRC).convert("RGBA")
big = src.resize((256, 256), Image.NEAREST)
big.save(OUT, format="ICO", sizes=SIZES)

check = Image.open(OUT)
print(f"wrote {OUT} ({OUT.stat().st_size} bytes), entries: {sorted(check.ico.sizes())}")
