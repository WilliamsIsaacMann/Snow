package com.snow.core;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the round-27 baked cloud noise assets and their GPU upload/binding code.
 *
 * <p>CI has no GL context, so these tests read the shipped PNGs with ImageIO and inspect the
 * source of {@code CloudNoiseTextures} / {@code SnowCloudRenderer} to ensure the 3D noise
 * atlases exist at the expected resolutions with non-degenerate content, and that the 3D
 * samplers are bound manually (units 2/3 + glUniform1i) instead of through the 2D-only JSON
 * sampler path. The accepted 2D tier sheets must stay in place for the 2D mode/fallback.</p>
 */
public class CloudNoiseAssetsTest {
    private static final String ENV = "/assets/snow/textures/environment/";

    private static BufferedImage image(String name) {
        try (InputStream in = CloudNoiseAssetsTest.class.getResourceAsStream(ENV + name)) {
            assertNotNull(in, "missing cloud asset on test classpath: " + name);
            BufferedImage image = ImageIO.read(in);
            assertNotNull(image, "unreadable PNG: " + name);
            return image;
        } catch (IOException failure) {
            throw new AssertionError("failed reading " + name, failure);
        }
    }

    private static double[] channelStats(BufferedImage image, int channel, int step) {
        double sum = 0.0;
        double sumSquares = 0.0;
        long count = 0;
        int min = 255;
        int max = 0;
        for (int y = 0; y < image.getHeight(); y += step) {
            for (int x = 0; x < image.getWidth(); x += step) {
                int rgb = image.getRGB(x, y);
                int value = channel == 0 ? (rgb >> 16) & 0xFF
                        : channel == 1 ? (rgb >> 8) & 0xFF
                        : channel == 2 ? rgb & 0xFF : (rgb >>> 24) & 0xFF;
                sum += value;
                sumSquares += (double) value * (double) value;
                if (value < min) {
                    min = value;
                }
                if (value > max) {
                    max = value;
                }
                count++;
            }
        }
        double mean = sum / count;
        double variance = Math.max(0.0, sumSquares / count - mean * mean);
        return new double[]{mean / 255.0, Math.sqrt(variance) / 255.0, min, max};
    }

    private static String source(String relative) {
        Path direct = Path.of(relative);
        try {
            if (Files.exists(direct)) {
                return new String(Files.readAllBytes(direct), StandardCharsets.UTF_8);
            }
            Path fromRepoRoot = Path.of("1.20.1-forge", relative);
            assertTrue(Files.exists(fromRepoRoot), "source file not found: " + relative);
            return new String(Files.readAllBytes(fromRepoRoot), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new AssertionError("failed reading source " + relative, failure);
        }
    }

    @Test
    void shapeAtlasIs128CubedPerlinWorley() {
        BufferedImage image = image("clouds_shape3d.png");
        // 12 x 11 tiles of 128x128 slices: 128 slices, RGBA channels (Perlin + 3 Worley octaves).
        assertEquals(1536, image.getWidth());
        assertEquals(1408, image.getHeight());
        double[] red = channelStats(image, 0, 2);
        double[] green = channelStats(image, 1, 2);
        double[] blue = channelStats(image, 2, 2);
        double[] alpha = channelStats(image, 3, 2);
        assertTrue(red[0] > 0.65 && red[0] < 0.78,
                "Perlin-Worley base (R) mean should sit around 0.72, was " + red[0]);
        assertTrue(red[1] > 0.12, "Perlin-Worley base (R) must have real contrast");
        assertTrue(red[2] <= 10.0 && red[3] >= 245.0,
                "shape R should span nearly the full 0..255 range");
        for (double[] channel : new double[][]{green, blue, alpha}) {
            assertTrue(channel[0] > 0.40 && channel[0] < 0.54,
                    "Worley FBM channels average around 0.46 (inverted Worley cells)");
            assertTrue(channel[1] > 0.08, "Worley FBM channels must not be flat");
            assertTrue(channel[2] <= 20.0 && channel[3] >= 220.0);
        }
        // Every 128x128 tile carries content: no blank padding tile in the 12x11 atlas.
        for (int slice = 0; slice < 128; slice++) {
            int tileRow = slice / 12;
            int tileColumn = slice % 12;
            long tileSum = 0;
            for (int y = 0; y < 128; y += 8) {
                for (int x = 0; x < 128; x += 8) {
                    tileSum += (image.getRGB(tileColumn * 128 + x, tileRow * 128 + y) >> 16) & 0xFF;
                }
            }
            double tileMean = tileSum / (16.0 * 16.0 * 255.0);
            assertTrue(tileMean > 0.55 && tileMean < 0.90,
                    "shape slice " + slice + " looks empty or saturated: mean " + tileMean);
        }
    }

    @Test
    void detailAtlasIs64CubedAlligatorNoise() {
        BufferedImage image = image("clouds_detail3d.png");
        // 8 x 8 tiles of 64x64 slices: 64 slices, RGB Alligator detail (3 octave bands).
        assertEquals(512, image.getWidth());
        assertEquals(512, image.getHeight());
        for (int channel = 0; channel < 3; channel++) {
            double[] stats = channelStats(image, channel, 1);
            assertTrue(stats[0] > 0.54 && stats[0] < 0.66,
                    "Alligator detail channel " + channel + " mean around 0.60, was " + stats[0]);
            assertTrue(stats[1] > 0.06,
                    "Alligator detail channel " + channel + " must contain crisp octaves");
            assertTrue(stats[3] - stats[2] >= 100.0,
                    "Alligator detail should span a wide 0..255 dynamic range");
        }
        double[] alpha = channelStats(image, 3, 4);
        assertTrue(alpha[2] >= 254.0, "detail atlas alpha (unused) stays opaque");
        // The RGB channels are decorrelated octave bands, not copies of one another.
        double same = 0.0;
        double total = 0.0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                total++;
                if (Math.abs(r - g) <= 8) {
                    same++;
                }
            }
        }
        assertTrue(same / total < 0.8,
                "detail RGB bands must be distinct noise octaves (same/close fraction "
                        + (same / total) + ")");
    }

    @Test
    void weatherMapCarriesCoverageAndCloudType() {
        BufferedImage image = image("clouds_weather.png");
        assertEquals(512, image.getWidth());
        assertEquals(512, image.getHeight());
        double[] red = channelStats(image, 0, 1);    // coverage
        double[] green = channelStats(image, 1, 1);  // cloud type jitter
        double[] blue = channelStats(image, 2, 4);
        double[] alpha = channelStats(image, 3, 4);
        assertTrue(red[0] > 0.38 && red[0] < 0.52,
                "weather coverage (R) mean should sit around 0.45, was " + red[0]);
        assertTrue(red[1] > 0.08, "weather coverage map must have varied clumps");
        assertTrue(red[2] <= 10.0 && red[3] >= 200.0);
        assertTrue(green[0] > 0.42 && green[0] < 0.54,
                "cloud type jitter (G) should center on 0.5, was " + green[0]);
        assertTrue(green[1] > 0.08, "cloud type jitter (G) must vary so clouds morph locally");
        assertTrue(green[2] >= 20.0 && green[3] <= 240.0,
                "cloud type jitter (G) must stay inside a safe mid band");
        assertEquals(0.0, blue[3], 1e-6, "weather B channel is unused (zero)");
        assertTrue(alpha[2] >= 254.0, "weather atlas alpha stays opaque");
    }

    @Test
    void curlMapIsSignedNoiseForTurbulenceWarp() {
        BufferedImage image = image("clouds_curl.png");
        assertEquals(128, image.getWidth());
        assertEquals(128, image.getHeight());
        double[] red = channelStats(image, 0, 1);
        double[] green = channelStats(image, 1, 1);
        double[] blue = channelStats(image, 2, 1);
        double[] alpha = channelStats(image, 3, 4);
        // R and B are the strong horizontal curl components (signed, encoded 0..1 around 0.5);
        // G is the weaker vertical component. The shader decodes rgb * 2 - 1.
        assertTrue(Math.abs(red[0] - 0.5) < 0.05, "curl R centered on 0.5, was " + red[0]);
        assertTrue(Math.abs(blue[0] - 0.5) < 0.05, "curl B centered on 0.5, was " + blue[0]);
        assertTrue(Math.abs(green[0] - 0.5) < 0.06, "curl G centered on 0.5, was " + green[0]);
        assertTrue(red[1] > 0.18, "horizontal curl component R needs real amplitude");
        assertTrue(blue[1] > 0.18, "horizontal curl component B needs real amplitude");
        assertTrue(green[1] > 0.04 && green[1] < 0.12,
                "vertical curl component G should be weaker than the horizontal ones");
        assertTrue(red[2] <= 5.0 && red[3] >= 250.0,
                "curl R should span the signed 0..1 range so rgb*2-1 is centered");
        assertTrue(blue[2] <= 5.0 && blue[3] >= 250.0);
        assertTrue(alpha[2] >= 254.0, "curl atlas alpha stays opaque");
    }

    @Test
    void accepted2dTierSheetsRemainForFlatModeAndFallback() {
        String[] sheets = {
                "clouds_clear.png", "clouds_stratus.png", "clouds_medium.png",
                "clouds_heavy.png", "clouds_blizzard.png", "clouds_scud.png",
                "clouds_clear_mask.png", "clouds_stratus_mask.png", "clouds_medium_mask.png",
                "clouds_heavy_mask.png", "clouds_blizzard_mask.png", "clouds_scud_mask.png"
        };
        for (String sheet : sheets) {
            BufferedImage image = image(sheet);
            assertTrue(image.getWidth() >= 256 && image.getHeight() >= 256,
                    "2D tier sheet " + sheet + " must stay present and usable");
            double[] alpha = channelStats(image, 3, 8);
            assertTrue(alpha[1] > 0.05, "2D sheet " + sheet + " should not be empty");
        }
    }

    @Test
    void cloudNoiseTexturesUploadsAndBinds3dSamplersManually() {
        String noise = source("src/main/java/com/snow/client/CloudNoiseTextures.java");
        // PNG atlas -> GL_TEXTURE_3D RGBA8 upload with mipmaps and repeat wrapping.
        assertTrue(noise.contains("GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, size, size, size,"),
                "must upload a real 3D texture with glTexImage3D");
        assertTrue(noise.contains("GL30.glGenerateMipmap(GL12.GL_TEXTURE_3D)"));
        assertTrue(noise.contains("GL11.GL_LINEAR_MIPMAP_LINEAR"));
        assertTrue(noise.contains("GL12.GL_TEXTURE_WRAP_R"));
        assertTrue(noise.contains("image.getRedOrLuminance(")
                && noise.contains("image.getGreenOrLuminance(")
                && noise.contains("image.getBlueOrLuminance(")
                && noise.contains("image.getLuminanceOrAlpha("),
                "atlas slicing must use NativeImage channel readers");
        assertTrue(noise.contains("int tileRow = slice / columns;"));
        assertTrue(noise.contains("int tileColumn = slice % columns;"));
        assertTrue(noise.contains("BufferUtils.createByteBuffer(byteCount)"),
                "LWJGL 3 requires a direct ByteBuffer for glTexImage3D");
        assertTrue(noise.contains("image.close()"), "NativeImage must be closed after upload");
        // Manual sampler3D binding: units 2 and 3, glUniform1i, after shader.apply().
        assertTrue(noise.contains("SHAPE_TEXTURE_UNIT = 2"));
        assertTrue(noise.contains("DETAIL_TEXTURE_UNIT = 3"));
        assertTrue(noise.contains("GL20.glGetUniformLocation(shader.getId(), \"NoiseShape\")"));
        assertTrue(noise.contains("GL20.glGetUniformLocation(shader.getId(), \"NoiseDetail\")"));
        assertTrue(noise.contains("GL20.glUniform1i(shapeLocation, SHAPE_TEXTURE_UNIT)"));
        assertTrue(noise.contains("GL20.glUniform1i(detailLocation, DETAIL_TEXTURE_UNIT)"));
        assertTrue(noise.contains("RenderSystem.activeTexture(GL13.GL_TEXTURE2)"));
        assertTrue(noise.contains("RenderSystem.activeTexture(GL13.GL_TEXTURE3)"));
        assertTrue(noise.contains("GL11.glBindTexture(GL12.GL_TEXTURE_3D, shapeTextureId)"));
        assertTrue(noise.contains("GL11.glBindTexture(GL12.GL_TEXTURE_3D, detailTextureId)"));
        assertTrue(noise.contains("RenderSystem.activeTexture(GL13.GL_TEXTURE0)"),
                "active texture unit must be restored to 0");
        assertFalse(noise.contains("getSkinMap()"), "no unrelated skin-map access");
        assertTrue(noise.contains("if (shader == null || !ensureLoaded()) {"),
                "bind() must lazily upload the 3D volumes on first use");
        assertTrue(noise.contains("[snow] 3D cloud noise volumes uploaded"),
                "activation log line required for in-game retest");
        assertTrue(noise.contains("[snow] 3D cloud samplers configured on snow:clouds"));
        assertTrue(noise.contains("clouds_shape3d.png")
                && noise.contains("clouds_detail3d.png")
                && noise.contains("clouds_weather.png")
                && noise.contains("clouds_curl.png"));
    }

    @Test
    void rendererUses3dNoiseVolumesWith2dFallback() {
        String renderer = source("src/main/java/com/snow/client/SnowCloudRenderer.java");
        assertTrue(renderer.contains("CloudNoiseTextures.bind(cloudShader)"),
                "3D path must upload and configure/bind the sampler3D uniforms");
        assertTrue(renderer.contains("CloudNoiseTextures.bind(shader)"),
                "3D draw must bind the sampler3D uniforms after shader.apply()");
        assertTrue(renderer.contains("3D_PERLIN_WORLEY_VOLUME"),
                "activation log must identify the new volumetric pipeline");
        assertTrue(renderer.contains("CloudNoiseTextures.WEATHER_TEXTURE")
                && renderer.contains("CloudNoiseTextures.CURL_TEXTURE"),
                "Sampler0/Sampler1 must bind the weather and curl maps in 3D mode");
        assertFalse(renderer.contains("\"NoiseShape\""),
                "sampler3D names must not be set via 2D ShaderInstance.setSampler");
        assertTrue(renderer.contains("\"Volume3D\", 1.0f"));
        assertTrue(renderer.contains("\"Volume3D\", 0.0f"));
        assertTrue(renderer.contains("drawDeckPass2DShader"),
                "accepted 2D flat-sheet draw path must remain");
        assertTrue(renderer.contains("3D cloud noise volumes/shader unavailable"),
                "fallback warning must be logged when the 3D path is unavailable");
    }
}
