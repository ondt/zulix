#!/usr/bin/env python3
"""Writes app/src/main/res/font/marks.ttf: the characters Zulix needs that Roboto doesn't have, and the bullet.

    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
        python3.withPackages (p: [ p.fonttools ])' -c tools/generate-marks-font.py

The bullets of lists (U+2022, U+25E6 and U+25AA) are plain shapes, sized to go together. U+202F NARROW NO-BREAK SPACE
is the room beside mentions, times and inline code.
"""
import pathlib

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.ttGlyphPen import TTGlyphPen

FONT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/font"
EM = 1000
BULLET_ADVANCE = 304
SPACE_ADVANCE = 120
# The middle of every bullet.
X, Y = 152, 262
# Inside Roboto's, so that this font never makes a line taller.
ASCENT, DESCENT = 800, -100
# How far a quarter circle's control points are from its ends, in radii.
KAPPA = 0.5523


def oval(pen, rx, ry, direction=1):
    """Clockwise, as TrueType wants an outline, or the other way round for a hole."""
    def at(x, y):
        return X + direction * x * rx, Y + y * ry

    pen.moveTo(at(0, 1))
    pen.curveTo(at(KAPPA, 1), at(1, KAPPA), at(1, 0))
    pen.curveTo(at(1, -KAPPA), at(KAPPA, -1), at(0, -1))
    pen.curveTo(at(-KAPPA, -1), at(-1, -KAPPA), at(-1, 0))
    pen.curveTo(at(-1, KAPPA), at(-KAPPA, 1), at(0, 1))
    pen.closePath()


def disc(pen):
    oval(pen, 112, 121)


def ring(pen):
    oval(pen, 138, 143)
    oval(pen, 83.5, 94.5, direction=-1)


def square(pen):
    pen.moveTo((X - 117, Y - 117))
    pen.lineTo((X - 117, Y + 117))
    pen.lineTo((X + 117, Y + 117))
    pen.lineTo((X + 117, Y - 117))
    pen.closePath()


def glyph(draw):
    pen = TTGlyphPen(None)
    draw(Cu2QuPen(pen, max_err=0.5))
    return pen.glyph()


glyphs = {
    ".notdef": glyph(lambda pen: None),
    "bullet": glyph(disc),
    "openbullet": glyph(ring),
    "squarebullet": glyph(square),
    "narrowspace": glyph(lambda pen: None),
}
font = FontBuilder(EM, isTTF=True)
font.setupGlyphOrder(list(glyphs))
font.setupCharacterMap({0x2022: "bullet", 0x25E6: "openbullet", 0x25AA: "squarebullet", 0x202F: "narrowspace"})
font.setupGlyf(glyphs)
font.setupHorizontalMetrics({
    name: (SPACE_ADVANCE if name == "narrowspace" else BULLET_ADVANCE, getattr(font.font["glyf"][name], "xMin", 0))
    for name in glyphs
})
font.setupHorizontalHeader(ascent=ASCENT, descent=DESCENT)
font.setupNameTable({"familyName": "Zulix Marks", "styleName": "Regular", "licenseDescription": "Apache-2.0"})
font.setupOS2(sTypoAscender=ASCENT, sTypoDescender=DESCENT, usWinAscent=ASCENT, usWinDescent=-DESCENT)
font.setupPost()
# The same bytes every time.
font.font["head"].created = font.font["head"].modified = 0
font.font.recalcTimestamp = False
font.save(FONT / "marks.ttf")
