#!/usr/bin/env python3
"""Writes app/src/main/res/font/roboto.ttf and roboto_italic.ttf from Roboto's release.

    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
        python3.withPackages (p: [ p.fonttools ])' -c tools/generate-roboto.py <folder>

<folder> is web/split in Roboto_v3.016.zip, from https://github.com/googlefonts/roboto-3-classic/releases.

What's left out: the characters that Source Sans 3 doesn't have either, the widths other than the normal one, and
the weights that Zulix doesn't use, below 400 and above 700.
"""
import io
import pathlib
import sys

from fontTools.subset import Options, Subsetter
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

FONT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/font"
AXES = {"wdth": 100, "wght": (400, 700)}

for source, theirs, ours in (
    ("Roboto[wdth,wght].ttf", "source_sans.ttf", "roboto.ttf"),
    ("Roboto-Italic[wdth,wght].ttf", "source_sans_italic.ttf", "roboto_italic.ttf"),
):
    # The dates stay the release's, so the files come out the same every time.
    font = TTFont(pathlib.Path(sys.argv[1]) / source, recalcTimestamp=False)
    # Saved and read again in between: the subsetter fails on glyphs the instancer left half read.
    instance = io.BytesIO()
    instantiateVariableFont(font, AXES).save(instance)
    font = TTFont(instance, recalcTimestamp=False)
    # The names, with the copyright and the license, stay.
    subsetter = Subsetter(Options(name_IDs=["*"], notdef_outline=True))
    subsetter.populate(unicodes=TTFont(FONT / theirs).getBestCmap())
    subsetter.subset(font)
    font.save(FONT / ours)
