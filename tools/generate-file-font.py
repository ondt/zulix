#!/usr/bin/env python3
"""Writes app/src/main/res/font/file_space.ttf, the font that makes room for files and emoji in the message box.

Its private use characters U+E100 to U+E1FF, each standing for one file, and U+E200 to U+E2FF, each standing
for one emoji, all have the same empty glyph, exactly 1 em wide and 1 em high. The box sets its size and
width, and draws the file or emoji there.

Needs fontTools:
    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
      python3.withPackages (p: [ p.fonttools ])' -c tools/generate-file-font.py
"""

import pathlib

from fontTools.fontBuilder import FontBuilder
from fontTools.ttLib.tables._g_l_y_f import Glyph

EM = 1000
ASCENT = 750

font = FontBuilder(EM, isTTF=True)
font.setupGlyphOrder([".notdef", "file"])
font.setupCharacterMap({code: "file" for code in range(0xE100, 0xE300)})
font.setupGlyf({".notdef": Glyph(), "file": Glyph()})
font.setupHorizontalMetrics({".notdef": (EM, 0), "file": (EM, 0)})
font.setupHorizontalHeader(ascent=ASCENT, descent=ASCENT - EM, lineGap=0)
font.setupNameTable({"familyName": "Zulix File Space", "styleName": "Regular"})
font.setupOS2(
    sTypoAscender=ASCENT, sTypoDescender=ASCENT - EM, sTypoLineGap=0, usWinAscent=ASCENT, usWinDescent=EM - ASCENT
)
font.setupPost()
# The same file from every run.
font.updateHead(created=0, modified=0)
font.font.recalcTimestamp = False
font.save(pathlib.Path(__file__).parent.parent / "app/src/main/res/font/file_space.ttf")
