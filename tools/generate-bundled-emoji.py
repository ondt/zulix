#!/usr/bin/env python3
"""Writes app/src/main/assets/emoji/<set>/<code>.webp: the server's emoji sets at higher resolution.

The server only has 64 px pictures (static/generated/emoji/images-<set>-64, copied from npm
emoji-datasource-<set>), which get soft when an emoji is drawn larger, as in emoji-only messages
(about 137 px on a 3x screen, 171 px on the densest ones). Only the pictures the server offers
are written, and each is compared with the server's, scaled down to 64 px, and left out if it
differs (then the app uses the server's). The octopus is left out of both: the server draws
Zulip's own.

    tools/generate-bundled-emoji.py google NotoColorEmoji.ttf path/to/static/generated/emoji
    tools/generate-bundled-emoji.py twitter path/to/twemoji path/to/static/generated/emoji

google: the server's pictures are the 128 px bitmaps of Noto Color Emoji halved, so this takes
the same bitmaps from the font, as lossless WebP. Use the Noto version that matches the
server's emoji-datasource (Noto 2.047 for emoji-datasource 16). Country and region flags are
left out: emoji-datasource draws them smaller, and some newer.

twitter: the server's pictures come from Twemoji (https://github.com/jdecked/twemoji, v16.0.1
for emoji-datasource 16; its README says which). This draws each of its SVGs (assets/svg) at
160 px with rsvg-convert and reduces it to at most 256 colors with vips (libimagequant), which
makes the lossless WebP about half as big and changes no pixel by more than a trace.

Needs fontTools and Pillow, and for twitter the rsvg-convert and vips commands.
"""
import io
import json
import multiprocessing
import pathlib
import re
import subprocess
import sys
import tempfile

from PIL import Image, ImageChops, ImageStat

OCTOPUS = "1f419"
# Out of 255, on average. The same picture, scaled down differently, stays under 10.
MAX_DIFFERENCE = 10
TWITTER_SIZE = 160
ROOT = pathlib.Path(__file__).parent.parent


def on_white(image):
    return Image.alpha_composite(Image.new("RGBA", image.size, "white"), image.convert("RGBA")).convert("RGB")


def difference(picture, server):
    """How far [picture], scaled down to the server's 64 px, is from the server's picture."""
    ours = on_white(picture.resize((64, 64), Image.LANCZOS))
    return sum(ImageStat.Stat(ImageChops.difference(ours, on_white(Image.open(server)))).mean) / 3


def save(picture, target):
    picture.save(target, "WEBP", lossless=True, quality=100, method=6, exact=False)
    return target.stat().st_size


def google_pictures(font_path, codes):
    """Yields (code, picture or None) for the codes Noto Color Emoji has a bitmap for."""
    from fontTools.ttLib import TTFont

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

    for code in codes:
        if code.startswith(("1f1e", "1f1f", "1f3f4-e00")):
            continue
        name = glyph(code)
        if name is None:
            yield code, None
            continue
        cell = Image.open(io.BytesIO(bitmaps[name].imageData)).convert("RGBA")
        assert cell.size == (136, 128), (code, cell.size)
        # The 128 px square in the middle of the font's 136 px wide cell, as the server's pictures have it.
        yield code, cell.crop((4, 0, 132, 128))


def twemoji_key(name):
    """Twemoji names files without leading zeros and mostly without U+FE0F, so compare without them."""
    return tuple(int(part, 16) for part in name.split("-") if part != "fe0f")


def draw_twemoji(svg_path):
    """The SVG drawn at TWITTER_SIZE px, centered if it isn't square (as browsers do), in at most 256 colors."""
    svg = svg_path.read_text()
    box = re.search(r'viewBox="([^"]*)"', svg)
    x, y, width, height = map(float, box.group(1).split())
    if width != height:
        side = max(width, height)
        svg = svg.replace(box.group(0), f'viewBox="{x - (side - width) / 2:g} {y - (side - height) / 2:g} {side:g} {side:g}"', 1)
    size = str(TWITTER_SIZE)
    png = subprocess.run(["rsvg-convert", "-w", size, "-h", size], input=svg.encode(), capture_output=True, check=True).stdout
    with tempfile.TemporaryDirectory() as folder:
        drawn, reduced = pathlib.Path(folder, "drawn.png"), pathlib.Path(folder, "reduced.png")
        drawn.write_bytes(png)
        subprocess.run(["vips", "pngsave", drawn, reduced, "--palette", "--Q", "90", "--effort", "10", "--dither", "0"], check=True)
        return Image.open(reduced).convert("RGBA")


def twitter_one(job):
    code, svg_path, server, target = job
    picture = draw_twemoji(pathlib.Path(svg_path))
    different = difference(picture, server)
    if different > MAX_DIFFERENCE:
        return code, different, 0
    return code, different, save(picture, pathlib.Path(target))


def main():
    which, source, emoji_dir = sys.argv[1], pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3])
    if which not in ("google", "twitter"):
        sys.exit(__doc__)
    out = ROOT / "app/src/main/assets/emoji" / which
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("*.webp"):
        old.unlink()
    codes = [code for code in json.loads((emoji_dir / "emoji_api.json").read_text())["code_to_names"] if code != OCTOPUS]
    servers = emoji_dir / f"images-{which}-64"
    missing, different, results = [], [], []

    if which == "google":
        for code, picture in google_pictures(source, codes):
            server = servers / f"{code}.png"
            if picture is None or not server.exists():
                missing.append(code)
                continue
            results.append((code, difference(picture, server), picture))
        written = []
        for code, d, picture in results:
            if d > MAX_DIFFERENCE:
                different.append(code)
            else:
                written.append((code, d, save(picture, out / f"{code}.webp")))
    else:
        svgs = {twemoji_key(path.stem): path for path in (source / "assets/svg").glob("*.svg")}
        jobs = []
        for code in codes:
            svg, server = svgs.get(twemoji_key(code)), servers / f"{code}.png"
            if svg is None or not server.exists():
                missing.append(code)
                continue
            jobs.append((code, str(svg), str(server), str(out / f"{code}.webp")))
        with multiprocessing.Pool() as pool:
            results = pool.map(twitter_one, jobs, chunksize=8)
        written = [(code, d, size) for code, d, size in results if size]
        different = [code for code, d, size in results if not size]

    total = sum(size for _, _, size in written)
    print(f"{len(written)} emoji, {total} bytes; not in the source or on the server: {missing}")
    print(f"{len(different)} left out because the server's differ: {' '.join(different)}")
    if written:
        differences = sorted((d, code) for code, d, _ in written)
        print(f"difference from the server's pictures: median {differences[len(differences) // 2][0]:.2f}, "
              f"largest {[(round(d, 1), c) for d, c in differences[-5:]]}")


if __name__ == "__main__":
    main()
