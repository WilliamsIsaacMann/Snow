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
 * Client-side weather state, updated by the server's weather sync packet. It smoothly
 * interpolates between weather types over the transition duration carried by the packet
 * (speed, flake density/texture selection and flow coherence), so weather transforms naturally
 * instead of snapping to a new speed and texture.
 *
 * <p>Visual profiles: snow (speed 1.0, density 1, random flow), medium snow (speed 1.6, density
 * 1, random flow), heavy snow (speed 1.6, density 3 dense sheet, random flow) and blizzard
 * (speed 2.6, density 6 densest sheet, coherence 1 = all columns flow the same direction). When
 * the view is exactly plain snow, the renderer runs completely untouched vanilla code.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientSnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Modified dense snow sheet (3x the flakes of vanilla snow.png) used by heavy snow. */
    public static final ResourceLocation DENSE_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense.png");
    /** Densest snow sheet (6x the flakes, superset of the dense sheet) used by blizzard. */
    public static final ResourceLocation BLIZZARD_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_blizzard.png");

    private static final long NANOS_PER_TICK = 50_000_000L;

    /** Immutable visual parameters of the currently rendered weather. */
    public static final class View {
        private static final View PLAIN = new View(1.0f, 1.0f, 0.0f);
        private final float speed;
        private final float density;
        private final float coherence;

        private View(float speed, float density, float coherence) {
            this.speed = speed;
            this.density = density;
            this.coherence = coherence;
        }

        public static View of(SnowWeather.Kind kind) {
            if (kind == null) {
                return PLAIN;
            }
            return new View(kind.speedMultiplier(), kind.density(), kind.flowCoherence());
        }

        public float speed() {
            return this.speed;
        }

        public float density() {
            return this.density;
        }

        public float coherence() {
            return this.coherence;
        }

        public boolean isVanilla() {
            return this.speed <= 1.0001f && this.density <= 1.0001f && this.coherence <= 0.0001f;
        }

        private static View lerp(View from, View to, double t) {
            float f = (float) t;
            return new View(
                    from.speed + (to.speed - from.speed) * f,
                    from.density + (to.density - from.density) * f,
                    from.coherence + (to.coherence - from.coherence) * f);
        }
    }

    private static volatile View from = View.PLAIN;
    private static volatile View to = View.PLAIN;
    private static volatile long transitionStartNanos;
    private static volatile long transitionDurationNanos;
    private static volatile SnowWeather.Kind targetKind = SnowWeather.Kind.SNOW;

    public static SnowWeather.Kind targetKind() {
        return targetKind;
    }

    /** Current interpolated visual parameters for this frame. */
    public static View view() {
        return viewAt(System.nanoTime());
    }

    private static View viewAt(long nowNanos) {
        View start = from;
        View end = to;
        long duration = transitionDurationNanos;
        if (duration <= 0L) {
            return end;
        }
        long elapsed = nowNanos - transitionStartNanos;
        if (elapsed <= 0L) {
            return start;
        }
        if (elapsed >= duration) {
            return end;
        }
        double p = (double) elapsed / (double) duration;
        double eased = p * p * (3.0 - 2.0 * p);
        return View.lerp(start, end, eased);
    }

    /**
     * Called on the client main thread from {@code WeatherStatePacket}. A positive
     * {@code transitionTicks} eases from the current visual state (even if a previous transition
     * is still running) to the new weather profile over that many ticks; 0 applies the profile
     * immediately (used for a player joining an already-settled world).
     */
    public static void apply(SnowWeather.Kind kind, int transitionTicks) {
        SnowWeather.Kind next = kind == null ? SnowWeather.Kind.SNOW : kind;
        long now = System.nanoTime();
        View current = viewAt(now);
        View destination = View.of(next);
        targetKind = next;
        if (transitionTicks <= 0) {
            from = destination;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = 0L;
            LOGGER.info("[snow] client weather synced immediately: {} ({}), speed={}x, density={}, "
                            + "flowCoherence={}",
                    next.displayName(), next.name(), destination.speed(), destination.density(),
                    destination.coherence());
        } else {
            from = current;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = (long) transitionTicks * NANOS_PER_TICK;
            LOGGER.info("[snow] client weather transitioning -> {} ({}), ticks={}, from(speed={}x, "
                            + "density={}, flowCoherence={}) to(speed={}x, density={}, flowCoherence={})",
                    next.displayName(), next.name(), transitionTicks, current.speed(), current.density(),
                    current.coherence(), destination.speed(), destination.density(), destination.coherence());
        }
    }

    public static void reset(String reason) {
        View before = viewAt(System.nanoTime());
        SnowWeather.Kind previousTarget = targetKind;
        boolean wasChanged = !before.isVanilla() || previousTarget != SnowWeather.Kind.SNOW;
        from = View.PLAIN;
        to = View.PLAIN;
        transitionStartNanos = 0L;
        transitionDurationNanos = 0L;
        targetKind = SnowWeather.Kind.SNOW;
        if (wasChanged) {
            LOGGER.info("[snow] client weather reset to snow (previous target={}) reason={}",
                    previousTarget.name(), reason);
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset("logged out");
    }

    private ClientSnowWeather() {
    }
}
