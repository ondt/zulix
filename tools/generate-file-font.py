#!/usr/bin/env python3
"""Writes app/src/main/res/font/file_space.ttf, the font that makes room for files and emoji in the message box.

Its private use characters U+E100 to U+E1FF, each standing for one file, and U+E200 to U+E2FF, each standing
for one emoji, all have the same empty glyph, exactly 1 em wide and 1 em high. So does every emoji the app has a
picture for, however many characters it's made of: only the first is wide. The box sets the size and width, and
draws the file or emoji there. That way the room is the same with every phone's own emoji font.

Needs fontTools:
    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
      python3.withPackages (p: [ p.fonttools ])' -c tools/generate-file-font.py
"""

import pathlib

from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
from fontTools.fontBuilder import FontBuilder
from fontTools.ttLib.tables._g_l_y_f import Glyph

EM = 1000
ASCENT = 750

APP = pathlib.Path(__file__).resolve().parent.parent / "app/src/main"
LOOK = 0xFE0F
JOINER = 0x200D
KEYCAP = 0x20E3
TAGS = range(0xE0020, 0xE0080)
FLAG_LETTERS = range(0x1F1E6, 0x1F200)
# Two letters are one flag, and what a joiner joins is one emoji with what's before.
ONE_WIDTH = """
lookup hide { sub wide by none; sub letter by none; } hide;
feature ccmp {
    sub letter' letter' lookup hide;
    sub joiner wide' lookup hide;
} ccmp;
"""

emoji = {int(point, 16) for picture in (APP / "assets/emoji/google").glob("*.webp") for point in picture.stem.split("-")}
characters = {code: "wide" for code in {*range(0xE100, 0xE300), *emoji}}
characters |= {code: "letter" for code in FLAG_LETTERS}
characters |= {code: "none" for code in (LOOK, KEYCAP, *TAGS)}
characters[JOINER] = "joiner"
# Android takes an emoji with the variation selector from this font only if the font has the two as a pair.
pairs = [(code, LOOK, None) for code in sorted(emoji) if characters[code] == "wide"]
widths = {".notdef": EM, "wide": EM, "letter": EM, "joiner": 0, "none": 0}

font = FontBuilder(EM, isTTF=True)
font.setupGlyphOrder(list(widths))
font.setupCharacterMap(characters, uvs=pairs)
font.setupGlyf({name: Glyph() for name in widths})
font.setupHorizontalMetrics({name: (width, 0) for name, width in widths.items()})
font.setupHorizontalHeader(ascent=ASCENT, descent=ASCENT - EM, lineGap=0)
font.setupNameTable({"familyName": "Zulix File Space", "styleName": "Regular"})
font.setupOS2(
    sTypoAscender=ASCENT, sTypoDescender=ASCENT - EM, sTypoLineGap=0, usWinAscent=ASCENT, usWinDescent=EM - ASCENT
)
font.setupPost()
addOpenTypeFeaturesFromString(font.font, ONE_WIDTH)
# The same file from every run.
font.updateHead(created=0, modified=0)
font.font.recalcTimestamp = False
font.save(APP / "res/font/file_space.ttf")
