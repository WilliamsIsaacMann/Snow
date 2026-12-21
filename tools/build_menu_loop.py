#!/usr/bin/env python3
"""Build a menu loop for Snow from ViewRecorder frames.

Modes:
    raw       copy the segment bytes unchanged (no re-encode, no blend)
    match     crossfade a matched pair so the seam is smoothed
    pingpong  play the segment forward then backward (seamless by construction)

Usage:
    python3 tools/build_menu_loop.py <frames dir> --mode raw --start 22 --length 50
    python3 tools/build_menu_loop.py <frames dir> --mode pingpong --start 20 --length 60
    python3 tools/build_menu_loop.py <frames dir> --start 214 --length 105 --crossfade 12

Frame numbers are 1-based file numbers (frame_0001 = first recorded frame).
"""
import argparse
import glob
import json
import os
import shutil

from PIL import Image


def write_manifest(resources, fps, frame_count, width, height):
    manifest = {
        "fps": fps,
        "frameCount": frame_count,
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
    return manifest_path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frames_dir")
    parser.add_argument("--start", type=int, required=True, help="first frame, 1-based")
    parser.add_argument("--length", type=int, required=True, help="segment length in frames")
    parser.add_argument("--mode", choices=("match", "pingpong", "raw"), default="match")
    parser.add_argument("--crossfade", type=int, default=12)
    parser.add_argument("--fps", type=int, default=20)
    parser.add_argument("--quality", type=int, default=85)
    parser.add_argument("--variant", default="1.20.1-forge")
    args = parser.parse_args()

    if args.mode == "match" and args.crossfade >= args.length:
        raise SystemExit("crossfade must be shorter than the segment")

    files = sorted(glob.glob(os.path.join(args.frames_dir, "*.jpg")))
    end = args.start - 1 + args.length
    if end > len(files):
        raise SystemExit(f"only {len(files)} frames available, need up to {end}")

    resources = os.path.join(args.variant, "src", "main", "resources")
    out_dir = os.path.join(resources, "assets", "snow", "textures", "gui", "menu")
    os.makedirs(out_dir, exist_ok=True)
    for old in glob.glob(os.path.join(out_dir, "frame_*.jpg")):
        os.remove(old)

    segment_files = files[args.start - 1:end]

    if args.mode == "raw":
        for k, source in enumerate(segment_files):
            shutil.copyfile(source, os.path.join(out_dir, "frame_%04d.jpg" % k))
        width, height = Image.open(segment_files[0]).size
        loop_length = len(segment_files)
    else:
        segment = [Image.open(f).convert("RGB") for f in segment_files]
        width, height = segment[0].size
        if args.mode == "pingpong":
            segment = segment + segment[-2:0:-1]
            loop_length = len(segment)
            fade_start = loop_length
        else:
            loop_length = args.length - args.crossfade
            fade_start = loop_length - args.crossfade
        for k in range(loop_length):
            if k < fade_start:
                image = segment[k]
            else:
                t = (k - fade_start) / float(args.crossfade)
                image = Image.blend(segment[k], segment[k + args.crossfade], t)
            image.save(os.path.join(out_dir, "frame_%04d.jpg" % k), quality=args.quality)

    manifest_path = write_manifest(resources, args.fps, loop_length, width, height)
    total = sum(os.path.getsize(p) for p in glob.glob(os.path.join(out_dir, "frame_*.jpg")))
    print("loop: %d frames (%.2f s) at %dx%d [mode %s]"
          % (loop_length, loop_length / float(args.fps), width, height, args.mode))
    print("size: %.1f MB" % (total / 1e6))
    print("manifest: %s" % manifest_path)


if __name__ == "__main__":
    main()
