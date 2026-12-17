#!/usr/bin/env python3
"""Writes core/src/main/resources/emoji/catalog.txt: the emoji picker's sections, in the web app's order.

The server tells us every emoji's names but not its category or place, so those
are bundled. They come from emoji_codes.json, which Zulip builds from
emoji-datasource-google when its development environment is set up:

    tools/generate-emoji-catalog.py path/to/zulip/static/generated/emoji/emoji_codes.json
"""
import json
import pathlib
import sys

ORDER = ["Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink", "Activities",
         "Travel & Places", "Objects", "Symbols", "Flags"]

catalog = json.loads(pathlib.Path(sys.argv[1]).read_text())["emoji_catalog"]
assert set(catalog) == set(ORDER), f"Zulip changed its categories: {sorted(catalog)}"
out = pathlib.Path(__file__).parent.parent / "core/src/main/resources/emoji/catalog.txt"
out.write_text("# Made by tools/generate-emoji-catalog.py. Category, tab, then emoji codes in order.\n"
               + "".join(f"{name}\t{' '.join(catalog[name])}\n" for name in ORDER))
print(f"{sum(map(len, catalog.values()))} emoji, {out.stat().st_size} bytes")
