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
 * <p>Static snow terrain look requested by the user:</p>
 * <ul>
 *   <li>Every exposed ground/terrain surface gets a {@value #SNOW_BLOCK_HEIGHT}-block-tall
 *       stack of {@code minecraft:snow_block} with one snow layer ({@code minecraft:snow},
 *       {@code layers=1}) on top.</li>
 *   <li>Ground directly under a trunk or canopy is covered as well (its own snow stack when
 *       there is air above it, or replaced by snow when a tree block sits directly on it).</li>
 *   <li>Leftover plants are removed.</li>
 *   <li><b>Trees are NOT handled here.</b> Tree blocks (leaves/logs) are skipped entirely, so
 *       this feature can never put snow on lower leaf layers. Tree snow comes from
 *       {@link TopLeafSnowDecorator} during the tree feature itself, which places the same
 *       5-block stack + layer ONLY on the tree's topmost leaf layer.</li>
 * </ul>
 * <p>Dynamic accumulation is disabled by default ({@code accumulationEnabled=false}).</p>
 */
public class SnowCoverFeature extends Feature<NoneFeatureConfiguration> {
    /** Height in snow blocks of the static snow stack placed by worldgen (user: 5 blocks tall). */
    public static final int SNOW_BLOCK_HEIGHT = 5;
    /** Fresh snow layer placed on top of the snow block stack. */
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
                    for (int y = topY; y >= minY; y--) {
                        cursor.set(wx, y, wz);
                        BlockState state = level.getBlockState(cursor);
                        if (state.isAir() || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW)) {
                            continue;
                        }
                        if (isPlant(state)) {
                            level.setBlock(cursor, Blocks.AIR.defaultBlockState(), 2);
                            continue;
                        }
                        if (isTreePart(state)) {
                            // Tree snow is owned by TopLeafSnowDecorator (topmost leaf layer
                            // only): skip every leaf layer / log here, never add snow to trees.
                            continue;
                        }
                        // First non-tree, non-plant solid block from the top is the exposed
                        // ground/terrain surface of this column: cover it once and stop walking
                        // down (stone/dirt below is buried and not an exposed surface).
                        BlockPos above = cursor.above();
                        if (above.getY() < maxY) {
                            BlockState aboveState = level.getBlockState(above);
                            if (aboveState.isAir()) {
                                if (placeSnowStack(level, above) > 0) {
                                    placed++;
                                }
                            } else if (isTreePart(aboveState)) {
                                // Ground directly below a trunk/leaf must not stay bare grass.
                                level.setBlock(cursor, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                                placed++;
                            }
                        }
                        break;
                    }
                }
            }
            if (placed > 0) {
                int covered = COVERED_CHUNKS.incrementAndGet();
                if (covered == 1 || covered % 1000 == 0) {
                    LOGGER.info("[snow] worldgen snow cover: chunk ({}, {}) placed {} ground snow stacks of {} blocks "
                            + "({} chunks covered at worldgen)",
                            baseX >> 4, baseZ >> 4, placed, SNOW_BLOCK_HEIGHT, covered);
                }
            }
            return placed > 0;
        } catch (Throwable failure) {
            LOGGER.error("[snow] worldgen snow cover feature failed", failure);
            return false;
        }
    }

    /**
     * Places up to {@link #SNOW_BLOCK_HEIGHT} full snow blocks starting at {@code start}, then
     * one snow layer on top. Stops early if a non-replaceable block is in the way. Returns the
     * number of snow blocks placed.
     */
    private static int placeSnowStack(WorldGenLevel level, BlockPos start) {
        int maxY = level.getMaxBuildHeight();
        int blocks = 0;
        for (int i = 0; i < SNOW_BLOCK_HEIGHT; i++) {
            BlockPos pos = start.above(i);
            if (pos.getY() >= maxY) {
                break;
            }
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && !isPlant(state)) {
                break;
            }
            level.setBlock(pos, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
            blocks++;
        }
        if (blocks > 0) {
            BlockPos layerPos = start.above(blocks);
            if (layerPos.getY() < maxY) {
                BlockState layerState = level.getBlockState(layerPos);
                if (layerState.isAir() || isPlant(layerState)) {
                    level.setBlock(layerPos, Blocks.SNOW.defaultBlockState()
                            .setValue(SnowLayerBlock.LAYERS, TOP_SNOW_LAYER_COUNT), 2);
                }
            }
        }
        return blocks;
    }

    private static boolean isTreePart(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    private static boolean isPlant(BlockState state) {
        return !state.isAir() && !state.is(Blocks.SNOW) && !state.is(Blocks.SNOW_BLOCK)
                && !isTreePart(state) && state.canBeReplaced();
    }
}
