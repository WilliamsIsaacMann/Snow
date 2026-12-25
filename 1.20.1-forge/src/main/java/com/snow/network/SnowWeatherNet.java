package com.snow.network;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.worldgen.SnowWeather;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.slf4j.Logger;

/**
 * Forge network channel for Snow weather state sync. One server-to-client packet carries the
 * current {@link SnowWeather.Kind}; it is sent on every weather transition and on player join.
 */
public final class SnowWeatherNet {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(Constants.MODID, "weather"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    /** Must be called once from the mod constructor on both client and dedicated server. */
    public static void register() {
        CHANNEL.messageBuilder(WeatherStatePacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(WeatherStatePacket::encode)
                .decoder(WeatherStatePacket::decode)
                .consumerMainThread(WeatherStatePacket::handle)
                .add();
        LOGGER.info("[snow] weather network channel registered (protocol {})", PROTOCOL_VERSION);
    }

    public static void broadcast(ServerLevel level, SnowWeather.Kind kind, int transitionTicks) {
        if (level == null || level.getServer() == null) {
            return;
        }
        // All players, not just overworld players: a player in the nether/end must still keep
        // the client-side weather visuals synced for when they return to the overworld.
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            send(player, kind, transitionTicks);
        }
    }

    public static void send(ServerPlayer player, SnowWeather.Kind kind, int transitionTicks) {
        if (player == null) {
            return;
        }
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new WeatherStatePacket(kind, transitionTicks));
            LOGGER.debug("[snow] sent weather={} transitionTicks={} to {}", kind, transitionTicks,
                    player.getGameProfile().getName());
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to send weather={} transitionTicks={} to {}", kind,
                    transitionTicks, player.getGameProfile().getName(), failure);
        }
    }

    private SnowWeatherNet() {
    }
}
