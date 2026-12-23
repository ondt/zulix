#!/usr/bin/env python3
"""Writes app/src/main/res/font/resolved_check.ttf: Zulip's check icon as the only character, U+2714.

    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
        python3.withPackages (p: [ p.fonttools ])' -c tools/generate-check-font.py

A resolved topic's name starts with "✔ ". Drawn in this font, that one character looks like the icon, while the
text stays the topic's real name: it can be edited and copied, wraps, scales and takes the text's color.

The shape is ic_check.xml's path, in a square of 0.875 em, centered where Source Sans 3 has the middle of its line.
It suits Roboto as well: that's the middle of its capitals, half of 0.711 em.
"""
import pathlib
import re

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.svgLib.path import parse_path

RES = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res"
EM = 1000
SIZE = 875
# Half of Source Sans 3's ascent (984) less its descent (273).
MIDDLE = 355.5
# The space after it in the name is 200 wide, 248 in Roboto: with it, the gap is 0.375 em or a little more.
ADVANCE = 1050
# Inside Source Sans 3's and Roboto's, so that this font never makes a line taller.
ASCENT, DESCENT = 800, -100

icon = (RES / "drawable/ic_check.xml").read_text()
viewport = float(re.search(r'viewportHeight="([\d.]+)"', icon)[1])
scale = SIZE / viewport

glyph = TTGlyphPen(None)
to_font = (scale, 0, 0, -scale, 0, MIDDLE + SIZE / 2)
# The icon's outline runs the other way round once it's flipped, as TrueType wants it.
parse_path(re.search(r'pathData="([^"]+)"', icon)[1], TransformPen(Cu2QuPen(glyph, max_err=0.5), to_font))

font = FontBuilder(EM, isTTF=True)
font.setupGlyphOrder([".notdef", "check"])
font.setupCharacterMap({0x2714: "check"})
font.setupGlyf({".notdef": TTGlyphPen(None).glyph(), "check": glyph.glyph()})
left = font.font["glyf"]["check"].xMin
font.setupHorizontalMetrics({".notdef": (ADVANCE, 0), "check": (ADVANCE, left)})
font.setupHorizontalHeader(ascent=ASCENT, descent=DESCENT)
font.setupNameTable({"familyName": "Zulix Resolved Check", "styleName": "Regular", "licenseDescription": "ISC, see licenses/THIRDPARTY.md"})
font.setupOS2(sTypoAscender=ASCENT, sTypoDescender=DESCENT, usWinAscent=ASCENT, usWinDescent=-DESCENT)
font.setupPost()
# The same bytes every time.
font.font["head"].created = font.font["head"].modified = 0
font.font.recalcTimestamp = False
font.save(RES / "font/resolved_check.ttf")
