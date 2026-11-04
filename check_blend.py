"""Blend checks against the planned raster. Usage: check_blend.py raster.bin out_prefix"""
import sys, numpy as np, struct
from PIL import Image
RB, PREFIX = sys.argv[1], sys.argv[2]
BOX = sys.argv[3:7] if len(sys.argv) > 6 else ['-2700', '2950', '-2000', '3600']
sys.argv = ['x'] + BOX + ['x']
exec(open('check.py').read().split("report = []")[0])
b = open(RB, 'rb').read(); n = struct.unpack('>i', b[:4])[0]
a = np.frombuffer(b[4:], dtype=np.dtype([('s', 'i1'), ('w', '>f4'), ('t', '>f4'), ('v', 'i1'), ('g', '>f4')])).reshape(n, n)[:M, :N]
ground = np.isin(top, [i for i, nm in enumerate(names) if not any(k in nm for k in ('leaves', 'log', 'wood', 'cactus'))])
t = ty.astype(int)
ring = ((a['w'] > 0.02) & (a['w'] < 0.98)) | ((a['g'] > 0.01) & (a['w'] < 0.98))
ok = ground & np.roll(ground, 1, 0) & np.roll(ground, 1, 1)
dz = np.abs(t - np.roll(t, 1, 0)); dx = np.abs(t - np.roll(t, 1, 1))
step = np.maximum(dz, dx); step[~ok] = 0
out = []
for lim in (2, 3, 4):
    out.append(f'fade zone: neighbour steps > {lim} blocks: {int((step[ring] > lim).sum())} of {int(ring.sum())} columns')
# long walls: runs of >=6 consecutive columns along x or z with a step > 2
wall = (step > 2) & ring
runs = 0
for arr in (wall, wall.T):
    for row in arr:
        r = 0
        for v in row:
            r = r + 1 if v else 0
            if r == 6: runs += 1
out.append(f'fade zone: straight wall runs (>=6 columns with steps >2): {runs}')
tall = (step >= 8) & ~wet & (a['g'] > 0.01)
out.append(f'valley zone: tall walls (>= 8-block steps): {int(tall.sum())}')
print('\n'.join(out)); open(PREFIX + '_blend.txt', 'w').write('\n'.join(out) + '\n')
h = np.clip((t - 30) * 3, 0, 255).astype(np.uint8)
img = np.stack([h, h, h], -1); img[wet] = (img[wet] * 0.5 + np.array([0, 40, 120]) * 0.5).astype(np.uint8)
img[ring & (step > 2)] = (255, 0, 0)
for name, (x, z) in {'river_bend': (-2150, 3330), 'delta_start': (-2256, 3291), 'coast_east': (-2440, 3338), 'coast_north': (-2347, 3120)}.items():
    cx, cz = x - X1, z - Z1
    crop = img[max(0, cz - 90):cz + 90, max(0, cx - 120):cx + 120]
    Image.fromarray(crop).resize((crop.shape[1] * 3, crop.shape[0] * 3), Image.NEAREST).save(f'{PREFIX}_{name}.png')
