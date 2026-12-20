#!/usr/bin/env python3
"""Seed the throwaway Zulix test server with realistic content.

Standard library only. Runs on the host against the container's published
HTTPS port, sending the Host header the realm lives at, and trusting exactly
the given certificate.

test-server.sh runs it: seed.py --url https://127.0.0.1:8443 --host 10.0.2.2:8443
    --cacert cert.pem --password-file pw --test-email profile@zulix.test --others a@zulix.test,...
"""

import argparse
import base64
import json
import math
import random
import ssl
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zlib

# ---------------------------------------------------------------- images


def png_bytes(width, height, pixel):
    """Encode an RGB PNG; pixel(x, y) returns (r, g, b)."""
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixel(x, y))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + chunk(b"IEND", b"")
    )


_ZIGZAG = [
    0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5,
    12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
    35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
    58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63,
]  # fmt: skip

_Q_LUMA = [
    16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55,
    14, 13, 16, 24, 40, 57, 69, 56, 14, 17, 22, 29, 51, 87, 80, 62,
    18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
    49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99,
]  # fmt: skip

_Q_CHROMA = [
    17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66, 99, 99, 99, 99,
    24, 26, 56, 99, 99, 99, 99, 99, 47, 66, 99, 99, 99, 99, 99, 99,
] + [99] * 32  # fmt: skip


def _ac_values(head, tail_ranges):
    vals = list(head)
    for lo, hi in tail_ranges:
        vals.extend(range(lo, hi + 1))
    return vals


# Standard Huffman tables from ITU T.81 Annex K.3.
_DC_LUMA = ([0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0], list(range(12)))
_DC_CHROMA = ([0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0], list(range(12)))
_AC_LUMA = (
    [0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7D],
    _ac_values(
        [
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xA1, 0x08, 0x23, 0x42, 0xB1, 0xC1, 0x15, 0x52, 0xD1, 0xF0,
            0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0A, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2A, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
        ],
        [(0x4A, 0x4A), (0x53, 0x5A), (0x63, 0x6A), (0x73, 0x7A), (0x83, 0x8A), (0x92, 0x9A),
         (0xA2, 0xAA), (0xB2, 0xBA), (0xC2, 0xCA), (0xD2, 0xDA), (0xE1, 0xEA), (0xF1, 0xFA)],
    ),
)  # fmt: skip
_AC_CHROMA = (
    [0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77],
    _ac_values(
        [
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xA1, 0xB1, 0xC1, 0x09, 0x23, 0x33, 0x52, 0xF0,
            0x15, 0x62, 0x72, 0xD1, 0x0A, 0x16, 0x24, 0x34, 0xE1, 0x25, 0xF1, 0x17, 0x18, 0x19, 0x1A, 0x26,
            0x27, 0x28, 0x29, 0x2A, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
        ],
        [(0x49, 0x4A), (0x53, 0x5A), (0x63, 0x6A), (0x73, 0x7A), (0x82, 0x8A), (0x92, 0x9A),
         (0xA2, 0xAA), (0xB2, 0xBA), (0xC2, 0xCA), (0xD2, 0xDA), (0xE2, 0xEA), (0xF2, 0xFA)],
    ),
)  # fmt: skip


def _huffman_codes(table):
    bits, vals = table
    assert sum(bits) == len(vals)
    codes, code, k = {}, 0, 0
    for length in range(1, 17):
        for _ in range(bits[length - 1]):
            codes[vals[k]] = (code, length)
            code += 1
            k += 1
        code <<= 1
    return codes


class _BitWriter:
    def __init__(self):
        self.out = bytearray()
        self.acc = 0
        self.n = 0

    def write(self, value, length):
        self.acc = (self.acc << length) | (value & ((1 << length) - 1))
        self.n += length
        while self.n >= 8:
            self.n -= 8
            byte = (self.acc >> self.n) & 0xFF
            self.out.append(byte)
            if byte == 0xFF:
                self.out.append(0)
        self.acc &= (1 << self.n) - 1

    def flush(self):
        if self.n:
            self.write((1 << (8 - self.n)) - 1, 8 - self.n)


_DCT = [
    [(math.sqrt(0.5) if u == 0 else 1.0) / 2 * math.cos((2 * x + 1) * u * math.pi / 16) for x in range(8)]
    for u in range(8)
]


def _fdct(block):
    tmp = [[sum(_DCT[u][x] * block[y * 8 + x] for x in range(8)) for u in range(8)] for y in range(8)]
    return [sum(_DCT[v][y] * tmp[y][u] for y in range(8)) for v in range(8) for u in range(8)]


def jpeg_bytes(width, height, pixel, quality=85):
    """Baseline 4:4:4 JPEG encoder; pixel(x, y) returns (r, g, b)."""
    scale = 5000 / quality if quality < 50 else 200 - 2 * quality
    qtabs = [[max(1, min(255, int((t * scale + 50) // 100))) for t in tab] for tab in (_Q_LUMA, _Q_CHROMA)]
    huff = [
        (_huffman_codes(_DC_LUMA), _huffman_codes(_AC_LUMA)),
        (_huffman_codes(_DC_CHROMA), _huffman_codes(_AC_CHROMA)),
    ]
    planes = ([], [], [])
    for y in range(height):
        for x in range(width):
            r, g, b = pixel(x, y)
            planes[0].append(0.299 * r + 0.587 * g + 0.114 * b - 128)
            planes[1].append(-0.168736 * r - 0.331264 * g + 0.5 * b)
            planes[2].append(0.5 * r - 0.418688 * g - 0.081312 * b)

    bw = _BitWriter()
    pred = [0, 0, 0]

    def emit(value, codes, symbol_run=0):
        size = abs(value).bit_length()
        code, length = codes[(symbol_run << 4) | size]
        bw.write(code, length)
        if size:
            bw.write(value if value > 0 else value + (1 << size) - 1, size)

    for by in range(0, height, 8):
        for bx in range(0, width, 8):
            for c in range(3):
                plane, q = planes[c], qtabs[0 if c == 0 else 1]
                dc_codes, ac_codes = huff[0 if c == 0 else 1]
                block = [
                    plane[min(by + j, height - 1) * width + min(bx + i, width - 1)] for j in range(8) for i in range(8)
                ]
                coeffs = _fdct(block)
                zz = [int(round(coeffs[_ZIGZAG[k]] / q[_ZIGZAG[k]])) for k in range(64)]
                emit(zz[0] - pred[c], dc_codes)
                pred[c] = zz[0]
                run = 0
                for k in range(1, 64):
                    if zz[k] == 0:
                        run += 1
                        continue
                    while run > 15:
                        code, length = ac_codes[0xF0]
                        bw.write(code, length)
                        run -= 16
                    emit(zz[k], ac_codes, run)
                    run = 0
                if run:
                    code, length = ac_codes[0x00]
                    bw.write(code, length)
    bw.flush()

    def seg(marker, payload):
        return struct.pack(">BBH", 0xFF, marker, len(payload) + 2) + payload

    out = bytearray(b"\xff\xd8")
    out += seg(0xE0, b"JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00")
    for i, q in enumerate(qtabs):
        out += seg(0xDB, bytes([i]) + bytes(q[_ZIGZAG[k]] for k in range(64)))
    out += seg(0xC0, struct.pack(">BHHB", 8, height, width, 3) + bytes([1, 0x11, 0, 2, 0x11, 1, 3, 0x11, 1]))
    for tc_th, (bits, vals) in ((0x00, _DC_LUMA), (0x10, _AC_LUMA), (0x01, _DC_CHROMA), (0x11, _AC_CHROMA)):
        out += seg(0xC4, bytes([tc_th]) + bytes(bits) + bytes(vals))
    out += seg(0xDA, bytes([3, 1, 0x00, 2, 0x11, 3, 0x11, 0, 63, 0]))
    out += bw.out
    out += b"\xff\xd9"
    return bytes(out)


def landscape(width, height, seed):
    """A procedural photo-like scene: sky, sun, mountains, lake."""
    rnd = random.Random(seed)
    sun_x, sun_y, sun_r = rnd.uniform(0.2, 0.8) * width, rnd.uniform(0.15, 0.35) * height, height * 0.08
    phases = [rnd.uniform(0, 6.28) for _ in range(3)]
    hue = rnd.uniform(0, 1)

    def ridge(x, layer):
        f = x / width
        return height * (
            0.45
            + 0.12 * layer
            + 0.06 * math.sin(f * 7 + phases[0] + layer)
            + 0.03 * math.sin(f * 19 + phases[1] * layer)
            + 0.015 * math.sin(f * 53 + phases[2])
        )

    def pixel(x, y):
        t = y / height
        if y > height * 0.78:
            mirror = height * 1.56 - y
            r, g, b = pixel(x, int(mirror))
            ripple = 10 * math.sin(y * 0.9 + x * 0.05)
            return (max(0, min(255, int(r * 0.6 + ripple))), int(g * 0.7), min(255, int(b * 0.8 + 40)))
        for layer in (2, 1, 0):
            if y > ridge(x, layer):
                shade = 1 - 0.25 * layer
                base = (40 + 60 * hue, 70 + 40 * (1 - hue), 60)
                n = 8 * math.sin(x * 0.31 + y * 0.17)
                return tuple(max(0, min(255, int(c * shade + n + 20 * (2 - layer)))) for c in base)
        d = math.hypot(x - sun_x, y - sun_y)
        if d < sun_r:
            return (255, 236, 170)
        glow = max(0.0, 1 - d / (sun_r * 5))
        r = 90 + 140 * t + 100 * glow
        g = 140 + 70 * t + 60 * glow
        b = 230 - 60 * t
        return (min(255, int(r)), min(255, int(g)), min(255, int(b)))

    return pixel


def chart(width, height, seed):
    """A flat bar chart style PNG."""
    rnd = random.Random(seed)
    bars = [rnd.uniform(0.2, 0.95) for _ in range(8)]
    colors = [(66, 133, 244), (52, 168, 83), (251, 188, 5), (234, 67, 53)]

    def pixel(x, y):
        margin = 24
        if x < margin or y > height - margin or x > width - 8 or y < 8:
            return (250, 250, 250)
        if y % 40 == 0:
            return (225, 225, 225)
        slot = (width - margin - 8) / len(bars)
        i = int((x - margin) / slot)
        within = (x - margin) - i * slot
        if i < len(bars) and slot * 0.15 < within < slot * 0.85 and y > height - margin - bars[i] * (height - margin - 8):
            return colors[i % len(colors)]
        return (255, 255, 255)

    return pixel


# ---------------------------------------------------------------- API


class Client:
    def __init__(self, base_url, host, ctx, email, api_key):
        self.base_url = base_url.rstrip("/")
        self.host = host
        self.ctx = ctx
        auth = base64.b64encode(f"{email}:{api_key}".encode()).decode()
        self.headers = {"Host": host, "Authorization": f"Basic {auth}", "User-Agent": "ZulixProfileSeed/1"}
        self.email = email

    def call(self, method, path, params=None, body=None, content_type=None):
        url = f"{self.base_url}/api/v1/{path}"
        data = None
        headers = dict(self.headers)
        if body is not None:
            data, headers["Content-Type"] = body, content_type
        elif params is not None:
            encoded = {k: (v if isinstance(v, str) else json.dumps(v)) for k, v in params.items()}
            if method == "GET":
                url += "?" + urllib.parse.urlencode(encoded)
            else:
                data = urllib.parse.urlencode(encoded).encode()
                headers["Content-Type"] = "application/x-www-form-urlencoded"
        for attempt in range(10):
            req = urllib.request.Request(url, data=data, method=method, headers=headers)
            try:
                with urllib.request.urlopen(req, context=self.ctx, timeout=60) as resp:
                    return json.load(resp)
            except urllib.error.HTTPError as e:
                payload = e.read().decode(errors="replace")
                if e.code == 429 and attempt < 9:
                    time.sleep(float(e.headers.get("Retry-After", "2")) + 0.5)
                    continue
                raise SystemExit(f"{method} {path} as {self.email}: HTTP {e.code}: {payload}") from None
        raise SystemExit("unreachable")

    def upload(self, filename, data, mime):
        boundary = uuid.uuid4().hex
        body = (
            f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
            f"Content-Type: {mime}\r\n\r\n"
        ).encode() + data + f"\r\n--{boundary}--\r\n".encode()
        res = self.call("POST", "user_uploads", body=body, content_type=f"multipart/form-data; boundary={boundary}")
        return res["url"]

    def stream_msg(self, stream, topic, content):
        return self.call("POST", "messages", {"type": "stream", "to": stream, "topic": topic, "content": content})["id"]

    def dm(self, to_ids, content):
        return self.call("POST", "messages", {"type": "private", "to": to_ids, "content": content})["id"]

    def react(self, message_id, emoji_name):
        self.call("POST", f"messages/{message_id}/reactions", {"emoji_name": emoji_name})


def fetch_api_key(base_url, host, ctx, email, password):
    data = urllib.parse.urlencode({"username": email, "password": password}).encode()
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/v1/fetch_api_key",
        data=data,
        method="POST",
        headers={"Host": host, "Content-Type": "application/x-www-form-urlencoded"},
    )
    with urllib.request.urlopen(req, context=ctx, timeout=60) as resp:
        return json.load(resp)["api_key"]


# ---------------------------------------------------------------- content

CHANNELS = {
    "general": "Everything that doesn't fit elsewhere.",
    "android": "The Android client: builds, bugs and design.",
    "backend": "Server, database and deployment talk.",
    "design": "Mockups, colors, icons and typography.",
    "random": "Off-topic chatter, photos and links.",
    "announcements": "Releases and other news.",
}

WORDS = (
    "the build cache index scroll feed topic message renderer emoji layout baseline profile startup "
    "network latency thread compose draft unread inbox avatar mention reaction gradle kotlin compose "
    "material theme color spacing padding image thumbnail upload server queue worker database query "
    "migration release version changelog test review commit branch merge rebase deploy rollback "
    "memory frame jank shader animation gesture back predictive navigation channel subscription"
).split()

SENTENCE_STARTS = [
    "I think",
    "Quick update:",
    "Honestly,",
    "FYI",
    "Looks like",
    "Not sure, but",
    "Following up on this,",
    "As far as I can tell,",
    "Small thing:",
    "Good point.",
]


def sentence(rnd, lo=6, hi=18):
    words = [rnd.choice(WORDS) for _ in range(rnd.randint(lo, hi))]
    return f"{rnd.choice(SENTENCE_STARTS)} {' '.join(words)}."


def paragraph(rnd, n=None):
    return " ".join(sentence(rnd) for _ in range(n or rnd.randint(1, 3)))


def code_samples():
    return [
        (
            "kotlin",
            """@Composable
fun MessageRow(message: Message, onClick: () -> Unit) {
    Row(Modifier.clickable(onClick = onClick).padding(16.dp)) {
        Avatar(message.sender)
        Spacer(Modifier.width(8.dp))
        Text(message.content, style = MaterialTheme.typography.bodyLarge)
    }
}""",
        ),
        (
            "python",
            """def fibonacci(n: int) -> list[int]:
    seq = [0, 1]
    while len(seq) < n:
        seq.append(seq[-1] + seq[-2])
    return seq[:n]

print(fibonacci(10))""",
        ),
        (
            "sql",
            """SELECT stream_id, count(*) AS unread
FROM zerver_usermessage um
JOIN zerver_message m ON m.id = um.message_id
WHERE um.flags & 1 = 0
GROUP BY stream_id
ORDER BY unread DESC;""",
        ),
        (
            "bash",
            """#!/usr/bin/env bash
set -euo pipefail
for f in *.apk; do
  apksigner verify --print-certs "$f" | grep SHA-256
done""",
        ),
        (
            "json",
            """{
  "type": "stream",
  "to": "android",
  "topic": "baseline profiles",
  "content": "Hello **world**"
}""",
        ),
        (
            "rust",
            """fn main() {
    let words = vec!["alpha", "beta", "gamma"];
    let lens: Vec<usize> = words.iter().map(|w| w.len()).collect();
    println!("{:?}", lens);
}""",
        ),
    ]


def rich_messages(rnd, image_urls, test_user, test_user_id):
    """Messages covering Zulip's markdown features. Yields content strings."""
    mention = f"@**{test_user}|{test_user_id}**"
    yield f"Hey {mention}, could you take a look at the new scrolling code? :eyes:"
    yield (
        "Release checklist:\n\n"
        "* Bump the version\n* Run the full check\n  * unit tests\n  * lint\n* Tag and push\n\n"
        "1. Build the APK\n2. Install it\n3. Smoke test the **Inbox**, *Channels* and ~~old~~ new search"
    )
    yield "Inline code like `val x = listOf(1, 2, 3)` and `SELECT 1` should render as pills."
    for lang, code in code_samples():
        yield f"Here's the {lang} snippet:\n\n```{lang}\n{code}\n```"
    yield "The quadratic formula is $$x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}$$ as everybody remembers."
    yield "Display math:\n\n```math\n\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}\n```"
    yield "```math\n\\sum_{k=1}^{n} k = \\frac{n(n+1)}{2}\n```\nand inline $$e^{i\\pi} + 1 = 0$$, $$\\alpha \\beta \\gamma$$."
    yield (
        "```quote\nPremature optimization is the root of all evil.\n```\n"
        "Still, a baseline profile is cheap. Also a short reply quote:\n\n> Looks good to me\n> ship it"
    )
    yield "Plot twist:\n\n```spoiler The ending\nThe cache was the problem all along. :face_palm:\n```"
    yield (
        "Benchmarks from this morning:\n\n"
        "| Screen | Cold start (ms) | Frames > 16 ms |\n"
        "|---|---:|---:|\n"
        "| Inbox | 412 | 3 |\n"
        "| Channel feed | 388 | 7 |\n"
        "| Topic | 301 | 2 |\n"
        "| Search | 455 | 11 |"
    )
    yield (
        "Useful links: [Zulip API docs](https://zulip.com/api/), [Android baseline profiles]"
        "(https://developer.android.com/topic/performance/baselineprofiles/overview) and https://example.com/plain-link"
    )
    yield "Standup moved to <time:2027-01-04T09:30:00+01:00>. Retro is <time:2027-01-08T15:00:00+01:00>."
    yield "@**all** heads up: the server restarts tonight for maintenance."
    yield f"Thanks {mention}! :tada: :heart: :+1:"
    yield "Status: :check: done, :warning: risky, :octopus: unrelated. Unicode too: \U0001f680 \U0001f355 \u2615"
    yield "# Heading one\n## Heading two\nSome text under the headings.\n\n---\n\nAnd after a rule."
    for i, url in enumerate(image_urls):
        yield f"Screenshot {i + 1}: [image-{i + 1}]({url})"
    if len(image_urls) >= 2:
        yield f"Two at once:\n[left]({image_urls[0]})\n[right]({image_urls[1]})"
    yield f"A long one. {paragraph(rnd, 6)}\n\n{paragraph(rnd, 5)}\n\n{paragraph(rnd, 4)}"
    yield "**bold**, *italic*, ***both***, ~~strike~~ and a :smile: in one line."


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", required=True)
    ap.add_argument("--host", required=True)
    ap.add_argument("--cacert", required=True)
    ap.add_argument("--password-file", required=True)
    ap.add_argument("--test-email", required=True)
    ap.add_argument("--others", required=True, help="comma-separated emails of the other users")
    args = ap.parse_args()

    ctx = ssl.create_default_context(cafile=args.cacert)
    # The certificate's SAN covers 127.0.0.1 and localhost as well as 10.0.2.2.
    password = open(args.password_file).read().strip()
    rnd = random.Random(1337)

    emails = [args.test_email] + args.others.split(",")
    clients = {}
    for email in emails:
        key = fetch_api_key(args.url, args.host, ctx, email, password)
        clients[email] = Client(args.url, args.host, ctx, email, key)
    me = clients[args.test_email]
    others = [clients[e] for e in emails[1:]]

    # The API may hide real emails behind fake ones, so ask each user who they are.
    uid = {}
    for email, client in clients.items():
        profile = client.call("GET", "users/me")
        uid[email] = profile["user_id"]
        if email == args.test_email:
            test_name = profile["full_name"]
    print(f"seed: {len(uid)} users", flush=True)

    # Channels, everyone subscribed. The first other user creates them.
    owner = others[0]
    for name, desc in CHANNELS.items():
        owner.call(
            "POST",
            "users/me/subscriptions",
            {"subscriptions": [{"name": name, "description": desc}], "principals": [uid[e] for e in emails]},
        )
    print(f"seed: {len(CHANNELS)} channels", flush=True)
    # A private channel with only three members, older than everything else.
    owner.call(
        "POST",
        "users/me/subscriptions",
        {
            "subscriptions": [{"name": "leads", "description": "Private: planning for the team leads."}],
            "principals": [uid[e] for e in emails[:3]],
            "invite_only": True,
        },
    )
    for i in range(8):
        sender = [me, others[0], others[1]][i % 3]
        sender.stream_msg("leads", "planning", paragraph(rnd, 1))

    # Images, uploaded once by two different users.
    images = [
        ("sunset.jpg", jpeg_bytes(480, 320, landscape(480, 320, 1)), "image/jpeg", others[0]),
        ("lake.jpg", jpeg_bytes(320, 480, landscape(320, 480, 2)), "image/jpeg", others[1]),
        ("chart.png", png_bytes(640, 240, chart(640, 240, 3)), "image/png", others[2]),
        ("mountains.png", png_bytes(400, 300, landscape(400, 300, 4)), "image/png", others[0]),
    ]
    image_urls = []
    for filename, data, mime, client in images:
        image_urls.append(client.upload(filename, data, mime))
    print(f"seed: {len(image_urls)} images uploaded", flush=True)

    all_ids = []
    mention_ids = []

    def post(client, stream, topic, content):
        mid = client.stream_msg(stream, topic, content)
        all_ids.append(mid)
        return mid

    # Rich-content topic in #general, spread across senders.
    for content in rich_messages(rnd, image_urls, test_name, uid[args.test_email]):
        mid = post(rnd.choice(others), "general", "markdown showcase", content)
        if test_name in content or "@**all**" in content:
            mention_ids.append(mid)
    # One very long topic for scrolling within a topic.
    for i in range(150):
        sender = me if i % 7 == 3 else rnd.choice(others)
        content = paragraph(rnd)
        if i % 25 == 10:
            lang, code = rnd.choice(code_samples())
            content += f"\n\n```{lang}\n{code}\n```"
        if i % 30 == 15:
            content += f"\n\n[photo]({rnd.choice(image_urls)})"
        post(sender, "android", "baseline profiles", content)
    # Several topics per channel.
    topics = {
        "general": ["welcome", "office plants", "lunch on friday", "keyboard shortcuts"],
        "android": ["scroll jank", "release 0.13", "dark theme", "notifications"],
        "backend": ["database upgrade", "queue workers", "rate limits", "backups", "postgres 17"],
        "design": ["icon set", "message spacing", "color tokens", "typography"],
        "random": ["photos", "music", "weekend plans", "coffee"],
        "announcements": ["server maintenance", "new channel", "version 13.5"],
    }
    for stream, names in topics.items():
        for topic in names:
            for _ in range(rnd.randint(6, 16)):
                sender = me if rnd.random() < 0.12 else rnd.choice(others)
                content = paragraph(rnd)
                r = rnd.random()
                if r < 0.06:
                    content += f"\n\n[image]({rnd.choice(image_urls)})"
                elif r < 0.12:
                    lang, code = rnd.choice(code_samples())
                    content += f"\n\n```{lang}\n{code}\n```"
                elif r < 0.16:
                    content = f"@**{test_name}|{uid[args.test_email]}** {content}"
                elif r < 0.2:
                    content += " `inline code` and $$a^2+b^2=c^2$$"
                mid = post(sender, stream, topic, content)
                if r >= 0.12 and r < 0.16:
                    mention_ids.append(mid)
    print(f"seed: {len(all_ids)} channel messages", flush=True)

    # Widgets.
    poll_id = post(others[1], "general", "lunch on friday", "/poll Where do we go for lunch?\nPizza\nSushi\nThai\nBurgers")
    todo_id = post(others[2], "android", "release 0.13", "/todo Release 0.13\nFix scroll jank\nUpdate translations\nWrite changelog\nTag the release")
    for idx, client in enumerate([me] + others):
        option = [0, 1, 1, 2, 0, 1][idx % 6]
        client.call(
            "POST",
            "submessage",
            {"message_id": str(poll_id), "msg_type": "widget", "content": json.dumps({"type": "vote", "key": f"canned,{option}", "vote": 1})},
        )
    for key in ("0,canned", "2,canned"):
        others[2].call("POST", "submessage", {"message_id": str(todo_id), "msg_type": "widget", "content": json.dumps({"type": "strike", "key": key})})
    others[0].call(
        "POST",
        "submessage",
        {"message_id": str(poll_id), "msg_type": "widget", "content": json.dumps({"type": "new_option", "idx": 1, "option": "Vietnamese"})},
    )
    print("seed: poll and todo widgets", flush=True)

    # Direct messages.
    dm_ids = []
    for other in others[:4]:
        for i in range(rnd.randint(8, 20)):
            sender = me if i % 3 == 1 else other
            target = [uid[other.email]] if sender is me else [uid[args.test_email]]
            content = paragraph(rnd, 1)
            if i == 4:
                content += " `kubectl get pods`"
            dm_ids.append(sender.dm(target, content))
    group = [args.test_email] + [o.email for o in others[:3]]
    for i in range(25):
        sender = clients[group[i % len(group)]]
        dm_ids.append(sender.dm([uid[e] for e in group if e != sender.email], paragraph(rnd, 1)))
    dm_ids.append(others[1].dm([uid[args.test_email]], f"Here's the photo from the trip: [lake]({image_urls[1]})"))
    dm_ids.append(me.dm([uid[args.test_email]], "Note to self: check the startup trace. :memo:"))
    print(f"seed: {len(dm_ids)} direct messages", flush=True)

    # Reactions, from several users, on a random sample.
    emojis = ["+1", "heart", "tada", "smile", "eyes", "rocket", "joy", "thinking", "octopus", "check"]
    reacted = 0
    targets = [(mid, rnd.sample([me] + others, rnd.randint(1, 4))) for mid in rnd.sample(all_ids, min(80, len(all_ids)))]
    targets += [(mid, [me]) for mid in dm_ids[:6]]  # only participants may react to a DM
    for mid, reactors in targets:
        for client in reactors:
            try:
                client.react(mid, rnd.choice(emojis))
                reacted += 1
            except SystemExit as e:
                if "already" not in str(e).lower():
                    raise
    print(f"seed: {reacted} reactions", flush=True)

    # Read state: everything in #random, #announcements, #design and older parts
    # of the long topic is read; the rest stays unread for the Inbox.
    narrow_ids = []
    for stream in ("random", "announcements", "design"):
        res = me.call(
            "GET",
            "messages",
            {"anchor": "newest", "num_before": 1000, "num_after": 0, "narrow": [{"operator": "channel", "operand": stream}]},
        )
        narrow_ids += [m["id"] for m in res["messages"]]
    res = me.call(
        "GET",
        "messages",
        {"anchor": "oldest", "num_before": 0, "num_after": 120, "narrow": [{"operator": "channel", "operand": "android"}, {"operator": "topic", "operand": "baseline profiles"}]},
    )
    narrow_ids += [m["id"] for m in res["messages"]]
    narrow_ids += dm_ids[: len(dm_ids) // 2]
    for i in range(0, len(narrow_ids), 500):
        me.call("POST", "messages/flags", {"messages": narrow_ids[i : i + 500], "op": "add", "flag": "read"})
    # Star a few.
    me.call("POST", "messages/flags", {"messages": mention_ids[:3], "op": "add", "flag": "starred"})

    # Things to see in the app: statuses, a user group, a followed and a muted topic.
    statuses = [("On vacation", "palm_tree"), ("In a meeting", "calendar"), ("Commuting", "bus")]
    for client, (text, emoji) in zip(others, statuses):
        client.call("POST", "users/me/status", {"status_text": text, "emoji_name": emoji})
    me.call("POST", "users/me/status", {"status_text": "Testing Zulix", "emoji_name": "test_tube"})
    owner.call(
        "POST",
        "user_groups/create",
        {"name": "android-team", "description": "People working on the Android app.", "members": [uid[e] for e in emails[:4]]},
    )
    for stream, topic, policy in (("backend", "queue workers", 3), ("random", "music", 1)):
        stream_id = me.call("GET", "get_stream_id", {"stream": stream})["stream_id"]
        me.call("POST", "user_topics", {"stream_id": stream_id, "topic": topic, "visibility_policy": policy})
    print("seed: statuses, a user group, a followed and a muted topic", flush=True)

    total = me.call("GET", "messages", {"anchor": "newest", "num_before": 5000, "num_after": 0})
    unread = sum(1 for m in total["messages"] if "read" not in m["flags"])
    print(f"seed: done, {len(total['messages'])} messages visible to {args.test_email}, {unread} unread", flush=True)


if __name__ == "__main__":
    sys.exit(main())
