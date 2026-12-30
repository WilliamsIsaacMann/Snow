package com.snow.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.snow.client.ClientSnowWeather;
import com.snow.client.SnowCanopyRenderer;
import com.snow.core.CoherencePhase;
import com.snow.core.WeatherFog;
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
 *       and flow coherence 1: both per-column {@code nextGaussian()} drift coefficients are
 *       blended toward fixed values so every snow column animates in the same flow direction
 *       (downward with the same sideways drift). The blend is phase-continuous
 *       ({@link CoherencePhase}) - the coefficient is adjusted by the coherence integral over
 *       virtual ticks, never multiplied directly by the absolute tick count - so transitioning
 *       into or out of blizzard never causes a super-fast UV slide before settling. The
 *       overhead planar canopy keeps independent per-layer full-circle random drift directions
 *       even in blizzard.</li>
 * </ul>
 *
 * <p>Transitions are continuous because {@link ClientSnowWeather} interpolates speed, flake
 * density and flow coherence linearly over the packet's transition duration, and integrates
 * virtual ticks incrementally ({@code +realTickDelta * currentSpeed}) so changing speed only
 * changes the clock's slope, never rescaling absolute tick phase. Density transitions render
 * the current sheet as a full-alpha opaque base and fade in only the extra-flake overlay of
 * the next tier above it (vanilla -> heavy extra 2 shifts, heavy -> blizzard extra 3 shifts).
 * Existing flakes stay fully opaque and aligned throughout, while newly added flakes fade in
 * like a vanilla weather-strength transition; settled states use a single opaque sheet.</p>
 *
 * <p>No weather particles are emitted by the server; all snow is drawn with snow sheets. After
 * each snow-sheet pass, {@link SnowCanopyRenderer} draws a layered world-block snow volume:
 * world-aligned horizontal planar sheets at every block layer {@code blockY + 0.5} in a
 * vertical band from 8 blocks below the player's block to 14 blocks above (layers at and below
 * eye level included; only layers within 0.6 blocks of the eye are omitted), spanning the whole
 * rendered area radius derived from render distance and alpha-fading only in the outermost 20%
 * near the horizon. UVs map directly to world X/Z blocks so every layer carries the real square
 * vanilla snow-sheet texture with planar world-grid mapping; per-layer hashed phase, speed
 * and full-circle random drift direction mimic vanilla's per-column random snowfall drift so
 * the overhead volume never slides as one same-direction sheet. Every layer is opaque white
 * flakes (not a faint transparent haze). The same active sheet, overlay pass opacity, virtual
 * clock and lightmap apply, and the whole volume is skipped when the player cannot see the
 * sky so it never snows through roofs. Fog covers the snow: every canopy vertex alpha is faded
 * by {@code WeatherFog.snowflakeVisibility} for its distance and the current fog harshness, so
 * flakes dissolve into the dense white fog at distance. Vanilla weather columns get the same
 * per-vertex fog fade through optional redirects on their {@code vertex}/{@code color} calls
 * (and a full-bright lightmap redirect on {@code uv2} so columns are pure white), so columns
 * fade to transparent into the fog at distance while looking strong pure white up close.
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
    /**
     * Absolute virtual tick count handed to vanilla for this frame ({@code whole + fractional});
     * the redirects divide the accumulated coherence integral by this exact value to keep the
     * blend phase-continuous instead of scaling by the changing coherence coefficient.
     */
    @Unique
    private float snow$renderTicks;
    /** Camera-relative position of the last vanilla weather vertex (for its fog alpha fade). */
    @Unique
    private double snow$vertexX;
    @Unique
    private double snow$vertexY;
    @Unique
    private double snow$vertexZ;
    /** Precomputed per-pass snowflake fade curve (one lookup per vertex, no Math.exp). */
    @Unique
    private WeatherFog.SnowflakeFade snow$snowflakeFade;
    @Unique
    private boolean snow$snowflakeFogFade;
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
        if (ClientSnowWeather.isManaged() && ClientSnowWeather.snowfall(partialTicks) <= 0.001f) {
            // Clear weather (no snow falling): let vanilla handle it - its rain level is 0, so
            // neither snow columns nor the overhead canopy are drawn and the sky stays clear.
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
            // Virtual clock: integrate the real tick delta * current interpolated speed. Never
            // multiply the absolute tick count by a changing speed - that made transitions race
            // and jump phase; only the clock's slope changes during a weather transition now.
            double realTicks = (double) this.ticks + (double) partialTicks;
            double virtualTicks = ClientSnowWeather.advanceVirtualClock(realTicks, view);
            long whole = (long) Math.floor(virtualTicks);
            float fractional = (float) (virtualTicks - (double) whole);
            this.ticks = (int) whole;
            this.snow$renderTicks = (float) whole + fractional;

            float density = view.density();
            // Opaque base sheet + extra-flake overlay fade: the current base sheet is always
            // drawn at full alpha, and only the *added* flakes of the next density tier fade
            // in above it (snow_dense_extra = heavy's 2 added shifts; snow_blizzard_extra =
            // blizzard's 3 added shifts). Existing flakes therefore never dim, duplicate or
            // turn translucent halfway through a transition - it behaves like a vanilla
            // weather-strength ramp, with linear flake density fade and constant base opacity.
            // Tier boundaries are seamless because base+extra at t=1 is exactly the next base.
            float fogHarshness = view.fogHarshness();
            // Interpolated snowfall amount 0..1: 1 in every snowing weather, 0 in the clear
            // weather state, ramping linearly across clear<->snow transitions. Scaling every
            // pass alpha (columns + overhead canopy) by it fades the snowfall in/out smoothly
            // with the clouds, sky and fog instead of popping when vanilla rainLevel changes.
            float snowAmount = Math.max(0.0f, Math.min(1.0f, view.snowfall()));
            if (density <= 1.0001f) {
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                        fogHarshness, null, snowAmount);
            } else if (density < 3.0f) {
                float t = (density - 1.0f) / 2.0f;
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                        fogHarshness, null, snowAmount);
                if (t > 0.001f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            fogHarshness, ClientSnowWeather.DENSE_EXTRA_SNOW_TEXTURE,
                            t * snowAmount);
                }
            } else if (density < 6.0f) {
                float t = (density - 3.0f) / 3.0f;
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                        fogHarshness, ClientSnowWeather.DENSE_SNOW_TEXTURE, snowAmount);
                if (t > 0.001f) {
                    this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                            fogHarshness, ClientSnowWeather.BLIZZARD_EXTRA_SNOW_TEXTURE,
                            t * snowAmount);
                }
            } else {
                this.snow$renderPass(lightTexture, fractional, camX, camY, camZ,
                        fogHarshness, ClientSnowWeather.BLIZZARD_SNOW_TEXTURE, snowAmount);
            }
        } catch (Throwable failure) {
            snow$logError("[snow] weather render hook failed - vanilla snow pass may be incomplete", failure);
        } finally {
            this.ticks = savedTicks;
            this.snow$passDepth = 0;
            this.snow$activeTexture = null;
            this.snow$renderTicks = 0.0f;
            RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
        }
    }

    @Unique
    private void snow$renderPass(LightTexture lightTexture, float partialTicks, double camX,
                                 double camY, double camZ, float fogHarshness,
                                 ResourceLocation texture, float alpha) {
        if (alpha <= 0.001f) {
            return;
        }
        this.snow$activeTexture = texture;
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, Math.min(1.0f, alpha));
        this.snow$passDepth++;
        this.snow$snowflakeFade = WeatherFog.snowflakeFade(fogHarshness);
        this.snow$snowflakeFogFade = true;
        try {
            this.renderSnowAndRain(lightTexture, partialTicks, camX, camY, camZ);
        } finally {
            this.snow$snowflakeFogFade = false;
            this.snow$snowflakeFade = null;
            this.snow$passDepth--;
        }

        // Overhead snow-sheet canopy: same active sheet, overlay opacity and virtual clock as
        // this pass, so transitions add extra flake layers over the opaque sky base together
        // with the columns. Each canopy layer keeps its own vanilla-style drift direction.
        try {
            ResourceLocation sheet = texture != null ? texture : ClientSnowWeather.VANILLA_SNOW_TEXTURE;
            double virtualTimeTicks = (double) this.ticks + (double) partialTicks;
            SnowCanopyRenderer.render(lightTexture, sheet, alpha, fogHarshness, virtualTimeTicks,
                    camX, camY, camZ);
        } catch (Throwable failure) {
            snow$logError("[snow] canopy hook failed - columns remain", failure);
        }
    }

    /**
     * Records the camera-relative position of each vanilla weather vertex so the color redirect
     * below can fade it into the fog. Optional (require = 0): if the inherited BufferBuilder
     * vertex target ever fails to resolve, snow columns simply keep the particle shader's normal
     * white fog tint without alpha fade and nothing else in the mixin is affected.
     */
    @Redirect(method = RENDER_WEATHER, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;vertex(DDD)"
                            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer snow$captureSnowVertex(BufferBuilder buffer,
                                                  double x, double y, double z) {
        this.snow$vertexX = x;
        this.snow$vertexY = y;
        this.snow$vertexZ = z;
        return buffer.vertex(x, y, z);
    }

    /**
     * Multiplies the vanilla weather vertex alpha by the distance fog fade while a controlled
     * Snow weather pass is running, so distant snow columns dissolve into the white fog exactly
     * like the layered canopy flakes. Vertices are camera-relative, so their length is the
     * camera distance the particle fog shader uses.
     */
    @Redirect(method = RENDER_WEATHER, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;color(FFFF)"
                            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer snow$fadeSnowflakeIntoFog(VertexConsumer consumer,
                                                     float red, float green, float blue,
                                                     float alpha) {
        float fadedAlpha = alpha;
        if (this.snow$snowflakeFogFade) {
            double x = this.snow$vertexX;
            double y = this.snow$vertexY;
            double z = this.snow$vertexZ;
            float distance = (float) Math.sqrt(x * x + y * y + z * z);
            WeatherFog.SnowflakeFade fade = this.snow$snowflakeFade;
            fadedAlpha = fade == null ? alpha : alpha * fade.visibility(distance);
        }
        return consumer.color(red, green, blue, fadedAlpha);
    }

    /**
     * Forces vanilla snow columns to a full-bright lightmap while a controlled Snow weather
     * pass is running, so their flakes are strong pure white at any time of day instead of
     * gray from low sky/block light. Optional (require = 0) like the other vertex redirects.
     */
    @Redirect(method = RENDER_WEATHER, require = 0,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;uv2(II)"
                            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private VertexConsumer snow$brightenSnowflakeLight(VertexConsumer consumer,
                                                       int blockLight, int skyLight) {
        if (this.snow$snowflakeFogFade) {
            return consumer.uv2(0xF0, 0xF0);
        }
        return consumer.uv2(blockLight, skyLight);
    }

    /**
     * Vanilla binds the rain sheet first and the snow sheet second; after the snow bind, swap in
     * the active transition sheet when this pass has one. Null leaves the vanilla snow texture
     * untouched (plain snow, medium snow and the opaque vanilla base during a transition).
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

    /**
     * First per-column gaussian: horizontal (U) drift coefficient. Blizzard blends it uniformly,
     * but using the coherence integral over virtual ticks so the absolute tick count is never
     * multiplied by a changing coherence coefficient (the old bug: UV = ticks * lerp(gaussian,
     * uniform, coherence) shifted by ticks * (uniform - original) * coherence, sliding snow
     * columns through many texture repeats per frame during the transition and then stopping
     * abruptly once settled).
     */
    @Redirect(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/RandomSource;nextGaussian()D",
                    ordinal = 0))
    private double snow$blizzardHorizontalDrift(RandomSource random) {
        double original = random.nextGaussian();
        return CoherencePhase.phaseContinuousGaussian(original,
                UNIFORM_HORIZONTAL_GAUSSIAN, (double) this.snow$renderTicks,
                ClientSnowWeather.coherenceIntegralTicks());
    }

    /**
     * Second per-column gaussian: vertical (V) drift coefficient. Same phase-continuous blend
     * toward the common downward blizzard drift as the horizontal redirect above.
     */
    @Redirect(method = RENDER_WEATHER,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/RandomSource;nextGaussian()D",
                    ordinal = 1))
    private double snow$blizzardVerticalDrift(RandomSource random) {
        double original = random.nextGaussian();
        return CoherencePhase.phaseContinuousGaussian(original,
                UNIFORM_VERTICAL_GAUSSIAN, (double) this.snow$renderTicks,
                ClientSnowWeather.coherenceIntegralTicks());
    }

    @Unique
    private static void snow$logError(String message, Throwable failure) {
        if (!snow$errorLogged) {
            snow$errorLogged = true;
            SNOW_LOGGER.error(message, failure);
        }
    }
}
