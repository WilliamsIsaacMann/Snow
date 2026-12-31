package com.snow.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.AtmosphereSky;
import com.snow.core.CelestialSky;
import com.snow.core.FrameProfile;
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
 * <p><b>Milky Way / stars:</b> the real NASA Deep Star Maps 2020 equirectangular image
 * ({@code snow:textures/environment/starmap.png}, 2048x1024, public domain) is a <b>saved
 * texture asset</b> mapped onto a <b>static celestial sphere uploaded to the GPU once</b>
 * (48x24 UV sphere, equatorial unit directions x100, {@code POSITION_TEX}). It is no longer
 * rebuilt per frame: each frame only computes the celestial pole/up direction and one
 * equatorial-to-world rotation matrix and issues a single
 * {@code VertexBuffer.drawWithShader} call. The tiny registered core shader
 * {@code snow:starfield} ({@link SnowShaders}) applies the horizon extinction on the GPU
 * ({@code smoothstep(0.02, 0.30, dot(normalize(Position), UpDir))}, matching
 * {@link AtmosphereSky#starHorizonExtinction(float)}) and scales the whole field by the
 * {@code StarVisibility} uniform, so the CPU does zero trigonometry per star vertex. The
 * sphere is rotated by the local sidereal angle from {@link CelestialSky} (observer at 45
 * degrees north, true sidereal rotation of 360.9856 degrees per Minecraft solar day, true
 * RA/Dec orientation of the NASA map). The star sphere is effectively at infinity: it never
 * shows parallax as the player walks, only camera rotation (looking around) and the slow
 * sidereal rotation with world time move it, exactly like the real sky. It is drawn
 * additively at night, attenuated by daylight, by the snowing cloud deck (gaps in thin
 * plain-snow stratus still reveal the Milky Way; heavy snow and blizzard hide it) and by the
 * GPU atmospheric extinction toward the horizon, so stars never pile up into a bright band
 * where the cloud deck fades out near the horizon.</p>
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

    // Reduced sky dome (12 rings x 24 segments): the gradient only depends on elevation, so
    // one color per ring is computed per frame and reused by all 24 segments (1152 emitted
    // vertices instead of 2592, and 12 skyColor evaluations instead of one per corner).
    private static final int SKY_RINGS = 12;
    private static final int SKY_SEGMENTS = 24;
    private static final int SKY_COLS = SKY_SEGMENTS + 1;
    private static final float[] SKY_X;
    private static final float[] SKY_Y;
    private static final float[] SKY_Z;
    private static final float[] SKY_RING_R;
    private static final float[] SKY_RING_G;
    private static final float[] SKY_RING_B;

    private static final int STAR_RA_SEGMENTS = 48;
    private static final int STAR_DEC_SEGMENTS = 24;
    private static final int STAR_COLS = STAR_RA_SEGMENTS + 1;

    /** Static GPU sphere holding every star vertex (built once, never rebuilt per frame). */
    private static VertexBuffer starBuffer;
    private static boolean starBufferFailed;
    private static boolean shaderMissingLogged;
    private static boolean celestialMissingLogged;

    private static boolean activationLogged;
    private static boolean lastLoggedManaged;
    private static String lastLoggedKind = "";
    private static boolean errorLogged;

    static {
        int skySize = (SKY_RINGS + 1) * SKY_COLS;
        SKY_X = new float[skySize];
        SKY_Y = new float[skySize];
        SKY_Z = new float[skySize];
        SKY_RING_R = new float[SKY_RINGS + 1];
        SKY_RING_G = new float[SKY_RINGS + 1];
        SKY_RING_B = new float[SKY_RINGS + 1];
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
        long skyStart = FrameProfiler.start();
        try {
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

            long domeStart = FrameProfiler.start();
            drawSkyDome(colors);
            FrameProfiler.record(FrameProfile.Stage.SKY_DOME, domeStart);
            long starsStart = FrameProfiler.start();
            drawStars(poseStack, projectionMatrix, dayTime, partialTick,
                    colors.starVisibility());
            FrameProfiler.record(FrameProfile.Stage.SKY_STARS, starsStart);
            long celestialStart = FrameProfiler.start();
            drawSunAndMoon(level, colors);
            FrameProfiler.record(FrameProfile.Stage.SKY_CELESTIAL, celestialStart);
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
        } finally {
            FrameProfiler.record(FrameProfile.Stage.SKY, skyStart);
        }
    }

    /** Large camera-centered sphere with the horizon->zenith atmospheric gradient. */
    private static void drawSkyDome(AtmosphereSky.SkyColors colors) {
        // Sky color depends only on elevation, so evaluate it once per ring, not per vertex.
        for (int ring = 0; ring <= SKY_RINGS; ring++) {
            AtmosphereSky.RGB color = AtmosphereSky.skyColor(colors, SKY_Y[ring * SKY_COLS]);
            SKY_RING_R[ring] = color.r();
            SKY_RING_G[ring] = color.g();
            SKY_RING_B[ring] = color.b();
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int ring = 0; ring < SKY_RINGS; ring++) {
            int row0 = ring * SKY_COLS;
            int row1 = (ring + 1) * SKY_COLS;
            float r0 = SKY_RING_R[ring];
            float g0 = SKY_RING_G[ring];
            float b0 = SKY_RING_B[ring];
            float r1 = SKY_RING_R[ring + 1];
            float g1 = SKY_RING_G[ring + 1];
            float b1 = SKY_RING_B[ring + 1];
            for (int segment = 0; segment < SKY_SEGMENTS; segment++) {
                emitSkyVertex(buffer, row0 + segment, r0, g0, b0);
                emitSkyVertex(buffer, row0 + segment + 1, r0, g0, b0);
                emitSkyVertex(buffer, row1 + segment + 1, r1, g1, b1);
                emitSkyVertex(buffer, row1 + segment, r1, g1, b1);
            }
        }
        BufferUploader.drawWithShader(buffer.end());
    }

    private static void emitSkyVertex(BufferBuilder buffer, int index, float red, float green,
                                      float blue) {
        buffer.vertex(SKY_X[index] * SKY_RADIUS, SKY_Y[index] * SKY_RADIUS,
                        SKY_Z[index] * SKY_RADIUS)
                .color(red, green, blue, 1.0f)
                .endVertex();
    }

    /**
     * Builds the static equatorial star sphere once on the render thread. Every vertex
     * position and UV is computed here once; subsequent frames only bind and draw this GPU
     * buffer with the sidereal rotation matrix and the two shader uniforms.
     */
    private static boolean ensureStarBuffer() {
        if (starBuffer != null && !starBuffer.isInvalid()) {
            return true;
        }
        if (starBufferFailed) {
            return false;
        }
        try {
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            for (int row = 0; row < STAR_DEC_SEGMENTS; row++) {
                int row0 = row * STAR_COLS;
                int row1 = (row + 1) * STAR_COLS;
                for (int column = 0; column < STAR_RA_SEGMENTS; column++) {
                    emitStarObjectVertex(buffer, row0 + column);
                    emitStarObjectVertex(buffer, row0 + column + 1);
                    emitStarObjectVertex(buffer, row1 + column + 1);
                    emitStarObjectVertex(buffer, row1 + column);
                }
            }
            VertexBuffer newBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try {
                newBuffer.bind();
                newBuffer.upload(buffer.end());
            } finally {
                VertexBuffer.unbind();
            }
            starBuffer = newBuffer;
            LOGGER.info("[snow] static star sphere uploaded once: vertices={} ({}x{} equatorial "
                            + "grid, {}x{} saved texture) mode=STATIC_GPU_BUFFER perFrameStarMeshBuilds=0",
                    STAR_RA_SEGMENTS * STAR_DEC_SEGMENTS * 4, STAR_RA_SEGMENTS,
                    STAR_DEC_SEGMENTS, 2048, 1024);
            return true;
        } catch (Throwable failure) {
            starBufferFailed = true;
            LOGGER.error("[snow] static star sphere upload failed - stars disabled", failure);
            return false;
        }
    }

    private static void emitStarObjectVertex(BufferBuilder buffer, int index) {
        int row = index / STAR_COLS;
        int column = index % STAR_COLS;
        float u = (float) column / (float) STAR_RA_SEGMENTS;
        float v = (float) row / (float) STAR_DEC_SEGMENTS;
        double[] equatorial = CelestialSky.starEquatorialFromUv((double) u, (double) v);
        buffer.vertex((float) (equatorial[0] * SKY_RADIUS),
                        (float) (equatorial[1] * SKY_RADIUS),
                        (float) (equatorial[2] * SKY_RADIUS))
                .uv(u, v)
                .endVertex();
    }

    /**
     * Real Milky Way / star field mapped in equatorial coordinates and rotated by the local
     * sidereal angle so it rises, sets and turns around the celestial pole as the world time
     * advances. One static GPU buffer + one draw call; the registered snow:starfield shader
     * applies horizon extinction and visibility on the GPU.
     */
    private static void drawStars(PoseStack poseStack, Matrix4f projectionMatrix, long dayTime,
                                  float partialTick, float starVisibility) {
        if (starVisibility < 0.1f) {
            return; // too faint to draw, and the shader would discard it anyway
        }
        ShaderInstance shader = SnowShaders.starfield();
        if (shader == null) {
            if (!shaderMissingLogged) {
                shaderMissingLogged = true;
                LOGGER.warn("[snow] snow:starfield shader unavailable - stars skipped this frame");
            }
            return;
        }
        if (!ensureStarBuffer()) {
            return;
        }
        double sidereal = CelestialSky.siderealAngleRadians(dayTime, partialTick);
        double cosLst = Math.cos(sidereal);
        double sinLst = Math.sin(sidereal);
        double cosLat = Math.cos(CelestialSky.OBSERVER_LATITUDE_RADIANS);
        double sinLat = Math.sin(CelestialSky.OBSERVER_LATITUDE_RADIANS);

        // World up direction transformed into equatorial coordinates: R^T * (0,1,0), where R
        // maps equatorial -> world (x east, y up, z south). The shader dots each equatorial
        // star direction with UpDir to get its world elevation for horizon extinction.
        Uniform upUniform = shader.getUniform("UpDir");
        if (upUniform != null) {
            upUniform.set((float) (cosLat * cosLst), (float) (cosLat * sinLst), (float) sinLat);
        }
        Uniform visibilityUniform = shader.getUniform("StarVisibility");
        if (visibilityUniform != null) {
            visibilityUniform.set(starVisibility);
        }

        // Equatorial -> world rotation (same math as CelestialSky.equatorialToWorld):
        // +X east, +Y up, +Z south (world Z = -north). Column-major JOML set(column,row,value).
        Matrix4f equatorialToWorld = new Matrix4f();
        equatorialToWorld.set(0, 0, (float) (-sinLst));
        equatorialToWorld.set(0, 1, (float) (cosLat * cosLst));
        equatorialToWorld.set(0, 2, (float) (sinLat * cosLst));
        equatorialToWorld.set(1, 0, (float) cosLst);
        equatorialToWorld.set(1, 1, (float) (cosLat * sinLst));
        equatorialToWorld.set(1, 2, (float) (sinLat * sinLst));
        equatorialToWorld.set(2, 1, (float) sinLat);
        equatorialToWorld.set(2, 2, (float) (-cosLat));
        // View rotation (look direction) * equatorial rotation: stars at infinity, no parallax.
        Matrix4f modelView = new Matrix4f(poseStack.last().pose()).mul(equatorialToWorld);

        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, STAR_MAP_TEXTURE);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        starBuffer.bind();
        try {
            starBuffer.drawWithShader(modelView, projectionMatrix, shader);
        } finally {
            VertexBuffer.unbind();
        }
    }

    /** Camera-facing sun and moon billboards at the real celestial directions. */
    private static void drawSunAndMoon(ClientLevel level, AtmosphereSky.SkyColors colors) {
        ShaderInstance celestial = SnowShaders.celestial();
        if (celestial == null) {
            if (!celestialMissingLogged) {
                celestialMissingLogged = true;
                LOGGER.warn("[snow] snow:celestial shader unavailable - sun/moon skipped this frame");
            }
            return;
        }
        // Dedicated additive sun/moon shader: its JSON declares SRC_ALPHA/ONE blending, which
        // ShaderInstance.apply() enforces on every draw. Vanilla position_tex declares normal
        // alpha blending in its JSON, so using it here replaced our additive GL state on apply
        // and showed the opaque black square behind the RGB moon/sun textures.
        RenderSystem.setShader(() -> celestial);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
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
                        + "starMap=NASA_Deep_Star_Maps_2020_2048x1024 savedStaticTexture=true "
                        + "starRenderMode=STATIC_GPU_BUFFER+GPU_EXTINCTION_SHADER "
                        + "perFrameStarMeshBuilds=0 celestialShader=ADDITIVE_NO_BLACK_BOX "
                        + "skyDome={}x{} observerLatitudeDeg={} "
                        + "siderealRotationsPerDay={}",
                regime, kind,
                colors.horizon().r(), colors.horizon().g(), colors.horizon().b(),
                colors.zenith().r(), colors.zenith().g(), colors.zenith().b(),
                colors.cloudTint().r(), colors.cloudTint().g(), colors.cloudTint().b(),
                colors.starVisibility(), colors.overcast(), colors.daylight(),
                colors.sunY(), colors.moonY(),
                SKY_RINGS, SKY_SEGMENTS,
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
