#!/usr/bin/env python3
"""Writes licenses/libraries.md: the libraries built into the app, with the license each one's POM names.

Reads the release build's dependencies from Gradle and each library's POM from Gradle's cache
(~/.gradle/caches/modules-2, or $GRADLE_USER_HOME's), following parent POMs when a POM names no
license itself. Run it again when the dependencies change:

    gradle -q :app:dependencies --configuration releaseRuntimeClasspath | tools/list-library-licenses.py
    gradle -q -Pzulix.fdroid=true :app:dependencies --configuration releaseRuntimeClasspath |
        tools/list-library-licenses.py app/src/fdroid/licenses/libraries.md

The second one is for the version for F-Droid.

A license this doesn't know stops it, so that a new one gets its text in licenses/ and a line in
LICENSES below before the list goes out.
"""
import collections
import os
import pathlib
import re
import sys

# The licenses POMs name, as the app shows them, with the file in licenses/ that has the text.
LICENSES = {
    "The Apache Software License, Version 2.0": "Apache-2.0",
    "The Apache License, Version 2.0": "Apache-2.0",
    "Apache License, Version 2.0": "Apache-2.0",
    "Apache-2.0": "Apache-2.0",
    "Apache 2.0": "Apache-2.0",
    "The MIT License": "MIT",
    "MIT License": "MIT",
    "MIT": "MIT",
    "BSD-3-Clause": "BSD-3-Clause",
    "Go License": "BSD-3-Clause",
    "Mozilla Public License, Version 2.0": "MPL-2.0",
    "Android Software Development Kit License": "Android-SDK",
    "LGPL-2.1-or-later": "LGPL-2.1-or-later",  # only JNA, which is also under Apache-2.0
}
HEADINGS = {
    "Apache-2.0": "Apache License 2.0 (Apache-2.0.txt)",
    "MIT": "MIT License",
    "BSD-3-Clause": "BSD 3-Clause License",
    "MPL-2.0": "Mozilla Public License 2.0 (MPL-2.0.txt)",
    "Android-SDK": "Android Software Development Kit License",
}
# Notes on single libraries: where the text is, or which of their licenses the app uses.
NOTES = {
    "org.checkerframework:checker-qual": "checker-qual-MIT.txt",
    "org.jsoup:jsoup": "jsoup-MIT.txt",
    "org.slf4j:slf4j-api": "slf4j-MIT.txt",
    "com.nulab-inc:zxcvbn": "zxcvbn4j-MIT.txt",
    "androidx.datastore:datastore-preferences-external-protobuf":
        "Protocol Buffers by Google, protobuf-BSD-3-Clause.txt",
    "com.google.re2j:re2j": "re2j-BSD-3-Clause.txt",
    "com.goterl:lazysodium-android":
        "source at https://github.com/terl/lazysodium-android; it includes libsodium, libsodium-ISC.txt",
    "net.java.dev.jna:jna": "Apache-2.0 or LGPL-2.1-or-later; Zulix uses it under Apache-2.0",
}
GROUP_NOTES = {
    "Android-SDK": "Google's terms, https://developer.android.com/studio/terms.html. The open source\n"
                   "notices these libraries carry are in google-play-services-notices.txt, which the\n"
                   "build takes from them.",
}

cache = pathlib.Path(os.environ.get("GRADLE_USER_HOME", pathlib.Path.home() / ".gradle")) / "caches/modules-2/files-2.1"


def pom(group, name, version):
    found = sorted((cache / group / name / version).glob("*/*.pom"))
    return found[0].read_text() if found else None


def licenses(group, name, version):
    text = pom(group, name, version)
    if text is None:
        sys.exit(f"No POM for {group}:{name}:{version} in {cache}")
    names = re.findall(r"<license>.*?<name>\s*(.*?)\s*</name>", text, re.S)
    if names:
        return names
    parent = re.search(r"<parent>.*?<groupId>(.*?)</groupId>.*?<artifactId>(.*?)</artifactId>"
                       r".*?<version>(.*?)</version>", text, re.S)
    if parent:
        return licenses(*parent.groups())
    sys.exit(f"{group}:{name}:{version} names no license")


modules = {}
for line in sys.stdin:
    m = re.search(r"--- ([^\s:]+):([^\s:]+)(?::([^\s]+))?(?: -> ([^\s]+))?", line)
    if m and not line.rstrip().endswith(("(c)", "(n)")):  # constraints and unresolved
        group, name, version, resolved = m.groups()
        modules[f"{group}:{name}"] = resolved or version
if not modules:
    sys.exit("No dependencies on stdin")

by_license = collections.defaultdict(list)
for module, version in sorted(modules.items()):
    found = sorted({LICENSES.get(n) or sys.exit(f"Unknown license {n!r} of {module}")
                    for n in licenses(*module.split(":"), version)})
    key = "Apache-2.0" if "Apache-2.0" in found else found[0]
    note = NOTES.get(module)
    by_license[key].append(f"- {module} {version}" + (f" ({note})" if note else ""))

out = pathlib.Path(__file__).parent.parent / (sys.argv[1] if len(sys.argv) > 1 else "licenses/libraries.md")
with out.open("w") as f:
    f.write("# Libraries in Zulix\n\n"
            "The libraries built into the app, from its release build's dependencies, by the license\n"
            "each one's POM names. Made by tools/list-library-licenses.py.\n")
    for key in HEADINGS:
        if key in by_license:
            f.write(f"\n## {HEADINGS[key]}\n\n")
            if key in GROUP_NOTES:
                f.write(GROUP_NOTES[key] + "\n\n")
            f.write("\n".join(by_license[key]) + "\n")
print(f"{len(modules)} libraries: " + ", ".join(f"{len(v)} {k}" for k, v in by_license.items()))
