package com.snow.client;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.worldgen.SnowWeather;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Client-side copy of the current Snow weather type, updated by the server's weather sync
 * packet. It drives the visual-only weather variations in the vanilla snow renderer:
 * {@link SnowWeather.Kind#speedMultiplier()}, the dense texture for heavy snow/blizzard and the
 * extra storm particles (those are spawned server-side around players). Defaults to plain
 * {@link SnowWeather.Kind#SNOW} so normal worlds and the menu world keep the untouched vanilla
 * snow rendering.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientSnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Modified dense snow sheet (3x the flakes of vanilla snow.png) used by heavy snow/blizzard. */
    public static final ResourceLocation DENSE_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense.png");

    private static volatile SnowWeather.Kind kind = SnowWeather.Kind.SNOW;

    public static SnowWeather.Kind kind() {
        return kind;
    }

    /** Called on the client main thread from {@code WeatherStatePacket}. */
    public static void apply(SnowWeather.Kind synced) {
        SnowWeather.Kind next = synced == null ? SnowWeather.Kind.SNOW : synced;
        boolean changed = next != kind;
        kind = next;
        LOGGER.info("[snow] client weather synced: {} ({}), speed={}x, denseTexture={}, extraParticles={} changed={}",
                next.displayName(), next.name(), next.speedMultiplier(), next.usesDenseTexture(),
                next.emitsExtraParticles(), changed);
    }

    public static void reset(String reason) {
        if (kind != SnowWeather.Kind.SNOW) {
            LOGGER.info("[snow] client weather reset to snow ({}) reason={}", kind.name(), reason);
        }
        kind = SnowWeather.Kind.SNOW;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset("logged out");
    }

    private ClientSnowWeather() {
    }
}
