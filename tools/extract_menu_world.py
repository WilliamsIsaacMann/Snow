#!/usr/bin/env python3
"""Extract a menu terrain map from a 1.12.2 Anvil world into Snow resources.

Reads the region files directly (pre-flattening format: numeric block ids in
"Sections" -> Blocks/Data/Add), keeps the topmost non-air block per column in a
square window, tints snow-covered columns slightly with the block underneath so
the terrain keeps its shape, and writes assets/snow/menu-world.json (height +
color per column).

Usage:
    python3 tools/extract_menu_world.py "<world dir>" --center-x 208 --center-z 223 \
        --size 128 --variant 1.20.1-forge
"""
import argparse
import gzip
import json
import os
import struct
import zlib

# 1.12.2 block id -> approximate map colour. Unknown ids fall back to grey.
BLOCK_COLORS = {
    1: (125, 125, 125), 2: (95, 159, 53), 3: (134, 96, 67), 4: (122, 122, 122),
    5: (157, 128, 79), 7: (45, 45, 45), 8: (64, 100, 225), 9: (64, 100, 225),
    12: (219, 211, 160), 13: (136, 126, 126), 17: (102, 81, 50), 18: (60, 120, 35),
    20: (200, 220, 230), 24: (216, 203, 155), 31: (110, 160, 70), 35: (235, 235, 235),
    44: (150, 150, 150), 45: (150, 90, 80), 50: (130, 120, 90), 54: (120, 90, 50),
    78: (249, 254, 254), 79: (160, 180, 255), 80: (249, 254, 254), 81: (90, 140, 60),
    82: (160, 166, 179), 83: (130, 170, 90), 87: (110, 55, 55), 89: (200, 170, 80),
    98: (110, 110, 110), 106: (50, 100, 30), 159: (160, 110, 90), 161: (45, 100, 30),
    162: (90, 70, 45), 168: (90, 140, 120), 169: (180, 220, 200), 172: (150, 95, 75),
    174: (170, 190, 230), 175: (100, 140, 60), 179: (180, 100, 60),
}

SNOW_COVER_IDS = {78, 80}  # snow_layer, snow block
SNOW_COLOR = (249, 254, 254)
SNOW_TINT = 0.22


def read_nbt(data, pos=0):
    def payload(tag, pos):
        if tag == 1:
            return struct.unpack('>b', data[pos:pos + 1])[0], pos + 1
        if tag == 2:
            return struct.unpack('>h', data[pos:pos + 2])[0], pos + 2
        if tag == 3:
            return struct.unpack('>i', data[pos:pos + 4])[0], pos + 4
        if tag == 4:
            return struct.unpack('>q', data[pos:pos + 8])[0], pos + 8
        if tag == 5:
            return struct.unpack('>f', data[pos:pos + 4])[0], pos + 4
        if tag == 6:
            return struct.unpack('>d', data[pos:pos + 8])[0], pos + 8
        if tag == 7:
            n = struct.unpack('>i', data[pos:pos + 4])[0]
            return data[pos + 4:pos + 4 + n], pos + 4 + n
        if tag == 8:
            n = struct.unpack('>h', data[pos:pos + 2])[0]
            return data[pos + 2:pos + 2 + n].decode('utf-8'), pos + 2 + n
        if tag == 9:
            element = data[pos]
            n = struct.unpack('>i', data[pos + 1:pos + 5])[0]
            pos += 5
            out = []
            for _ in range(n):
                value, pos = payload(element, pos)
                out.append(value)
            return out, pos
        if tag == 10:
            out = {}
            while True:
                t = data[pos]
                pos += 1
                if t == 0:
                    return out, pos
                name_length = struct.unpack('>h', data[pos:pos + 2])[0]
                pos += 2
                name = data[pos:pos + name_length].decode('utf-8')
                pos += name_length
                value, pos = payload(t, pos)
                out[name] = value
        if tag == 11:
            n = struct.unpack('>i', data[pos:pos + 4])[0]
            pos += 4
            return list(struct.unpack('>%di' % n, data[pos:pos + 4 * n])), pos + 4 * n
        if tag == 12:
            n = struct.unpack('>i', data[pos:pos + 4])[0]
            pos += 4
            return list(struct.unpack('>%dq' % n, data[pos:pos + 8 * n])), pos + 8 * n
        raise ValueError('unsupported NBT tag %d' % tag)

    tag = data[pos]
    pos += 1
    name_length = struct.unpack('>h', data[pos:pos + 2])[0]
    pos += 2 + name_length
    value, pos = payload(tag, pos)
    return value


def nibble(array, index):
    value = array[index >> 1] & 0xFF
    return (value >> 4) if index & 1 else (value & 0x0F)


def iter_chunks(region_directory, region_filter=None):
    for region_name in sorted(os.listdir(region_directory)):
        if not region_name.endswith('.mca'):
            continue
        if region_filter is not None and not region_filter(region_name):
            continue
        data = open(os.path.join(region_directory, region_name), 'rb').read()
        for slot in range(1024):
            entry = struct.unpack('>i', data[slot * 4:slot * 4 + 4])[0]
            offset, count = entry >> 8, entry & 0xFF
            if not offset or not count:
                continue
            raw = data[offset * 4096:(offset + count) * 4096]
            length = struct.unpack('>I', raw[:4])[0]
            compression = raw[4]
            payload = raw[5:4 + length]
            if compression == 2:
                chunk = read_nbt(zlib.decompress(payload))
            elif compression == 1:
                chunk = read_nbt(gzip.decompress(payload))
            else:
                continue
            yield chunk['Level']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('world_dir')
    parser.add_argument('--center-x', type=int, default=None)
    parser.add_argument('--center-z', type=int, default=None)
    parser.add_argument('--size', type=int, default=128, help='window width/depth in blocks')
    parser.add_argument('--variant', default='1.20.1-forge')
    args = parser.parse_args()

    with gzip.open(os.path.join(args.world_dir, 'level.dat')) as f:
        level_data = read_nbt(f.read())['Data']
    player = level_data.get('Player', {})
    position = player.get('Pos', [0.0, 0.0, 0.0])
    rotation = player.get('Rotation', [0.0, 0.0])
    center_x = int(position[0]) if args.center_x is None else args.center_x
    center_z = int(position[2]) if args.center_z is None else args.center_z
    print('player at %.1f, %.1f, %.1f  yaw %.1f pitch %.1f  dayTime %s raining %s'
          % (position[0], position[1], position[2], rotation[0], rotation[1],
             level_data.get('DayTime'), level_data.get('raining')))

    half = args.size // 2
    min_x, max_x = center_x - half, center_x + half
    min_z, max_z = center_z - half, center_z + half

    def region_filter(region_name):
        _, rx, rz = region_name[:-4].split('.')
        rx, rz = int(rx), int(rz)
        return (rx * 512 <= max_x and (rx + 1) * 512 >= min_x
                and rz * 512 <= max_z and (rz + 1) * 512 >= min_z)

    top = {}    # (x, z) -> (y, block id)
    under = {}  # (x, z) -> (y, block id) of the highest non-snow-cover block
    for level in iter_chunks(os.path.join(args.world_dir, 'region'), region_filter):
        for section in level.get('Sections', []):
            blocks = section.get('Blocks')
            if blocks is None:
                continue
            section_y = section['Y']
            add = section.get('Add') or [0] * 2048
            for index in range(4096):
                block_id = (blocks[index] & 0xFF) | (nibble(add, index) << 8)
                if block_id == 0:
                    continue
                x = (level['xPos'] << 4) + (index & 0x0F)
                z = (level['zPos'] << 4) + ((index >> 4) & 0x0F)
                y = (section_y << 4) + (index >> 8)
                if not (min_x <= x < max_x and min_z <= z < max_z):
                    continue
                key = (x, z)
                if key not in top or y > top[key][0]:
                    top[key] = (y, block_id)
                if block_id not in SNOW_COVER_IDS and (key not in under or y > under[key][0]):
                    under[key] = (y, block_id)

    if not top:
        raise SystemExit('no blocks found in the window - wrong center or world?')

    min_height = min(v[0] for v in top.values())
    max_height = max(v[0] for v in top.values())
    print('window %dx%d, columns %d, height %d..%d'
          % (args.size, args.size, len(top), min_height, max_height))

    columns = []
    for z in range(min_z, max_z):
        row = []
        for x in range(min_x, max_x):
            entry = top.get((x, z))
            if entry is None:
                row.append(None)
                continue
            y, block_id = entry
            color = BLOCK_COLORS.get(block_id, (128, 128, 128))
            if block_id in SNOW_COVER_IDS:
                beneath = under.get((x, z))
                tint = BLOCK_COLORS.get(beneath[1], (128, 128, 128)) if beneath else color
                color = (int(SNOW_COLOR[0] * (1 - SNOW_TINT) + tint[0] * SNOW_TINT),
                         int(SNOW_COLOR[1] * (1 - SNOW_TINT) + tint[1] * SNOW_TINT),
                         int(SNOW_COLOR[2] * (1 - SNOW_TINT) + tint[2] * SNOW_TINT))
            row.append([y - min_height, color[0], color[1], color[2]])
        columns.append(row)

    document = {
        'originX': min_x,
        'originZ': min_z,
        'size': args.size,
        'minHeight': min_height,
        'maxHeight': max_height,
        'playerY': position[1],
        'yaw': rotation[0],
        'pitch': rotation[1],
        'dayTime': level_data.get('DayTime', 0),
        'raining': bool(level_data.get('raining', 0)),
        'columns': columns,
    }
    output = os.path.join(args.variant, 'src', 'main', 'resources', 'assets', 'snow',
                          'menu-world.json')
    os.makedirs(os.path.dirname(output), exist_ok=True)
    with open(output, 'w', encoding='utf-8') as handle:
        json.dump(document, handle, separators=(',', ':'))
    print('wrote %s (%.1f KB)' % (output, os.path.getsize(output) / 1024.0))


if __name__ == '__main__':
    main()
