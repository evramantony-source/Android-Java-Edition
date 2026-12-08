#!/usr/bin/env python3
"""Tells whether an emulator screenshot shows a drawn game screen.

Used by scripts/ci/emulator-run.sh for versions whose logs carry no title-screen marker (before
1.7 there is no logs/latest.log). The on-screen controls sit at the edges, so only the middle of
the screen is measured: a title screen (dirt or panorama background, buttons, logo) fills it with
texture, so many neighbouring pixels differ, while a game that never drew stays black or one flat
colour with only a cursor or button edge in it. Calibrated on CI screenshots: title screens gave
0.043 (1.6.4, few buttons) to 0.126 (1.20.1) of neighbouring pixels differing and 16 (b1.7.3's
dirt background) to 174 colours; a black screen 0.003 and 3; a stuck red/black screen 0.019 and 46.

Prints "drawn <edges> <colours> <share>" or "blank ..." and exits 0 when drawn, 1 when not,
2 when the file isn't a PNG it can read. No third-party modules: plain zlib PNG decoding.

Usage: scripts/ci/screen-check.py screenshot.png
"""
import struct
import sys
import zlib
from collections import Counter

MIN_EDGES = 0.03      # share of horizontally neighbouring pixels whose brightness differs by >12
MIN_COLOURS = 16      # distinct 4-bit-per-channel colours in the middle of the screen
MAX_TOP_SHARE = 0.70  # the most common colour may cover at most this share of the middle


def read_png(path):
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos, idat, w = 8, b"", 0
    while pos < len(data):
        n, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if kind == b"IHDR":
            w, h, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
            if depth != 8 or ctype not in (2, 6) or interlace:
                raise ValueError(f"unsupported PNG (depth {depth}, colour type {ctype}, interlace {interlace})")
            bpp = 4 if ctype == 6 else 3
        elif kind == b"IDAT":
            idat += body
        elif kind == b"IEND":
            break
        pos += 12 + n
    raw = zlib.decompress(idat)
    stride = w * bpp
    rows, prev, i = [], bytearray(stride), 0
    for _ in range(h):
        f = raw[i]; line = bytearray(raw[i + 1:i + 1 + stride]); i += 1 + stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1: line[x] = (line[x] + a) & 255
            elif f == 2: line[x] = (line[x] + b) & 255
            elif f == 3: line[x] = (line[x] + ((a + b) >> 1)) & 255
            elif f == 4:
                p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(bytes(line)); prev = line
    return w, h, bpp, rows


def main(path):
    try:
        w, h, bpp, rows = read_png(path)
    except Exception as e:  # noqa: BLE001 - any unreadable file is reported the same way
        print(f"unreadable {e}")
        return 2
    colours, pairs, edges = Counter(), 0, 0
    for y in range(h * 30 // 100, h * 70 // 100):
        row = rows[y]
        last = None
        for x in range(w * 30 // 100, w * 70 // 100):
            o = x * bpp
            r, g, b = row[o], row[o + 1], row[o + 2]
            lum = (r * 3 + g * 6 + b) // 10
            if last is not None:
                pairs += 1
                edges += abs(lum - last) > 12
            last = lum
            colours[(r >> 4, g >> 4, b >> 4)] += 1
    total = sum(colours.values()) or 1
    share = colours.most_common(1)[0][1] / total if colours else 1.0
    edge = edges / (pairs or 1)
    drawn = edge >= MIN_EDGES and len(colours) >= MIN_COLOURS and share <= MAX_TOP_SHARE
    print(f"{'drawn' if drawn else 'blank'} {edge:.3f} {len(colours)} {share:.2f}")
    return 0 if drawn else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
