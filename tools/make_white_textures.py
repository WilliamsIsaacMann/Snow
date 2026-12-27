#!/usr/bin/env python3
"""Generates the white grass/plant/leaf texture overrides for the Snow mod.

Reads the vanilla 1.20.1 client jar textures and writes copies into
1.20.1-forge/src/main/resources/assets/minecraft/textures/block/ (alpha/cutout preserved):

* grass, plants, flowers, mushrooms and saplings: pure white RGB 255,255,255 on every visible
  pixel (same as before);
* leaves: user request "first uncolour the leaf into black and white, then make it 90% white or
  95% white ... so its not pure white and still has the darkened parts of its original leaf".
  Every visible vanilla leaf pixel is desaturated to luminance (Rec.709 grayscale), then blended
  90% toward white: value = gray + (255 - gray) * 0.90. The original leaf cutout alpha (holes
  and transparent pixels) is preserved, and transparent texels are filled white so mipmaps do
  not create dark fringes. This keeps ~10% of the vanilla leaf's light/dark vein texture while
  making the leaves white with neutral grayscale shading.

The generated PNGs are committed, so CI does not need the client jar.
Usage: python3 Snow/tools/make_white_textures.py --client-jar /path/to/client-1.20.1.jar
"""
from __future__ import annotations

import argparse
import io
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "minecraft" / "textures" / "block"

PURE_WHITE_TEXTURES = [
    # grass and field plants
    "grass_block_top",
    "grass_block_side_overlay",
    "grass",
    "fern",
    "large_fern_top",
    "large_fern_bottom",
    "tall_grass_top",
    "tall_grass_bottom",
    "dead_bush",
    "sugar_cane",
    # flowers
    "dandelion",
    "poppy",
    "blue_orchid",
    "allium",
    "azure_bluet",
    "red_tulip",
    "orange_tulip",
    "white_tulip",
    "pink_tulip",
    "oxeye_daisy",
    "cornflower",
    "lily_of_the_valley",
    "sunflower_front",
    "sunflower_back",
    "lilac_top",
    "lilac_bottom",
    "rose_bush_top",
    "rose_bush_bottom",
    "peony_top",
    "peony_bottom",
    "pink_petals",
    "pink_petals_stem",
    "torchflower",
    # mushrooms and berry bushes
    "brown_mushroom",
    "red_mushroom",
    "sweet_berry_bush_stage0",
    "sweet_berry_bush_stage1",
    "sweet_berry_bush_stage2",
    "sweet_berry_bush_stage3",
    # saplings
    "oak_sapling",
    "spruce_sapling",
    "birch_sapling",
    "jungle_sapling",
    "acacia_sapling",
    "dark_oak_sapling",
    "cherry_sapling",
]

# Leaves: desaturate to black-and-white then blend 90% toward white, preserving cutout alpha.
LEAF_TEXTURES = [
    "oak_leaves",
    "spruce_leaves",
    "birch_leaves",
    "jungle_leaves",
    "acacia_leaves",
    "dark_oak_leaves",
    "mangrove_leaves",
    "cherry_leaves",
    "azalea_leaves",
    "flowering_azalea_leaves",
]
LEAF_WHITEN = 0.90
# Kept for make_pale_textures.py, which skips every texture handled here.
TEXTURES = PURE_WHITE_TEXTURES + LEAF_TEXTURES


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-jar", required=True, help="vanilla 1.20.1 client jar with assets")
    args = parser.parse_args()

    from PIL import Image

    out_dir = OUT_DIR
    out_dir.mkdir(parents=True, exist_ok=True)
    written = 0
    with zipfile.ZipFile(args.client_jar) as jar:
        names = set(jar.namelist())
        leaf_names = set(LEAF_TEXTURES)
        for texture in TEXTURES:
            entry = f"assets/minecraft/textures/block/{texture}.png"
            if entry not in names:
                raise SystemExit(f"missing vanilla texture: {entry}")
            image = Image.open(io.BytesIO(jar.read(entry))).convert("RGBA")
            pixels = image.load()
            width, height = image.size
            for y in range(height):
                for x in range(width):
                    r, g, b, alpha = pixels[x, y]
                    if texture in leaf_names:
                        if not alpha:
                            # White under transparent cutout texels prevents dark mipmap fringes.
                            pixels[x, y] = (255, 255, 255, 0)
                        else:
                            gray = 0.2126 * r + 0.7152 * g + 0.0722 * b
                            value = int(round(gray + (255.0 - gray) * LEAF_WHITEN))
                            value = max(0, min(255, value))
                            pixels[x, y] = (value, value, value, alpha)
                    elif alpha:
                        pixels[x, y] = (255, 255, 255, alpha)
            image.save(out_dir / f"{texture}.png")
            written += 1
    print(f"wrote {written} white textures to {out_dir}")


if __name__ == "__main__":
    main()
