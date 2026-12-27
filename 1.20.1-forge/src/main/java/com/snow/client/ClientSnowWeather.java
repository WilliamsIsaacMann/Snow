package com.snow.client;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.WeatherFog;
import com.snow.worldgen.SnowWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Client-side weather state, updated by the server's weather sync packet. It smoothly
 * interpolates between weather types over the transition duration carried by the packet
 * (speed, flake density/texture selection and flow coherence), so weather transforms naturally
 * instead of snapping to a new speed and texture.
 *
 * <p>Visual profiles: snow (speed 1.0, density 1, random flow), medium snow (speed 1.05, density
 * 1, random flow), heavy snow (speed 1.1, density 3 dense sheet, random flow) and blizzard
 * (speed 1.2, density 6 densest sheet, coherence 1 = all ground snow columns flow in the same
 * direction via a phase-continuous coherence integral so transitioning into/out of blizzard
 * never causes a super-fast slide; overhead canopy layers keep independent random drift).
 * Normal worlds are never "managed" and run completely untouched
 * vanilla code; a Snow world stays managed for every weather type (including plain snow) so
 * the overhead sky canopy is drawn everywhere in the Snow world.</p>
 *
 * <p>Transitions ramp linearly over their tick duration like vanilla rain/snow strength
 * (constant change per tick, no eased acceleration in the middle). The weather visual clock is
 * integrated here incrementally: each render frame advances a double virtual tick accumulator
 * by the real game-tick delta times the current interpolated speed. It must NOT be computed
 * as {@code (realTicks + partial) * currentSpeed}, because a changing speed would multiply
 * the whole world-age tick count and make transitions race wildly. A config transition now
 * changes only the slope of the clock, never its phase.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientSnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Vanilla snow sheet, reused by the overhead canopy when no dense texture is active. */
    public static final ResourceLocation VANILLA_SNOW_TEXTURE =
            new ResourceLocation("minecraft", "textures/environment/snow.png");
    /** Modified dense snow sheet (3x the flakes of vanilla snow.png) used by heavy snow. */
    public static final ResourceLocation DENSE_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense.png");
    /** Densest snow sheet (6x the flakes, superset of the dense sheet) used by blizzard. */
    public static final ResourceLocation BLIZZARD_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_blizzard.png");
    /** Flakes added by heavy snow beyond vanilla (faded in over the opaque vanilla base). */
    public static final ResourceLocation DENSE_EXTRA_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_dense_extra.png");
    /** Flakes added by blizzard beyond heavy (faded in over the opaque dense base). */
    public static final ResourceLocation BLIZZARD_EXTRA_SNOW_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/snow_blizzard_extra.png");

    private static final long NANOS_PER_TICK = 50_000_000L;

    /** Immutable visual parameters of the currently rendered weather. */
    public static final class View {
        private static final View PLAIN = new View(1.0f, 1.0f, 0.0f, 0.0f);
        private final float speed;
        private final float density;
        private final float coherence;
        private final float fogHarshness;

        private View(float speed, float density, float coherence, float fogHarshness) {
            this.speed = speed;
            this.density = density;
            this.coherence = coherence;
            this.fogHarshness = fogHarshness;
        }

        public static View of(SnowWeather.Kind kind) {
            if (kind == null) {
                return PLAIN;
            }
            return new View(kind.speedMultiplier(), kind.density(), kind.flowCoherence(),
                    kind.fogHarshness());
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

        public float fogHarshness() {
            return this.fogHarshness;
        }

        public boolean isVanilla() {
            return this.speed <= 1.0001f && this.density <= 1.0001f && this.coherence <= 0.0001f;
        }

        private static View lerp(View from, View to, double t) {
            float f = (float) t;
            return new View(
                    from.speed + (to.speed - from.speed) * f,
                    from.density + (to.density - from.density) * f,
                    from.coherence + (to.coherence - from.coherence) * f,
                    from.fogHarshness + (to.fogHarshness - from.fogHarshness) * f);
        }
    }

    private static volatile View from = View.PLAIN;
    private static volatile View to = View.PLAIN;
    private static volatile long transitionStartNanos;
    private static volatile long transitionDurationNanos;
    private static volatile SnowWeather.Kind targetKind = SnowWeather.Kind.SNOW;
    /**
     * True after a Snow-world server weather sync arrived and until logout. Normal worlds never
     * receive a sync, so they stay completely vanilla. Snow worlds remain managed even for plain
     * snow so the overhead snow-sheet canopy still covers the sky while looking up.
     */
    private static volatile boolean managed;

    // Incrementally integrated virtual weather clock. It is advanced from the render thread
    // (ClientSnowWeather.advanceVirtualClock) using the real LevelRenderer tick counter and
    // the currently interpolated speed; reset only on logout/discontinuity.
    private static double virtualTicks;
    private static double lastRenderRealTicks = Double.NaN;
    /**
     * Integral of interpolated flow coherence over virtual ticks: {@code Q += dVirtualTicks *
     * coherence}. The snow-column redirects use {@code Q / virtualTicks} so blending to the
     * common blizzard drift never multiplies a changing coefficient by the absolute tick count
     * (which caused the super-fast mid-transition slide). See {@code com.snow.core.CoherencePhase}.
     */
    private static double coherenceIntegralTicks;
    private static boolean virtualClockLogged;
    private static boolean fogErrorLogged;
    private static SnowWeather.Kind fogLoggedKind;
    private static boolean fogColorLogged;
    /**
     * Effective terrain fog planes applied this frame by the RenderFog hook (after min with the
     * vanilla/render-distance planes). The 3D volume fog shells use the same range so the
     * depth-tested white shells line up with the fog shader. NaN until the first fog hook.
     */
    private static volatile float appliedFogNear = Float.NaN;
    private static volatile float appliedFogFar = Float.NaN;

    public static SnowWeather.Kind targetKind() {
        return targetKind;
    }

    /** True while client weather belongs to a Snow world (any of the four types). */
    public static boolean isManaged() {
        return managed;
    }

    /** Current interpolated visual parameters for this frame. */
    public static View view() {
        return viewAt(System.nanoTime());
    }

    /**
     * Fog range for the 3D volumetric fog shells: the effective near/far planes stored by the
     * last RenderFog hook when valid, otherwise the fixed WeatherFog range for the harshness.
     */
    public static WeatherFog.Range volumeFogRange(float harshness) {
        float near = appliedFogNear;
        float far = appliedFogFar;
        if (Float.isFinite(near) && Float.isFinite(far) && far > near) {
            return new WeatherFog.Range(near, far);
        }
        return WeatherFog.range(harshness);
    }

    /**
     * Advances and returns the client virtual weather clock in ticks. Called once per weather
     * render frame with the real {@code LevelRenderer.ticks + partialTicks}. The increment is
     * the real elapsed game-tick delta multiplied by the current interpolated speed, so speed
     * transitions ramp the scroll speed smoothly without re-scaling the accumulated phase (the
     * old {@code absoluteTicks * changingSpeed} formula made transitions run absurdly fast and
     * jump backwards when slowing down). Large gaps are clamped; paused frames (delta 0) do
     * not advance the clock.
     */
    public static double advanceVirtualClock(double realTicks, View view) {
        double speed = view == null ? 1.0d : (double) view.speed();
        if (Double.isNaN(lastRenderRealTicks)) {
            virtualTicks = realTicks;
            coherenceIntegralTicks = 0.0d;
            lastRenderRealTicks = realTicks;
            if (!virtualClockLogged) {
                virtualClockLogged = true;
                LOGGER.info("[snow] client virtual weather clock seeded at realTicks={} (incremental speed integration)",
                        realTicks);
            }
            return virtualTicks;
        }
        double delta = realTicks - lastRenderRealTicks;
        if (delta < 0.0d) {
            // LevelRenderer ticks restarted/new world: reseed instead of jumping backwards.
            virtualTicks = realTicks;
            coherenceIntegralTicks = 0.0d;
            lastRenderRealTicks = realTicks;
            return virtualTicks;
        }
        if (delta > 0.0d) {
            // Clamp absurd gaps (loading hitch / debug time jumps) to at most one second of
            // ticks so a hitch cannot fling the snow sheet across the phase.
            double clampedDelta = Math.min(delta, 20.0d);
            double virtualDelta = clampedDelta * speed;
            virtualTicks += virtualDelta;
            double coherence = view == null ? 0.0d : (double) view.coherence();
            coherenceIntegralTicks += virtualDelta * Math.max(0.0d, Math.min(1.0d, coherence));
            lastRenderRealTicks = realTicks;
        }
        return virtualTicks;
    }

    /**
     * Integral of interpolated flow coherence over virtual ticks since the client weather
     * clock was seeded/reset. Used by the snow-column drift redirects to stay phase-continuous
     * while blending toward the uniform blizzard flow.
     */
    public static double coherenceIntegralTicks() {
        return coherenceIntegralTicks;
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
        // Linear, constant-rate ramp like vanilla's rainLevel/rainLevelTarget step; no
        // smoothstep acceleration peak in the middle of a weather change.
        double p = (double) elapsed / (double) duration;
        return View.lerp(start, end, p);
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
        if (!managed) {
            // First sync after joining a Snow world: let the next render frame seed the virtual
            // clock from the current real ticks. Later weather changes keep the phase running.
            lastRenderRealTicks = Double.NaN;
        }
        managed = true;
        if (transitionTicks <= 0) {
            from = destination;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = 0L;
            LOGGER.info("[snow] client weather synced immediately: {} ({}), speed={}x, density={}, "
                            + "flowCoherence={}, fogHarshness={}, overheadCanopy=true",
                    next.displayName(), next.name(), destination.speed(), destination.density(),
                    destination.coherence(), destination.fogHarshness());
        } else {
            from = current;
            to = destination;
            transitionStartNanos = now;
            transitionDurationNanos = (long) transitionTicks * NANOS_PER_TICK;
            LOGGER.info("[snow] client weather transitioning -> {} ({}), ticks={}, from(speed={}x, "
                            + "density={}, flowCoherence={}, fogHarshness={}) to(speed={}x, density={}, "
                            + "flowCoherence={}, fogHarshness={}), overheadCanopy=true",
                    next.displayName(), next.name(), transitionTicks, current.speed(), current.density(),
                    current.coherence(), current.fogHarshness(), destination.speed(), destination.density(),
                    destination.coherence(), destination.fogHarshness());
        }
    }

    public static void reset(String reason) {
        View before = viewAt(System.nanoTime());
        SnowWeather.Kind previousTarget = targetKind;
        boolean wasManaged = managed;
        boolean wasChanged = wasManaged || !before.isVanilla() || previousTarget != SnowWeather.Kind.SNOW;
        from = View.PLAIN;
        to = View.PLAIN;
        transitionStartNanos = 0L;
        transitionDurationNanos = 0L;
        targetKind = SnowWeather.Kind.SNOW;
        managed = false;
        virtualTicks = 0.0d;
        coherenceIntegralTicks = 0.0d;
        lastRenderRealTicks = Double.NaN;
        virtualClockLogged = false;
        fogErrorLogged = false;
        fogLoggedKind = null;
        fogColorLogged = false;
        appliedFogNear = Float.NaN;
        appliedFogFar = Float.NaN;
        if (wasChanged) {
            LOGGER.info("[snow] client weather reset to snow (previous target={}, wasManaged={}) reason={}",
                    previousTarget.name(), wasManaged, reason);
        }
    }

    /**
     * Weather fog distances: harsher Snow weather pulls the terrain fog planes toward fixed
     * real-world sight distances in blocks/meters (plain snow stays vanilla, medium 64..220 m,
     * heavy 16..88 m, blizzard 2..24 m with haze starting 2 m from the eye), smoothly
     * interpolated through the same weather transitions as speed/density. The same numbers
     * drive the snowflake fog fade (strong opaque pure white until 25% of the fog span, then
     * fading to zero by 80%) and the
     * depth-tested 3D volumetric white fog shells around the player (SnowFogVolumeRenderer),
     * which cover ground, sky and everything else in all directions. The event uses spherical
     * fog shape for consistent 3D distances. Only the overworld of a Snow-managed world is
     * touched; normal worlds, the menu world, other dimensions and non-air fog types keep
     * untouched vanilla fog.
     */
    @SubscribeEvent
    public static void onRenderFog(ViewportEvent.RenderFog event) {
        try {
            if (!managed || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN
                    || event.getType() != FogType.NONE) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || !Level.OVERWORLD.equals(minecraft.level.dimension())) {
                return;
            }
            float harshness = view().fogHarshness();
            WeatherFog.Range range = WeatherFog.range(harshness);
            // Preserve any tighter vanilla/other-mod fog (blindness, darkness, etc.); weather
            // fog only ever pulls the planes closer.
            float originalNear = event.getNearPlaneDistance();
            float originalFar = event.getFarPlaneDistance();
            float near = Math.min(originalNear, range.nearBlocks());
            float far = Math.min(originalFar, range.farBlocks());
            if (far <= near) {
                far = near + 1.0f;
            }
            event.setNearPlaneDistance(Math.max(0.0f, near));
            event.setFarPlaneDistance(far);
            // Spherical (true 3D radial) fog distances instead of vanilla's cylinder shape, so
            // terrain/entities fade equally in every direction and match the 3D fog shell volume.
            event.setFogShape(FogShape.SPHERE);
            appliedFogNear = Math.max(0.0f, near);
            appliedFogFar = far;
            // CRITICAL Forge 1.20.1 quirk: ViewportEvent.RenderFog is @Cancelable and
            // ForgeHooksClient.onFogRender only copies the modified event distances into
            // RenderSystem.setShaderFogStart/End when post(event) returns true - i.e. when the
            // event IS CANCELED. Without setCanceled(true) the terrain keeps vanilla fog at the
            // render-distance border forever (which is exactly what happened before).
            event.setCanceled(true);
            if (Math.abs(harshness - targetKind.fogHarshness()) <= 0.0005f && fogLoggedKind != targetKind) {
                fogLoggedKind = targetKind;
                LOGGER.info("[snow] weather fog applied (RenderFog canceled for Forge): weather={} harshness={} "
                                + "visibility={}m near={} blocks far={} blocks shape=SPHERE snowflakeFadeEnd={}m "
                                + "(vanillaNear={} vanillaFar={}, renderDistanceChunks={})",
                        targetKind.name(), harshness, WeatherFog.visibilityBlocks(harshness), near, far,
                        WeatherFog.snowflakeFadeEndBlocks(harshness),
                        originalNear, originalFar,
                        Math.max(1, minecraft.options.getEffectiveRenderDistance()));
            }
        } catch (Throwable failure) {
            if (!fogErrorLogged) {
                fogErrorLogged = true;
                LOGGER.error("[snow] weather fog hook failed - keeping vanilla fog", failure);
            }
        }
    }

    /**
     * Weather fog color: always force pure white (RGB 1,1,1) in the Snow-world overworld, in
     * every weather tier and at any time of day, so fog is pure neutral white instead of the
     * biome's pale blue. Gated to managed Snow worlds + overworld land; underwater and
     * other-dimension fogs stay untouched.
     */
    @SubscribeEvent
    public static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        try {
            if (!managed) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || !Level.OVERWORLD.equals(minecraft.level.dimension())) {
                return;
            }
            if (event.getCamera() != null && event.getCamera().getFluidInCamera() != FogType.NONE) {
                return;
            }
            float harshness = view().fogHarshness();
            float white = WeatherFog.whiteness(harshness);
            float inputRed = event.getRed();
            float inputGreen = event.getGreen();
            float inputBlue = event.getBlue();
            event.setRed(1.0f);
            event.setGreen(1.0f);
            event.setBlue(1.0f);
            if (!fogColorLogged) {
                fogColorLogged = true;
                LOGGER.info("[snow] weather fog color active: harshness={} whiteMix={} rgb=(1.0, 1.0, 1.0) "
                                + "(pure white in every weather/time; input was {}, {}, {})",
                        harshness, white, inputRed, inputGreen, inputBlue);
            }
        } catch (Throwable failure) {
            if (!fogErrorLogged) {
                fogErrorLogged = true;
                LOGGER.error("[snow] weather fog color hook failed - keeping vanilla fog color", failure);
            }
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset("logged out");
    }

    private ClientSnowWeather() {
    }
}
