package com.snow.core;

/**
 * CPU-side perspective projection: world point to scaled GUI coordinates.
 *
 * <p>Projecting on the CPU lets the scene draw through the existing GUI
 * orthographic projection with a painter's algorithm, so no OpenGL projection,
 * depth or culling state has to be changed (and therefore none can leak).</p>
 */
public final class Projection {
    private Projection() {
    }

    /** Focal length in pixels for a vertical field of view and a GUI height. */
    public static float focalLength(float fovDegrees, float screenHeight) {
        return (screenHeight * 0.5f) / (float) Math.tan(Math.toRadians(fovDegrees) * 0.5);
    }

    /**
     * Projects a world point into GUI space.
     *
     * @param out receives {@code sx, sy, depth} when visible
     * @return true when the point is in front of the camera
     */
    public static boolean project(float x, float y, float z, Camera camera, float focal,
                                  int screenWidth, int screenHeight, float[] out) {
        float dx = x - camera.x();
        float dy = y - camera.y();
        float dz = z - camera.z();

        float cosYaw = (float) Math.cos(camera.yaw());
        float sinYaw = (float) Math.sin(camera.yaw());
        float camX = dx * cosYaw - dz * sinYaw;
        float camZ = dx * sinYaw + dz * cosYaw;

        float cosPitch = (float) Math.cos(camera.pitch());
        float sinPitch = (float) Math.sin(camera.pitch());
        float camY = dy * cosPitch - camZ * sinPitch;
        float depth = camZ * cosPitch + dy * sinPitch;

        if (depth < SceneConfig.NEAR_PLANE) {
            return false;
        }

        out[0] = screenWidth * 0.5f + camX * focal / depth;
        out[1] = screenHeight * 0.5f - camY * focal / depth;
        out[2] = depth;
        return true;
    }
}
