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
 *       {@link SnowCoverFeature} places a {@value SnowCoverFeature#SNOW_BLOCK_HEIGHT}-block
 *       tall snow block stack plus one snow layer on top of every exposed ground surface at
 *       chunk generation; tree snow is placed by {@link TopLeafSnowDecorator} on the topmost
 *       leaf layer only. This class keeps the ground rule as a dressing pass for
 *       already-generated chunks: it walks each column top-down and covers the exposed ground
 *       with that stack, ignoring all tree blocks (never adds snow to leaf layers). Ground
 *       directly below a trunk/leaf is replaced with a snow block and leftover plants are
 *       removed. Old thin grass snow layers are upgraded to the stack.</li>
 *   <li><b>Over time (disabled by default):</b> only when {@code accumulationEnabled=true} in
 *       config, a slow random accumulation pass runs across all rendered chunks as described in
 *       {@link SnowWorldConfig}. Default is OFF - the look comes purely from the generated
 *       static cover.</li>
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
     * Static ground snow cover for one column, walking from the top down:
     * <ul>
     *   <li>Tree blocks are ignored completely - tree snow was placed at worldgen by
     *       {@link TopLeafSnowDecorator} on the topmost leaf layer only; this pass never adds
     *       snow to leaves or logs.</li>
     *   <li>The exposed ground gets a {@value SnowCoverFeature#SNOW_BLOCK_HEIGHT}-block snow
     *       stack + snow layer when it has air above it, or is replaced by a snow block when a
     *       trunk/leaf sits directly on it.</li>
     *   <li>Plants are removed; old single-layer snow on ground is upgraded to the stack.</li>
     * </ul>
     */
    private static boolean dressColumn(ServerLevel level, int wx, int wz, int layers) {
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        int topY = Math.min(maxY - 1, level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) + 2);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        boolean changed = false;
        for (int y = topY; y >= minY; y--) {
            cursor.set(wx, y, wz);
            BlockState state = level.getBlockState(cursor);
            if (state.isAir() || state.is(Blocks.SNOW_BLOCK)) {
                continue;
            }
            if (isPlant(state)) {
                // No plants in a Snow world (old already-generated chunks).
                level.setBlock(cursor, Blocks.AIR.defaultBlockState(), 2);
                changed = true;
                continue;
            }
            if (state.is(Blocks.SNOW)) {
                // Upgrade the old thin cover (single snow layer on ground) to the 5-block stack.
                BlockPos below = cursor.below();
                BlockPos above = cursor.above();
                if (below.getY() >= minY && isGround(level.getBlockState(below))
                        && above.getY() < maxY && level.getBlockState(above).isAir()) {
                    level.setBlock(cursor, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                    placeSnowStack(level, above, SnowCoverFeature.SNOW_BLOCK_HEIGHT - 1, layers);
                    changed = true;
                }
                continue;
            }
            if (isTreePart(state)) {
                // Trees are decorated separately (top leaf layer only) - never cover leaf layers here.
                continue;
            }
            // First non-tree, non-plant solid block from the top is the exposed ground.
            BlockPos above = cursor.above();
            if (above.getY() < maxY) {
                BlockState aboveState = level.getBlockState(above);
                if (aboveState.isAir()) {
                    if (placeSnowStack(level, above, SnowCoverFeature.SNOW_BLOCK_HEIGHT, layers) > 0) {
                        changed = true;
                    }
                } else if (isTreePart(aboveState)) {
                    // Ground directly below a trunk/leaf must not stay bare grass.
                    level.setBlock(cursor, Blocks.SNOW_BLOCK.defaultBlockState(), 2);
                    changed = true;
                }
            }
            break;
        }
        return changed;
    }

    /**
     * Places up to {@code blockCount} full snow blocks starting at {@code start} and one snow
     * layer ({@code layers} layers) on top. Stops early when a non-replaceable block is in the
     * way. Returns the number of snow blocks placed.
     */
    private static int placeSnowStack(ServerLevel level, BlockPos start, int blockCount, int layers) {
        int maxY = level.getMaxBuildHeight();
        int blocks = 0;
        for (int i = 0; i < blockCount; i++) {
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
                    level.setBlock(layerPos, snowLayers(layers), 2);
                }
            }
        }
        return blocks;
    }

    private static boolean isGround(BlockState state) {
        // BlockTags.DIRT includes grass_block, dirt, podzol (mega spruce alter_ground), etc.
        return state.is(BlockTags.DIRT) || state.is(Blocks.STONE);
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
        if (!config.accumulationEnabled) {
            return;
        }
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
