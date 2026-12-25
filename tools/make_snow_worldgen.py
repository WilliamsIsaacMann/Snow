#!/usr/bin/env python3
"""Builds the custom "Snow" world generation datapack files for the 1.20.1 forge mod.

Everything lives under 1.20.1-forge/src/main/resources/data/:
  snow/worldgen/noise_settings/snowy_wilderness.json   (terrain shape + surface rules)
  snow/worldgen/world_preset/snowy_wilderness.json      (dimensions: custom overworld + vanilla nether/end)
  snow/worldgen/biome/{snow_fields,spruce_forest,dense_spruce_forest}.json
  snow/worldgen/placed_feature/{spruce_forest_trees,dense_spruce_forest_trees,snow_cover}.json
  snow/worldgen/configured_feature/snow_cover.json
  minecraft/tags/worldgen/world_preset/normal.json      (adds our preset to the world-type list)

The terrain is a gentle 2D field surface (no 3D cave noise; default fluid is air, carvers are
empty and aquifers/ore veins are off). The biome source is our own codec-backed
`com.snow.worldgen.SnowForestBiomeSource` (`snow:forest_patch`): it splits the humidity
(vegetation) noise, nudged by the weirdness noise, into organic patches of snow fields, spruce
forest and a dense old-growth spruce core. It is a custom BiomeSource rather than vanilla
`multi_noise` with an explicit list because vanilla marks explicit multi-noise lists as
experimental (the "Experimental Features" warning screen).

NO PLANTS: the only features are trees. Grass, ferns and flowers were removed from every
biome on user request ("there is still grass spawning, remove the grass or fern or whatever
it is spawning") - the snow cover plus the white/pale textures is the whole look.

IMPORTANT: features shared between biomes must appear in the SAME relative order in every
biome's feature list or vanilla FeatureSorter throws "Feature order cycle found" while
generating the first chunk. Currently every biome lists only its own tree feature (no shared
placed features at all), so no cycle is possible.
STATIC SNOW COVER IS WORLDGEN: the custom feature `snow:snow_cover` runs at step 10
(TOP_LAYER_MODIFICATION, after trees) in every biome and places, on top of every exposed solid
block and leaf block, one SNOW_BLOCK followed by one SNOW layer (layers=1). Dynamic accumulation
is disabled by default (`accumulationEnabled=false` in config); SnowAccumulator only keeps a
dressing pass for already-generated chunks.

This script only writes JSON resources; it is safe to re-run (deterministic output).
Usage: python3 Snow/tools/make_snow_worldgen.py
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "1.20.1-forge" / "src" / "main" / "resources"
DATA = ROOT / "data"


def write_json(path: Path, payload: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")


# --------------------------------------------------------------------------- density functions
def noise(noise_id: str, xz_scale: float, y_scale: float = 0.0) -> dict:
    return {"type": "minecraft:noise", "noise": noise_id, "xz_scale": xz_scale, "y_scale": y_scale}


def add(a: object, b: object) -> dict:
    return {"type": "minecraft:add", "argument1": a, "argument2": b}


def mul(a: object, b: object) -> dict:
    return {"type": "minecraft:mul", "argument1": a, "argument2": b}


def condition(if_true: dict, then_run: dict) -> dict:
    return {"type": "minecraft:condition", "if_true": if_true, "then_run": then_run}


def block(name: str, properties: dict | None = None) -> dict:
    state: dict = {"Name": name}
    if properties:
        state["Properties"] = properties
    return {"type": "minecraft:block", "result_state": state}


def stone_depth(offset: int, add_surface_depth: bool) -> dict:
    return {
        "type": "minecraft:stone_depth",
        "offset": offset,
        "add_surface_depth": add_surface_depth,
        "secondary_depth_range": 0,
        "surface_type": "floor",
    }


# Gentle field terrain: a vertical density gradient (zero crossing around y~74) plus low-frequency
# 2D noises. No 3D noise -> no caves; slope is shallow so open fields stretch for hundreds of
# blocks and only rise/fall by a handful of blocks.
Y_GRADIENT = {
    "type": "minecraft:y_clamped_gradient",
    "from_y": -64,
    "to_y": 160,
    "from_value": 1.6,
    "to_value": -1.0,
}
HEIGHT = add(
    Y_GRADIENT,
    add(
        mul(noise("minecraft:continentalness", 0.6), 0.07),        # very broad swells (~2000 blocks)
        add(
            mul(noise("minecraft:erosion", 1.2), 0.03),            # medium rolling fields
            mul(noise("minecraft:ridge", 2.0), 0.02),              # small soft undulations
        ),
    ),
)

FINAL_DENSITY = mul(
    0.64,
    {
        "type": "minecraft:interpolated",
        "argument": {"type": "minecraft:blend_density", "argument": HEIGHT},
    },
)

# 15 required router fields (NoiseRouter record); unused aquifer/vein/climate fields are constants
# except vegetation (humidity axis for the multi-noise biome patches) and the climate fields the
# sampler reads.
NOISE_ROUTER = {
    "barrier": 0.0,
    "fluid_level_floodedness": 0.0,
    "fluid_level_spread": 0.0,
    "lava": 0.0,
    "temperature": 0.0,
    "vegetation": noise("minecraft:vegetation", 0.9),              # forest patch humidity
    "continents": noise("minecraft:continentalness", 0.25),
    "erosion": noise("minecraft:erosion", 0.25),
    "depth": 0.0,
    "ridges": noise("minecraft:ridge", 0.25),                      # sampled as multi-noise "weirdness"
    "initial_density_without_jaggedness": HEIGHT,
    "final_density": FINAL_DENSITY,
    "vein_toggle": 0.0,
    "vein_ridged": 0.0,
    "vein_gap": 0.0,
}

BEDROCK_RULE = condition(
    {
        "type": "minecraft:vertical_gradient",
        "random_name": "minecraft:bedrock_floor",
        "true_at_and_below": {"above_bottom": 0},
        "false_at_and_above": {"above_bottom": 5},
    },
    block("minecraft:bedrock"),
)

SURFACE_RULE = {
    "type": "minecraft:sequence",
    "sequence": [
        BEDROCK_RULE,
        condition(
            {"type": "minecraft:above_preliminary_surface"},
            {
                "type": "minecraft:sequence",
                "sequence": [
                    # top layer: grass block (snow is added above it by SnowAccumulator)
                    condition(stone_depth(0, False), block("minecraft:grass_block", {"snowy": "false"})),
                    # 2-4 layers of dirt below the grass, then the default stone
                    condition(stone_depth(0, True), block("minecraft:dirt")),
                ],
            },
        ),
    ],
}

NOISE_SETTINGS = {
    "aquifers_enabled": False,
    "default_block": {"Name": "minecraft:stone"},
    # Air instead of water: the world can never contain open water.
    "default_fluid": {"Name": "minecraft:air"},
    "disable_mob_generation": True,
    "legacy_random_source": False,
    "noise": {"height": 384, "min_y": -64, "size_horizontal": 1, "size_vertical": 2},
    "noise_router": NOISE_ROUTER,
    "ore_veins_enabled": False,
    "sea_level": 63,
    "spawn_target": [
        {
            "temperature": [-1.0, 1.0],
            "humidity": [-1.0, 1.0],
            "continentalness": [-1.0, 1.0],
            "erosion": [-1.0, 1.0],
            "depth": 0.0,
            "weirdness": [-1.0, 1.0],
            "offset": 0.0,
        }
    ],
    "surface_rule": SURFACE_RULE,
}

# --------------------------------------------------------------------------- biomes
def biome(features_step9: list[str]) -> dict:
    features: list[list[str]] = [[] for _ in range(11)]
    features[9] = features_step9
    # Step 10 = TOP_LAYER_MODIFICATION, runs after VEGETAL_DECORATION (trees): every exposed
    # block/leaf gets one SNOW_BLOCK with one SNOW layer on top (com.snow.worldgen.SnowCoverFeature).
    features[10] = ["snow:snow_cover"]
    return {
        "carvers": {"air": []},
        "creature_spawn_probability": 0.0,
        "downfall": 0.4,
        "effects": {
            # Clear blue sky (0x87CEEB) + pale blue fog. Do NOT use the old 0xC2D698
            # value - its red+green dominance rendered the sky yellow-green.
            "sky_color": 8900331,
            "fog_color": 13229567,
            "water_color": 10146752,
            "water_fog_color": 12251867,
            "grass_color": 16777215,
            "foliage_color": 16777215,
        },
        "features": features,
        "has_precipitation": True,
        "spawn_costs": {},
        "spawners": {},
        "temperature": -0.5,
    }


SNOW_FIELDS = biome([
    "minecraft:trees_snowy",          # rare lone spruces in the open fields (trees only, no plants)
])
SPRUCE_FOREST = biome([
    "snow:spruce_forest_trees",       # trees only: grass/fern/flower features are removed
])
DENSE_SPRUCE_FOREST = biome([
    "snow:dense_spruce_forest_trees", # trees only: grass/fern/flower features are removed
])

# --------------------------------------------------------------------------- placed features
def placed_trees(feature: str, distribution: list[tuple[int, int]]) -> dict:
    return {
        "feature": feature,
        "placement": [
            {
                "type": "minecraft:count",
                "count": {
                    "type": "minecraft:weighted_list",
                    "distribution": [{"data": data, "weight": weight} for data, weight in distribution],
                },
            },
            {"type": "minecraft:in_square"},
            {"type": "minecraft:surface_water_depth_filter", "max_water_depth": 0},
            {"type": "minecraft:heightmap", "heightmap": "OCEAN_FLOOR"},
            {"type": "minecraft:biome"},
        ],
    }


SPRUCE_FOREST_TREES = placed_trees("minecraft:trees_taiga", [(4, 3), (5, 4), (6, 3)])
DENSE_SPRUCE_FOREST_TREES = placed_trees("minecraft:trees_old_growth_spruce_taiga", [(8, 2), (9, 3), (10, 2)])

# Runs once per chunk at step 10 (after trees), like vanilla freeze_top_layer.
# A placed feature references a CONFIGURED_FEATURE registry id; the configured feature file
# declares the actual registered Feature type (`snow:snow_cover` = SnowCoverFeature).
SNOW_COVER_CONFIGURED = {
    "type": "snow:snow_cover",
    "config": {},
}
SNOW_COVER = {
    "feature": "snow:snow_cover",
    "placement": [
        {"type": "minecraft:biome"},
    ],
}

# --------------------------------------------------------------------------- world preset
VANILLA_NETHER = {
    "type": "minecraft:the_nether",
    "generator": {
        "type": "minecraft:noise",
        "biome_source": {"type": "minecraft:multi_noise", "preset": "minecraft:nether"},
        "settings": "minecraft:nether",
    },
}
VANILLA_END = {
    "type": "minecraft:the_end",
    "generator": {
        "type": "minecraft:noise",
        "biome_source": {"type": "minecraft:the_end"},
        "settings": "minecraft:end",
    },
}

WORLD_PRESET = {
    "dimensions": {
        "minecraft:overworld": {
            "type": "minecraft:overworld",
            "generator": {
                "type": "minecraft:noise",
                # Custom BiomeSource (com.snow.worldgen.SnowForestBiomeSource): splits the
                # humidity noise into fields / forest / dense forest with ragged edges. A
                # custom source (instead of multi_noise with an explicit list) keeps the world
                # Lifecycle.stable() - vanilla treats explicit multi-noise lists as
                # experimental and pops the "Experimental Features" screen on world create.
                "biome_source": {
                    "type": "snow:forest_patch",
                    "fields_biome": "snow:snow_fields",
                    "forest_biome": "snow:spruce_forest",
                    "dense_forest_biome": "snow:dense_spruce_forest",
                },
                "settings": "snow:snowy_wilderness",
            },
        },
        "minecraft:the_end": VANILLA_END,
        "minecraft:the_nether": VANILLA_NETHER,
    }
}


def main() -> None:
    write_json(DATA / "snow/worldgen/noise_settings/snowy_wilderness.json", NOISE_SETTINGS)
    write_json(DATA / "snow/worldgen/world_preset/snowy_wilderness.json", WORLD_PRESET)
    write_json(DATA / "snow/worldgen/biome/snow_fields.json", SNOW_FIELDS)
    write_json(DATA / "snow/worldgen/biome/spruce_forest.json", SPRUCE_FOREST)
    write_json(DATA / "snow/worldgen/biome/dense_spruce_forest.json", DENSE_SPRUCE_FOREST)
    write_json(DATA / "snow/worldgen/placed_feature/spruce_forest_trees.json", SPRUCE_FOREST_TREES)
    write_json(DATA / "snow/worldgen/placed_feature/dense_spruce_forest_trees.json", DENSE_SPRUCE_FOREST_TREES)
    write_json(DATA / "snow/worldgen/placed_feature/snow_cover.json", SNOW_COVER)
    write_json(DATA / "snow/worldgen/configured_feature/snow_cover.json", SNOW_COVER_CONFIGURED)
    # add our preset to the normal world type selector without replacing vanilla presets
    write_json(
        DATA / "minecraft/tags/worldgen/world_preset/normal.json",
        {"replace": False, "values": ["snow:snowy_wilderness"]},
    )
    print("worldgen JSON written under", DATA)


if __name__ == "__main__":
    main()
