import sys, os
sys.path.insert(0, '/home/claude/work/realterrain')
from mca import chunks
d, x1, z1, x2, z2 = sys.argv[1], *map(int, sys.argv[2:6])
need = set((cx, cz) for cx in range(x1 >> 4, (x2 >> 4) + 1) for cz in range(z1 >> 4, (z2 >> 4) + 1))
done = 0
for f in os.listdir(d):
    try:
        for c in chunks(os.path.join(d, f)):
            if (c['xPos'], c['zPos']) in need and c.get('Status') == 'minecraft:full':
                done += 1
    except Exception:
        pass
print(done, len(need))
