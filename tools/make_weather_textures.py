#!/usr/bin/env python3
"""Generates the modified dense snow weather sheets used by heavy snow and blizzard.

Vanilla Minecraft renders snow weather with ``assets/minecraft/textures/environment/snow.png``
(64x256, sparse white flakes). Snow and medium snow keep the original texture untouched.
Heavy snow and blizzard use modified copies of that original sheet with extra flakes: the
vanilla pixels are overlaid with wrapped (seamless) shifted copies, making the falling snow
clearly denser while still using the original Minecraft snow particle render system.

* heavy snow  -> ``snow_dense.png``: original + 2 wrapped shifts (3x flake density)
* blizzard    -> ``snow_blizzard.png``: original + 5 wrapped shifts (6x flake density, a
  superset of the heavy texture so the heavy -> blizzard transition can cross-fade cleanly)
* transition overlay sheets: ``snow_dense_extra.png`` (only heavy's 2 added shifts) and
  ``snow_blizzard_extra.png`` (only blizzard's 3 added shifts beyond heavy). Transitions draw
  the opaque base sheet plus the extra sheet fading in over it, so existing flakes never dim
  or turn translucent while only the newly added flakes fade in.

The generated PNGs are committed, so CI does not need the client jar.
Usage: python3 Snow/tools/make_weather_textures.py --client-jar /path/to/client-1.20.1.jar
"""
from __future__ import annotations

import argparse
import io
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment"
)
VANILLA_SNOW = "assets/minecraft/textures/environment/snow.png"
# Heavy snow: original + two wrapped copies = 3x flake density.
HEAVY_SHIFTS = ((0, 0), (21, 97), (43, 181))
# Blizzard: heavy's three layers plus three more wrapped copies = 6x flake density. Keeping
# heavy's shifts as the first entries makes the heavy texture a pixel subset of the blizzard
# texture, so cross-fading the two sheets during transitions has no shifting common flakes.
BLIZZARD_SHIFTS = HEAVY_SHIFTS + ((11, 42), (31, 138), (53, 215))
# Overlay-only sheets for transitions: just the flakes added beyond the previous density.
DENSE_EXTRA_SHIFTS = HEAVY_SHIFTS[1:]
BLIZZARD_EXTRA_SHIFTS = BLIZZARD_SHIFTS[len(HEAVY_SHIFTS):]


def compose(base, shifts):
    from PIL import Image

    width, height = base.size
    src = base.load()
    out = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    dst = out.load()
    for shift_x, shift_y in shifts:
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
    opaque = sum(1 for y in range(height) for x in range(width) if dst[x, y][3] > 0)
    return out, opaque


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-jar", required=True, help="vanilla 1.20.1 client jar with assets")
    args = parser.parse_args()

    from PIL import Image

    with zipfile.ZipFile(args.client_jar) as jar:
        base = Image.open(io.BytesIO(jar.read(VANILLA_SNOW))).convert("RGBA")

    width, height = base.size
    src = base.load()
    base_opaque = sum(1 for y in range(height) for x in range(width) if src[x, y][3] > 0)
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    for filename, shifts in (
        ("snow_dense.png", HEAVY_SHIFTS),
        ("snow_blizzard.png", BLIZZARD_SHIFTS),
        ("snow_dense_extra.png", DENSE_EXTRA_SHIFTS),
        ("snow_blizzard_extra.png", BLIZZARD_EXTRA_SHIFTS),
    ):
        image, opaque = compose(base, shifts)
        out_path = OUT_DIR / filename
        image.save(out_path)
        print(f"wrote {out_path} ({width}x{height}, {base_opaque} -> {opaque} flake pixels, "
              f"{len(shifts)} layers)")


if __name__ == "__main__":
    main()
