#!/usr/bin/env python3
"""Writes core/src/main/resources/links/top-level-domains.txt: what makes "example.com" in a topic's name a link.

Zulip knows such addresses by the Python package tlds, without a few endings that are mostly file names (list_of_tlds in
zerver/lib/markdown/__init__.py). The version is the one in uv.lock of the Zulip version Zulix follows:

    tools/generate-top-level-domains.py path/to/tlds-2026093003/tlds/_data.py
"""
import ast
import pathlib
import re
import sys

FILE_NAMES = {"java", "md", "mov", "py", "zip"}

source = pathlib.Path(sys.argv[1]).resolve()
version = re.fullmatch(r"tlds-(\d+)", source.parent.parent.name)
assert version, "Not in a folder named after the package's version"
domains = set(ast.literal_eval(ast.parse(source.read_text()).body[0].value.args[0])) - FILE_NAMES
assert all(re.fullmatch(r"[a-z][a-z0-9-]*", domain) for domain in domains), "TopLevelDomains.kt expects only these characters"
out = pathlib.Path(__file__).parent.parent / "core/src/main/resources/links/top-level-domains.txt"
out.parent.mkdir(exist_ok=True)
out.write_text(f"# Made by tools/generate-top-level-domains.py from tlds {version[1]}.\n{' '.join(sorted(domains))}\n")
print(f"{len(domains)} domains, {out.stat().st_size} bytes")
