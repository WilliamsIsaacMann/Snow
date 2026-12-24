package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Snow cover and accumulation for Snow-generated worlds.
 *
 * <ul>
 *   <li><b>Default cover:</b> every grass column gets {@code initialSnowLayers} snow layers
 *       (default 4) when its chunk is first seen - and only that once, tracked per chunk.</li>
 *   <li><b>Over time:</b> random columns around players keep growing while it snows: a snow
 *       layer fills up to 8, turns into a snow block, and a fresh layer appears on top of the
 *       snow block. Growth starts once a column has at least {@code minLayersToGrow} layers
 *       and stops at {@code maxSnowBlocks} full blocks (default 20). Heavy snow is twice as
 *       fast (see {@link SnowWeather#isHeavy()}).</li>
 * </ul>
 * All work is bounded per tick and only on loaded chunks around players.
 */
public final class SnowAccumulator {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Chunks already dressed with the initial cover (ChunkPos.asLong). */
    private static final Set<Long> DRESSED = ConcurrentHashMap.newKeySet();
    private static int dressedChunks;
    private static int accumulatedColumns;
    private static int snowLayerBlockUpdates;

    public static void reset() {
        DRESSED.clear();
        dressedChunks = 0;
        accumulatedColumns = 0;
        snowLayerBlockUpdates = 0;
    }

    /** Runs every 20 ticks: dress any new loaded chunk around the players. */
    public static void dressAroundPlayers(ServerLevel level) {
        SnowWorldConfig config = SnowWorldConfig.get();
        try {
            for (ServerPlayer player : level.players()) {
                dressAround(level, player, config.dressRadiusChunks);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] initial snow dressing pass failed", failure);
        }
    }

    /** Immediate dressing on player join so the spawn view already has its snow cover. */
    public static void dressImmediately(ServerLevel level, ServerPlayer player) {
        SnowWorldConfig config = SnowWorldConfig.get();
        try {
            int before = dressedChunks;
            dressAround(level, player, Math.min(config.dressRadiusChunks, 3));
            LOGGER.info("[snow] initial snow dressing for {}: dressed {} new chunks ({} total)",
                    player.getGameProfile().getName(), dressedChunks - before, dressedChunks);
        } catch (Throwable failure) {
            LOGGER.error("[snow] immediate snow dressing failed", failure);
        }
    }

    private static void dressAround(ServerLevel level, ServerPlayer player, int radiusChunks) {
        ChunkPos center = player.chunkPosition();
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                int cx = center.x + dx;
                int cz = center.z + dz;
                long key = ChunkPos.asLong(cx, cz);
                if (DRESSED.contains(key)) {
                    continue;
                }
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue; // not loaded yet - a later pass will pick it up
                }
                DRESSED.add(key);
                dressChunk(level, chunk);
            }
        }
    }

    private static void dressChunk(ServerLevel level, LevelChunk chunk) {
        SnowWorldConfig config = SnowWorldConfig.get();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        int layers = config.initialSnowLayers;
        int placed = 0;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int wx = baseX + x;
                int wz = baseZ + z;
                int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
                if (groundY < level.getMinBuildHeight() || groundY >= level.getMaxBuildHeight() - 1) {
                    continue;
                }
                BlockPos ground = new BlockPos(wx, groundY, wz);
                BlockState groundState = level.getBlockState(ground);
                if (!groundState.is(Blocks.GRASS_BLOCK)) {
                    continue;
                }
                BlockPos above = ground.above();
                if (!level.getBlockState(above).isAir()) {
                    // Plants stay visible; an existing snow layer means this column is done.
                    continue;
                }
                if (groundState.hasProperty(SnowyDirtBlock.SNOWY)
                        && !groundState.getValue(SnowyDirtBlock.SNOWY)) {
                    level.setBlock(ground, groundState.setValue(SnowyDirtBlock.SNOWY, true), 2);
                }
                level.setBlock(above, Blocks.SNOW.defaultBlockState()
                        .setValue(SnowLayerBlock.LAYERS, layers), 2);
                placed++;
            }
        }
        dressedChunks++;
        if (dressedChunks == 1 || dressedChunks % 100 == 0) {
            LOGGER.info("[snow] initial snow dressing: chunk {} got {} columns x {} layers ({} chunks dressed)",
                    chunk.getPos(), placed, layers, dressedChunks);
        }
    }

    /** Runs every accumulation interval: grow random snow columns around the players. */
    public static void accumulateAroundPlayers(ServerLevel level) {
        SnowWorldConfig config = SnowWorldConfig.get();
        try {
            boolean heavy = SnowWeather.isHeavy();
            int columns = config.accumulationColumnsPerPlayer * (heavy ? 2 : 1);
            if (columns <= 0) {
                return;
            }
            for (ServerPlayer player : level.players()) {
                for (int i = 0; i < columns; i++) {
                    int x = player.getBlockX()
                            + level.random.nextInt(config.accumulationRadius * 2 + 1)
                            - config.accumulationRadius;
                    int z = player.getBlockZ()
                            + level.random.nextInt(config.accumulationRadius * 2 + 1)
                            - config.accumulationRadius;
                    if (!level.hasChunkAt(new BlockPos(x, player.getBlockY(), z))) {
                        continue;
                    }
                    growColumn(level, x, z, config);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] snow accumulation pass failed", failure);
        }
    }

    private static void growColumn(ServerLevel level, int x, int z, SnowWorldConfig config) {
        int maxLayers = config.maxSnowBlocks * 8;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x,
                level.getMaxBuildHeight() - 1, z);
        while (pos.getY() > level.getMinBuildHeight() && level.getBlockState(pos).isAir()) {
            pos.move(0, -1, 0);
        }
        BlockState top = level.getBlockState(pos);
        if (top.isAir()) {
            return;
        }
        if (top.is(Blocks.SNOW)) {
            int layers = top.getValue(SnowLayerBlock.LAYERS);
            int blocksBelow = countSnowBlocksBelow(level, pos, config.maxSnowBlocks + 1);
            int total = blocksBelow * 8 + layers;
            if (total < config.minLayersToGrow || total >= maxLayers) {
                return;
            }
            if (layers < 8) {
                level.setBlock(pos, top.setValue(SnowLayerBlock.LAYERS, layers + 1), 2);
                noteAccumulation(level, pos, blocksBelow * 8 + layers + 1);
            } else {
                // A full snow layer block becomes a solid snow block with fresh snow on top.
                BlockPos above = pos.above();
                if (!level.getBlockState(above).isAir() || total + 1 > maxLayers) {
                    return;
                }
                level.setBlock(pos, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                level.setBlock(above, Blocks.SNOW.defaultBlockState()
                        .setValue(SnowLayerBlock.LAYERS, 1), 2);
                noteAccumulation(level, above, total + 1);
            }
        } else if (top.is(Blocks.SNOW_BLOCK)) {
            int blocks = 1 + countSnowBlocksBelow(level, pos, config.maxSnowBlocks + 1);
            int total = blocks * 8;
            if (total < config.minLayersToGrow || total >= maxLayers) {
                return;
            }
            BlockPos above = pos.above();
            if (!level.getBlockState(above).isAir()) {
                return;
            }
            level.setBlock(above, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, 1), 2);
            noteAccumulation(level, above, total + 1);
        }
    }

    /** Counts the contiguous snow blocks directly below {@code pos}, bounded for safety. */
    private static int countSnowBlocksBelow(ServerLevel level, BlockPos pos, int limit) {
        BlockPos.MutableBlockPos below = pos.mutable();
        int blocks = 0;
        for (int i = 0; i < limit; i++) {
            below.move(0, -1, 0);
            if (below.getY() < level.getMinBuildHeight() || !level.getBlockState(below).is(Blocks.SNOW_BLOCK)) {
                break;
            }
            blocks++;
        }
        return blocks;
    }

    private static void noteAccumulation(ServerLevel level, BlockPos pos, int totalLayers) {
        snowLayerBlockUpdates++;
        accumulatedColumns++;
        if (accumulatedColumns == 1 || accumulatedColumns % 5000 == 0) {
            LOGGER.info("[snow] snow accumulation: column ({}, {}, {}) now at {} layers ({}.{} blocks), "
                            + "{} updates this session",
                    pos.getX(), pos.getY(), pos.getZ(), totalLayers,
                    totalLayers / 8, totalLayers % 8, snowLayerBlockUpdates);
        }
    }

    private SnowAccumulator() {
    }
}
