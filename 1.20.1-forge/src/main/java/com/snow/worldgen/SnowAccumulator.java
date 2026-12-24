package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Snow cover and accumulation for Snow-generated worlds.
 *
 * <ul>
 *   <li><b>Default cover:</b> every grass column gets {@code initialSnowLayers} snow layers
 *       (default 4) when its chunk is first seen; columns below trees get the ground replaced
 *       by a snow block (plus the layers when there is room), so nothing under a tree stays
 *       bare. Tracked per chunk so each chunk is dressed only once.</li>
 *   <li><b>Over time:</b> very slow random accumulation across ALL rendered chunks around the
 *       players: once per {@code accumulationIntervalTicks} (default 20 ticks) a single random
 *       rendered chunk and a single random column in it are checked. A snow layer fills up to
 *       8, turns into a snow block, and a fresh layer appears on top of the snow block. Growth
 *       starts once a column has at least {@code minLayersToGrow} layers and stops at
 *       {@code maxSnowBlocks} full blocks (default 20). If the chosen block fails the growth
 *       condition the attempt simply fails - no second block is checked in that pass. Heavy
 *       snow doubles the attempts (see {@link SnowWeather#isHeavy()}).</li>
 * </ul>
 * All work is bounded: one pass touches at most a couple of columns spread over the whole
 * rendered area, never a sweep.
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
     * Covers one ground column. The scan starts at the world surface and skips tree parts and
     * plants to find the real terrain block below trunks and canopies, so the ground under
     * trees is covered too. Under a tree the grass/ground block itself is overridden with a
     * snow block (and plants on the ground are replaced with the initial snow layers), which
     * guarantees nothing bare or green stays visible below a tree.
     */
    private static boolean dressColumn(ServerLevel level, int wx, int wz, int layers) {
        int minY = level.getMinBuildHeight();
        int topY = Math.min(level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) - 1,
                level.getMaxBuildHeight() - 1);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        BlockState state = Blocks.AIR.defaultBlockState();
        boolean underTree = false;
        int y = topY;
        while (y >= minY) {
            cursor.set(wx, y, wz);
            state = level.getBlockState(cursor);
            if (state.isAir() || state.is(Blocks.SNOW)) {
                y--;
                continue;
            }
            if (isTreePart(state)) {
                underTree = true;
                y--;
                continue;
            }
            if (isPlant(state)) {
                y--;
                continue;
            }
            break;
        }
        if (y < minY) {
            return false;
        }
        BlockPos ground = new BlockPos(wx, y, wz);
        BlockState groundState = level.getBlockState(ground);
        if (!groundState.is(Blocks.GRASS_BLOCK) && !groundState.is(Blocks.DIRT)
                && !groundState.is(Blocks.STONE)) {
            // Already snowed over (snow block) or not a terrain surface - leave it alone.
            return false;
        }
        BlockPos above = ground.above();
        BlockState aboveState = level.getBlockState(above);
        if (underTree || isTreePart(aboveState)) {
            // Everything below a tree is overridden with snow blocks: replace the grass/ground
            // below the trunk or canopy, then lay snow layers above it when there is room.
            level.setBlock(ground, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
            if (aboveState.isAir() || isPlant(aboveState)) {
                replacePlantWithSnow(level, above, aboveState, layers);
            }
            return true;
        }
        if (groundState.hasProperty(SnowyDirtBlock.SNOWY)
                && !groundState.getValue(SnowyDirtBlock.SNOWY)) {
            level.setBlock(ground, groundState.setValue(SnowyDirtBlock.SNOWY, true), 2);
        }
        if (aboveState.isAir()) {
            level.setBlock(above, snowLayers(layers), 2);
            return true;
        }
        if (isPlant(aboveState)) {
            // No grass/fern/flower may stay in a Snow world: the snow cover replaces every
            // plant (including both halves of tall plants). Existing snow layers are kept.
            replacePlantWithSnow(level, above, aboveState, layers);
            return true;
        }
        return false;
    }

    /** Replaces a plant block (and the upper half of tall plants) with the initial snow layers. */
    private static void replacePlantWithSnow(ServerLevel level, BlockPos pos, BlockState plantState,
                                             int layers) {
        if (plantState.hasProperty(DoublePlantBlock.HALF)) {
            BlockPos upper = pos.above();
            BlockState upperState = level.getBlockState(upper);
            if (upperState.is(plantState.getBlock())
                    && upperState.hasProperty(DoublePlantBlock.HALF)
                    && upperState.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER) {
                level.setBlock(upper, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        level.setBlock(pos, snowLayers(layers), 2);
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
     * Runs every accumulation interval: a small random number of single-column attempts chosen
     * across ALL rendered (loaded) chunks around the players. As soon as one checked block
     * fails a growth condition the pass stops immediately - no further block is tried.
     */
    public static void accumulateAroundPlayers(ServerLevel level) {
        SnowWorldConfig config = SnowWorldConfig.get();
        try {
            boolean heavy = SnowWeather.isHeavy();
            int attempts = config.accumulationAttemptsPerInterval * (heavy ? 2 : 1);
            if (attempts <= 0) {
                return;
            }
            for (int i = 0; i < attempts; i++) {
                if (!accumulateOnce(level, config)) {
                    return; // failed the condition: stop, no need to check the next block
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] snow accumulation pass failed", failure);
        }
    }

    /** One random column from one random rendered chunk; false when its condition failed. */
    private static boolean accumulateOnce(ServerLevel level, SnowWorldConfig config) {
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            return false;
        }
        ServerPlayer player = players.get(level.random.nextInt(players.size()));
        // Rendered chunks = the square of loaded chunks sent around the player (server view
        // distance, which is the client's rendered area).
        int chunkRadius = Math.max(1, level.getServer().getPlayerList().getViewDistance());
        int cx = player.chunkPosition().x + level.random.nextInt(chunkRadius * 2 + 1) - chunkRadius;
        int cz = player.chunkPosition().z + level.random.nextInt(chunkRadius * 2 + 1) - chunkRadius;
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return false; // not loaded/rendered - single failure, no retry
        }
        ChunkPos chunkPos = chunk.getPos();
        int x = chunkPos.getMinBlockX() + level.random.nextInt(16);
        int z = chunkPos.getMinBlockZ() + level.random.nextInt(16);
        return growColumn(level, x, z, config);
    }

    private static boolean growColumn(ServerLevel level, int x, int z, SnowWorldConfig config) {
        int maxLayers = config.maxSnowBlocks * 8;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x,
                level.getMaxBuildHeight() - 1, z);
        // Skip tree parts too so snow columns on the ground below canopies keep accumulating.
        while (pos.getY() > level.getMinBuildHeight()) {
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
