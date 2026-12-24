#!/usr/bin/env python3
"""Generates the pure-white grass/plant/leaf texture overrides for the Snow mod.

Reads the vanilla 1.20.1 client jar textures and writes an all-white copy (RGB 255,255,255,
alpha preserved) of every grass, plant, flower, leaf and sapling texture into
1.20.1-forge/src/main/resources/assets/minecraft/textures/block/. The mod jar resource pack
then overrides the vanilla textures automatically. In a Snow-generated world the biome grass
and foliage colours are white too, so tinted plants (grass, ferns) multiply white x white =
pure white; untinted plants/leaves are white from the texture directly.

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

TEXTURES = [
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
    # leaves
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
    # saplings
    "oak_sapling",
    "spruce_sapling",
    "birch_sapling",
    "jungle_sapling",
    "acacia_sapling",
    "dark_oak_sapling",
    "cherry_sapling",
]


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
        for texture in TEXTURES:
            entry = f"assets/minecraft/textures/block/{texture}.png"
            if entry not in names:
                raise SystemExit(f"missing vanilla texture: {entry}")
            image = Image.open(io.BytesIO(jar.read(entry))).convert("RGBA")
            pixels = image.load()
            width, height = image.size
            for y in range(height):
                for x in range(width):
                    _r, _g, _b, alpha = pixels[x, y]
                    if alpha:
                        pixels[x, y] = (255, 255, 255, alpha)
            image.save(out_dir / f"{texture}.png")
            written += 1
    print(f"wrote {written} white textures to {out_dir}")


if __name__ == "__main__":
    main()
