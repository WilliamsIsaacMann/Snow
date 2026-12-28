#!/usr/bin/env python3
"""Generates the realistic weather-specific cloud deck textures for Snow worlds.

Five tileable RGBA cloud layers drive the in-game cloud decks (see SnowCloudRenderer):
``clouds_stratus.png`` (broken light-snow stratocumulus / altostratus with real gaps),
``clouds_medium.png`` (thicker altostratus / stratus opacus), ``clouds_heavy.png``
(nimbostratus), ``clouds_blizzard.png`` (storm nimbostratus) and ``clouds_scud.png``
(ragged stratus fractus / pannus below the deck).

Each texture is a periodic multi-band FFT fractal: several scale bands (large rolls, medium
billows, small puffs, wispy edge detail) are combined instead of one dominant low frequency,
so a tile holds several independent cloud masses rather than a single giant blob. Two levels
of periodic domain warping make the outlines organic, and a high-frequency erosion term breaks
the edges into wisps. RGB carries soft cloud-top shading (lighter sunlit billows, darker
thick bases and undersides) which the game multiplies by a time-of-day/weather tint; alpha is
coverage with soft fringes. The renderer composites three rotated, differently scaled copies
of the same sheet so the visible sky never shows a repeating grid.

Usage: python3 Snow/tools/make_cloud_textures.py [--preview DIR]
"""
from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = (
    ROOT / "1.20.1-forge" / "src" / "main" / "resources" / "assets" / "snow"
    / "textures" / "environment"
)
SIZE = 1024


def band_noise(n: int, k_lo: float, k_hi: float, beta: float, rng: np.random.Generator,
               stretch_x: float = 1.0, stretch_y: float = 1.0,
               angle: float = 0.0) -> np.ndarray:
    """Periodic band-limited 1/f^beta noise (FFT filtered, wrap-seamless), unit std."""
    white = rng.standard_normal((n, n))
    spectrum = np.fft.fft2(white)
    fy = np.fft.fftfreq(n) * n
    fx = np.fft.fftfreq(n) * n
    ca, sa = np.cos(angle), np.sin(angle)
    kr = fx[None, :] * ca + fy[:, None] * sa
    ks = -fx[None, :] * sa + fy[:, None] * ca
    k = np.sqrt((kr / stretch_x) ** 2 + (ks / stretch_y) ** 2)
    lo = np.clip((k - k_lo) / (0.25 * k_lo + 1e-6), 0.0, 1.0)
    hi = np.clip((k_hi - k) / (0.25 * k_hi + 1e-6), 0.0, 1.0)
    safe_k = np.where(k > 0, k, 1.0)
    amp = np.where(k > 0, safe_k ** (-beta), 0.0) * lo * hi
    out = np.fft.ifft2(spectrum * amp).real
    std = out.std()
    return out / std if std > 1e-9 else out


def norm01(values: np.ndarray, lo: float = 0.5, hi: float = 99.5) -> np.ndarray:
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
    if field.ndim == 3:
        fx = fx[..., None]
        fy = fy[..., None]
    return (field[y0, x0] * (1 - fx) * (1 - fy)
            + field[y0, x1] * fx * (1 - fy)
            + field[y1, x0] * (1 - fx) * fy
            + field[y1, x1] * fx * fy)


def warp(field: np.ndarray, rng: np.random.Generator, strength: float,
         k_lo: float = 1.0, k_hi: float = 7.0) -> np.ndarray:
    n = field.shape[0]
    wx = band_noise(n, k_lo, k_hi, 1.6, rng)
    wy = band_noise(n, k_lo, k_hi, 1.6, rng)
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


def make_cloud(seed: int, weights: tuple[float, float, float, float],
               warp_strength: float, fine_warp: float,
               cover_lo: float, cover_hi: float,
               base_bright: float, thick_dark: float, shade_gain: float,
               relief_radius: float, erosion: float, edge_softness: float,
               n: int = SIZE) -> Image.Image:
    rng = np.random.default_rng(seed)
    # Four scale bands: large cloud banks (1-5 cycles), medium billows/puffs (5-16),
    # small clumps (16-45) and faint wisps (45-130). Band-limited so a tile holds several
    # independent cloud masses instead of one giant blob.
    w_large, w_med, w_small, w_wisp = weights
    large = band_noise(n, 1.0, 5.0, 1.15, rng, stretch_x=1.2, stretch_y=0.85)
    med = band_noise(n, 5.0, 16.0, 1.45, rng, stretch_x=1.05, stretch_y=0.92)
    small = band_noise(n, 16.0, 45.0, 1.7, rng)
    wisp = band_noise(n, 45.0, 130.0, 2.0, rng)
    field = (w_large * large + w_med * med + w_small * small + w_wisp * wisp)
    field = norm01(field)
    # Gentle periodic domain warp (two scales) so outlines wander organically.
    if warp_strength > 0.0:
        field = warp(field, rng, warp_strength, 1.0, 4.0)
    if fine_warp > 0.0:
        field = warp(field, rng, fine_warp, 6.0, 26.0)
    field = norm01(field)

    # Soft ragged edges: erode the boundary with small-scale noise (no marble folds).
    if erosion > 0.0:
        er = band_noise(n, 10.0, 60.0, 1.4, rng)
        field = np.clip(field + er * erosion * 0.05, 0.0, 1.0)

    # Coverage: soft fringe from cover_lo to cover_hi + edge_softness.
    hi = cover_hi + edge_softness
    alpha = smoothstep(cover_lo, hi, field)

    # Underside shading seen from below: optically thicker areas are denser and darker
    # gray, thin edges and wisps stay bright white. A blurred-density gradient adds gentle
    # billow relief (lit upper-left, shaded lower-right) like real stratocumulus rolls.
    thickness = smoothstep(cover_lo, 1.0, field)
    blurred = periodic_blur(field, relief_radius)
    gx = (np.roll(blurred, -1, axis=1) - np.roll(blurred, 1, axis=1)) * 0.5
    gy = (np.roll(blurred, -1, axis=0) - np.roll(blurred, 1, axis=0)) * 0.5
    lit = np.clip((gx * 0.6 + gy * 0.8) * shade_gain, -0.22, 0.22)
    bright = base_bright - thick_dark * thickness + lit
    bright = np.clip(bright, 0.05, 1.0)
    rgb = np.stack([bright * 0.985, bright * 0.995, bright * 1.0], axis=-1)
    shadow = smoothstep(0.45, 0.9, thickness)
    rgb[..., 0] -= 0.02 * shadow
    rgb[..., 2] += 0.02 * shadow
    rgb = np.clip(rgb, 0.0, 1.0)
    rgba = np.concatenate([rgb * 255.0, alpha[..., None] * 255.0], axis=-1).astype(np.uint8)
    return Image.fromarray(rgba, "RGBA")


CLOUDS = {
    # Light snow: broken stratocumulus / altostratus - soft bright cloud sheets and streets
    # with genuine open sky between them (so stars, moon and blue sky peek through).
    "clouds_stratus.png": dict(
        seed=141, weights=(0.50, 0.85, 0.50, 0.12), warp_strength=14.0, fine_warp=3.0,
        cover_lo=0.42, cover_hi=0.66, base_bright=0.96, thick_dark=0.11, shade_gain=7.0,
        relief_radius=9.0, erosion=0.18, edge_softness=0.08),
    # Medium snow: thicker altostratus / stratus opacus - broader, grayer, fewer gaps.
    "clouds_medium.png": dict(
        seed=242, weights=(0.55, 0.85, 0.45, 0.10), warp_strength=14.0, fine_warp=3.0,
        cover_lo=0.30, cover_hi=0.58, base_bright=0.89, thick_dark=0.18, shade_gain=10.0,
        relief_radius=8.0, erosion=0.16, edge_softness=0.09),
    # Heavy snow: nimbostratus - thick, nearly solid gray layer with broad rolling billows.
    "clouds_heavy.png": dict(
        seed=303, weights=(0.65, 0.80, 0.40, 0.08), warp_strength=12.0, fine_warp=2.5,
        cover_lo=0.10, cover_hi=0.42, base_bright=0.81, thick_dark=0.24, shade_gain=12.0,
        relief_radius=7.0, erosion=0.14, edge_softness=0.10),
    # Blizzard: dark turbulent storm nimbostratus - densest, darkest, strongest billows.
    "clouds_blizzard.png": dict(
        seed=404, weights=(0.70, 0.80, 0.40, 0.08), warp_strength=14.0, fine_warp=2.5,
        cover_lo=0.0, cover_hi=0.30, base_bright=0.70, thick_dark=0.28, shade_gain=14.0,
        relief_radius=6.5, erosion=0.14, edge_softness=0.10),
    # Ragged stratus fractus / pannus fragments below heavy/blizzard decks.
    "clouds_scud.png": dict(
        seed=555, weights=(0.35, 0.75, 0.65, 0.22), warp_strength=18.0, fine_warp=4.0,
        cover_lo=0.54, cover_hi=0.72, base_bright=0.66, thick_dark=0.16, shade_gain=10.0,
        relief_radius=5.0, erosion=0.24, edge_softness=0.05),
}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--preview", default="", help="optional directory for preview PNGs")
    args = parser.parse_args()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    preview_dir = Path(args.preview) if args.preview else None
    if preview_dir:
        preview_dir.mkdir(parents=True, exist_ok=True)
    for filename, params in CLOUDS.items():
        image = make_cloud(**params)
        out_path = OUT_DIR / filename
        image.save(out_path, optimize=True)
        alpha = np.asarray(image)[:, :, 3].astype(np.float32) / 255.0
        print(f"wrote {out_path.relative_to(ROOT)} ({SIZE}x{SIZE}, "
              f"{out_path.stat().st_size} B, alpha>0.1={float((alpha > 0.1).mean()):.2f}, "
              f"alpha>0.5={float((alpha > 0.5).mean()):.2f}, mean={alpha.mean():.2f})")
        if preview_dir is not None:
            # preview: composite 3 rotated/scaled copies on night & day sky, plus raw tiled 2x2
            arr = np.asarray(image).astype(np.float32) / 255.0
            h, w, _ = arr.shape
            ys, xs = np.mgrid[0:512, 0:512].astype(np.float64)
            def layer(tile_frac, rot, drift=0.0):
                # sample texture in world coords 0..1 over the preview window
                wx = xs / 512.0 * tile_frac + drift
                wy = ys / 512.0 * tile_frac + drift * 0.4
                ca, sa = np.cos(rot), np.sin(rot)
                u = wx * ca - wy * sa
                v = wx * sa + wy * ca
                return sample_periodic(arr, u * w, v * h)
            layers = [(-0.32, 0.0, 0.78), (-0.45, 0.86, 0.62), (-0.70, 1.97, 0.50)]
            out = np.zeros((512, 512, 3), np.float32) + np.array([0.03, 0.04, 0.06], np.float32)
            for frac, rot, strength in layers:
                tex = layer(frac, rot)
                a = tex[..., 3] * strength
                tint = np.array([0.30, 0.33, 0.40], np.float32)  # dim night-cloud tone
                col = tex[..., :3] * tint
                out = out * (1 - a[..., None]) + col * a[..., None]
            Image.fromarray((np.clip(out, 0, 1) ** (1 / 2.2) * 255).astype(np.uint8)).save(
                preview_dir / f"composite_{filename}")


if __name__ == "__main__":
    main()
