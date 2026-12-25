package com.snow.network;

import com.snow.worldgen.SnowWeather;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server-to-client weather state sync: carries the current {@link SnowWeather.Kind} plus the
 * number of ticks its smooth transition should take (0 when already settled or on first join).
 * All client-only work is dispatched through {@link DistExecutor} so a dedicated server never
 * loads a client class.
 */
public final class WeatherStatePacket {
    private static final int MAX_TRANSITION_TICKS = 1_000_000;
    private final SnowWeather.Kind kind;
    private final int transitionTicks;

    public WeatherStatePacket(SnowWeather.Kind kind, int transitionTicks) {
        this.kind = kind == null ? SnowWeather.Kind.SNOW : kind;
        this.transitionTicks = Math.max(0, Math.min(MAX_TRANSITION_TICKS, transitionTicks));
    }

    public static WeatherStatePacket decode(FriendlyByteBuf buffer) {
        int ordinal = buffer.readVarInt();
        SnowWeather.Kind[] values = SnowWeather.Kind.values();
        SnowWeather.Kind kind = ordinal >= 0 && ordinal < values.length ? values[ordinal] : SnowWeather.Kind.SNOW;
        int transitionTicks = buffer.readVarInt();
        return new WeatherStatePacket(kind, transitionTicks);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeVarInt(this.kind.ordinal());
        buffer.writeVarInt(this.transitionTicks);
    }

    public SnowWeather.Kind kind() {
        return this.kind;
    }

    public int transitionTicks() {
        return this.transitionTicks;
    }

    public void handle(Supplier<NetworkEvent.Context> contextSupplier) {
        SnowWeather.Kind synced = this.kind;
        int ticks = this.transitionTicks;
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.snow.client.ClientSnowWeather.apply(synced, ticks));
    }
}
