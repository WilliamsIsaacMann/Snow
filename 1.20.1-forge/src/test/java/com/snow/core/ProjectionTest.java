package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectionTest {
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;

    private Camera levelCamera() {
        Camera camera = new Camera();
        camera.update(0.0f);
        return camera;
    }

    @Test
    void focalLengthIsPositiveAndGrowsWithHeight() {
        float small = Projection.focalLength(SceneConfig.FOV_DEG, 360.0f);
        float large = Projection.focalLength(SceneConfig.FOV_DEG, 720.0f);
        assertTrue(small > 0.0f);
        assertEquals(2.0f, large / small, 1.0e-4f);
    }

    @Test
    void pointStraightAheadProjectsNearScreenCenter() {
        Camera camera = levelCamera();
        float focal = Projection.focalLength(SceneConfig.FOV_DEG, HEIGHT);
        float[] out = new float[3];
        boolean visible = Projection.project(0.0f, camera.y(), 40.0f, camera, focal, WIDTH, HEIGHT, out);
        assertTrue(visible);
        assertEquals(WIDTH * 0.5f, out[0], 25.0f);
        assertEquals(HEIGHT * 0.5f, out[1], 25.0f);
        assertEquals(40.0f, out[2], 1.0f);
    }

    @Test
    void pointToTheRightProjectsRightOfCenter() {
        Camera camera = levelCamera();
        float focal = Projection.focalLength(SceneConfig.FOV_DEG, HEIGHT);
        float[] out = new float[3];
        assertTrue(Projection.project(6.0f, camera.y(), 30.0f, camera, focal, WIDTH, HEIGHT, out));
        assertTrue(out[0] > WIDTH * 0.5f);
    }

    @Test
    void pointBehindCameraIsRejected() {
        Camera camera = levelCamera();
        float focal = Projection.focalLength(SceneConfig.FOV_DEG, HEIGHT);
        float[] out = new float[3];
        assertFalse(Projection.project(0.0f, camera.y(), -10.0f, camera, focal, WIDTH, HEIGHT, out));
    }

    @Test
    void nearerPointHasSmallerDepth() {
        Camera camera = levelCamera();
        float focal = Projection.focalLength(SceneConfig.FOV_DEG, HEIGHT);
        float[] out = new float[3];
        assertTrue(Projection.project(1.0f, 1.0f, 10.0f, camera, focal, WIDTH, HEIGHT, out));
        float near = out[2];
        assertTrue(Projection.project(1.0f, 1.0f, 50.0f, camera, focal, WIDTH, HEIGHT, out));
        assertTrue(near < out[2]);
    }
}
