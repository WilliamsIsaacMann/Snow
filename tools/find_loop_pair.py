#!/usr/bin/env python3
"""Intelligent loop detection for recorded frame sequences.

Instead of a single binary rule, every candidate (start, end) pair is scored
like recent loop-finding projects do:

- position  - RGB distance of the frames, weighted toward pixels that actually
              change over time (moving regions outvote static background).
- velocity  - distance of the central-difference derivatives, so a seam only
              wins when the motion flows through it, not just the pose.
- shape     - distance of the normalized bright-pixel distribution, which is
              brightness invariant.

Each stream is evaluated over a +/-K window along the seam diagonal (start+k
vs end+k), normalized by the median adjacent-frame step of that stream, then
gated:

- activity  - a loop must contain real motion (>= --min-activity x the median
              frame step) or it loops a frozen picture and shows nothing.
- anchor    - the static background must register across the cut: the blurred
              seam difference may not exceed --anchor-max adjacent-frame steps.

Prior art this adapts: looplab (shihanqu) - multi-stream seam scoring with a
window and gates; bbc/video-loop-finder - brightness-matched endpoints and
flow continuity; loopycut-cli - exhaustive frame-pair analysis. The original
exact-pixel rule (notMatching/matching < 1%) is still available with --exact.

Usage:
    python3 tools/find_loop_pair.py <frames dir>
    python3 tools/find_loop_pair.py <frames dir> --min-loop 1 --max-loop 20
    python3 tools/find_loop_pair.py <frames dir> --exact
"""
import argparse
import glob
import hashlib
import json
import os

import numpy as np
from PIL import Image

GRAY_SIZE = (96, 54)
RGB_SIZE = (48, 27)
SEAM_WINDOW = 5
CACHE_DIR = "/tmp/viewrecorder_loop_cache"


def luma(rgb):
    rgb = rgb.astype(np.int32)
    return (rgb[..., 0] * 299 + rgb[..., 1] * 587 + rgb[..., 2] * 114) // 1000


def load_proxies(files, use_cache=True):
    key = hashlib.sha1(("%s|%d|%d" % (os.path.abspath(files[0]), len(files),
                                     os.path.getmtime(files[0]))).encode()).hexdigest()[:16]
    cache_path = os.path.join(CACHE_DIR, key + ".npz")
    if use_cache and os.path.isfile(cache_path):
        data = np.load(cache_path)
        return data["gray"], data["rgb"]
    gray = np.empty((len(files), GRAY_SIZE[1], GRAY_SIZE[0]), dtype=np.float32)
    rgb = np.empty((len(files), RGB_SIZE[1], RGB_SIZE[0], 3), dtype=np.float32)
    for k, f in enumerate(files):
        full = np.asarray(Image.open(f).convert("RGB"))
        gray[k] = np.asarray(Image.fromarray(luma(full)).resize(GRAY_SIZE, Image.BILINEAR),
                            dtype=np.float32)
        rgb[k] = np.asarray(Image.open(f).convert("RGB").resize(RGB_SIZE, Image.BILINEAR),
                           dtype=np.float32)
    if use_cache:
        os.makedirs(CACHE_DIR, exist_ok=True)
        np.savez(cache_path, gray=gray, rgb=rgb)
    return gray, rgb


def squared_distances(vectors):
    """Full NxN matrix of squared Euclidean distances."""
    norms = (vectors ** 2).sum(axis=1)
    dots = vectors @ vectors.T
    dist = norms[:, None] + norms[None, :] - 2.0 * dots
    np.maximum(dist, 0.0, out=dist)
    return dist


def adjacent_median(dist):
    diagonal = np.diagonal(dist, offset=1)
    return float(np.median(diagonal)) if diagonal.size else 1.0


def banded_window_means(dist, min_len, max_len, window):
    """For each (i, j) in the band: mean of dist along the seam diagonal +/- window."""
    n = dist.shape[0]
    best = {}
    half = window
    for offset in range(min_len, min(max_len, n - 1) + 1):
        diagonal = np.diagonal(dist, offset=offset)  # length n-offset
        if diagonal.size < 2 * half + 1:
            break
        padded = np.concatenate([np.full(half, diagonal[0]), diagonal, np.full(half, diagonal[-1])])
        cumsum = np.concatenate([[0.0], np.cumsum(padded)])
        box = (cumsum[2 * half + 1:] - cumsum[:-(2 * half + 1)]) / (2 * half + 1)
        for k, value in enumerate(box):
            best[(k, k + offset)] = value
    return best


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames_dir")
    parser.add_argument("--min-loop", type=float, default=1.0, help="shortest loop, seconds")
    parser.add_argument("--max-loop", type=float, default=30.0, help="longest loop, seconds")
    parser.add_argument("--fps", type=float, default=20.0)
    parser.add_argument("--min-activity", type=float, default=0.7)
    parser.add_argument("--anchor-max", type=float, default=20.0)
    parser.add_argument("--top", type=int, default=15)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--exact", action="store_true",
                        help="the original binary rule: notMatching/matching < 1%%")
    parser.add_argument("--tolerance", type=float, default=1.0, help="with --exact")
    args = parser.parse_args()

    files = sorted(glob.glob(os.path.join(args.frames_dir, "*.jpg"))
                   + glob.glob(os.path.join(args.frames_dir, "*.png")))
    if not files:
        raise SystemExit("no frames in " + args.frames_dir)
    n = len(files)
    min_len = max(1, int(args.min_loop * args.fps))
    max_len = min(n - 1, int(args.max_loop * args.fps))
    print("%d frames, searching loops of %d..%d frames" % (n, min_len, max_len))

    if args.exact:
        run_exact(files, args)
        return

    gray, rgb = load_proxies(files)
    flat_gray = gray.reshape(n, -1)
    flat_rgb = rgb.reshape(n, -1)

    # Variance weighting: pixels that change over time count more.
    variance = flat_rgb.var(axis=0)
    weights = np.sqrt(variance / (variance.mean() + 1.0e-6) + 1.0e-3)
    position_vectors = flat_rgb * weights

    velocity = np.gradient(flat_gray, axis=0)
    shape = flat_gray - flat_gray.mean(axis=1, keepdims=True)
    shape = np.maximum(shape, 0.0)
    shape /= (shape.sum(axis=1, keepdims=True) + 1.0e-6)

    streams = {
        "position": squared_distances(position_vectors) ** 0.5,
        "velocity": squared_distances(velocity) ** 0.5,
        "shape": squared_distances(shape) ** 0.5,
    }
    normalized = {}
    for name, dist in streams.items():
        base = adjacent_median(dist)
        normalized[name] = dist / (base if base > 1.0e-6 else 1.0)

    seam = {name: banded_window_means(dist, min_len, max_len, SEAM_WINDOW)
            for name, dist in normalized.items()}

    # Activity: internal motion of the loop vs the median frame step.
    adjacent_gray = np.diagonal(normalized["position"], offset=1)
    median_step = float(np.median(adjacent_gray)) if adjacent_gray.size else 1.0
    activity_prefix = np.concatenate([[0.0], np.cumsum(adjacent_gray)])

    # Anchor: blurred background registration across the cut.
    blurred = np.stack([np.asarray(Image.fromarray(g.astype(np.uint8)).resize((24, 14),
                                                                             Image.BILINEAR),
                                  dtype=np.float32) for g in gray])
    blurred = blurred.reshape(n, -1)
    blurred_dist = squared_distances(blurred) ** 0.5
    blurred_step = adjacent_median(blurred_dist)

    scored = []
    for (i, j), pos in seam["position"].items():
        vel = seam["velocity"][(i, j)]
        sha = seam["shape"][(i, j)]
        activity = (activity_prefix[j] - activity_prefix[i]) / max(1, j - i - 1)
        if activity < args.min_activity * median_step:
            continue
        anchor = blurred_dist[i, j] / (blurred_step if blurred_step > 1.0e-6 else 1.0)
        if args.anchor_max > 0 and anchor > args.anchor_max:
            continue
        score = (pos + vel + sha) / 3.0
        scored.append({"start": i + 1, "end": j + 1, "length": j - i,
                       "score": float(score), "position": float(pos), "velocity": float(vel),
                       "shape": float(sha), "activity": float(activity / median_step),
                       "anchor": float(anchor)})

    scored.sort(key=lambda c: c["score"])
    if args.json:
        print(json.dumps(scored[:args.top], indent=2))
        return
    print("%-6s %-6s %-8s %-7s %-7s %-7s %-6s %-8s %s"
          % ("start", "end", "length", "score", "position", "velocity", "shape", "activity", "anchor"))
    for c in scored[:args.top]:
        print("%-6d %-6d %-8d %-7.2f %-7.2f %-7.2f %-7.2f %-6.2f %.2f"
              % (c["start"], c["end"], c["length"], c["score"], c["position"],
                 c["velocity"], c["shape"], c["activity"], c["anchor"]))
    if not scored:
        print("no candidate passed the gates (relax --min-activity or --anchor-max)")


def run_exact(files, args):
    n = len(files)
    first = np.asarray(Image.open(files[0]).convert("RGB"))
    height, width = first.shape[:2]
    rng = np.random.RandomState(1234)
    samples = 2000
    ys, xs = rng.randint(0, height, samples), rng.randint(0, width, samples)
    sampled = np.stack([np.asarray(Image.open(f).convert("RGB"))[ys, xs] for f in files])
    candidates = []
    for i in range(n):
        equal = (sampled[i + 1:] == sampled[i]).all(axis=2).mean(axis=1) * 100.0
        for offset in np.nonzero(equal >= 95.0)[0]:
            candidates.append((i, i + 1 + int(offset)))
    recorded = []
    best = None
    for (i, j) in candidates:
        a = np.asarray(Image.open(files[i]).convert("RGB"))
        b = np.asarray(Image.open(files[j]).convert("RGB"))
        matching_mask = (a == b).all(axis=2)
        matching = int(matching_mask.sum())
        ratio = 100.0 * (matching_mask.size - matching) / max(matching, 1)
        if best is None or ratio < best[0]:
            best = (ratio, i + 1, j + 1)
        if ratio < args.tolerance:
            recorded.append((ratio, i + 1, j + 1))
    if best:
        print("closest pair: frames %d..%d, notMatching/matching = %.2f%%" % (best[1], best[2], best[0]))
    print("recorded pairs below %.1f%%: %d" % (args.tolerance, len(recorded)))
    for (ratio, i, j) in sorted(recorded)[:20]:
        print("  %.3f%%  frames %d..%d (loop %d)" % (ratio, i, j, j - i))


if __name__ == "__main__":
    main()
