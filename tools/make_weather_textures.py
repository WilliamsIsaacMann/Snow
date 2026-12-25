#!/usr/bin/env python3
"""Generates the modified dense snow weather sheet used by heavy snow and blizzard.

Vanilla Minecraft renders snow weather with ``assets/minecraft/textures/environment/snow.png``
(64x256, sparse white flakes). Snow keeps the original texture untouched. Heavy snow and
blizzard use a modified copy of that original sheet with extra flakes: the vanilla pixels are
overlaid with wrapped (seamless) shifted copies, making the falling snow clearly denser while
still using the original Minecraft snow particle render system.

The generated PNG is committed, so CI does not need the client jar.
Usage: python3 Snow/tools/make_weather_textures.py --client-jar /path/to/client-1.20.1.jar
"""
from __future__ import annotations

import argparse
import io
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_PATH = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment" / "snow_dense.png"
)
VANILLA_SNOW = "assets/minecraft/textures/environment/snow.png"
# Original + two wrapped copies = 3x flake density. Shifts are chosen so the copies do not
# line up with each other or with the tile seam.
SHIFTS = ((0, 0), (21, 97), (43, 181))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-jar", required=True, help="vanilla 1.20.1 client jar with assets")
    args = parser.parse_args()

    from PIL import Image

    with zipfile.ZipFile(args.client_jar) as jar:
        base = Image.open(io.BytesIO(jar.read(VANILLA_SNOW))).convert("RGBA")

    width, height = base.size
    src = base.load()
    out = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    dst = out.load()
    for shift_x, shift_y in SHIFTS:
        for y in range(height):
            for x in range(width):
                r, g, b, a = src[x, y]
                if a == 0:
                    continue
                ox = (x + shift_x) % width
                oy = (y + shift_y) % height
                pr, pg, pb, pa = dst[ox, oy]
                # White flakes only; keep the strongest alpha where copies overlap.
                dst[ox, oy] = (r, g, b, max(pa, a))

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    out.save(OUT_PATH)
    opaque = sum(1 for y in range(height) for x in range(width) if dst[x, y][3] > 0)
    base_opaque = sum(1 for y in range(height) for x in range(width) if src[x, y][3] > 0)
    print(f"wrote {OUT_PATH} ({width}x{height}, {base_opaque} -> {opaque} flake pixels)")


if __name__ == "__main__":
    main()
