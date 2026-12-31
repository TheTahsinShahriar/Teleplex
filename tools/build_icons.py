"""Draws the Teleplex mark, a paper plane folded into a chevron, everywhere it's used.

Run from the repository root: python tools/build_icons.py (needs Pillow)
"""
import re
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

RES = Path("app/src/main/res")
ASSETS = Path("app/src/main/assets")
CREAM, BRIGHT, GARNET, BLACK = "#F7F0EC", "#E5294F", "#AD1433", "#000000"
# In a box of 58 x 60: the two wings, then the keel between them.
WINGS = [
    ([(6, 0), (24, 0), (58, 30), (38, 30)], BRIGHT),
    ([(38, 30), (58, 30), (24, 60), (6, 60)], GARNET),
    ([(0, 21), (28, 30), (0, 39)], CREAM),
]
WIDTH, HEIGHT, ROUND = 58, 60, 2.4


def placed(scale, x, y):
    return [([(px * scale + x, py * scale + y) for px, py in points], color) for points, color in WINGS]


def paint(image, scale, x, y):
    """Draws at eight times the size and shrinks, for smooth edges."""
    big = Image.new("RGBA", (image.width * 8, image.height * 8))
    draw = ImageDraw.Draw(big)
    width = ROUND * scale * 8
    for points, color in placed(scale * 8, x * 8, y * 8):
        draw.polygon(points, fill=color)
        for a, b in zip(points, points[1:] + points[:1]):
            draw.line([a, b], fill=color, width=round(width))
            draw.ellipse([a[0] - width / 2, a[1] - width / 2, a[0] + width / 2, a[1] + width / 2], fill=color)
    image.alpha_composite(big.resize(image.size, Image.LANCZOS))


def number(value):
    return f"{value:.2f}".rstrip("0").rstrip(".")


def path(points):
    return "M" + "L".join(f"{number(x)},{number(y)}" for x, y in points) + "z"


def vector(width, height, scale, x, y):
    paths = "\n".join(
        f'    <path\n        android:fillColor="{color}"\n        android:strokeColor="{color}"\n        android:strokeWidth="{number(ROUND * scale)}"\n'
        f'        android:strokeLineJoin="round"\n        android:pathData="{path(points)}" />'
        for points, color in placed(scale, x, y)
    )
    return (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{width}dp"\n    android:height="{height}dp"\n    android:viewportWidth="{width}"\n    android:viewportHeight="{height}">\n{paths}\n</vector>\n'
    )


def launcher(size):
    image = Image.new("RGBA", (size, size))
    big = Image.new("L", (size * 8, size * 8))
    ImageDraw.Draw(big).ellipse([0, 0, size * 8 - 1, size * 8 - 1], fill=255)
    image.paste(BLACK, mask=big.resize(image.size, Image.LANCZOS))
    scale = size * 0.6 / HEIGHT
    paint(image, scale, (size - WIDTH * scale) / 2 + size * 0.02, (size - HEIGHT * scale) / 2)
    return image


def main():
    (RES / "drawable/ic_launcher_foreground.xml").write_text(vector(108, 108, 0.8, 32, 30), newline="\n")
    (RES / "drawable/logo.xml").write_text(vector(52, 52, 0.8, 3, 2), newline="\n")
    for name, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        launcher(size).save(RES / f"mipmap-{name}/ic_launcher.png", optimize=True)
    for size, name in ((192, "icon.png"), (512, "icon-512.png")):
        square = Image.new("RGBA", (size, size), BLACK)
        scale = size * 0.56 / HEIGHT
        paint(square, scale, (size - WIDTH * scale) / 2 + size * 0.02, (size - HEIGHT * scale) / 2)
        square.save(ASSETS / name, optimize=True)

    for folder, k in (("drawable-xhdpi", 1), ("drawable-xxxhdpi", 2)):
        banner = Image.new("RGBA", (320 * k, 180 * k), BLACK)
        font = ImageFont.truetype(str(RES / "font/teleplex_sans_bold.ttf"), 50 * k)
        text = ImageDraw.Draw(banner).textlength("Teleplex", font=font)
        mark, gap = WIDTH * k, 14 * k
        left = (320 * k - mark - gap - text) / 2
        paint(banner, k * 0.92, left, 90 * k - HEIGHT * k * 0.46)
        ImageDraw.Draw(banner).text((left + mark + gap, 90 * k), "Teleplex", font=font, fill=CREAM, anchor="lm")
        (RES / folder).mkdir(exist_ok=True)
        banner.convert("RGB").save(RES / folder / "app_banner.png", optimize=True)

    page = ASSETS / "hub.html"
    shapes = "".join(f'<path fill="{c}" stroke="{c}" stroke-width="{number(ROUND * 0.8)}" stroke-linejoin="round" d="{path(p)}"/>' for p, c in placed(0.8, 3, 2))
    html = page.read_text(encoding="utf-8")
    html, found = re.subn(r'(<div class="brand">)<svg.*?</svg>', lambda m: m[1] + f'<svg viewBox="0 0 52 52" aria-hidden="true">{shapes}</svg>', html, flags=re.S)
    assert found == 1
    page.write_text(html, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
