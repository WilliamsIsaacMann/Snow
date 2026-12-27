#!/usr/bin/env python3
"""Generates pale (15% toward white) copies of every vanilla block texture for the Snow mod.

User request: "all blocks should have a white tint, like all 10% or 20% pale." Block colour
providers can only multiply a texture (they can never make a dark texture paler), and vanilla
only calls them for quads that carry a tint index. So the only reliable way to pale every block
is a texture override for every `assets/minecraft/textures/block/*.png`: each RGB channel is
blended 15% toward white (`c + (255 - c) * PALE`), alpha stays untouched. Animated texture
`.mcmeta` sidecars are copied so animations keep working.

The already generated grass/plant/sapling (pure white) and leaf (desaturated then 90% white
with original cutout/darkened leaf texture) overrides from `make_white_textures.py` are left
untouched - they are handled by that script and must keep their white leaf treatment.

The generated PNGs are committed, so CI does not need the client jar.
Usage: python3 Snow/tools/make_pale_textures.py --client-jar /path/to/client-1.20.1.jar
"""
from __future__ import annotations

import argparse
import io
import zipfile
from pathlib import Path, PurePosixPath

from make_white_textures import TEXTURES as WHITE_TEXTURES

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "minecraft" / "textures" / "block"
PALE = 0.15


def pale_lut(pale: float) -> list[int]:
    return [int(round(value + (255 - value) * pale)) for value in range(256)]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-jar", required=True, help="vanilla 1.20.1 client jar with assets")
    parser.add_argument("--pale", type=float, default=PALE, help="blend toward white, 0..1 (default 0.15)")
    args = parser.parse_args()

    from PIL import Image

    pale = max(0.0, min(1.0, args.pale))
    lut = pale_lut(pale)
    white_names = set(WHITE_TEXTURES)
    out_dir = OUT_DIR
    out_dir.mkdir(parents=True, exist_ok=True)
    prefix = "assets/minecraft/textures/block/"
    written = 0
    copied_meta = 0
    with zipfile.ZipFile(args.client_jar) as jar:
        for entry in sorted(jar.namelist()):
            if not entry.startswith(prefix) or entry.endswith("/"):
                continue
            relative = entry[len(prefix):]
            if "/" in relative:
                continue
            if relative.endswith(".png.mcmeta"):
                (out_dir / relative).write_bytes(jar.read(entry))
                copied_meta += 1
                continue
            if not relative.endswith(".png"):
                continue
            texture = PurePosixPath(relative).stem
            if texture in white_names:
                continue  # keep the pure-white overrides from make_white_textures.py
            image = Image.open(io.BytesIO(jar.read(entry))).convert("RGBA")
            red, green, blue, alpha = image.split()
            image = Image.merge("RGBA", (red.point(lut), green.point(lut), blue.point(lut), alpha))
            image.save(out_dir / relative)
            written += 1
    print(f"wrote {written} pale textures ({pale * 100:.0f}% toward white) and copied {copied_meta} .mcmeta into {out_dir}")


if __name__ == "__main__":
    main()
