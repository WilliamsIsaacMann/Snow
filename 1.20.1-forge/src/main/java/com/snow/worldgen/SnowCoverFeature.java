package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Worldgen feature {@code snow:snow_cover} (placed feature runs once per chunk in all Snow
 * biomes at step 10 = TOP_LAYER_MODIFICATION, after the tree features at step 9).
 *
 * <p>Static terrain snow rule requested by the user (2026-12-25):</p>
 * <ul>
 *   <li>Trees spawn on the grass block; this feature places the snow ON TOP OF the grass block:
 *       the first {@value #SNOW_BLOCK_HEIGHT} blocks above the terrain surface are filled
 *       unconditionally with {@code minecraft:snow_block}, followed by one snow layer
 *       ({@code minecraft:snow}, {@code layers=1}) on top when there is room.</li>
 *   <li>The fill is unconditional: any tree logs/leaves, plants or old snow inside those bottom
 *       5 blocks are overwritten and buried in snow. The terrain/grass block itself is left
 *       untouched underneath.</li>
 *   <li>Tree blocks ABOVE the 5-block snow layer are left alone here. Their snow comes from
 *       {@link TopLeafSnowDecorator}, which places 1 snow block + 1 snow layer on every top leaf
 *       above the snow layer; the top-leaf rule does not apply below the snow layer because
 *       everything there is already covered by the full snow blocks.</li>
 *   <li>Leftover plants above the snow layer are removed.</li>
 * </ul>
 * <p>Dynamic accumulation is weather-driven (see {@link SnowWeather}): none during plain snow,
 * every 40 ticks during medium snow, every 20 ticks during heavy snow and every 10 ticks during
 * blizzard (with 48 random columns attempted per pass spread across all loaded/rendered chunks
 * around the players, so snow builds gently across the whole loaded area rather than clustering
 * at one spot; every existing snow layer from layer 1 upwards can grow, so piles stack well
 * beyond 1 or 3 layers).</p>
 */
public class SnowCoverFeature extends Feature<NoneFeatureConfiguration> {
    /** Height in full snow blocks placed on top of the terrain/grass block (user: 5 blocks). */
    public static final int SNOW_BLOCK_HEIGHT = 5;
    /** Fresh snow layer placed on top of the snow block layer. */
    private static final int TOP_SNOW_LAYER_COUNT = 1;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicInteger COVERED_CHUNKS = new AtomicInteger();

    public SnowCoverFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        try {
            WorldGenLevel level = context.level();
            BlockPos origin = context.origin();
            int baseX = origin.getX();
            int baseZ = origin.getZ();
            int minY = level.getMinBuildHeight();
            int maxY = level.getMaxBuildHeight();
            int placed = 0;
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int wx = baseX + x;
                    int wz = baseZ + z;
                    // Heightmap is already updated by the tree features placed at step 9
                    // (vanilla freeze_top_layer relies on the same heightmap at step 10).
                    int topY = Math.min(maxY - 1,
                            level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) + 2);
                    int groundY = Integer.MIN_VALUE;
                    for (int y = topY; y >= minY; y--) {
                        cursor.set(wx, y, wz);
                        BlockState state = level.getBlockState(cursor);
                        if (state.isAir() || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW)) {
                            continue;
                        }
                        if (isPlant(state)) {
                            // No plants in a Snow world; clear any leftover above the snow layer.
                            level.setBlock(cursor, Blocks.AIR.defaultBlockState(), 2);
                            continue;
                        }
                        if (isTreePart(state)) {
                            // Tree blocks are skipped while searching for the terrain surface.
                            // They are overwritten below if they fall inside the snow layer; tree
                            // blocks above it are left for TopLeafSnowDecorator.
                            continue;
                        }
                        // First non-tree, non-plant solid block from the top is the terrain
                        // surface (grass block) of this column. Leave it untouched underneath.
                        groundY = y;
                        break;
                    }
                    if (groundY == Integer.MIN_VALUE) {
                        continue;
                    }
                    boolean columnChanged = false;
                    // Everything in the first 5 blocks above the grass block is snow - even
                    // tree logs/leaves/plants inside that band are replaced and buried.
                    for (int offset = 1; offset <= SNOW_BLOCK_HEIGHT; offset++) {
                        int snowY = groundY + offset;
                        if (snowY >= maxY) {
                            break;
                        }
                        cursor.set(wx, snowY, wz);
                        BlockState existing = level.getBlockState(cursor);
                        if (!existing.is(Blocks.SNOW_BLOCK)) {
                            level.setBlock(cursor, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                            columnChanged = true;
                        }
                    }
                    // One snow layer on top of the 5-block snow layer, if that position is open.
                    int layerY = groundY + SNOW_BLOCK_HEIGHT + 1;
                    if (layerY < maxY) {
                        cursor.set(wx, layerY, wz);
                        BlockState layerState = level.getBlockState(cursor);
                        if (layerState.isAir() || isPlant(layerState)) {
                            level.setBlock(cursor, Blocks.SNOW.defaultBlockState()
                                    .setValue(SnowLayerBlock.LAYERS, TOP_SNOW_LAYER_COUNT), 2);
                            columnChanged = true;
                        }
                    }
                    if (columnChanged) {
                        placed++;
                    }
                }
            }
            if (placed > 0) {
                int covered = COVERED_CHUNKS.incrementAndGet();
                if (covered == 1 || covered % 1000 == 0) {
                    LOGGER.info("[snow] worldgen snow cover: chunk ({}, {}) covered {} columns with {} full snow blocks "
                            + "above grass (+layer) ({} chunks covered at worldgen)",
                            baseX >> 4, baseZ >> 4, placed, SNOW_BLOCK_HEIGHT, covered);
                }
            }
            return placed > 0;
        } catch (Throwable failure) {
            LOGGER.error("[snow] worldgen snow cover feature failed", failure);
            return false;
        }
    }

    private static boolean isTreePart(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    private static boolean isPlant(BlockState state) {
        return !state.isAir() && !state.is(Blocks.SNOW) && !state.is(Blocks.SNOW_BLOCK)
                && !isTreePart(state) && state.canBeReplaced();
    }
}
