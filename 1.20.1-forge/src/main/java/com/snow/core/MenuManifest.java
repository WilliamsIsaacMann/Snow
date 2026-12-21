package com.snow.core;

/**
 * Declarative description of the optional real-footage menu background.
 * When no footage is installed this reports unavailable and the procedural
 * winter scene is used instead.
 */
public final class MenuManifest {
    public int fps;
    public int frameCount;
    public int width;
    public int height;
    public String prefix;
    public int digits;
    public String extension;

    public MenuManifest() {
        this.fps = 12;
        this.frameCount = 0;
        this.width = 1280;
        this.height = 720;
        this.prefix = "textures/gui/menu/frame_";
        this.digits = 4;
        this.extension = ".jpg";
    }

    public boolean isAvailable() {
        return this.frameCount > 0 && this.fps > 0 && this.width > 0 && this.height > 0;
    }

    public String framePath(int index) {
        String number = Integer.toString(index);
        StringBuilder padded = new StringBuilder();
        for (int i = number.length(); i < this.digits; i++) {
            padded.append('0');
        }
        padded.append(number);
        return this.prefix + padded + this.extension;
    }
}
