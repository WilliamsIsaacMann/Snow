#!/usr/bin/env python3
"""Generates the realistic weather-specific cloud deck textures for Snow worlds.

The textures are real-space tileable RGBA cloud layers rendered as huge curved cloud decks in
the game (see SnowCloudRenderer). Five textures cover the real-world cloud types that produce
snow:

* ``clouds_stratus.png`` - stratus nebulosus / altostratus veil for light snow: bright,
  soft, mostly overcast gray-white sheet with thin translucent breaks (stratus is literally
  "above-ground fog" and produces light snow/flurries).
* ``clouds_medium.png`` - thicker stratus opacus / altostratus: denser, cooler, darker
  undulations with fewer breaks (moderate snow).
* ``clouds_heavy.png`` - nimbostratus: thick, nearly uniform, amorphous dark-grey layer with
  soft billows; continuous moderate/heavy snow (Wikipedia: "dark and featureless layer cloud
  full of water vapor; responsible for rain and snow").
* ``clouds_blizzard.png`` - dense storm nimbostratus: darkest, thickest nearly opaque deck
  with stronger undulation for blizzard whiteout conditions.
* ``clouds_scud.png`` - ragged stratus fractus / pannus fragments: dark low ragged patches
  that drift faster below the main nimbostratus deck in heavy snow and blizzard.

All textures are generated procedurally from periodic (FFT) fractal noise so they tile
seamlessly in both axes; RGB carries baked soft cloud shading (darker thick bases, lighter
thin regions + gentle directional relief) and alpha is coverage. The game multiplies RGB by
a time-of-day/weather tint, so dark night clouds and bright daylight clouds come from the
same textures. 512x512 keeps the jar small and avoids shimmering; the 320-block world tile
scale and curvature give natural large-scale cloud structure.

Usage: python3 Snow/tools/make_cloud_textures.py
"""
from __future__ import annotations

import numpy as np
from PIL import Image
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment"
)
SIZE = 512


def periodic_noise(n: int, beta: float, rng: np.random.Generator,
                   stretch_x: float = 1.0, stretch_y: float = 1.0) -> np.ndarray:
    """Periodic 1/f^beta fractal noise (FFT-filtered white noise), wrap-seamless."""
    white = rng.standard_normal((n, n))
    spectrum = np.fft.fft2(white)
    kx = np.fft.fftfreq(n) * n / stretch_x
    ky = np.fft.fftfreq(n) * n / stretch_y
    k = np.sqrt(kx[None, :] ** 2 + ky[:, None] ** 2)
    amp = np.zeros_like(k)
    mask = k > 0
    amp[mask] = k[mask] ** (-beta)
    amp[0, 0] = 0.0
    return np.fft.ifft2(spectrum * amp).real


def norm01(values: np.ndarray, lo: float = 2.0, hi: float = 98.0) -> np.ndarray:
    p_lo, p_hi = np.percentile(values, [lo, hi])
    return np.clip((values - p_lo) / max(p_hi - p_lo, 1e-9), 0.0, 1.0)


def sample_periodic(field: np.ndarray, sx: np.ndarray, sy: np.ndarray) -> np.ndarray:
    n = field.shape[0]
    y0 = np.floor(sy).astype(int)
    x0 = np.floor(sx).astype(int)
    fy = sy - y0
    fx = sx - x0
    y0 %= n
    x0 %= n
    y1 = (y0 + 1) % n
    x1 = (x0 + 1) % n
    return (field[y0, x0] * (1 - fx) * (1 - fy)
            + field[y0, x1] * fx * (1 - fy)
            + field[y1, x0] * (1 - fx) * fy
            + field[y1, x1] * fx * fy)


def domain_warp(field: np.ndarray, rng: np.random.Generator, strength: float,
                beta: float = 2.4) -> np.ndarray:
    n = field.shape[0]
    wx = norm01(periodic_noise(n, beta, rng), 1, 99) - 0.5
    wy = norm01(periodic_noise(n, beta, rng), 1, 99) - 0.5
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float64)
    return sample_periodic(field, xs + wx * strength, ys + wy * strength)


def smoothstep(lo: float, hi: float, x: np.ndarray) -> np.ndarray:
    t = np.clip((x - lo) / (hi - lo), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def periodic_blur(field: np.ndarray, radius: float) -> np.ndarray:
    n = field.shape[0]
    spectrum = np.fft.fft2(field)
    kx = np.fft.fftfreq(n)
    ky = np.fft.fftfreq(n)
    k2 = kx[None, :] ** 2 + ky[:, None] ** 2
    spectrum *= np.exp(-2.0 * (np.pi ** 2) * (radius ** 2) * k2)
    return np.fft.ifft2(spectrum).real


def make_cloud(seed: int, base_beta: float, stretch_x: float, stretch_y: float,
               warp_strength: float, cover_lo: float, cover_hi: float, thick_dark: float,
               base_bright: float, shade_gain: float, detail_beta: float,
               detail_weight: float, relief_blur: float, dark_field_gain: float,
               n: int = SIZE) -> Image.Image:
    rng = np.random.default_rng(seed)
    base = norm01(periodic_noise(n, base_beta, rng, stretch_x, stretch_y), 1, 99)
    base = norm01(domain_warp(base, rng, warp_strength), 1, 99)
    detail = norm01(periodic_noise(n, detail_beta, rng), 1, 99)
    field = np.clip(base * (1.0 - detail_weight) + detail * detail_weight, 0.0, 1.0)

    # Coverage: steep-but-soft edge so the engine's alpha<0.1 discard never cuts a visible
    # hard rim, while gaps stay genuinely transparent.
    alpha = smoothstep(cover_lo, cover_hi, field)

    # Soft volumetric-looking underside shading: thick regions are darker, gentle
    # directional relief from a blurred density gradient (reads as billows/undulations).
    thickness = smoothstep(cover_lo, 1.0, field)
    blurred = periodic_blur(field, relief_blur)
    gx = (np.roll(blurred, -1, axis=1) - np.roll(blurred, 1, axis=1)) * 0.5
    gy = (np.roll(blurred, -1, axis=0) - np.roll(blurred, 1, axis=0)) * 0.5
    lit = np.clip(-(gx * -0.7 + gy * -0.7) * shade_gain, -0.35, 0.35)
    field_var = (field - 0.5) * dark_field_gain
    bright = base_bright - thick_dark * thickness + lit - field_var
    bright = np.clip(bright, 0.05, 1.0)
    rgb = np.stack([bright * 0.985, bright * 0.995, bright * 1.0], axis=-1)
    shadow = smoothstep(0.45, 0.9, thickness)
    rgb[..., 0] -= 0.015 * shadow
    rgb[..., 2] += 0.015 * shadow
    rgb = np.clip(rgb, 0.0, 1.0)
    rgba = np.concatenate([rgb * 255.0, alpha[..., None] * 255.0], axis=-1).astype(np.uint8)
    return Image.fromarray(rgba, "RGBA")


CLOUDS = {
    # Light snow: stratus nebulosus / altostratus veil - bright soft overcast sheet with a
    # few thin translucent breaks.
    "clouds_stratus.png": dict(
        seed=141, base_beta=2.75, stretch_x=0.85, stretch_y=1.05, warp_strength=32,
        cover_lo=0.08, cover_hi=0.28, thick_dark=0.075, base_bright=0.94, shade_gain=8.0,
        detail_beta=2.35, detail_weight=0.12, relief_blur=7.0, dark_field_gain=0.06),
    # Medium snow: thicker stratus opacus / altostratus - denser, cooler, fewer breaks.
    "clouds_medium.png": dict(
        seed=242, base_beta=2.65, stretch_x=0.90, stretch_y=1.02, warp_strength=34,
        cover_lo=0.10, cover_hi=0.28, thick_dark=0.16, base_bright=0.87, shade_gain=13.0,
        detail_beta=2.30, detail_weight=0.14, relief_blur=6.0, dark_field_gain=0.09),
    # Heavy snow: nimbostratus - thick, nearly uniform amorphous dark-grey layer.
    "clouds_heavy.png": dict(
        seed=303, base_beta=2.55, stretch_x=1.0, stretch_y=0.97, warp_strength=30,
        cover_lo=0.0, cover_hi=0.20, thick_dark=0.23, base_bright=0.78, shade_gain=16.0,
        detail_beta=2.20, detail_weight=0.16, relief_blur=5.0, dark_field_gain=0.12),
    # Blizzard: dense dark storm nimbostratus deck - darkest, most turbulent, opaque.
    "clouds_blizzard.png": dict(
        seed=404, base_beta=2.45, stretch_x=0.90, stretch_y=1.05, warp_strength=34,
        cover_lo=-0.35, cover_hi=0.02, thick_dark=0.28, base_bright=0.65, shade_gain=18.0,
        detail_beta=2.15, detail_weight=0.18, relief_blur=4.5, dark_field_gain=0.14),
    # Ragged stratus fractus / pannus fragments below heavy/blizzard cloud decks.
    "clouds_scud.png": dict(
        seed=555, base_beta=2.05, stretch_x=1.0, stretch_y=1.0, warp_strength=38,
        cover_lo=0.58, cover_hi=0.68, thick_dark=0.15, base_bright=0.68, shade_gain=13.0,
        detail_beta=1.95, detail_weight=0.22, relief_blur=4.0, dark_field_gain=0.10),
}


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for filename, params in CLOUDS.items():
        image = make_cloud(**params)
        out_path = OUT_DIR / filename
        image.save(out_path)
        alpha = np.asarray(image)[:, :, 3]
        print(f"wrote {out_path.relative_to(ROOT)} ({SIZE}x{SIZE}, "
              f"coverage>50%={float((alpha > 127).mean()):.2f}, "
              f"visible={float((alpha > 25).mean()):.2f})")


if __name__ == "__main__":
    main()
