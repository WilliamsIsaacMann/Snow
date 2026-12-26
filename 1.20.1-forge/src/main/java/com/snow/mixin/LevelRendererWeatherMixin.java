package com.snow.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.snow.client.ClientSnowWeather;
import com.snow.client.SnowCanopyRenderer;
import com.snow.worldgen.SnowWeather;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client-side weather visual variations and smooth transformations for the four Snow weather
 * types, all built on the original vanilla snow particle render system
 * ({@code LevelRenderer.renderSnowAndRain}):
 *
 * <ul>
 *   <li>{@link SnowWeather.Kind#SNOW}: original vanilla snow columns at 1.0x, plus the overhead
 *       snow-sheet canopy when inside a Snow world.</li>
 *   <li>{@link SnowWeather.Kind#MEDIUM_SNOW}: vanilla snow texture with the integrated virtual
 *       clock advancing at the interpolated speed, 1.05x.</li>
 *   <li>{@link SnowWeather.Kind#HEAVY_SNOW}: 3x dense sheet ({@code snow_dense.png}) at 1.1x.</li>
 *   <li>{@link SnowWeather.Kind#BLIZZARD}: 6x densest sheet ({@code snow_blizzard.png}) at 1.2x
 *       and flow coherence 1: both per-column {@code nextGaussian()} drift calls are blended
 *       towards fixed values so every snow column animates in the same flow direction
 *       (downward with the same sideways drift); the planar canopy wind directions also
 *       converge to a single wind angle.</li>
 * </ul>
 *
 * <p>Transitions are continuous because {@link ClientSnowWeather} interpolates speed, flake
 * density and flow coherence over the packet's transition duration, and integrates virtual
 * ticks incrementally ({@code +realTickDelta * currentSpeed}) so changing speed only changes
 * the clock's slope, never rescaling absolute tick phase. Density is rendered by cross-fading
 * pre-baked sheets at partial opacity: vanilla -> dense (1..3x) and dense -> blizzard (3..6x),
 * using two passes only while actually between tiers and one pass when settled. The two dense
 * sheets are supersets of the vanilla pattern, so common flakes stay aligned during
 * cross-fades.</p>
 *
 * <p>No weather particles are emitted by the server; all snow is drawn with snow sheets. After
 * each snow-sheet pass, {@link SnowCanopyRenderer} draws a layered world-block snow volume:
 * world-aligned horizontal planar sheets at every block layer {@code blockY + 0.5} in a
 * vertical band from 8 blocks below the player's block to 14 blocks above (layers at and below
 * eye level included; only layers within 0.6 blocks of the eye are omitted), spanning the whole
 * rendered area radius derived from render distance and alpha-fading only in the outermost 20%
 * near the horizon. UVs map directly to world X/Z blocks so every layer carries the real square
 * vanilla snow-sheet texture with planar world-grid mapping; per-layer hashed phase/wind/speed
 * fans the layers in calm weather and converges them to one wind direction at blizzard
 * coherence 1. The same active sheet, pass opacity, virtual clock and lightmap apply, and the
 * whole volume is skipped when the player cannot see the sky so it never snows through roofs.
 * Normal worlds never enter this path at all (they receive no Snow weather sync and keep
 * untouched vanilla code); a Snow world stays managed for all four types, including plain snow
 * which keeps its original speed, texture and no-accumulation rule while gaining the volume.</p>
 *
 * <p>Because extra render passes need to call the vanilla method with different textures and
 * opacities, this mixin cancels the original call and invokes the shadowed vanilla renderer
 * itself. A re-entrancy depth guard lets the nested call execute the untouched vanilla body
 * while the outer call controls the virtual tick clock, active texture, per-pass opacity and
 * flow coherence.</p>
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererWeatherMixin {
    private static final Logger SNOW_LOGGER = LogUtils.getLogger();
    private static final String RENDER_WEATHER =
            "renderSnowAndRain(Lnet/minecraft/client/renderer/LightTexture;FDDD)V";

    // Uniform gaussian drift targets used as flow coherence approaches 1 (blizzard). Blending
    // the vanilla per-column random gaussians towards these values makes every snow column
    // drift downward and sideways in the same direction instead of each column moving its own
    // way. Horizontal is gentle (tangential U drift); vertical is negative (downward V drift).
    private static final double UNIFORM_HORIZONTAL_GAUSSIAN = 0.30d;
    private static final double UNIFORM_VERTICAL_GAUSSIAN = -0.80d;

    @Shadow
    private int ticks;

    @Shadow
    private void renderSnowAndRain(LightTexture lightTexture, float partialTicks,
                                   double camX, double camY, double camZ) {
        throw new AssertionError();
    }

    /** >0 while the shadowed vanilla renderer is running one of our controlled passes. */
    @Unique
    private int snow$passDepth;
    /** Texture to bind for the active pass after vanilla's snow bind; null keeps vanilla's. */
    @Unique
    private ResourceLocation snow$activeTexture;
    /** Current frame's interpolated flow coherence (0 = vanilla random flow, 1 = uniform). */
    @Unique
    private float snow$flowCoherence;
    @Unique
    private static boolean snow$errorLogged;

    @Inject(method = RENDER_WEATHER, at = @At("HEAD"), cancellable = true)
    private void snow$renderTransitioningWeather(LightTexture lightTexture, float partialTicks,
                                                 double camX, double camY, double camZ,
                                                 CallbackInfo callback) {
        if (this.snow$passDepth > 0) {
            return; // nested call from snow$renderPass: let the vanilla body run
        }
        ClientSnowWeather.View view;
        try {
            view = ClientSnowWeather.view();
            if (view.isVanilla() && !ClientSnowWeather.isManaged()) {
                return; // normal world / no Snow weather sync: untouched vanilla path
            }
        } catch (Throwable failure) {
            snow$logError("[snow] weather view hook failed - keeping vanilla snow", failure);
            return;
        }
        callback.cancel();
        float[] previousColor = RenderSystem.getShaderColor();
        float previousRed = previousColor[0];
        float previousGreen = previousColor[1];
        float previousBlue = previousColor[2];
        float previousAlpha = previousColor[3];
        int savedTicks = this.ticks;
        try {
            this.snow$flowCoherence = view.coherence();
            // Virtual clock: integrate the real tick delta * current interpolated speed. Never
            // multiply the absolute tick count by a changing speed - that made transitions race
            // and jump phase; only the clock's slope changes during a weather transition now.
            double realTicks = (double) this.ticks + (double) partialTicks;
            double virtualTicks = ClientSnowWeather.advanceVirtualClock(realTicks, view);
            long whole = (long) Math.floor(virtualTicks);
            float fractional = (float) (virtualTicks - (double) whole);
            this.ticks = (int) whole;

            float density = view.density();
            if (density <= 1.0001f) {
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ, null, 1.0f);
            } else if (density < 3.0f) {
                float t = (density - 1.0f) / 2.0f;
                if (t <= 0.001f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ, null, 1.0f);
                } else if (t >= 0.999f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.DENSE_SNOW_TEXTURE, 1.0f);
                } else {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ, null, 1.0f - t);
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.DENSE_SNOW_TEXTURE, t);
                }
            } else if (density < 6.0f) {
                float t = (density - 3.0f) / 3.0f;
                if (t <= 0.001f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.DENSE_SNOW_TEXTURE, 1.0f);
                } else if (t >= 0.999f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.BLIZZARD_SNOW_TEXTURE, 1.0f);
                } else {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.DENSE_SNOW_TEXTURE, 1.0f - t);
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            ClientSnowWeather.BLIZZARD_SNOW_TEXTURE, t);
                }
            } else {
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                        ClientSnowWeather.BLIZZARD_SNOW_TEXTURE, 1.0f);
            }
        } catch (Throwable failure) {
            snow$logError("[snow] weather render hook failed - vanilla snow pass may be incomplete", failure);
        } finally {
            this.ticks = savedTicks;
            this.snow$passDepth = 0;
            this.snow$activeTexture = null;
            this.snow$flowCoherence = 0.0f;
            RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
        }
    }

    @Unique
    private void snow$renderPass(LightTexture lightTexture, float partialTicks, double camX,
                                 double camY, double camZ, ResourceLocation texture, float alpha) {
        if (alpha <= 0.001f) {
            return;
        }
        this.snow$activeTexture = texture;
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, Math.min(1.0f, alpha));
        this.snow$passDepth++;
        try {
            this.renderSnowAndRain(lightTexture, partialTicks, camX, camY, camZ);
        } finally {
            this.snow$passDepth--;
        }

        // Overhead snow-sheet canopy: same active sheet, pass opacity, virtual clock and flow
        // coherence as this pass, so transitions interpolate across columns and sky together.
        try {
            ResourceLocation sheet = texture != null ? texture : ClientSnowWeather.VANILLA_SNOW_TEXTURE;
            double virtualTimeTicks = (double) this.ticks + (double) partialTicks;
            SnowCanopyRenderer.render(lightTexture, sheet, alpha, virtualTimeTicks,
                    this.snow$flowCoherence, camX, camY, camZ);
        } catch (Throwable failure) {
            snow$logError("[snow] canopy hook failed - columns remain", failure);
        }
    }

    /**
     * Vanilla binds the rain sheet first and the snow sheet second; after the snow bind, swap in
     * the active transition sheet when this pass has one. Null leaves the vanilla snow texture
     * untouched (plain snow, medium snow and the vanilla side of a cross-fade).
     */
    @Inject(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderTexture("
                            + "ILnet/minecraft/resources/ResourceLocation;)V",
                    ordinal = 1,
                    shift = At.Shift.AFTER))
    private void snow$useTransitionTexture(LightTexture lightTexture, float partialTicks,
                                           double camX, double camY, double camZ, CallbackInfo callback) {
        try {
            ResourceLocation texture = this.snow$activeTexture;
            if (texture != null) {
                RenderSystem.setShaderTexture(0, texture);
            }
        } catch (Throwable failure) {
            snow$logError("[snow] weather texture hook failed - keeping vanilla snow texture", failure);
        }
    }

    /** First per-column gaussian: horizontal (U) drift. Blended uniformly for blizzard. */
    @Redirect(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/RandomSource;nextGaussian()D",
                    ordinal = 0))
    private double snow$blizzardHorizontalDrift(RandomSource random) {
        double original = random.nextGaussian();
        float coherence = this.snow$flowCoherence;
        if (coherence <= 0.0f) {
            return original;
        }
        return original + (UNIFORM_HORIZONTAL_GAUSSIAN - original) * (double) coherence;
    }

    /** Second per-column gaussian: vertical (V) drift. Blended uniformly downward for blizzard. */
    @Redirect(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/RandomSource;nextGaussian()D",
                    ordinal = 1))
    private double snow$blizzardVerticalDrift(RandomSource random) {
        double original = random.nextGaussian();
        float coherence = this.snow$flowCoherence;
        if (coherence <= 0.0f) {
            return original;
        }
        return original + (UNIFORM_VERTICAL_GAUSSIAN - original) * (double) coherence;
    }

    @Unique
    private static void snow$logError(String message, Throwable failure) {
        if (!snow$errorLogged) {
            snow$errorLogged = true;
            SNOW_LOGGER.error(message, failure);
        }
    }
}
