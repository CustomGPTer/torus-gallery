# SPDX-License-Identifier: GPL-3.0-only
# Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
# Forks must keep the torusapps.com credit. See NOTICE.
# Builds Torus Gallery's offline map files from two open data sets:
#   world-atlas (Natural Earth outlines, public domain)  ->  land_110.bin, land_50.bin, land_10.bin
#   all-the-cities (GeoNames towns, CC BY 4.0)           ->  towns.bin
# Usage: build.py <world-atlas package dir> <all-the-cities package dir> <output dir>
import json, struct, sys, os

wa, atc, out = sys.argv[1], sys.argv[2], sys.argv[3]

def varint(n):
    b = bytearray()
    while True:
        c = n & 0x7F
        n >>= 7
        if n:
            b.append(c | 0x80)
        else:
            b.append(c)
            return bytes(b)

def zig(n):
    return varint((n << 1) ^ (n >> 63))

def rings_of(path):
    t = json.load(open(path))
    sx, sy = t['transform']['scale']
    tx, ty = t['transform']['translate']
    arcs = []
    for a in t['arcs']:
        x = y = 0
        pts = []
        for dx, dy in a:
            x += dx; y += dy
            pts.append((x * sx + tx, y * sy + ty))
        arcs.append(pts)
    def ring(idx):
        pts = []
        for i in idx:
            a = arcs[i] if i >= 0 else arcs[~i][::-1]
            pts.extend(a if not pts else a[1:])
        return pts
    out = []
    for g in t['objects']['countries']['geometries']:
        polys = [g['arcs']] if g['type'] == 'Polygon' else g['arcs'] if g['type'] == 'MultiPolygon' else []
        for poly in polys:
            for r in poly:
                out.append(ring(r))
    return out

def write_land(src, dest, step):
    rings = rings_of(src)
    buf = bytearray()
    kept = 0
    pts_total = 0
    for r in rings:
        q = []
        for lon, lat in r:
            p = (round(lon * 10000), round(max(-85.0, min(85.0, lat)) * 10000))
            if not q or p != q[-1]:
                q.append(p)
        if len(q) < 4:
            continue
        kept += 1
        pts_total += len(q)
        minx = min(p[0] for p in q); maxx = max(p[0] for p in q)
        miny = min(p[1] for p in q); maxy = max(p[1] for p in q)
        buf += varint(len(q)) + zig(minx) + zig(miny) + zig(maxx) + zig(maxy)
        px = py = 0
        for x, y in q:
            buf += zig(x - px) + zig(y - py)
            px, py = x, y
    with open(dest, 'wb') as f:
        f.write(b'LBM1' + struct.pack('>I', kept) + bytes(buf))
    print(os.path.basename(dest), kept, 'rings', pts_total, 'points', os.path.getsize(dest), 'bytes')

write_land(os.path.join(wa, 'countries-110m.json'), os.path.join(out, 'land_110.bin'), 1)
write_land(os.path.join(wa, 'countries-50m.json'), os.path.join(out, 'land_50.bin'), 1)
write_land(os.path.join(wa, 'countries-10m.json'), os.path.join(out, 'land_10.bin'), 1)

# ---- towns ----
data = open(os.path.join(atc, 'cities.pbf'), 'rb').read()
pos = 0
def rv():
    global pos
    n = 0; s = 0
    while True:
        b = data[pos]; pos += 1
        n |= (b & 0x7F) << s
        if not b & 0x80:
            return n
        s += 7
def rsv():
    n = rv()
    return (n >> 1) ^ -(n & 1)
towns = []
last_lon = last_lat = 0
while pos < len(data):
    end = rv(); end += pos
    c = {'name': '', 'country': '', 'pop': 0, 'code': ''}
    while pos < end:
        key = rv(); tag = key >> 3; wt = key & 7
        if tag in (2, 3, 4, 5, 6, 7, 8):
            n = rv(); s = data[pos:pos + n].decode('utf-8', 'replace'); pos += n
            if tag == 2: c['name'] = s
            elif tag == 3: c['country'] = s
            elif tag == 7: c['code'] = s
        elif tag == 1: rsv()
        elif tag == 9: c['pop'] = rv()
        elif tag == 10: last_lon += rsv(); c['lon'] = last_lon / 1e5
        elif tag == 11: last_lat += rsv(); c['lat'] = last_lat / 1e5
        elif wt == 0: rv()
        elif wt == 2: n = rv(); pos += n
        else: raise SystemExit('unexpected field %d/%d' % (tag, wt))
    if c['name'] and 'lat' in c and 'lon' in c and len(c['country']) == 2:
        towns.append(c)
print('towns read', len(towns))
# Everywhere: towns of 15,000 people and up. Britain and Ireland: every place of 1,000 and up.
keep = [c for c in towns if c['pop'] >= 15000 or (c['country'] in ('GB', 'IE', 'IM', 'JE', 'GG') and c['pop'] >= 1000)]
# Sections of a bigger city (London boroughs and the like) would crowd out the city's own name.
keep = [c for c in keep if not c['code'].startswith('PPLX')]
keep.sort(key=lambda c: -c['pop'])
buf = bytearray()
for c in keep:
    name = c['name'].encode('utf-8')[:255]
    buf += zig(round(c['lat'] * 10000)) + zig(round(c['lon'] * 10000)) + varint(c['pop']) + c['country'].encode('ascii') + bytes([len(name)]) + name
with open(os.path.join(out, 'towns.bin'), 'wb') as f:
    f.write(b'LBT1' + struct.pack('>I', len(keep)) + bytes(buf))
print('towns.bin', len(keep), 'towns', os.path.getsize(os.path.join(out, 'towns.bin')), 'bytes')
for n in ('Rochdale', 'Salford', 'Manchester', 'Macclesfield', 'London'):
    print(n, [(c['country'], c['pop'], c['lat'], c['lon'], c['code']) for c in keep if c['name'] == n][:2])
print('GB', sum(1 for c in keep if c['country'] == 'GB'))
