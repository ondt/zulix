#!/usr/bin/env python3
"""Writes app/src/main/assets/emoji/google/<code>.webp: Google's emoji at 128 px, twice the server's size.

The server only has 64 px pictures (static/generated/emoji/images-google-64, copied from
emoji-datasource-google), which get soft when an emoji is drawn larger, as in emoji-only
messages. Those pictures are the 128 px bitmaps of Noto Color Emoji scaled down by half,
so this takes the same bitmaps from the font, one lossless WebP per emoji the server offers.
Use the Noto version that matches the server's emoji-datasource (Noto 2.047 for
emoji-datasource 16). Country and region flags are left out: emoji-datasource draws them
smaller, and some newer. Each other picture is compared with the server's, scaled down, and
left out if it differs.

    tools/generate-bundled-emoji.py NotoColorEmoji.ttf path/to/static/generated/emoji

Needs fontTools and Pillow. The octopus is left out: the server draws Zulip's own.
"""
import io
import json
import pathlib
import sys

from fontTools.ttLib import TTFont
from PIL import Image, ImageChops, ImageStat

OCTOPUS = "1f419"
# Out of 255, on average. The same picture, scaled down differently, stays under 8.
MAX_DIFFERENCE = 10
font_path, emoji_dir = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
out = pathlib.Path(__file__).parent.parent / "app/src/main/assets/emoji/google"
out.mkdir(parents=True, exist_ok=True)
for old in out.glob("*.webp"):
    old.unlink()

font = TTFont(font_path)
cmap = font.getBestCmap()
bitmaps = font["CBDT"].strikeData[0]
ligatures = {}
for lookup in font["GSUB"].table.LookupList.Lookup:
    for table in lookup.SubTable:
        table = getattr(table, "ExtSubTable", table)
        for first, entries in getattr(table, "ligatures", {}).items():
            for entry in entries:
                ligatures[(first, *entry.Component)] = entry.LigGlyph


def glyph(code):
    codepoints = [int(part, 16) for part in code.split("-")]
    for wanted in (codepoints, [c for c in codepoints if c != 0xFE0F]):
        names = [cmap.get(c) for c in wanted]
        if None in names:
            continue
        name = names[0] if len(names) == 1 else ligatures.get(tuple(names))
        if name in bitmaps:
            return name
    return None


def on_white(image):
    return Image.alpha_composite(Image.new("RGBA", image.size, "white"), image).convert("RGB")


codes = json.loads((emoji_dir / "emoji_api.json").read_text())["code_to_names"]
written, total, missing, different, differences = 0, 0, [], [], []
for code in codes:
    if code == OCTOPUS or code.startswith(("1f1e", "1f1f", "1f3f4-e00")):
        continue
    name = glyph(code)
    if name is None:
        missing.append(code)
        continue
    cell = Image.open(io.BytesIO(bitmaps[name].imageData)).convert("RGBA")
    assert cell.size == (136, 128), (code, cell.size)
    # The 128 px square in the middle of the font's 136 px wide cell, as the server's pictures have it.
    picture = cell.crop((4, 0, 132, 128))
    server = emoji_dir / "images-google-64" / f"{code}.png"
    if not server.exists():
        missing.append(code)
        continue
    ours = on_white(picture.resize((64, 64), Image.LANCZOS))
    theirs = on_white(Image.open(server).convert("RGBA"))
    difference = sum(ImageStat.Stat(ImageChops.difference(ours, theirs)).mean) / 3
    if difference > MAX_DIFFERENCE:
        different.append(code)
        continue
    differences.append((difference, code))
    target = out / f"{code}.webp"
    picture.save(target, "WEBP", lossless=True, quality=100, method=6, exact=False)
    written += 1
    total += target.stat().st_size

differences.sort()
print(f"{written} emoji, {total} bytes; not in the font or on the server: {missing}")
print(f"{len(different)} left out because the server's differ: {' '.join(different)}")
if differences:
    print(f"difference from the server's pictures: median {differences[len(differences) // 2][0]:.2f}, "
          f"largest {[(round(d, 1), c) for d, c in differences[-5:]]}")
