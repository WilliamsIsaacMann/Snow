#!/usr/bin/env python3
"""Build a seamless menu loop for Snow from ViewRecorder frames.

Takes a recorded frame sequence, picks a segment, crossfades its tail into its
head so the loop has no visible seam, and writes the frames + menu.json into a
Snow variant's resources.

Usage:
    python3 tools/build_menu_loop.py <frames dir> --start 214 --length 105 \
        --crossfade 12 --fps 20 --quality 85

Frame numbers are 1-based file numbers (frame_0001 = first recorded frame).
"""
import argparse
import glob
import json
import os

from PIL import Image


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames_dir")
    parser.add_argument("--start", type=int, required=True, help="first frame, 1-based")
    parser.add_argument("--length", type=int, required=True, help="segment length in frames")
    parser.add_argument("--mode", choices=("match", "pingpong"), default="match",
                        help="match: crossfade a matched pair; pingpong: play forward then backward (always seamless)")
    parser.add_argument("--crossfade", type=int, default=12)
    parser.add_argument("--fps", type=int, default=20)
    parser.add_argument("--quality", type=int, default=85)
    parser.add_argument("--variant", default="1.20.1-forge")
    args = parser.parse_args()

    if args.crossfade >= args.length:
        raise SystemExit("crossfade must be shorter than the segment")

    files = sorted(glob.glob(os.path.join(args.frames_dir, "*.jpg")))
    end = args.start - 1 + args.length
    if end > len(files):
        raise SystemExit(f"only {len(files)} frames available, need up to {end}")

    segment = [Image.open(f).convert("RGB") for f in files[args.start - 1:end]]
    width, height = segment[0].size
    if args.mode == "pingpong":
        segment = segment + segment[-2:0:-1]
        loop_length = len(segment)
        fade_start = loop_length
    else:
        loop_length = args.length - args.crossfade
        fade_start = loop_length - args.crossfade

    resources = os.path.join(args.variant, "src", "main", "resources")
    out_dir = os.path.join(resources, "assets", "snow", "textures", "gui", "menu")
    os.makedirs(out_dir, exist_ok=True)
    for old in glob.glob(os.path.join(out_dir, "frame_*.jpg")):
        os.remove(old)

    for k in range(loop_length):
        if k < fade_start:
            image = segment[k]
        else:
            t = (k - fade_start) / float(args.crossfade)
            image = Image.blend(segment[k], segment[k + args.crossfade], t)
        image.save(os.path.join(out_dir, "frame_%04d.jpg" % k), quality=args.quality)

    manifest = {
        "fps": args.fps,
        "frameCount": loop_length,
        "width": width,
        "height": height,
        "prefix": "textures/gui/menu/frame_",
        "digits": 4,
        "extension": ".jpg",
    }
    manifest_path = os.path.join(resources, "assets", "snow", "menu.json")
    with open(manifest_path, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")

    total = sum(os.path.getsize(p) for p in glob.glob(os.path.join(out_dir, "frame_*.jpg")))
    print(f"loop: {loop_length} frames ({loop_length / args.fps:.2f} s) at {width}x{height}")
    print(f"size: {total / 1e6:.1f} MB")
    print(f"manifest: {manifest_path}")


if __name__ == "__main__":
    main()
