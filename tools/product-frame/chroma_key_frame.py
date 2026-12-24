"""Remove the green screen from the product photo frame artwork.

Usage (from the repository root):
    python tools/product-frame/chroma_key_frame.py

Reads tools/product-frame/frame_source_greenscreen.jpg and writes the transparent
frame used by the app to app/src/main/res/drawable-nodpi/frame_lithia_autoparts.png.
Requires Pillow only.

The background is a saturated green (about RGB 3,240,48), while every element of the
frame (ribbon logo, badges, grey footer) is neutral. "Greenness" = G - max(R, B) is
therefore ~190 on the background and ~0 on the frame. Alpha is ramped between LO and
HI greenness, and semi-transparent edge pixels are un-mixed from the background colour
so no green fringe remains after compositing.
"""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "tools" / "product-frame" / "frame_source_greenscreen.jpg"
OUTPUT = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi" / "frame_lithia_autoparts.png"

BACKGROUND = (3, 240, 48)
LO, HI = 25.0, 165.0  # greenness at which a pixel is fully opaque / fully transparent


def key(source: Image.Image) -> Image.Image:
    rgb = source.convert("RGB")
    width, height = rgb.size
    src = rgb.load()
    out = Image.new("RGBA", (width, height))
    dst = out.load()
    for y in range(height):
        for x in range(width):
            r, g, b = src[x, y]
            greenness = g - max(r, b)
            alpha = min(1.0, max(0.0, (HI - greenness) / (HI - LO)))
            if alpha < 0.04:
                dst[x, y] = (0, 0, 0, 0)
                continue
            if alpha < 1.0:
                unmixed = [
                    min(255.0, max(0.0, (c - (1 - alpha) * bg) / alpha))
                    for c, bg in zip((r, g, b), BACKGROUND)
                ]
                unmixed[1] = min(unmixed[1], max(unmixed[0], unmixed[2]))  # despill
                r, g, b = (int(round(v)) for v in unmixed)
            elif greenness > 0:
                g = max(r, b)  # neutralise a faint green cast on opaque pixels
            dst[x, y] = (r, g, b, int(round(alpha * 255)))
    return out


if __name__ == "__main__":
    key(Image.open(SOURCE)).save(OUTPUT, optimize=True)
    print(f"wrote {OUTPUT}")
