package com.snow.core;

/**
 * Pure-Java camera state for the menu scene: a slow, sad sway instead of a
 * panorama spin. Angles are radians; positive pitch looks up.
 */
public final class Camera {
    private float x;
    private float y;
    private float z;
    private float yaw;
    private float pitch;

    /** Advances the camera to the given scene time in seconds. */
    public void update(float timeSeconds) {
        this.x = 0.0f;
        this.y = SceneConfig.CAMERA_HEIGHT + (float) Math.sin(timeSeconds * 0.11f) * 0.03f;
        this.z = 0.0f;
        this.yaw = (float) Math.toRadians(Math.sin(timeSeconds * 0.05f) * 2.2f);
        this.pitch = (float) Math.toRadians(SceneConfig.CAMERA_PITCH_DEG
                + Math.sin(timeSeconds * 0.07f) * 0.6f);
    }

    public float x() {
        return this.x;
    }

    public float y() {
        return this.y;
    }

    public float z() {
        return this.z;
    }

    public float yaw() {
        return this.yaw;
    }

    public float pitch() {
        return this.pitch;
    }
}
