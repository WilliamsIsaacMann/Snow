package com.snow.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.AtmosphereSky;
import com.snow.core.CelestialSky;
import com.snow.menu.MenuWorldController;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/**
 * Realistic atmospheric sky for gameplay overworlds, replacing vanilla's sky rendering
 * (sky gradient, sun, moon and stars).
 *
 * <p><b>Sky dome:</b> a camera-centered sphere (radius 100, same as vanilla's sky/star
 * buffers) drawn with per-vertex colors from {@link AtmosphereSky#skyColor}: the horizon uses
 * exactly the same color as the active fog color (terrain fog, 3D fog shells and clouds all
 * converge to it, eliminating the detached white band/line that appeared when pure-white fog
 * met a different sky color), fading smoothly to the zenith color overhead. In a Snow-managed
 * world the palette is {@link AtmosphereSky#compute} (clear day blue, overcast gray-white snow
 * day, dark starry clear night, neutral dim snow night); in normal overworlds the horizon uses
 * the current vanilla fog color and the zenith vanilla's sky color, so their fog and sky still
 * match.</p>
 *
 * <p><b>Milky Way / stars:</b> the real NASA Deep Star Maps 2020 equirectangular map
 * ({@code snow:textures/environment/starmap.png}, public domain) is mapped onto the celestial
 * sphere in equatorial (RA/Dec) coordinates and rotated each frame by the local sidereal angle
 * from {@link CelestialSky} (observer at 45 degrees north, true sidereal rotation of
 * 360.9856 degrees per Minecraft solar day, true RA/Dec orientation of the NASA map). The star
 * sphere is effectively at infinity: it never shows parallax as the player walks, only camera
 * rotation (looking around) and the slow sidereal rotation with world time move it, exactly
 * like the real sky. It is drawn additively at night, attenuated by daylight, by the snowing
 * cloud deck (gaps in thin plain-snow stratus still reveal the Milky Way; heavy snow and
 * blizzard hide it) and by atmospheric extinction toward the horizon
 * ({@link AtmosphereSky#starHorizonExtinction(float)}), so stars never pile up into a bright
 * band where the cloud deck fades out near the horizon.</p>
 *
 * <p><b>Sun and moon:</b> camera-facing billboards drawn with the vanilla sun and moon textures
 * at the real celestial directions from {@link CelestialSky} (sun on the celestial equator:
 * rises in the east at dayTime 0, culminates due south at 45 degrees at noon, sets west at
 * 12000; the moon is opposite and uses the world's moon phase). The sun is dimmed behind thick
 * snow cloud cover, the moon is dimmer by day and under cloud cover.</p>
 *
 * <p>Normal worlds and Snow worlds both get the real sky and stars; the title-screen menu
 * world keeps its accepted vanilla sky, and other dimensions / underwater keep vanilla
 * rendering. All GL state is restored in a finally block.</p>
 */
public final class SnowSkyRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Sky dome and celestial sphere radius, identical to vanilla's sky/star buffers. */
    private static final float SKY_RADIUS = 100.0f;

    /** Star map: NASA Deep Star Maps 2020 equirectangular 2048x1024 RGB texture. */
    private static final ResourceLocation STAR_MAP_TEXTURE =
            new ResourceLocation(Constants.MODID, "textures/environment/starmap.png");
    private static final ResourceLocation SUN_TEXTURE =
            new ResourceLocation("minecraft", "textures/environment/sun.png");
    private static final ResourceLocation MOON_TEXTURE =
            new ResourceLocation("minecraft", "textures/environment/moon_phases.png");

    private static final int SKY_RINGS = 18;
    private static final int SKY_SEGMENTS = 36;
    private static final int SKY_COLS = SKY_SEGMENTS + 1;
    private static final float[] SKY_X;
    private static final float[] SKY_Y;
    private static final float[] SKY_Z;

    private static final int STAR_RA_SEGMENTS = 48;
    private static final int STAR_DEC_SEGMENTS = 24;
    private static final int STAR_COLS = STAR_RA_SEGMENTS + 1;
    private static final float[] STAR_U;
    private static final float[] STAR_V;
    private static final float[] STAR_EQ_X;
    private static final float[] STAR_EQ_Y;
    private static final float[] STAR_EQ_Z;

    private static boolean activationLogged;
    private static boolean lastLoggedManaged;
    private static String lastLoggedKind = "";
    private static boolean errorLogged;

    static {
        int skySize = (SKY_RINGS + 1) * SKY_COLS;
        SKY_X = new float[skySize];
        SKY_Y = new float[skySize];
        SKY_Z = new float[skySize];
        for (int ring = 0; ring <= SKY_RINGS; ring++) {
            double elevation = -Math.PI / 2.0d + Math.PI * (double) ring / (double) SKY_RINGS;
            float y = (float) Math.sin(elevation);
            float horizontal = (float) Math.cos(elevation);
            for (int segment = 0; segment <= SKY_SEGMENTS; segment++) {
                double azimuth = Math.PI * 2.0d * (double) segment / (double) SKY_SEGMENTS;
                int index = ring * SKY_COLS + segment;
                SKY_X[index] = horizontal * (float) Math.cos(azimuth);
                SKY_Y[index] = y;
                SKY_Z[index] = horizontal * (float) Math.sin(azimuth);
            }
        }

        int starSize = (STAR_DEC_SEGMENTS + 1) * STAR_COLS;
        STAR_U = new float[starSize];
        STAR_V = new float[starSize];
        STAR_EQ_X = new float[starSize];
        STAR_EQ_Y = new float[starSize];
        STAR_EQ_Z = new float[starSize];
        for (int row = 0; row <= STAR_DEC_SEGMENTS; row++) {
            double v = (double) row / (double) STAR_DEC_SEGMENTS;
            for (int column = 0; column <= STAR_RA_SEGMENTS; column++) {
                double u = (double) column / (double) STAR_RA_SEGMENTS;
                double[] equatorial = CelestialSky.starEquatorialFromUv(u, v);
                int index = row * STAR_COLS + column;
                STAR_U[index] = (float) u;
                STAR_V[index] = (float) v;
                STAR_EQ_X[index] = (float) equatorial[0];
                STAR_EQ_Y[index] = (float) equatorial[1];
                STAR_EQ_Z[index] = (float) equatorial[2];
            }
        }
    }

    /**
     * True when this renderer owns sky rendering for the frame: a gameplay overworld (never
     * the title-screen menu world, never underwater/other dimensions) without the vanilla
     * thick-fog/darkness early-out.
     */
    public static boolean shouldReplace(Camera camera, boolean isFoggy) {
        if (camera == null || isFoggy) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null) {
            return false;
        }
        if (!Level.OVERWORLD.equals(minecraft.level.dimension())) {
            return false;
        }
        if (camera.getFluidInCamera() != FogType.NONE) {
            return false; // underwater / lava views keep vanilla rendering
        }
        return !MenuWorldController.menuWorldActive() && !MenuWorldController.menuWorldLoading();
    }

    /**
     * Draws the complete sky (dome, Milky Way stars, sun and moon) for the current frame.
     * Called at the head of {@code LevelRenderer.renderSky} after {@code setupFog} ran; the
     * caller cancels the vanilla sky method when this returns normally.
     */
    public static void render(PoseStack poseStack, Matrix4f projectionMatrix, float partialTick,
                              Camera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        if (level == null || camera == null) {
            return;
        }
        AtmosphereSky.SkyColors colors = SnowPalette.palette(level, camera, partialTick);
        long dayTime = level.getDayTime();

        float[] previousColor = RenderSystem.getShaderColor();
        float previousRed = previousColor[0];
        float previousGreen = previousColor[1];
        float previousBlue = previousColor[2];
        float previousAlpha = previousColor[3];
        ShaderInstance previousShader = RenderSystem.getShader();
        // At renderSky time the RenderSystem modelview matrix does NOT contain the camera
        // rotation (vanilla sky draws through VertexBuffer with an explicit pose matrix). Our
        // buffers are drawn through BufferUploader, which uses RenderSystem.getModelViewMatrix(),
        // so push the camera rotation pose exactly like LevelRenderer does before weather/clouds
        // and restore it afterwards.
        PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        try {
            modelViewStack.mulPoseMatrix(poseStack.last().pose());
            RenderSystem.applyModelViewMatrix();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

            drawSkyDome(colors);
            drawStars(dayTime, partialTick, colors.starVisibility());
            drawSunAndMoon(level, colors);
        } finally {
            modelViewStack.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(previousRed, previousGreen, previousBlue, previousAlpha);
            if (previousShader != null) {
                RenderSystem.setShader(() -> previousShader);
            }
        }
        logIfNeeded(colors);
    }

    /** Large camera-centered sphere with the horizon->zenith atmospheric gradient. */
    private static void drawSkyDome(AtmosphereSky.SkyColors colors) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int ring = 0; ring < SKY_RINGS; ring++) {
            int row0 = ring * SKY_COLS;
            int row1 = (ring + 1) * SKY_COLS;
            for (int segment = 0; segment < SKY_SEGMENTS; segment++) {
                emitSkyVertex(buffer, colors, row0 + segment);
                emitSkyVertex(buffer, colors, row0 + segment + 1);
                emitSkyVertex(buffer, colors, row1 + segment + 1);
                emitSkyVertex(buffer, colors, row1 + segment);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitSkyVertex(BufferBuilder buffer, AtmosphereSky.SkyColors colors,
                                      int index) {
        AtmosphereSky.RGB color = AtmosphereSky.skyColor(colors, SKY_Y[index]);
        buffer.vertex(SKY_X[index] * SKY_RADIUS, SKY_Y[index] * SKY_RADIUS,
                        SKY_Z[index] * SKY_RADIUS)
                .color(color.r(), color.g(), color.b(), 1.0f)
                .endVertex();
    }

    /**
     * Real Milky Way / star field mapped in equatorial coordinates and rotated by the local
     * sidereal angle so it rises, sets and turns around the celestial pole as the world time
     * advances; additive blending keeps the dark star-map background invisible.
     */
    private static void drawStars(long dayTime, float partialTick, float starVisibility) {
        if (starVisibility < 0.1f) {
            return; // too faint to draw, and the shader would discard it anyway
        }
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, STAR_MAP_TEXTURE);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        double sidereal = CelestialSky.siderealAngleRadians(dayTime, partialTick);
        double cosLst = Math.cos(sidereal);
        double sinLst = Math.sin(sidereal);
        double cosLat = Math.cos(CelestialSky.OBSERVER_LATITUDE_RADIANS);
        double sinLat = Math.sin(CelestialSky.OBSERVER_LATITUDE_RADIANS);

        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (int row = 0; row < STAR_DEC_SEGMENTS; row++) {
            int row0 = row * STAR_COLS;
            int row1 = (row + 1) * STAR_COLS;
            for (int column = 0; column < STAR_RA_SEGMENTS; column++) {
                emitStarVertex(buffer, row0 + column, cosLst, sinLst, cosLat, sinLat,
                        starVisibility);
                emitStarVertex(buffer, row0 + column + 1, cosLst, sinLst, cosLat, sinLat,
                        starVisibility);
                emitStarVertex(buffer, row1 + column + 1, cosLst, sinLst, cosLat, sinLat,
                        starVisibility);
                emitStarVertex(buffer, row1 + column, cosLst, sinLst, cosLat, sinLat,
                        starVisibility);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitStarVertex(BufferBuilder buffer, int index, double cosLst,
                                       double sinLst, double cosLat, double sinLat,
                                       float starVisibility) {
        double xEq = STAR_EQ_X[index];
        double yEq = STAR_EQ_Y[index];
        double zEq = STAR_EQ_Z[index];
        // CelestialSky.equatorialToWorld: +X east, +Y up, +Z south (so world Z = -north).
        double east = -xEq * sinLst + yEq * cosLst;
        double north = -sinLat * cosLst * xEq - sinLat * sinLst * yEq + cosLat * zEq;
        double up = cosLat * cosLst * xEq + cosLat * sinLst * yEq + sinLat * zEq;
        // Atmospheric extinction: stars fade smoothly into nothing toward the horizon (and
        // vanish below it), so the additive star field never forms a bright horizon-parallel
        // band under the fading night cloud deck. The factor modulates the additive COLOR
        // (not alpha) because the position_tex_color shader discards fragments with alpha
        // below 0.1, which would create a hard star cut-off line instead of a smooth fade.
        float extinction = AtmosphereSky.starHorizonExtinction((float) up);
        buffer.vertex(east * SKY_RADIUS, up * SKY_RADIUS, -north * SKY_RADIUS)
                .uv(STAR_U[index], STAR_V[index])
                .color(extinction, extinction, extinction, starVisibility)
                .endVertex();
    }

    /** Camera-facing sun and moon billboards at the real celestial directions. */
    private static void drawSunAndMoon(ClientLevel level, AtmosphereSky.SkyColors colors) {
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        // Additive blend for the sun/moon discs (same as vanilla sky): always enabled here
        // because the star pass may have been skipped (day/twilight leaves blend disabled).
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);

        float overcastDim = 1.0f - 0.90f * colors.overcast();
        if (colors.sunY() > -0.12f && overcastDim > 0.02f) {
            drawBillboard(new double[]{colors.sunX(), colors.sunY(), colors.sunZ()},
                    30.0f, SUN_TEXTURE, 0.0f, 0.0f, 1.0f, 1.0f, overcastDim);
        }
        float moonAlpha = (0.30f + 0.70f * (1.0f - colors.daylight()))
                * Math.max(0.35f, 1.0f - 0.60f * colors.overcast());
        if (colors.moonY() > -0.05f) {
            int phase = level.getMoonPhase();
            int column = phase % 4;
            int row = phase / 4 % 2;
            float u0 = (float) column / 4.0f;
            float v0 = (float) row / 2.0f;
            float u1 = (float) (column + 1) / 4.0f;
            float v1 = (float) (row + 1) / 2.0f;
            drawBillboard(new double[]{colors.moonX(), colors.moonY(), colors.moonZ()},
                    20.0f, MOON_TEXTURE, u0, v0, u1, v1, moonAlpha);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private static void drawBillboard(double[] direction, float halfSize, ResourceLocation texture,
                                      float u0, float v0, float u1, float v1, float alpha) {
        double dx = direction[0];
        double dy = direction[1];
        double dz = direction[2];
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1.0e-6d) {
            return;
        }
        dx /= length;
        dy /= length;
        dz /= length;
        // Screen-up: world up projected onto the plane perpendicular to the view direction.
        double upX = -dx * dy;
        double upY = 1.0d - dy * dy;
        double upZ = -dz * dy;
        double upLength = Math.sqrt(upX * upX + upY * upY + upZ * upZ);
        if (upLength < 1.0e-4d) {
            upX = 0.0d;
            upY = 0.0d;
            upZ = 1.0d;
            upLength = 1.0d;
        }
        upX /= upLength;
        upY /= upLength;
        upZ /= upLength;
        // Screen-right: cross(direction, up).
        double rightX = dy * upZ - dz * upY;
        double rightY = dz * upX - dx * upZ;
        double rightZ = dx * upY - dy * upX;

        float centerX = (float) (dx * SKY_RADIUS);
        float centerY = (float) (dy * SKY_RADIUS);
        float centerZ = (float) (dz * SKY_RADIUS);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // Top-left, bottom-left, bottom-right, top-right.
        billboardVertex(buffer, centerX, centerY, centerZ, rightX, rightY, rightZ,
                upX, upY, upZ, halfSize, -1.0f, 1.0f, u0, v0);
        billboardVertex(buffer, centerX, centerY, centerZ, rightX, rightY, rightZ,
                upX, upY, upZ, halfSize, -1.0f, -1.0f, u0, v1);
        billboardVertex(buffer, centerX, centerY, centerZ, rightX, rightY, rightZ,
                upX, upY, upZ, halfSize, 1.0f, -1.0f, u1, v1);
        billboardVertex(buffer, centerX, centerY, centerZ, rightX, rightY, rightZ,
                upX, upY, upZ, halfSize, 1.0f, 1.0f, u1, v0);
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void billboardVertex(BufferBuilder buffer, float centerX, float centerY,
                                        float centerZ, double rightX, double rightY, double rightZ,
                                        double upX, double upY, double upZ, float halfSize,
                                        float rightSign, float upSign, float u, float v) {
        float offsetX = (float) (rightX * rightSign + upX * upSign) * halfSize;
        float offsetY = (float) (rightY * rightSign + upY * upSign) * halfSize;
        float offsetZ = (float) (rightZ * rightSign + upZ * upSign) * halfSize;
        buffer.vertex(centerX + offsetX, centerY + offsetY, centerZ + offsetZ)
                .uv(u, v)
                .endVertex();
    }

    private static void logIfNeeded(AtmosphereSky.SkyColors colors) {
        boolean managed = ClientSnowWeather.isManaged();
        String regime = managed ? "snow-world" : "normal-overworld";
        String kind = managed ? ClientSnowWeather.targetKind().name() : "normal";
        if (activationLogged && lastLoggedManaged == managed && kind.equals(lastLoggedKind)) {
            return;
        }
        activationLogged = true;
        lastLoggedManaged = managed;
        lastLoggedKind = kind;
        LOGGER.info("[snow] realistic sky renderer active: regime={} kind={} horizon=({}, {}, {}) "
                        + "zenith=({}, {}, {}) cloudTint=({}, {}, {}) starVisibility={} "
                        + "overcast={} daylight={} sunY={} moonY={} "
                        + "starMap=NASA_Deep_Star_Maps_2020_2048x1024 observerLatitudeDeg={} "
                        + "siderealRotationsPerDay={}",
                regime, kind,
                colors.horizon().r(), colors.horizon().g(), colors.horizon().b(),
                colors.zenith().r(), colors.zenith().g(), colors.zenith().b(),
                colors.cloudTint().r(), colors.cloudTint().g(), colors.cloudTint().b(),
                colors.starVisibility(), colors.overcast(), colors.daylight(),
                colors.sunY(), colors.moonY(),
                CelestialSky.OBSERVER_LATITUDE_DEGREES,
                CelestialSky.SIDEREAL_ROTATIONS_PER_SOLAR_DAY);
    }

    /** Logs a sky-renderer failure once so the render loop never spams the log. */
    public static void logErrorOnce(String message, Throwable failure) {
        if (!errorLogged) {
            errorLogged = true;
            LOGGER.error(message, failure);
        }
    }

    private SnowSkyRenderer() {
    }
}
