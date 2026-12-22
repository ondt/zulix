#!/usr/bin/env python3
"""Writes app/src/main/res/drawable-<density>/ic_notification.webp: Zulip's Z, white, for notifications.

    nix shell --impure --expr 'with (builtins.getFlake "nixpkgs").legacyPackages.${builtins.currentSystem};
        [ librsvg (python3.withPackages (p: [ p.fonttools p.pillow ])) ]' -c tools/generate-notification-icon.py

Pictures rather than a vector, because the status bar scales the icon to a size of its own: Android draws a
vector at a rounded size first and then stretches that, which softens every edge. A picture is scaled once.

The Z is the launcher icon's path (ic_launcher_foreground.xml), 18 x 20 dp in the middle of 24 dp. Its flat edges
are moved by at most 0.02 dp to lie at 2, 8, 16 and 22 dp, whole pixels at every density.

Needs fontTools and Pillow, and the rsvg-convert command.
"""
import io
import pathlib
import re
import subprocess

from fontTools.pens.recordingPen import RecordingPen
from fontTools.svgLib.path import parse_path
from PIL import Image

RES = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res"
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
ICON_DP = 24

# Where the Z's outermost points and flat edges are in the launcher's path, and where they go, in dp.
COLUMNS = [(206.45, 3), (566.66, 21)]
ROWS = [(185.81, 2), (305.91, 8), (467.20, 16), (587.30, 22)]

# Each pixel's alpha is the share of its this many by this many dots inside the Z.
DOTS = 16


def place(value, stops):
    """[value] moved along the straight lines between [stops]."""
    for (a, to_a), (b, to_b) in zip(stops, stops[1:]):
        if value <= b or b == stops[-1][0]:
            return to_a + (value - a) * (to_b - to_a) / (b - a)


def z_path():
    launcher = (RES / "drawable/ic_launcher_foreground.xml").read_text()
    pen = RecordingPen()
    parse_path(re.search(r'android:pathData="([^"]+)"', launcher)[1], pen)
    letters = {"moveTo": "M", "lineTo": "L", "curveTo": "C", "closePath": "Z", "endPath": ""}
    return " ".join(
        letters[command] + " ".join(f"{place(x, COLUMNS):.5f},{place(y, ROWS):.5f}" for x, y in points)
        for command, points in pen.value
    )


def main():
    svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {ICON_DP} {ICON_DP}"><path d="{z_path()}"/></svg>'
    for density, scale in DENSITIES.items():
        size = round(ICON_DP * scale)
        large = subprocess.run(
            ["rsvg-convert", "-w", str(size * DOTS), "-h", str(size * DOTS)],
            input=svg.encode(), capture_output=True, check=True,
        ).stdout
        alpha = Image.open(io.BytesIO(large)).getchannel("A").reduce(DOTS)
        icon = Image.new("RGBA", alpha.size, "white")
        icon.putalpha(alpha)
        folder = RES / f"drawable-{density}"
        folder.mkdir(exist_ok=True)
        icon.save(folder / "ic_notification.webp", lossless=True, quality=100, method=6, exact=True)


if __name__ == "__main__":
    main()
