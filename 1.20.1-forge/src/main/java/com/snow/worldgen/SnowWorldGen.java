package com.snow.worldgen;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPreset;

/**
 * Registry keys of the custom Snow world generation (see {@code data/snow/} and
 * {@code tools/make_snow_worldgen.py}). Keep the ids in sync with those JSON resources.
 */
public final class SnowWorldGen {
    public static final String NAMESPACE = "snow";
    public static final String PRESET_PATH = "snowy_wilderness";

    public static final ResourceKey<WorldPreset> WORLD_PRESET = ResourceKey.create(
            Registries.WORLD_PRESET, new ResourceLocation(NAMESPACE, PRESET_PATH));
    public static final ResourceKey<NoiseGeneratorSettings> NOISE_SETTINGS = ResourceKey.create(
            Registries.NOISE_SETTINGS, new ResourceLocation(NAMESPACE, PRESET_PATH));
    public static final ResourceKey<Biome> SNOW_FIELDS = ResourceKey.create(
            Registries.BIOME, new ResourceLocation(NAMESPACE, "snow_fields"));
    public static final ResourceKey<Biome> SPRUCE_FOREST = ResourceKey.create(
            Registries.BIOME, new ResourceLocation(NAMESPACE, "spruce_forest"));
    public static final ResourceKey<Biome> DENSE_SPRUCE_FOREST = ResourceKey.create(
            Registries.BIOME, new ResourceLocation(NAMESPACE, "dense_spruce_forest"));

    private SnowWorldGen() {
    }
}
