#!/usr/bin/env python3
"""Writes core/src/main/resources/code/languages.txt: the languages to suggest for a code block.

They are Pygments' names for them, with how popular they are, as Zulip builds them for its web app
(tools/setup/build_pygments_data). Needs the Pygments and jsx-lexer versions in Zulip's uv.lock:

    uv run --with pygments==<version> --with jsx-lexer==<version> \
        tools/generate-code-languages.py path/to/zulip
"""
import json
import pathlib
import sys

from pygments.lexers import get_all_lexers

data = json.loads((pathlib.Path(sys.argv[1]) / "tools/setup/lang.json").read_text())
priorities = data["default"] | data["custom"] | data["aliases"]

languages = {}
for longname, aliases, _, _ in get_all_lexers():
    for alias in aliases:
        if alias != "🔥":
            languages[alias] = longname
languages |= {name: name for name in priorities if name not in languages}

lines = {}
for alias, longname in languages.items():
    assert not set(alias) & set(" =\t\n"), alias
    lines.setdefault(longname, []).append(f"{alias}={priorities[alias]}" if alias in priorities else alias)
out = pathlib.Path(__file__).parent.parent / "core/src/main/resources/code/languages.txt"
out.parent.mkdir(exist_ok=True)
out.write_text("# Made by tools/generate-code-languages.py. A language in each line: its names, with their popularity.\n"
               + "".join(sorted(" ".join(names) + "\n" for names in lines.values())))
print(f"{len(languages)} names of {len(lines)} languages, {out.stat().st_size} bytes")
