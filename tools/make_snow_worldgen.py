#!/usr/bin/env python3
"""Builds the custom "Snow" world generation datapack files for the 1.20.1 forge mod.

Everything lives under 1.20.1-forge/src/main/resources/data/:
  snow/worldgen/noise_settings/snowy_wilderness.json   (terrain shape + surface rules)
  snow/worldgen/world_preset/snowy_wilderness.json      (dimensions: custom overworld + vanilla nether/end)
  snow/worldgen/biome/{snow_fields,spruce_forest,dense_spruce_forest}.json
  snow/worldgen/placed_feature/{spruce_field_trees,spruce_forest_trees,
                                dense_spruce_forest_trees,snow_cover}.json
  snow/worldgen/configured_feature/{snow_cover,spruce_0..3,pine_0..3,mega_spruce_0..3,
                                    forest_trees,dense_forest_trees}.json
  minecraft/tags/worldgen/world_preset/normal.json      (adds our preset to the world-type list)

The terrain is a gentle 2D field surface (no 3D cave noise; default fluid is air, carvers are
empty and aquifers/ore veins are off). Below the surface the standard vanilla overworld ore
placed features run at step 6 (UNDERGROUND_ORES) in every biome, and the vanilla deepslate
surface rule replaces stone with deepslate below y=0 (random 0..8 transition), so deepslate
ores generate below y=0. The biome source is our own codec-backed
`com.snow.worldgen.SnowForestBiomeSource` (`snow:forest_patch`): it splits the humidity
(vegetation) noise, nudged by the weirdness noise, into organic patches of snow fields, spruce
forest and a dense old-growth spruce core. It is a custom BiomeSource rather than vanilla
`multi_noise` with an explicit list because vanilla marks explicit multi-noise lists as
experimental (the "Experimental Features" warning screen).

NO PLANTS: the only SURFACE features are trees; underground the vanilla overworld ores and
stone variants generate. Grass, ferns and flowers were removed from every biome on user
request ("there is still grass spawning, remove the grass or fern or whatever it is spawning")
- the snow cover plus the white/pale textures is the whole look.

IMPORTANT: features shared between biomes must appear in the SAME relative order in every
biome's feature list or vanilla FeatureSorter throws "Feature order cycle found" while
generating the first chunk. Every biome has the exact same OVERWORLD_ORES list at step 6 (same
order) and the same snow_cover at step 10; only the step-9 tree feature differs, so no cycle is
possible.
STATIC SNOW COVER IS WORLDGEN: the custom feature `snow:snow_cover` runs at step 10
(TOP_LAYER_MODIFICATION, after trees) in every biome and fills the first 5 blocks above the
terrain/grass surface with full SNOW_BLOCKs, plus one SNOW layer (layers=1) on top. This fill
is unconditional: tree logs/leaves/plants inside the 5-block band are overwritten and buried in
snow. The grass block itself is left untouched underneath. Tree blocks above the snow layer get
1 snow block + 1 snow layer on every top leaf (highest leaf per column, with air above) from
the `snow:top_leaf_snow` tree decorator; leaves below/inside the snow layer do not use the
top-leaf rule because they are covered fully by snow blocks. Dynamic accumulation is disabled
by default (`accumulationEnabled=false` in config); SnowAccumulator mirrors the same ground
burying rule for already-generated chunks.

SMALL FOREST ISLANDS IN BROAD PLAINS (2026-12-27): the vegetation humidity noise xz_scale is
0.45 (higher frequency than the previous 0.20 pass, so forest patches are ~2.25x smaller across
/ ~5x smaller in area), while SnowForestBiomeSource raises the fields threshold to 0.20 and
the dense threshold stays 0.42 (edge roughness 0.13): open snow fields now dominate as the connected
majority with smaller, scattered spruce forest islands and smaller dense old-growth cores. Tree
attempt counts per chunk stay reduced: forest 5-7 (avg 6), dense core 8-10 (avg 9). The terrain
height noise scales stay broad (continentalness 0.45, erosion 0.8, ridge 1.3) so the fields roll
broadly.

TREE HEIGHTS BY FOREST DENSITY: trees spawn on the grass block at vanilla height (no global
+5 shift) with height varied by forest density + randomness:
  * snow_fields: vanilla height (extra 0).
  * spruce_forest: random extra 0..2 logs at the base (avg +1; 2/3 spruce, 1/3 pine).
  * dense_spruce_forest: random extra 1..3 logs at the base (avg +2; 4/9 spruce, 2/9 pine,
    1/3 mega spruce) - tallest is +3 spruce logs from base.
Extra logs are inserted at the base by raising base_height by `extra`; spruce also raises
foliage_placer trunk_height by `extra` so its crown height stays vanilla and the whole tree
shifts up. Pine/mega_spruce crown heights are fixed, so their crowns shift up automatically.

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
        mul(noise("minecraft:continentalness", 0.45), 0.07),       # even broader swells
        add(
            mul(noise("minecraft:erosion", 0.8), 0.03),            # broad rolling fields
            mul(noise("minecraft:ridge", 1.3), 0.02),              # broad soft undulations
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
    "vegetation": noise("minecraft:vegetation", 0.45),             # smaller forest islands in broad plains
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

# Deepslate layer, identical to vanilla overworld: everything below y=0 becomes deepslate with
# a random deepslate/stone transition between y=0 and y=8. Evaluated after the surface rule,
# so it replaces the stone below the grass/dirt surface layers down to the bedrock floor.
DEEPSLATE_RULE = condition(
    {
        "type": "minecraft:vertical_gradient",
        "random_name": "minecraft:deepslate",
        "true_at_and_below": {"absolute": 0},
        "false_at_and_above": {"absolute": 8},
    },
    block("minecraft:deepslate", {"axis": "y"}),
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
        # Below the surface layers: deepslate below y=0 (vanilla overworld rule).
        DEEPSLATE_RULE,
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

# --------------------------------------------------------------------------- underground ores
# Vanilla overworld ore placed features (the standard plains/taiga UNDERGROUND_ORES list plus
# emerald ore). Their configured features already target both stone_ore_replaceables and
# deepslate_ore_replaceables, so coal/iron/copper/gold/redstone/lapis/diamond/emerald ores
# automatically use the deepslate variants below y=0. Dirt/gravel/granite/diorite/andesite/
# tuff are the vanilla underground stone-variety features from the same step.
OVERWORLD_ORES = [
    "minecraft:ore_dirt",
    "minecraft:ore_gravel",
    "minecraft:ore_granite_upper",
    "minecraft:ore_granite_lower",
    "minecraft:ore_diorite_upper",
    "minecraft:ore_diorite_lower",
    "minecraft:ore_andesite_upper",
    "minecraft:ore_andesite_lower",
    "minecraft:ore_tuff",
    "minecraft:ore_coal_upper",
    "minecraft:ore_coal_lower",
    "minecraft:ore_iron_upper",
    "minecraft:ore_iron_middle",
    "minecraft:ore_iron_small",
    "minecraft:ore_gold",
    "minecraft:ore_gold_lower",
    "minecraft:ore_redstone",
    "minecraft:ore_redstone_lower",
    "minecraft:ore_diamond",
    "minecraft:ore_diamond_large",
    "minecraft:ore_diamond_buried",
    "minecraft:ore_lapis",
    "minecraft:ore_lapis_buried",
    "minecraft:ore_copper",
    "minecraft:ore_emerald",
]

# --------------------------------------------------------------------------- biomes
def biome(features_step9: list[str]) -> dict:
    features: list[list[str]] = [[] for _ in range(11)]
    # Step 6 = UNDERGROUND_ORES (vanilla overworld ores; deepslate ores generate below y=0).
    features[6] = list(OVERWORLD_ORES)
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
    "snow:spruce_field_trees",        # rare lone vanilla-height spruces in the open fields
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


# Sparser forests now that the world is mostly open snow plains: forest ~5-7 attempts/chunk
# (avg 6, was 9); dense old-growth core ~8-10 attempts/chunk (avg 9, was 13). Forest patches are
# smaller islands (vegetation xz_scale 0.45, fields < 0.20, dense > 0.42). Species/height
# variants all keep the sapling survival check inside the selectors (see TREE_SAPLING_CHECK).
SPRUCE_FOREST_TREES = placed_trees("snow:forest_trees", [(5, 2), (6, 4), (7, 2)])
DENSE_SPRUCE_FOREST_TREES = placed_trees(
    "snow:dense_forest_trees", [(8, 2), (9, 4), (10, 2)]
)

# --------------------------------------------------------------------------- tree heights by forest density
# Vanilla 1.20.1 tree configs copied per species with `extra` (0..3) spruce logs inserted at
# the base. For normal spruce, SpruceFoliagePlacer.foliageHeight = max(4, treeHeight -
# trunk_height), so trunk_height is also raised by `extra` to keep the crown height identical
# and shift the whole tree up. Pine (3..4) and mega spruce (13..17) have fixed crown heights,
# so raising base_height shifts their crowns up by `extra` automatically. All trees carry the
# top_leaf_snow decorator (1 snow block + layer on every top leaf above the ground snow layer).
TOP_LEAF_SNOW_DECORATOR = {"type": "snow:top_leaf_snow"}
TREE_SPECIES = ("spruce", "pine", "mega_spruce")
TREE_EXTRA_LOGS = (0, 1, 2, 3)

TREE_SAPLING_CHECK = [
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


def tree_config(species: str, extra: int) -> dict:
    if species == "spruce":
        return spruce_tree(
            foliage_placer={
                "type": "minecraft:spruce_foliage_placer",
                "offset": uniform(0, 2),
                "radius": uniform(2, 3),
                "trunk_height": uniform(1 + extra, 2 + extra),
            },
            trunk_placer={
                "type": "minecraft:straight_trunk_placer",
                "base_height": 5 + extra,
                "height_rand_a": 2,
                "height_rand_b": 1,
            },
            minimum_size=_TWO_LAYER_SIZE,
            decorators=[TOP_LEAF_SNOW_DECORATOR],
        )
    if species == "pine":
        return spruce_tree(
            foliage_placer={
                "type": "minecraft:pine_foliage_placer",
                "height": uniform(3, 4),
                "offset": 1,
                "radius": 1,
            },
            trunk_placer={
                "type": "minecraft:straight_trunk_placer",
                "base_height": 6 + extra,
                "height_rand_a": 4,
                "height_rand_b": 0,
            },
            minimum_size=_TWO_LAYER_SIZE,
            decorators=[TOP_LEAF_SNOW_DECORATOR],
        )
    if species == "mega_spruce":
        return spruce_tree(
            foliage_placer={
                "type": "minecraft:mega_pine_foliage_placer",
                "crown_height": uniform(13, 17),
                "offset": 0,
                "radius": 0,
            },
            trunk_placer={
                "type": "minecraft:giant_trunk_placer",
                "base_height": 13 + extra,
                "height_rand_a": 2,
                "height_rand_b": 14,
            },
            minimum_size={"type": "minecraft:two_layers_feature_size", "limit": 1, "lower_size": 1, "upper_size": 2},
            decorators=[TOP_LEAF_SNOW_DECORATOR],
            ignore_vines=False,
        )
    raise ValueError(f"unknown tree species: {species}")


TREE_CONFIGS = {
    f"snow:{species}_{extra}": tree_config(species, extra)
    for species in TREE_SPECIES
    for extra in TREE_EXTRA_LOGS
}


def checked_variant(species: str, extra: int) -> dict:
    return {
        "feature": f"snow:{species}_{extra}",
        "placement": list(TREE_SAPLING_CHECK),
    }


def tree_selector(entries: list[tuple[str, int]]) -> dict:
    return {
        "type": "minecraft:simple_random_selector",
        "config": {"features": [checked_variant(species, extra) for species, extra in entries]},
    }


# Density distributions (average extra logs strictly increase with density; max +3 in dense):
# - fields: 0 extra (original vanilla height) -> handled by SPRUCE_FIELD_TREES.
# - forest: extra 0/1/2 uniform, species 2/3 spruce + 1/3 pine -> average +1 log.
# - dense:  extra 1/2/3 uniform, species 4/9 spruce + 2/9 pine + 1/3 mega -> average +2 logs.
FOREST_TREE_ENTRIES = [
    (species, extra)
    for extra in (0, 1, 2)
    for species, weight in (("spruce", 2), ("pine", 1))
    for _ in range(weight)
]
DENSE_FOREST_TREE_ENTRIES = [
    (species, extra)
    for extra in (1, 2, 3)
    for species, weight in (("spruce", 4), ("pine", 2), ("mega_spruce", 3))
    for _ in range(weight)
]
FOREST_TREES = tree_selector(FOREST_TREE_ENTRIES)
DENSE_FOREST_TREES = tree_selector(DENSE_FOREST_TREE_ENTRIES)

# Vanilla trees_snowy placement (mostly 0, rare 1 tree per chunk) pointing at snow:spruce_0
# (original vanilla height, 0 extra logs).
SPRUCE_FIELD_TREES = {
    "feature": "snow:spruce_0",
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
        *TREE_SAPLING_CHECK,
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
    write_json(DATA / "snow/worldgen/placed_feature/spruce_field_trees.json", SPRUCE_FIELD_TREES)
    write_json(DATA / "snow/worldgen/placed_feature/spruce_forest_trees.json", SPRUCE_FOREST_TREES)
    write_json(DATA / "snow/worldgen/placed_feature/dense_spruce_forest_trees.json", DENSE_SPRUCE_FOREST_TREES)
    for key, payload in TREE_CONFIGS.items():
        write_json(DATA / f"snow/worldgen/configured_feature/{key.removeprefix('snow:')}.json", payload)
    write_json(DATA / "snow/worldgen/configured_feature/forest_trees.json", FOREST_TREES)
    write_json(DATA / "snow/worldgen/configured_feature/dense_forest_trees.json", DENSE_FOREST_TREES)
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
