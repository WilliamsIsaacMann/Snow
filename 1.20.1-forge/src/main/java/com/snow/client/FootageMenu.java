package com.snow.client;

import com.google.gson.Gson;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.snow.Constants;
import com.snow.core.FrameSequence;
import com.snow.core.MenuManifest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.joml.Matrix4f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

/**
 * Plays an optional real-world footage loop behind the main menu.
 *
 * <p>The recording is shipped as numbered JPEG frames described by
 * {@code assets/snow/menu.json}. Only a sliding window of frames is kept in
 * GPU memory (the ones just behind and ahead of the playhead), so a long,
 * high-resolution loop does not exhaust texture memory. When no footage is
 * installed, {@link #render} returns false and the procedural winter scene
 * takes over.</p>
 */
public final class FootageMenu {
    private static final ResourceLocation MANIFEST =
            new ResourceLocation(Constants.MODID, "menu.json");
    private static final int KEEP_BEHIND = 2;
    private static final int KEEP_AHEAD = 14;

    private static MenuManifest manifest;
    private static FrameSequence sequence;
    private static boolean manifestChecked;
    private static final Map<Integer, ResourceLocation> LOADED = new TreeMap<>();

    public static boolean render(double seconds, int width, int height) {
        if (!ensureManifest()) {
            return false;
        }
        int index = sequence.frameAt(seconds);
        if (index < 0) {
            return false;
        }
        maintainWindow(index);

        ResourceLocation frame = LOADED.get(index);
        if (frame == null) {
            return false;
        }

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, frame);

        float scale = Math.max(width / (float) manifest.width, height / (float) manifest.height);
        float drawWidth = manifest.width * scale;
        float drawHeight = manifest.height * scale;
        float x0 = (width - drawWidth) * 0.5f;
        float y0 = (height - drawHeight) * 0.5f;
        float x1 = x0 + drawWidth;
        float y1 = y0 + drawHeight;

        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        Matrix4f matrix = new Matrix4f();
        int white = 0xFFFFFFFF;
        buffer.vertex(matrix, x0, y1, 0.0f).uv(0.0f, 1.0f).color(white).endVertex();
        buffer.vertex(matrix, x1, y1, 0.0f).uv(1.0f, 1.0f).color(white).endVertex();
        buffer.vertex(matrix, x1, y0, 0.0f).uv(1.0f, 0.0f).color(white).endVertex();
        buffer.vertex(matrix, x0, y0, 0.0f).uv(0.0f, 0.0f).color(white).endVertex();
        BufferUploader.drawWithShader(buffer.end());
        return true;
    }

    private static boolean ensureManifest() {
        if (manifestChecked) {
            return manifest != null && manifest.isAvailable();
        }
        manifestChecked = true;
        try {
            Resource resource = Minecraft.getInstance().getResourceManager()
                    .getResource(MANIFEST).orElse(null);
            if (resource == null) {
                return false;
            }
            try (InputStreamReader reader =
                         new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                manifest = new Gson().fromJson(reader, MenuManifest.class);
            }
            if (manifest != null && manifest.isAvailable()) {
                sequence = new FrameSequence(manifest.frameCount, manifest.fps);
            }
        } catch (Exception ignored) {
            manifest = null;
            sequence = null;
        }
        return manifest != null && manifest.isAvailable();
    }

    private static void maintainWindow(int index) {
        for (int ahead = 0; ahead <= KEEP_AHEAD; ahead++) {
            int frameIndex = (index + ahead) % sequence.frameCount();
            load(frameIndex);
        }
        Iterator<Map.Entry<Integer, ResourceLocation>> iterator = LOADED.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, ResourceLocation> entry = iterator.next();
            if (sequence.forwardDistance(entry.getKey(), index) > KEEP_BEHIND
                    && sequence.forwardDistance(index, entry.getKey()) > KEEP_AHEAD) {
                Minecraft.getInstance().getTextureManager().release(entry.getValue());
                iterator.remove();
            }
        }
    }

    private static void load(int frameIndex) {
        if (LOADED.containsKey(frameIndex)) {
            return;
        }
        ResourceLocation location =
                new ResourceLocation(Constants.MODID, manifest.framePath(frameIndex));
        // Load now (not on first display) so the window ahead is actually resident.
        Minecraft.getInstance().getTextureManager().getTexture(location);
        LOADED.put(frameIndex, location);
    }

    /** Drops all cached frame state; called after a resource reload. */
    public static void invalidate() {
        LOADED.clear();
        manifest = null;
        sequence = null;
        manifestChecked = false;
    }

    private FootageMenu() {
    }
}
