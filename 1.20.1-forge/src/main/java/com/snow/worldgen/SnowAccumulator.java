package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Snow cover and (optional) accumulation for Snow-generated worlds.
 *
 * <ul>
 *   <li><b>Static cover (worldgen + dressing pass):</b> the worldgen feature
 *       {@link SnowCoverFeature} fills the first {@value SnowCoverFeature#SNOW_BLOCK_HEIGHT}
 *       blocks above the grass/terrain surface with full snow blocks plus one snow layer on
 *       top, burying any tree logs/leaves/plants inside that band. Tree blocks above the snow
 *       layer get 1 snow block + 1 snow layer on top leaves from {@link TopLeafSnowDecorator}.
 *       This class keeps the same rule as a dressing pass for already-generated chunks: it
 *       finds the terrain surface, fills the 5 blocks above it with snow blocks (overwriting
 *       tree parts below the snow layer), and places the top snow layer if open.</li>
 *   <li><b>Over time (weather-driven):</b> {@link SnowWeather} drives the accumulation rate
 *       smoothly: plain snow's rate is 0 (and normal vanilla rain/snow in other worlds never
 *       accumulates), medium snow runs a pass every 40 ticks by default, heavy snow every 20
 *       ticks, and blizzard has its own fast tier: every 10 ticks with 4096 attempts (4x the
 *       old shared blizzard count), with the rate easing between weather types during each
 *       weather transition. Attempts are paced every tick across ALL loaded/rendered chunks
 *       around the players (server view-distance square, not a near-player bubble;
 *       failed/capped columns are skipped and the rest proceed), so snow builds across the
 *       whole loaded area: about 512 / 1024 / 8192 single-layer column updates per second for
 *       medium / heavy / blizzard. Every existing snow layer from layer 1 upwards
 *       grows (no 3-layer floor), stacking to 8 layers per block and up to 20 snow blocks.</li>
 * </ul>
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
                if (dressColumn(level, baseX + x, baseZ + z, layers)) {
                    placed++;
                }
            }
        }
        dressedChunks++;
        if (dressedChunks == 1 || dressedChunks % 100 == 0) {
            LOGGER.info("[snow] initial snow dressing: chunk {} covered {} columns ({} chunks dressed)",
                    chunk.getPos(), placed, dressedChunks);
        }
    }

    /**
     * Static ground snow cover for one column, matching {@link SnowCoverFeature}:
     * <ul>
     *   <li>Find the terrain/grass surface by scanning top-down, skipping air, snow, plants
     *       and all tree blocks.</li>
     *   <li>Fill the first {@value SnowCoverFeature#SNOW_BLOCK_HEIGHT} blocks above the grass
     *       with full snow blocks unconditionally - tree logs/leaves, plants and old snow in
     *       that band are overwritten and buried. The grass block itself is left untouched.</li>
     *   <li>Place one snow layer on top of the snow block layer when that position is open.</li>
     * </ul>
     * Tree snow above the snow layer is handled at worldgen by
     * {@link TopLeafSnowDecorator}; this dressing pass never adds snow to visible leaves.
     */
    private static boolean dressColumn(ServerLevel level, int wx, int wz, int layers) {
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        int topY = Math.min(maxY - 1, level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) + 2);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        boolean changed = false;
        int groundY = Integer.MIN_VALUE;
        for (int y = topY; y >= minY; y--) {
            cursor.set(wx, y, wz);
            BlockState state = level.getBlockState(cursor);
            if (state.isAir() || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SNOW)) {
                continue;
            }
            if (isPlant(state)) {
                // No plants in a Snow world (old already-generated chunks).
                level.setBlock(cursor, Blocks.AIR.defaultBlockState(), 2);
                changed = true;
                continue;
            }
            if (isTreePart(state)) {
                // Skip tree blocks while locating the terrain surface; they are buried below
                // if they fall inside the 5-block snow layer and are left alone above it.
                continue;
            }
            groundY = y;
            break;
        }
        if (groundY == Integer.MIN_VALUE) {
            return changed;
        }
        for (int offset = 1; offset <= SnowCoverFeature.SNOW_BLOCK_HEIGHT; offset++) {
            int snowY = groundY + offset;
            if (snowY >= maxY) {
                break;
            }
            cursor.set(wx, snowY, wz);
            BlockState existing = level.getBlockState(cursor);
            if (!existing.is(Blocks.SNOW_BLOCK)) {
                level.setBlock(cursor, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                changed = true;
            }
        }
        int layerY = groundY + SnowCoverFeature.SNOW_BLOCK_HEIGHT + 1;
        if (layerY < maxY) {
            cursor.set(wx, layerY, wz);
            BlockState layerState = level.getBlockState(cursor);
            if (layerState.isAir() || isPlant(layerState)) {
                level.setBlock(cursor, snowLayers(layers), 2);
                changed = true;
            }
        }
        return changed;
    }

    private static BlockState snowLayers(int layers) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
    }

    private static boolean isTreePart(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    private static boolean isPlant(BlockState state) {
        return !state.isAir() && !state.is(Blocks.SNOW) && !state.is(Blocks.SNOW_BLOCK)
                && !isTreePart(state) && state.canBeReplaced();
    }

    /**
     * Runs {@code attempts} random single-column growth attempts spread across ALL
     * loaded/rendered chunks around the players (the server view-distance square), so snow
     * builds across the whole loaded area instead of clustering next to the player. A
     * failed/capped/tree-blocked/unloaded-column attempt is skipped and the next attempt
     * continues. {@link SnowWeather} paces the attempts smoothly every tick (about 25 / 51 /
     * 409 per tick for medium / heavy / blizzard by default) at a smoothly interpolated rate:
     * settled plain snow's rate is 0 (never accumulates); transitions ease the attempt count.
     */
    public static void accumulateAttempts(ServerLevel level, int attempts) {
        if (attempts <= 0) {
            return;
        }
        SnowWorldConfig config = SnowWorldConfig.get();
        try {
            for (int i = 0; i < attempts; i++) {
                accumulateOnce(level, config);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] snow accumulation attempts failed", failure);
        }
    }

    /** One random column from one random loaded chunk across the player's loaded view square. */
    private static boolean accumulateOnce(ServerLevel level, SnowWorldConfig config) {
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            return false;
        }
        ServerPlayer player = players.get(level.random.nextInt(players.size()));
        // Loaded/rendered chunks = the server view-distance square around the player. Picking a
        // uniform chunk from this whole square spreads accumulation across all loaded chunks
        // rather than concentrating updates in a small radius around the player.
        int chunkRadius = Math.max(1, level.getServer().getPlayerList().getViewDistance());
        int cx = player.chunkPosition().x
                + level.random.nextInt(chunkRadius * 2 + 1) - chunkRadius;
        int cz = player.chunkPosition().z
                + level.random.nextInt(chunkRadius * 2 + 1) - chunkRadius;
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return false; // unloaded corner/edge - skip this attempt and keep trying others
        }
        ChunkPos chunkPos = chunk.getPos();
        int x = chunkPos.getMinBlockX() + level.random.nextInt(16);
        int z = chunkPos.getMinBlockZ() + level.random.nextInt(16);
        return growColumn(level, x, z, config);
    }

    private static boolean growColumn(ServerLevel level, int x, int z, SnowWorldConfig config) {
        int maxLayers = config.maxSnowBlocks * 8;
        int minY = level.getMinBuildHeight();
        // Start at the column's WORLD_SURFACE height (includes snow/tree parts) + 2 instead of
        // scanning down from the build limit every attempt; still skips tree parts below.
        int startY = Math.min(level.getMaxBuildHeight() - 1,
                level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 2);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, startY, z);
        // Skip tree parts too so snow columns on the ground below canopies keep accumulating.
        while (pos.getY() > minY) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || isTreePart(state)) {
                pos.move(0, -1, 0);
            } else {
                break;
            }
        }
        BlockState top = level.getBlockState(pos);
        if (top.isAir()) {
            return false;
        }
        if (top.is(Blocks.SNOW)) {
            int layers = top.getValue(SnowLayerBlock.LAYERS);
            int blocksBelow = countSnowBlocksBelow(level, pos, config.maxSnowBlocks + 1);
            int total = blocksBelow * 8 + layers;
            if (total < config.minLayersToGrow || total >= maxLayers) {
                return false;
            }
            if (layers < 8) {
                level.setBlock(pos, top.setValue(SnowLayerBlock.LAYERS, layers + 1), 2);
                noteAccumulation(level, pos, blocksBelow * 8 + layers + 1);
                return true;
            }
            // A full snow layer block becomes a solid snow block with fresh snow on top.
            BlockPos above = pos.above();
            if (!level.getBlockState(above).isAir() || total + 1 > maxLayers) {
                return false;
            }
            level.setBlock(pos, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
            level.setBlock(above, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, 1), 2);
            noteAccumulation(level, above, total + 1);
            return true;
        } else if (top.is(Blocks.SNOW_BLOCK)) {
            int blocks = 1 + countSnowBlocksBelow(level, pos, config.maxSnowBlocks + 1);
            int total = blocks * 8;
            if (total < config.minLayersToGrow || total >= maxLayers) {
                return false;
            }
            BlockPos above = pos.above();
            if (!level.getBlockState(above).isAir()) {
                return false;
            }
            level.setBlock(above, Blocks.SNOW.defaultBlockState()
                    .setValue(SnowLayerBlock.LAYERS, 1), 2);
            noteAccumulation(level, above, total + 1);
            return true;
        }
        return false;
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
