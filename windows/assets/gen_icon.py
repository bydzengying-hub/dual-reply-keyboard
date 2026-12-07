#!/usr/bin/env python3
"""Generate crisp multi-size Windows .ico (16/32/48/256 PNG-in-ICO) using stdlib only."""
import os
import struct
import zlib


def make_png(size: int) -> bytes:
    rows = bytearray()
    radius = size * 0.22
    cx0, cx1 = size * 0.28, size * 0.56
    # Draw rounded indigo #5C5CD6 badge with two offset white rounded reply cards
    for y in range(size):
        rows.append(0)  # filter type None
        for x in range(size):
            # Rounded rect signed distance check for outer icon
            dx = max(radius - x - 0.5, x + 0.5 - (size - radius), 0.0)
            dy = max(radius - y - 0.5, y + 0.5 - (size - radius), 0.0)
            dist = (dx * dx + dy * dy) ** 0.5
            if dist > radius:
                rows.extend((0, 0, 0, 0))
                continue

            alpha = 255
            if dist > radius - 1.0:
                alpha = max(0, min(255, int((radius - dist) * 255)))

            nx = (x + 0.5) / size
            ny = (y + 0.5) / size

            # Two stylized white speech/reply bars representing ⚡简略版 & 📄全面版
            in_top_card = 0.22 <= nx <= 0.72 and 0.25 <= ny <= 0.43
            in_bot_card = 0.28 <= nx <= 0.78 and 0.54 <= ny <= 0.75
            in_bolt_accent = 0.22 <= nx <= 0.31 and 0.25 <= ny <= 0.43

            if in_bolt_accent:
                # Emerald mint accent #34D399
                rows.extend((0x34, 0xD3, 0x99, alpha))
            elif in_top_card or in_bot_card:
                # Crisp white reply cards
                rows.extend((0xFF, 0xFF, 0xFF, alpha))
            else:
                # Brand indigo #5C5CD6 with subtle top-bottom gradient
                t = ny
                r = int(0x64 * (1 - t) + 0x4A * t)
                g = int(0x64 * (1 - t) + 0x4A * t)
                b = int(0xE2 * (1 - t) + 0xC6 * t)
                rows.extend((r, g, b, alpha))

    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(rows), 9)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def write_ico(out_path: str) -> None:
    sizes = [16, 32, 48, 256]
    images = [make_png(s) for s in sizes]

    header = struct.pack("<HHH", 0, 1, len(sizes))
    offset = 6 + 16 * len(sizes)
    entries = bytearray()
    for size, img in zip(sizes, images):
        w_byte = 0 if size == 256 else size
        h_byte = 0 if size == 256 else size
        entries.extend(struct.pack("<BBBBHHII", w_byte, h_byte, 0, 0, 1, 32, len(img), offset))
        offset += len(img)

    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(header)
        f.write(entries)
        for img in images:
            f.write(img)


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    out = os.path.join(here, "dualreply.ico")
    write_ico(out)
    print("Generated:", out, os.path.getsize(out), "bytes")
