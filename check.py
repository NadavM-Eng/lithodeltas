"""Automatic checks on a headless test world. Usage: check.py minX minZ maxX maxZ out_prefix"""
import sys, os, re, math, json
import numpy as np
from collections import Counter
from PIL import Image
sys.path.insert(0, '/home/claude/work/realterrain')
from mca import chunks
X1, Z1, X2, Z2 = map(int, sys.argv[1:5]); OUT = sys.argv[5]
N = X2 - X1 + 1; M = Z2 - Z1 + 1
top = np.full((M, N), -1, np.int32); ty = np.zeros((M, N), np.int16); wet = np.zeros((M, N), bool)
names = []
def nid(v):
    if v not in names: names.append(v)
    return names.index(v)
def unpack(l, b, n):
    per = 64 // b; m = (1 << b) - 1
    return [((l[i // per] & 0xFFFFFFFFFFFFFFFF) >> ((i % per) * b)) & m for i in range(n)]
R = 'world/dimensions/minecraft/overworld/region/'
for f in os.listdir(R):
    for c in chunks(R + f):
        cx, cz = c['xPos'] * 16, c['zPos'] * 16
        if cx + 16 <= X1 or cx > X2 or cz + 16 <= Z1 or cz > Z2 or c.get('Status') != 'minecraft:full': continue
        miny = c['yPos'] * 16; secs = {s['Y']: s for s in c['sections']}
        hb = math.ceil(math.log2(len(secs) * 16 + 1))
        of = unpack(c['Heightmaps']['OCEAN_FLOOR'], hb, 256); ws = unpack(c['Heightmaps']['WORLD_SURFACE'], hb, 256)
        cache = {}
        for i in range(256):
            lx, lz = i % 16, i // 16; X, Z = cx + lx - X1, cz + lz - Z1
            if not (0 <= X < N and 0 <= Z < M): continue
            fy = of[i] + miny - 1; sy = fy >> 4; s = secs.get(sy)
            if not s: continue
            if sy not in cache:
                bs = s['block_states']; pal = bs['palette']
                cache[sy] = (pal, unpack(bs['data'], max(4, math.ceil(math.log2(len(pal)))), 4096) if 'data' in bs else [0] * 4096)
            pal, idx = cache[sy]
            top[Z, X] = nid(pal[idx[(fy & 15) * 256 + lz * 16 + lx]]['Name']); ty[Z, X] = fy
            wet[Z, X] = ws[i] + miny - 1 > fy
report = []
def check(name, ok, detail):
    report.append(('PASS' if ok else 'FAIL') + f'  {name}: {detail}')
# 1. log errors
log = open('run.log', errors='replace').read()
errs = [l for l in log.splitlines() if re.search(r'ERROR|Exception', l) and not re.search(r'yggdrasil|minecraftservices|core count|starlight|UnknownHost|publickeys', l)]
lith = [l for l in log.splitlines() if 'lithodeltas' in l and ('Exception' in l or 'ERROR' in l or 'failed' in l)]
check('no errors in log', not errs, f'{len(errs)} error lines' + ('' if not errs else ' e.g. ' + errs[0][:160]))
check('no lithodeltas failures', not lith, f'{len(lith)} lines')
# 2. coverage
cov = (top >= 0).mean(); check('area generated', cov > 0.99, f'{cov:.1%} of columns')
# 3. chunk-border stripes: one-block-wide sand lines on x%16==0 or z%16==0
sand = names.index('minecraft:sand') if 'minecraft:sand' in names else -99
s1 = (top[:, 1:-1] == sand) & (top[:, :-2] != sand) & (top[:, 2:] != sand) & (top[:, :-2] >= 0) & (top[:, 2:] >= 0) & ~wet[:, 1:-1]
xs = np.nonzero(s1)[1] + 1 + X1
border = int(np.sum(xs % 16 == 0)); check('no sand stripes on chunk borders', border < 20, f'{border} single-block sand columns on x%16==0 (of {len(xs)} single-block sand)')
# 4. block mix
cnt = Counter(top[top >= 0].ravel().tolist())
mix = {names[k]: v for k, v in cnt.most_common(12)}
report.append('INFO  top blocks: ' + ', '.join(f'{k.split(":")[1]} {v}' for k, v in mix.items()))
# 5. slope roughness on dry land: share of neighbours with > 1 block height jump
dry = ~wet & (top >= 0)
dz = np.abs(np.diff(ty.astype(int), axis=0)); jump = (dz > 1) & dry[1:] & dry[:-1]
report.append(f'INFO  dry land >1-block steps between neighbours: {jump.mean():.2%}')
# 6. isolated one-block bumps on dry land (all 4 neighbours exactly 1 lower)
ground = np.isin(top, [i for i, n in enumerate(names) if not any(k in n for k in ('leaves', 'log', 'wood', 'cactus', 'bamboo', 'mushroom_block'))])
t = ty.astype(int); c = t[1:-1, 1:-1]; d = (dry & ground)[1:-1, 1:-1]
g = ground
bump = d & (t[:-2, 1:-1] == c - 1) & (t[2:, 1:-1] == c - 1) & (t[1:-1, :-2] == c - 1) & (t[1:-1, 2:] == c - 1) & g[:-2, 1:-1] & g[2:, 1:-1] & g[1:-1, :-2] & g[1:-1, 2:]
check('few isolated 1-block bumps', bump.sum() < 200, f'{int(bump.sum())} bumps')
# 7. sharp walls: dry neighbours more than 3 blocks apart
wall = (np.abs(np.diff(t, axis=1)) > 3) & (dry & ground)[:, 1:] & (dry & ground)[:, :-1]
report.append(f'INFO  dry steps >3 blocks between neighbours: {int(wall.sum())}')
open(OUT + '_report.txt', 'w').write('\n'.join(report) + '\n')
print('\n'.join(report))
# map
col = {'grass_block': (95, 150, 60), 'sand': (235, 225, 165), 'coarse_dirt': (120, 85, 55), 'packed_mud': (190, 135, 105), 'mud': (60, 50, 50),
       'gravel': (140, 140, 140), 'clay': (160, 170, 200), 'moss_block': (40, 110, 40), 'dirt': (130, 95, 60), 'sandstone': (215, 200, 140)}
img = np.zeros((M, N, 3), np.uint8)
for i, n in enumerate(names):
    k = n.split(':')[1]; img[top == i] = col.get(k, (20, 70, 20) if ('leaves' in k or 'log' in k) else (255, 0, 255))
img[wet] = (img[wet] * 0.45 + np.array([20, 40, 120]) * 0.55).astype(np.uint8)
Image.fromarray(img).resize((N * 2, M * 2), Image.NEAREST).save(OUT + '_map.png')
h = np.clip((ty.astype(int) - 40) * 4, 0, 255).astype(np.uint8)
hi = np.stack([h, h, h], -1); hi[wet] = (hi[wet] * 0.5 + np.array([0, 40, 120]) * 0.5).astype(np.uint8)
Image.fromarray(hi).resize((N * 2, M * 2), Image.NEAREST).save(OUT + '_height.png')
