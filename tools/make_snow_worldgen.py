#!/usr/bin/env python3
"""Builds the custom "Snow" world generation datapack files for the 1.20.1 forge mod.

Everything lives under 1.20.1-forge/src/main/resources/data/:
  snow/worldgen/noise_settings/snowy_wilderness.json   (terrain shape + surface rules)
  snow/worldgen/world_preset/snowy_wilderness.json      (dimensions: custom overworld + vanilla nether/end)
  snow/worldgen/biome/{snow_fields,spruce_forest,dense_spruce_forest}.json
  snow/worldgen/placed_feature/{spruce_forest_trees,dense_spruce_forest_trees,snow_cover,
                                tall_spruce_checked,tall_pine_checked,tall_mega_spruce_checked,
                                tall_trees_snowy}.json
  snow/worldgen/configured_feature/{snow_cover,tall_spruce,tall_pine,tall_mega_spruce,
                                    tall_trees_taiga,tall_trees_old_growth_spruce_taiga}.json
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
(TOP_LAYER_MODIFICATION, after trees) in every biome and places, on top of every exposed GROUND
surface, a 5-block-tall SNOW_BLOCK stack followed by one SNOW layer (layers=1). It skips all
tree blocks - tree snow is owned by the top_leaf_snow tree decorator. Dynamic accumulation is
disabled by default (`accumulationEnabled=false` in config); SnowAccumulator only keeps a
ground-only dressing pass for already-generated chunks.

TALL SPRUCE TREES: every generated spruce (spruce/pine/mega_spruce variants) uses our own
configured tree features under `snow:tall_*` copied from vanilla 1.20.1 with the trunk placer
base_height raised by 5 (spruce 5 -> 10, pine 6 -> 11, mega_spruce 13 -> 18; spruce also raises
foliage_placer trunk_height 1..2 -> 6..7 so its crown height stays identical). That adds 5
spruce logs to the bottom of the trunk while keeping the vanilla crown shape, i.e. the whole
tree is 5 blocks taller with the crowns 5 blocks higher above the ground. Each tall tree also
carries the custom `snow:top_leaf_snow` TreeDecorator: it runs inside the tree placement and
puts EXACTLY 1 snow block + 1 snow layer on every top leaf (a leaf with no other leaf above it
in its column; TopLeafSnowDecorator); `SnowCoverFeature` at step 10 then only covers the ground
with the 5-block-tall snow layer and never touches tree leaves.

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
    # ground surface gets a 5-block SNOW_BLOCK stack + one SNOW layer (trees are covered by
    # TopLeafSnowDecorator with 1 snow block + layer per top leaf; com.snow.worldgen.SnowCoverFeature).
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
    "snow:tall_trees_snowy",          # rare lone tall spruces in the open fields (no plants)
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


SPRUCE_FOREST_TREES = placed_trees("snow:tall_trees_taiga", [(4, 3), (5, 4), (6, 3)])
DENSE_SPRUCE_FOREST_TREES = placed_trees(
    "snow:tall_trees_old_growth_spruce_taiga", [(8, 2), (9, 3), (10, 2)]
)

# --------------------------------------------------------------------------- tall spruce trees
# The user asked for every spruce tree to get 5 extra spruce logs at the bottom (above the
# ground), making it 5 blocks taller. We copy the vanilla 1.20.1 configured tree features and
# raise the trunk placer's base_height by 5, keeping each crown height the same so the whole
# crown shifts up by exactly 5 with 5 extra logs underneath (spruce also raises its
# trunk_height by 5 because SpruceFoliagePlacer derives crown height from treeHeight -
# trunk_height; pine and mega spruce have fixed crown heights). We also add the custom
# snow:top_leaf_snow decorator to every tall tree (see TOP_LEAF_SNOW_DECORATOR below).
# Custom tree decorator (com.snow.worldgen.TopLeafSnowDecorator): places EXACTLY 1 snow block +
# 1 snow layer on every top leaf of each generated tree (highest leaf in its column with no
# leaf above it; lower leaf layers under another leaf stay bare). Ground snow (SnowCoverFeature
# at step 10) is the 5-block-tall layer; SnowCoverFeature never touches tree blocks.
TOP_LEAF_SNOW_DECORATOR = {"type": "snow:top_leaf_snow"}

TREE_STRAGGLER_PLACEMENT = [
    {
        "type": "minecraft:block_predicate_filter",
        "predicate": {
            "type": "minecraft:would_survive",
            "state": {"Name": "minecraft:spruce_sapling", "Properties": {"stage": "0"}},
        },
    }
]


def uniform(min_inclusive: int, max_inclusive: int) -> dict:
    return {
        "type": "minecraft:uniform",
        "value": {"max_inclusive": max_inclusive, "min_inclusive": min_inclusive},
    }


def spruce_tree(
    *,
    foliage_placer: dict,
    trunk_placer: dict,
    minimum_size: dict,
    decorators: list[dict] | None = None,
    ignore_vines: bool = True,
) -> dict:
    return {
        "type": "minecraft:tree",
        "config": {
            "decorators": decorators or [],
            "dirt_provider": {
                "type": "minecraft:simple_state_provider",
                "state": {"Name": "minecraft:dirt"},
            },
            "foliage_placer": foliage_placer,
            "foliage_provider": {
                "type": "minecraft:simple_state_provider",
                "state": {
                    "Name": "minecraft:spruce_leaves",
                    "Properties": {
                        "distance": "7",
                        "persistent": "false",
                        "waterlogged": "false",
                    },
                },
            },
            "force_dirt": False,
            "ignore_vines": ignore_vines,
            "minimum_size": minimum_size,
            "trunk_placer": trunk_placer,
            "trunk_provider": {
                "type": "minecraft:simple_state_provider",
                "state": {"Name": "minecraft:spruce_log", "Properties": {"axis": "y"}},
            },
        },
    }


_TWO_LAYER_SIZE = {"type": "minecraft:two_layers_feature_size", "limit": 2, "lower_size": 0, "upper_size": 2}

# vanilla spruce: base_height 5 -> 10 (+5 logs). SpruceFoliagePlacer.foliageHeight =
# max(4, treeHeight - trunk_height.sample), so raising trunk_height 1..2 -> 6..7 keeps the
# crown height identical and shifts the whole crown up by exactly 5 (5 extra logs at the bottom).
TALL_SPRUCE = spruce_tree(
    foliage_placer={
        "type": "minecraft:spruce_foliage_placer",
        "offset": uniform(0, 2),
        "radius": uniform(2, 3),
        "trunk_height": uniform(6, 7),
    },
    trunk_placer={
        "type": "minecraft:straight_trunk_placer",
        "base_height": 10,
        "height_rand_a": 2,
        "height_rand_b": 1,
    },
    minimum_size=_TWO_LAYER_SIZE,
    decorators=[TOP_LEAF_SNOW_DECORATOR],
)

# vanilla pine: base_height 6 -> 11 (+5 logs); pine foliage height is fixed (3..4), so the
# whole crown shifts up by 5 automatically (5 extra logs at the bottom).
TALL_PINE = spruce_tree(
    foliage_placer={
        "type": "minecraft:pine_foliage_placer",
        "height": uniform(3, 4),
        "offset": 1,
        "radius": 1,
    },
    trunk_placer={
        "type": "minecraft:straight_trunk_placer",
        "base_height": 11,
        "height_rand_a": 4,
        "height_rand_b": 0,
    },
    minimum_size=_TWO_LAYER_SIZE,
    decorators=[TOP_LEAF_SNOW_DECORATOR],
)

# vanilla mega_spruce: giant_trunk_placer base_height 13 -> 18 (+5 logs); mega-pine crown
# height is fixed (13..17), so the whole crown shifts up by 5 automatically. Keeps alter_ground
# podzol + adds the top-leaf snow decorator.
TALL_MEGA_SPRUCE = spruce_tree(
    foliage_placer={
        "type": "minecraft:mega_pine_foliage_placer",
        "crown_height": uniform(13, 17),
        "offset": 0,
        "radius": 0,
    },
    trunk_placer={
        "type": "minecraft:giant_trunk_placer",
        "base_height": 18,
        "height_rand_a": 2,
        "height_rand_b": 14,
    },
    minimum_size={"type": "minecraft:two_layers_feature_size", "limit": 1, "lower_size": 1, "upper_size": 2},
    decorators=[
        {
            "type": "minecraft:alter_ground",
            "provider": {
                "type": "minecraft:simple_state_provider",
                "state": {"Name": "minecraft:podzol", "Properties": {"snowy": "false"}},
            },
        },
        TOP_LEAF_SNOW_DECORATOR,
    ],
    ignore_vines=False,
)


def checked_tree(configured_feature: str) -> dict:
    return {"feature": configured_feature, "placement": list(TREE_STRAGGLER_PLACEMENT)}


TALL_SPRUCE_CHECKED = checked_tree("snow:tall_spruce")
TALL_PINE_CHECKED = checked_tree("snow:tall_pine")
TALL_MEGA_SPRUCE_CHECKED = checked_tree("snow:tall_mega_spruce")

TALL_TREES_TAIGA = {
    "type": "minecraft:random_selector",
    "config": {
        "default": "snow:tall_spruce_checked",
        "features": [{"chance": 0.33333334, "feature": "snow:tall_pine_checked"}],
    },
}
TALL_TREES_OLD_GROWTH_SPRUCE_TAIGA = {
    "type": "minecraft:random_selector",
    "config": {
        "default": "snow:tall_spruce_checked",
        "features": [
            {"chance": 0.33333334, "feature": "snow:tall_mega_spruce_checked"},
            {"chance": 0.33333334, "feature": "snow:tall_pine_checked"},
        ],
    },
}

# Vanilla trees_snowy placement (mostly 0, rare 1 tree per chunk) pointing at snow:tall_spruce.
TALL_TREES_SNOWY = {
    "feature": "snow:tall_spruce",
    "placement": [
        {
            "type": "minecraft:count",
            "count": {
                "type": "minecraft:weighted_list",
                "distribution": [
                    {"data": 0, "weight": 9},
                    {"data": 1, "weight": 1},
                ],
            },
        },
        {"type": "minecraft:in_square"},
        {"type": "minecraft:surface_water_depth_filter", "max_water_depth": 0},
        {"type": "minecraft:heightmap", "heightmap": "OCEAN_FLOOR"},
        {"type": "minecraft:biome"},
        *TREE_STRAGGLER_PLACEMENT,
    ],
}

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
    write_json(DATA / "snow/worldgen/placed_feature/tall_spruce_checked.json", TALL_SPRUCE_CHECKED)
    write_json(DATA / "snow/worldgen/placed_feature/tall_pine_checked.json", TALL_PINE_CHECKED)
    write_json(DATA / "snow/worldgen/placed_feature/tall_mega_spruce_checked.json", TALL_MEGA_SPRUCE_CHECKED)
    write_json(DATA / "snow/worldgen/placed_feature/tall_trees_snowy.json", TALL_TREES_SNOWY)
    write_json(DATA / "snow/worldgen/configured_feature/tall_spruce.json", TALL_SPRUCE)
    write_json(DATA / "snow/worldgen/configured_feature/tall_pine.json", TALL_PINE)
    write_json(DATA / "snow/worldgen/configured_feature/tall_mega_spruce.json", TALL_MEGA_SPRUCE)
    write_json(DATA / "snow/worldgen/configured_feature/tall_trees_taiga.json", TALL_TREES_TAIGA)
    write_json(
        DATA / "snow/worldgen/configured_feature/tall_trees_old_growth_spruce_taiga.json",
        TALL_TREES_OLD_GROWTH_SPRUCE_TAIGA,
    )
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
