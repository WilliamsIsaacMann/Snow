package com.snow.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;

/**
 * Frame driver for the snowy menu background.
 *
 * <p>Owns the rendering-state contract for whatever draws the background: the
 * blend, cull, depth-mask and shader-color state is re-established in a finally
 * block to exactly what the vanilla panorama leaves behind (verified from the
 * 1.20.1 {@code CubeMap.render} bytecode), so the logo, splash and buttons that
 * render right after always see the state they expect.</p>
 */
public final class SnowMenuBackground {
    private static final float MAX_DELTA_SECONDS = 0.1f;
    private static final SnowSceneRenderer SCENE = new SnowSceneRenderer();

    private static double time;
    private static long lastFrameMillis;

    public static void render() {
        long now = Util.getMillis();
        float deltaSeconds = lastFrameMillis == 0L
                ? 1.0f / 60.0f
                : Math.max(0.0f, Math.min((now - lastFrameMillis) / 1000.0f, MAX_DELTA_SECONDS));
        lastFrameMillis = now;
        time += deltaSeconds;

        Minecraft minecraft = Minecraft.getInstance();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        try {
            if (!FootageMenu.render(time, width, height)) {
                SCENE.render(deltaSeconds, width, height);
            }
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(false);
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        }
    }

    private SnowMenuBackground() {
    }
}
