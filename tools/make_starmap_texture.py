#!/usr/bin/env python3
"""Builds the night-sky star map texture from NASA's real Deep Star Maps 2020.

Source (public domain, NASA Scientific Visualization Studio, visualization 4851,
"Deep Star Maps 2020" by Ernie Wright / USRA, based on Hipparcos-2, Tycho-2 and Gaia DR2):
  https://science.nasa.gov/svs/deep-star-maps-2020/
  https://assets.science.nasa.gov/content/dam/science/cds/svs/a000000/a004800/a004851/starmap_2020_4k.exr

The 4k EXR is an HDR linear openexr; this script decodes it with ffmpeg to an 8-bit RGB
image, applies a tone curve (gamma 0.45, gain 1.60) so the real Milky Way band and individual
stars read clearly after Minecraft's additive blend over the dark night sky - even through the
breaks in light-snow clouds - and downscales to 2048x1024 PNG for the sky dome.

The NASA map is a plate carree (equirectangular) map in celestial ICRF/J2000 coordinates,
centered at 0h right ascension with RA increasing to the LEFT and declination +90 at the top.
SnowSkyRenderer maps u -> RA = (0.5 - u) * 2pi and v -> Dec = (0.5 - v) * pi accordingly.

The generated PNG is committed, so CI does not need the 34 MB EXR or ffmpeg.
Usage:
  curl -L -o /tmp/starmap_2020_4k.exr <url above>
  python3 Snow/tools/make_starmap_texture.py --exr /tmp/starmap_2020_4k.exr
"""
from __future__ import annotations

import argparse
import subprocess
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT_PATH = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment" / "starmap.png"
)
OUT_SIZE = (2048, 1024)
GAMMA = 0.45
GAIN = 1.60


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--exr", required=True, help="NASA starmap_2020_4k.exr path")
    parser.add_argument("--size", default=f"{OUT_SIZE[0]}x{OUT_SIZE[1]}",
                        help="output PNG size (default 2048x1024)")
    args = parser.parse_args()
    width, height = (int(v) for v in args.size.lower().split("x"))

    with tempfile.TemporaryDirectory() as tmp:
        raw_png = Path(tmp) / "raw.png"
        subprocess.run([
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
            "-i", args.exr, "-frames:v", "1", "-pix_fmt", "rgb24", str(raw_png),
        ], check=True)
        image = Image.open(raw_png).convert("RGB")
    linear = np.asarray(image).astype(np.float32) / 255.0
    toned = np.clip((linear ** GAMMA) * GAIN, 0.0, 1.0)
    result = Image.fromarray((toned * 255.0 + 0.5).astype(np.uint8), "RGB")
    if result.size != (width, height):
        result = result.resize((width, height), Image.LANCZOS)
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    result.save(OUT_PATH, optimize=True)
    print(f"wrote {OUT_PATH.relative_to(ROOT)} ({width}x{height}, {OUT_PATH.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
