package com.snow.world;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;

import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Snowy world rules for worlds created with Snow (marked by {@link SnowWorldData}):
 * <ul>
 *   <li>no mob spawns (natural, structures, spawners - everything but eggs/commands),</li>
 *   <li>it always snows (rain, sometimes a thunder storm),</li>
 *   <li>only snowy biomes: every loaded chunk's biome cells are replaced with
 *       {@code minecraft:snowy_plains}.</li>
 * </ul>
 * Every step logs, so logs/latest.log shows exactly what happened when something fails.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SnowWorldRules {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean snowy;
    private static int weatherCheck;

    public static boolean isSnowy() {
        return snowy;
    }

    @SubscribeEvent
    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        if (event.getLevel() instanceof ServerLevel level) {
            SnowWorldData data = SnowWorldData.of(level);
            LOGGER.info("[snow] new world spawn chosen - marking world as snowy (was {})",
                    data.isSnowy());
            data.setSnowy(true);
        }
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        snowy = SnowWorldData.of(event.getServer().overworld()).isSnowy();
        if (snowy) {
            // Pre-process the spawn-area chunks immediately so the world is snowy
            // from the moment the player spawns, not only after they walk around.
            processLoadedChunks(event.getServer().overworld());
        }
        LOGGER.info("[snow] snowy world rules active={}", snowy);
        if (snowy) {
            ServerLevel overworld = event.getServer().overworld();
            overworld.setWeatherParameters(0, 1_000_000, true, false);
            if (!overworld.isDay()) {
                LOGGER.info("[snow] it was night - setting the time to day");
                overworld.setDayTime(1000L);
            }
            overworld.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING)
                    .set(false, event.getServer());
            LOGGER.info("[snow] snowfall forced on, doMobSpawning disabled");
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        snowy = false;
        processed.clear();
    }

    @SubscribeEvent
    public static void onSpawnPlacement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (snowy) {
            event.setResult(Event.Result.DENY);
        }
    }

    @SubscribeEvent
    public static void onFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        if (!snowy) {
            return;
        }
        MobSpawnType type = event.getSpawnType();
        if (type == MobSpawnType.SPAWN_EGG || type == MobSpawnType.COMMAND
                || type == MobSpawnType.DISPENSER || type == MobSpawnType.BUCKET) {
            return;
        }
        LOGGER.info("[snow] cancelling mob spawn {} ({})", event.getEntity().getType(), type);
        event.setSpawnCancelled(true);
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (!snowy || event.phase != TickEvent.Phase.END
                || !(event.level instanceof ServerLevel level)) {
            return;
        }
        // Only the overworld has weather - the nether/end would spam the check forever.
        if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
            return;
        }
        if (++weatherCheck % 10 == 0) {
            processLoadedChunks(level);
        }
        if (weatherCheck % 100 != 0) {
            return;
        }
        if (!level.isRaining()) {
            // Keep the current thunder state: re-rolling it on every restart made
            // the sky brightness flicker ("day turning on and off").
            boolean thunder = level.isThundering();
            LOGGER.info("[snow] restarting snowfall (thunder={})", thunder);
            level.setWeatherParameters(0, 1_000_000, true, thunder);
        }
    }

    private static final java.util.Set<Long> processed =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Runs the biome/snow pass on the chunks around every player, once per chunk. */
    private static void processLoadedChunks(ServerLevel level) {
        for (net.minecraft.server.level.ServerPlayer player : level.players()) {
            net.minecraft.world.level.ChunkPos center = player.chunkPosition();
            for (int dx = -8; dx <= 8; dx++) {
                for (int dz = -8; dz <= 8; dz++) {
                    int x = center.x + dx;
                    int z = center.z + dz;
                    if (!processed.add(net.minecraft.world.level.ChunkPos.asLong(x, z))) {
                        continue;
                    }
                    // The datapack already generates cold biomes, so only the
                    // fallback (post-generation) snow/ice pass runs for chunks
                    // that still contain warm biomes or water.
                    Holder<Biome> currentBiome = level.getBiome(
                            new net.minecraft.core.BlockPos(
                                    x * 16 + 8, 64, z * 16 + 8));
                    if (currentBiome.value().getBaseTemperature() <= 0.15F) {
                        // already cold - just make sure the surface has snow/ice
                        laySnow(level, level.getChunk(x, z));
                        continue;
                    }
                    try {
                        processChunk(level, level.getChunk(x, z));
                    } catch (Throwable failure) {
                        LOGGER.error("[snow] chunk pass failed at {},{}", x, z, failure);
                    }
                }
            }
        }
    }

    private static void processChunk(ServerLevel level, ChunkAccess chunk) {
        try {
            Holder<Biome> snowBiome = level.registryAccess()
                    .registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SNOWY_PLAINS);
            boolean changed = false;
            for (LevelChunkSection section : chunk.getSections()) {
                if (section == null) {
                    continue;
                }
                // 1.20.1 types the field as PalettedContainerRO; the actual object
                // is a writable PalettedContainer, so a runtime pattern match works.
                PalettedContainerRO<Holder<Biome>> container = section.getBiomes();
                if (!(container instanceof PalettedContainer<Holder<Biome>> biomes)) {
                    continue;
                }
                for (int x = 0; x < 4; x++) {
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            Holder<Biome> current = biomes.get(x, y, z);
                            if (current.value().getBaseTemperature() > 0.15F) {
                                biomes.set(x, y, z, snowBiome);
                                changed = true;
                            }
                        }
                    }
                }
            }
            if (changed) {
                chunk.setUnsaved(true);
            }
            laySnow(level, chunk);
        } catch (Throwable failure) {
            LOGGER.error("[snow] biome replacement failed for chunk {}", chunk.getPos(), failure);
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(
            net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (!snowy || !(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            return;
        }
        net.minecraft.server.MinecraftServer server = player.getServer();
        if (server != null) {
            server.getPlayerList().deop(player.getGameProfile());
            LOGGER.info("[snow] commands disabled for {}", player.getGameProfile().getName());
        }
    }

    /** One snow block above every top block; water surfaces become 5 ice layers. */
    private static void laySnow(ServerLevel level, ChunkAccess chunk) {
        int placed = 0;
        int frozen = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int worldX = chunk.getPos().getMinBlockX() + x;
                int worldZ = chunk.getPos().getMinBlockZ() + z;
                int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types
                        .MOTION_BLOCKING, worldX, worldZ);
                pos.set(worldX, top - 1, worldZ);
                BlockState state = level.getBlockState(pos);
                if (state.is(net.minecraft.world.level.block.Blocks.WATER)) {
                    for (int layer = 0; layer < 5; layer++) {
                        if (!level.getBlockState(pos)
                                .is(net.minecraft.world.level.block.Blocks.WATER)) {
                            break;
                        }
                        level.setBlock(pos,
                                net.minecraft.world.level.block.Blocks.ICE.defaultBlockState(), 2);
                        frozen++;
                        pos.move(0, -1, 0);
                    }
                } else if (!state.isAir() && level.getBlockState(pos.above()).isAir()) {
                    level.setBlock(pos.above(), net.minecraft.world.level.block.Blocks.SNOW
                            .defaultBlockState()
                            .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 8), 2);
                    placed++;
                }
            }
        }
        LOGGER.info("[snow] chunk {} layered: {} snow, {} ice", chunk.getPos(), placed, frozen);
    }

    private SnowWorldRules() {
    }
}
