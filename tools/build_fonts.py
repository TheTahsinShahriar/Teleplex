"""Builds the app's font: Google Sans Flex, with Hind Siliguri for Bengali letters and
Noto Serif Bengali for Bengali digits. One file per weight, because older Android versions
can't pick a font per character. All three sources use the SIL Open Font License.

Usage: python tools/build_fonts.py <folder with the static .ttf files> <output folder>
Needs: pip install fonttools
"""
import os
import sys
import tempfile

from fontTools.merge import Merger, Options
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.subset import Options as SubsetOptions, Subsetter
from fontTools.ttLib import TTFont
from fontTools.ttLib.scaleUpem import scale_upem

NAME = "Teleplex Sans"
DIGITS = range(0x09E6, 0x09F0)
BENGALI = [*range(0x0980, 0x0A00), 0x0964, 0x0965, 0x200C, 0x200D, 0x25CC]


def subset(font, codes):
    options = SubsetOptions()
    options.layout_features = ["*"]
    options.hinting = False
    options.notdef_outline = True
    subsetter = Subsetter(options)
    subsetter.populate(unicodes=codes)
    subsetter.subset(font)


def build(source, weight, digits, value, out):
    latin = TTFont(os.path.join(source, f"GoogleSansFlex_24pt-{weight}.ttf"))
    bengali = TTFont(os.path.join(source, f"HindSiliguri-{weight}.ttf"))
    serif = TTFont(os.path.join(source, f"NotoSerifBengali-{digits}.ttf"))
    upem = latin["head"].unitsPerEm
    metrics = {t: {k: getattr(latin[t], k) for k in keys} for t, keys in {
        "hhea": ("ascent", "descent", "lineGap"),
        "OS/2": ("sTypoAscender", "sTypoDescender", "sTypoLineGap", "usWinAscent", "usWinDescent"),
    }.items()}
    subset(bengali, BENGALI)
    for font in (bengali, serif):
        if font["head"].unitsPerEm != upem:
            scale_upem(font, upem)
    glyphs = serif.getGlyphSet()
    for code in DIGITS:
        target, origin = bengali.getBestCmap()[code], serif.getBestCmap()[code]
        pen = TTGlyphPen(None)
        glyphs[origin].draw(pen)
        bengali["glyf"][target] = pen.glyph()
        bengali["hmtx"][target] = serif["hmtx"][origin]
    with tempfile.TemporaryDirectory() as folder:
        paths = []
        for index, font in enumerate((latin, bengali)):
            for tag in ("fpgm", "prep", "cvt ", "gasp", "STAT", "DSIG", "GDEF_"):
                if tag in font:
                    del font[tag]
            paths.append(os.path.join(folder, f"{index}.ttf"))
            font.save(paths[-1])
        merged = Merger(options=Options()).merge(paths)
    for table, values in metrics.items():
        for key, number in values.items():
            setattr(merged[table], key, number)
    # Tall Bengali marks still get room where an app asks for the clipping height.
    merged["OS/2"].usWinAscent = max(merged["OS/2"].usWinAscent, int(upem * 1.1))
    merged["OS/2"].usWeightClass = value
    for record in list(merged["name"].names):
        if record.nameID in (0, 13, 14):
            continue
        merged["name"].removeNames(nameID=record.nameID)
    for name_id, text in {1: f"{NAME} {weight}", 2: "Regular", 3: f"{NAME} {weight}", 4: f"{NAME} {weight}",
                          6: f"TeleplexSans-{weight}", 16: NAME, 17: weight}.items():
        merged["name"].setName(text, name_id, 3, 1, 0x409)
    path = os.path.join(out, f"teleplex_sans_{weight.lower()}.ttf")
    merged.save(path)
    print(path, os.path.getsize(path) // 1024, "KB")


if __name__ == "__main__":
    for weight, digits, value in (("Medium", "SemiBold", 500), ("SemiBold", "SemiBold", 600), ("Bold", "Bold", 700)):
        build(sys.argv[1], weight, digits, value, sys.argv[2])
