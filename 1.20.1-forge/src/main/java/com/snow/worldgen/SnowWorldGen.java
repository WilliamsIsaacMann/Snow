package com.snow.worldgen;

import com.mojang.serialization.Codec;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecoratorType;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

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

    /** Custom biome source codec {@code snow:forest_patch} (registered on the mod bus by SnowMod). */
    public static final DeferredRegister<Codec<? extends BiomeSource>> BIOME_SOURCES =
            DeferredRegister.create(Registries.BIOME_SOURCE, NAMESPACE);
    static {
        BIOME_SOURCES.register("forest_patch", () -> SnowForestBiomeSource.CODEC);
    }

    /** Custom worldgen feature {@code snow:snow_cover} (registered on the mod bus by SnowMod). */
    public static final DeferredRegister<Feature<?>> FEATURES =
            DeferredRegister.create(Registries.FEATURE, NAMESPACE);
    static {
        FEATURES.register("snow_cover", () -> new SnowCoverFeature(NoneFeatureConfiguration.CODEC));
    }

    /**
     * Custom tree decorator {@code snow:top_leaf_snow} (registered on the mod bus by SnowMod).
     * Attached to every generated spruce/pine/mega-spruce tree config so every top leaf above
     * the 5-block ground snow layer gets exactly 1 snow block + 1 snow layer.
     */
    public static final DeferredRegister<TreeDecoratorType<?>> TREE_DECORATORS =
            DeferredRegister.create(Registries.TREE_DECORATOR_TYPE, NAMESPACE);
    public static final RegistryObject<TreeDecoratorType<TopLeafSnowDecorator>> TOP_LEAF_SNOW_TYPE =
            TREE_DECORATORS.register("top_leaf_snow",
                    () -> new TreeDecoratorType<>(TopLeafSnowDecorator.CODEC));

    private SnowWorldGen() {
    }
}
