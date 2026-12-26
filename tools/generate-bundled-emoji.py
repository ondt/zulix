#!/usr/bin/env python3
"""Writes app/src/main/assets/emoji/<set>/<code>.webp: the server's emoji sets at higher resolution.
The codes written are listed in app/src/main/assets/emoji/<set>.txt, one on each line.

The server only has 64 px pictures (static/generated/emoji/images-<set>-64, copied from npm
emoji-datasource-<set>), which get soft when an emoji is drawn larger, as in emoji-only messages
(about 137 px on a 3x screen, 171 px on the densest ones). Only the pictures the server offers
are written, and each is compared with the server's, scaled down to 64 px, and left out if it
differs (then the app uses the server's).

    tools/generate-bundled-emoji.py google NotoColorEmoji.ttf path/to/noto-emoji path/to/static/generated/emoji
    tools/generate-bundled-emoji.py twitter path/to/twemoji path/to/static/generated/emoji

google: the server's pictures are the 128 px bitmaps of Noto Color Emoji halved, so this takes
the same bitmaps from the font, as lossless WebP. Use the Noto version that matches the
server's emoji-datasource (Noto 2.047 for emoji-datasource 16). The flags and the octopus come
from a clone of Noto's repository instead:

    git clone --filter=blob:none --no-checkout https://github.com/googlefonts/noto-emoji
    git -C noto-emoji checkout b3e3051a088047d19fd4d49b1c3ac42fb8c3aaf8 -- waveflag.c third_party/region-flags/png

- Flags: emoji-datasource builds them from flat pictures up to 1200 px wide with Noto's
  waveflag.c, at the commit above for version 16.0.0 (build/google/noto-emoji in its repository
  says which). It draws them at 1024 px and halves that three times, to 128 px. This stops at
  256 px, and saves them at 160 px in at most 256 colors, like Twemoji below.
- The octopus is Zulip's own choice for both sets: Noto's design until 2017, which Zulip copied
  from emoji-datasource-google 3.0.0. This draws it at 160 px from the SVG in the noto-emoji tag
  v2017-05-18-cook-color-fix. It goes into Google's folder only, as on the server.

The flag of Sark (1f1e8-1f1f6) is written although it differs from the server's (WRONG_ON_SERVER).

Afterwards run tools/generate-file-font.py, whose font has every emoji in Google's folder.

twitter: the server's pictures come from Twemoji (https://github.com/jdecked/twemoji, v16.0.1
for emoji-datasource 16; its README says which). This draws each of its SVGs (assets/svg) at
160 px with rsvg-convert and reduces it to at most 256 colors with vips (libimagequant), which
makes the lossless WebP about half as big and changes no pixel by more than a trace.

Needs Pillow and the rsvg-convert and vips commands, and for google also fontTools, git, a C
compiler, pkg-config and cairo.
"""
import io
import itertools
import json
import multiprocessing
import pathlib
import re
import shlex
import subprocess
import sys
import tempfile

from PIL import Image, ImageChops, ImageStat

OCTOPUS = "1f419"
OCTOPUS_SVG = "v2017-05-18-cook-color-fix:svg/emoji_u1f419.svg"
FLAGS = ("1f1e", "1f1f", "1f3f4-e00")
# Flags that are another one's, from build/google/map.php in emoji-datasource's repository.
SAME_FLAG = {"BV": "NO", "CP": "FR", "DG": "IO", "EA": "ES", "HM": "AU", "MF": "FR", "SJ": "NO", "UM": "US"}
# Out of 255, on average. The same picture, scaled down differently, stays under 10.
MAX_DIFFERENCE = 10
# Sark: the server shows Saudi Arabia's flag, because emoji-datasource 16.0.0 looks up "flag-sark" by its
# first two letters, SA. That's a bug and not worth copying, so Noto's flag of Sark is taken unchecked.
WRONG_ON_SERVER = {"1f1e8-1f1f6"}
DRAWN_SIZE = 160
# emoji-datasource scales Noto's 136x128 px pictures down whole, so the 128 px square in the middle gets smaller.
NOTO_SQUARE, NOTO_WIDTH = 128, 136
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
        if code.startswith(FLAGS):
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


def reduce_colors(png):
    """The PNG in at most 256 colors."""
    with tempfile.TemporaryDirectory() as folder:
        drawn, reduced = pathlib.Path(folder, "drawn.png"), pathlib.Path(folder, "reduced.png")
        drawn.write_bytes(png)
        subprocess.run(["vips", "pngsave", drawn, reduced, "--palette", "--Q", "90", "--effort", "10", "--dither", "0"], check=True)
        return Image.open(reduced).convert("RGBA")


def draw_svg(svg, margin=0):
    """
    The SVG drawn at DRAWN_SIZE px, centered if it isn't square (as browsers do), with [margin]
    (in the SVG's units) around it, in at most 256 colors.
    """
    box = re.search(r'viewBox="([^"]*)"', svg)
    x, y, width, height = map(float, box.group(1).split())
    side = max(width, height) + 2 * margin
    if (width, height) != (side, side):
        svg = svg.replace(box.group(0), f'viewBox="{x - (side - width) / 2:g} {y - (side - height) / 2:g} {side:g} {side:g}"', 1)
    size = str(DRAWN_SIZE)
    png = subprocess.run(["rsvg-convert", "-w", size, "-h", size], input=svg.encode(), capture_output=True, check=True).stdout
    return reduce_colors(png)


def draw_octopus(noto):
    svg = subprocess.run(["git", "-C", noto, "show", OCTOPUS_SVG], capture_output=True, check=True).stdout.decode()
    return draw_svg(svg, margin=(NOTO_WIDTH - NOTO_SQUARE) / 2)


def flag_name(code):
    """The name of a flag's picture in Noto's region-flags: CZ or GB-WLS."""
    first, *rest = (int(part, 16) for part in code.split("-"))
    if first == 0x1F3F4:
        letters = "".join(chr(tag - 0xE0000) for tag in rest[:-1]).upper()
        return f"{letters[:2]}-{letters[2:]}"
    letters = "".join(chr(letter - 0x1F1E6 + ord("A")) for letter in (first, *rest))
    return SAME_FLAG.get(letters, letters)


def flag_pictures(noto, codes):
    """Yields (code, picture or None) for the flags among the codes, waved by Noto's own program."""
    source = (noto / "waveflag.c").read_text()
    halving = "while (scale > 1)"
    assert source.count(halving) == 1
    with tempfile.TemporaryDirectory() as folder:
        folder = pathlib.Path(folder)
        (folder / "waveflag.c").write_text(source.replace(halving, "while (scale > 2)"))
        cairo = shlex.split(subprocess.run(["pkg-config", "--cflags", "--libs", "cairo"], capture_output=True, check=True, text=True).stdout)
        subprocess.run(["cc", "-std=c99", folder / "waveflag.c", "-o", folder / "waveflag", *cairo, "-lm"], check=True)
        for code in codes:
            if not code.startswith(FLAGS):
                continue
            flat = noto / f"third_party/region-flags/png/{flag_name(code)}.png"
            if not flat.exists():
                yield code, None
                continue
            subprocess.run([folder / "waveflag", f"{folder}/waved-", flat], check=True)
            waved = Image.open(folder / f"waved-{flat.name}").convert("RGBA")
            assert waved.size == (2 * NOTO_SQUARE, 2 * NOTO_SQUARE), (code, waved.size)
            whole = Image.new("RGBA", (2 * NOTO_WIDTH, 2 * NOTO_WIDTH))
            whole.paste(waved, (NOTO_WIDTH - NOTO_SQUARE, NOTO_WIDTH - NOTO_SQUARE))
            png = io.BytesIO()
            whole.resize((DRAWN_SIZE, DRAWN_SIZE), Image.LANCZOS).save(png, "PNG")
            yield code, reduce_colors(png.getvalue())


def twitter_one(job):
    code, svg_path, server, target = job
    picture = draw_svg(pathlib.Path(svg_path).read_text())
    different = difference(picture, server)
    if different > MAX_DIFFERENCE:
        return code, different, 0
    return code, different, save(picture, pathlib.Path(target))


def main():
    which = sys.argv[1] if len(sys.argv) > 1 else None
    if len(sys.argv) != {"google": 5, "twitter": 4}.get(which):
        sys.exit(__doc__)
    source, *noto, emoji_dir = map(pathlib.Path, sys.argv[2:])
    out = ROOT / "app/src/main/assets/emoji" / which
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("*.webp"):
        old.unlink()
    codes = [code for code in json.loads((emoji_dir / "emoji_api.json").read_text())["code_to_names"]]
    servers = emoji_dir / f"images-{which}-64"
    missing, different, results = [], [], []

    if which == "google":
        noto = noto[0]
        pictures = itertools.chain(
            google_pictures(source, [code for code in codes if code != OCTOPUS]),
            flag_pictures(noto, codes),
            [(OCTOPUS, draw_octopus(noto))],
        )
        for code, picture in pictures:
            server = servers / f"{code}.png"
            if picture is None or not server.exists():
                missing.append(code)
                continue
            results.append((code, difference(picture, server), picture))
        written = []
        for code, d, picture in results:
            if d > MAX_DIFFERENCE and code not in WRONG_ON_SERVER:
                different.append(code)
            else:
                written.append((code, d, save(picture, out / f"{code}.webp")))
    else:
        svgs = {twemoji_key(path.stem): path for path in (source / "assets/svg").glob("*.svg")}
        jobs = []
        for code in codes:
            if code == OCTOPUS:
                continue
            svg, server = svgs.get(twemoji_key(code)), servers / f"{code}.png"
            if svg is None or not server.exists():
                missing.append(code)
                continue
            jobs.append((code, str(svg), str(server), str(out / f"{code}.webp")))
        with multiprocessing.Pool() as pool:
            results = pool.map(twitter_one, jobs, chunksize=8)
        written = [(code, d, size) for code, d, size in results if size]
        different = [code for code, d, size in results if not size]

    out.with_suffix(".txt").write_text("".join(f"{code}\n" for code in sorted(code for code, _, _ in written)))

    total = sum(size for _, _, size in written)
    print(f"{len(written)} emoji, {total} bytes; not in the source or on the server: {missing}")
    print(f"{len(different)} left out because the server's differ: {' '.join(different)}")
    if written:
        differences = sorted((d, code) for code, d, _ in written)
        print(f"difference from the server's pictures: median {differences[len(differences) // 2][0]:.2f}, "
              f"largest {[(round(d, 1), c) for d, c in differences[-5:]]}")


if __name__ == "__main__":
    main()
