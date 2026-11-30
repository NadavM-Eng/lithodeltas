# How the mod makes a delta

Written for 0.10.0. World generation has had small fixes since then (see [CHANGELOG](../CHANGELOG.md)); if this page and the code disagree, trust the code.

Plain-language description of the whole process, in the order the game runs it. Setting names in
`code font` are in `config/lithodeltas/world.properties` (or `delta-lab.properties` where noted), so
every number can be changed without touching the code.

## 1. When a world starts

1. **Bigger rivers.** Lithosphere carves a river wherever its "rivers" noise is close to zero. The mod
   divides that noise by `rivers.size_multiplier` (2), so the band near zero, and with it every river,
   becomes twice as wide. The river paths stay the same.
2. **A hook for valleys.** The mod puts a small filter on the same rivers noise. Near a delta it pulls
   the noise toward "river valley" values, so Lithosphere itself lowers the land there and switches off
   its coastal cliffs. This is how the delta joins the land without walls (see step 5).
3. **A hook for heights.** The mod wraps the game's terrain-height function so it can ask "is there a
   delta here?" for every column.

Nothing is computed yet: deltas are only worked out when land near them is first generated.

## 2. Finding river mouths

The world is cut into 512 x 512 regions. The first time land near a region is needed, the mod
searches it. It reads only Lithosphere's noise, so no chunks are generated for this, and the result is
saved in `config/lithodeltas/cache` so a region is searched once per seed and settings.

"Ground" below always means the real top block from Lithosphere's terrain function at that x, z: the
mod scans the column from y 140 down (6 blocks at a time, then block by block). Nothing is generated.

1. **Quick skip.** Continents is read every 32 blocks over the region. If every reading is clearly on
   the land side, or clearly on the sea side, of the coast value (`-0.19`, give or take 0.05), the
   region has no coast and is skipped.
2. **Possible mouths.** Every 4 blocks the mod reads the rivers noise and the continents noise. Where
   the rivers noise changes sign inside a 4 x 4 cell, that cell holds a river centre line. Continents
   above `-0.19` is land, below is sea. A river cell on land touching a river cell at sea is a
   possible mouth. Possible mouths within 48 blocks of each other are grouped into one.
3. **Follow the river.** From each group the mod steps along the river's centre line (where the rivers
   noise is exactly 0) every 4 blocks: 900 blocks upstream and 96 blocks out to sea.
4. **Noise coast.** Walking from the sea end, the first centre-line point where continents goes back
   above `-0.19`.
5. **Exact mouth.** Within 48 blocks of the noise coast the mod checks the ground on both banks, 4
   blocks beyond the river's edge. The mouth is the middle of where each bank becomes dry land (top
   block at y 62 or higher).

## 2b. Checks: where and how each one is measured

| Check | Where it is measured | How it is decided |
| --- | --- | --- |
| Width 5 to 60 blocks | Every centre-line point 16 to 96 blocks upstream of the mouth | The rivers noise rises from 0 on the centre line to 0.033 at the river's edge. Width at a point = 2 x 0.033 / (how much the noise changes per block there). The average over those points is the river width (`mouths.min_river_width`, `mouths.max_river_width`). |
| Real river channel | On the centre line, 40, 80 and 120 blocks upstream | The ground must be under water (top block below y 62) at all three. Otherwise the noise says "river" but no channel was carved. |
| Water stays narrow (not a bay) | Lines across the river, 40, 80, 120 and 160 blocks upstream | From the centre line the mod walks sideways every 4 blocks until it reaches dry land, on both sides, and adds the two. If that water is wider than 3 x the river width on 2 or more of the 4 lines, the mouth sits in a bay, lagoon or strait. The mouth then moves upstream, testing every 16 blocks up to 800, to the first point where the water there is narrow and these 4 lines pass again. If none passes, there is no river, only sea: no delta. |
| Enters the sea head-on | Directions taken at the mouth | River direction: from the centre-line point 96 blocks upstream to the mouth. Sea direction: where continents falls fastest, from four readings 24 blocks east, west, north and south of the mouth. The cosine of the angle between them must be at least 0.4 (about 66 degrees or less). For a mouth moved into a bay the river simply continues into the bay, so this passes. |
| Stays on land upstream | Every centre-line point 4 to 60 blocks upstream | Continents must stay above `-0.19`, so the river does not dip back into the sea right behind the mouth (skipped for bay mouths). |
| Not counted twice | Against mouths already found in the region | The mouth's noise coast must lie inside this region, and not repeat a mouth already found. |
| Land biome to inherit | 200 blocks upstream, on both banks, at river half width + 24, then + 64, then + 128 blocks | The higher bank is tried first. Biomes are read at y 64. The first one that is not a beach, ocean or river (`#lithodeltas:delta/not_inherited`) is the delta's biome. If none is found there, the same is tried every 100 blocks further upstream, up to 800. None at all: no delta. A biome in `#lithodeltas:delta/no_delta` (glacial basin): no delta. |

A mouth must pass every check. One that fails gets no delta: no delta is better than a delta in the
wrong place.

## 3. Planning one delta

When land within reach of a mouth is first generated, its delta is planned once and kept in memory
(at most `world.max_planned_deltas`, about 5 MB each).

1. **The lab shape.** The same generator as the Delta Lab draws a flat 2D delta: the main channel,
   branches that split and merge, sea outlets, islands, marsh, ponds, sand shores, and where trees,
   bushes, reeds, flowers and lily pads go. Its random seed comes from the world seed and the mouth's
   position, so the same seed always gives the same delta.
2. **Sized to the river.** The size grows with the river width (reference 20 blocks, limited between
   0.7x and 1.4x). The main channel starts exactly at the river's width and narrows to half inside the
   delta. The first split starts 4 to 8 river widths before the coast.

## 4. Laying the delta onto the world

1. **Bent along the river.** The flat shape is laid along the river's smoothed centre line, so the
   delta's inland part follows the river's curves; beyond the mouth it continues straight out to sea.
   The bend turns smoothly (since 0.9.0), so no gaps open on the outside of a curve.
2. **Fitted to the coast.** Each strip across the delta is shifted so the shape's coastline sits on the
   real coastline.
3. **Cleaned up, in this order:**
   - small gaps inside are filled;
   - heights are smoothed;
   - land is kept at or above the water and water below it;
   - the sea outline is rounded into curves;
   - single odd blocks are removed;
   - stepped sand shores are added, above and below the water, like Lithosphere's own beaches;
   - trees are thinned toward the sea.
4. **The fade ring.** Around the delta (up to 170 blocks) the real ground height is sampled every 6
   blocks, and the delta's height slopes smoothly into it. On the sea side the fade never lowers land
   that already exists.
5. **The valley.** Around the delta a "valley strength" is stored (up to 180 blocks out). This is what
   the hook from step 1.2 reads.

## 5. Building the terrain (delta first, Lithosphere joins it)

For every block column the game generates:

- **Inside the delta** the delta's planned height is used, so its shape wins over Lithosphere.
- **In the fade ring** the delta's height and the real height are blended.
- **Around it** Lithosphere generates normally, but through the valley hook it digs its own low valley
  toward the delta and drops its coastal cliffs there. So Lithosphere connects to the delta itself
  instead of the mod cutting walls into Lithosphere's land.
- Channels that cross existing land in the fade ring can only dig down, never build up, so the river
  always stays connected.

## 6. Biomes, ground, plants

1. **Biomes.** Delta land gets the inherited land biome (colours, animals, plants). Delta water gets
   the biome of the sea in front of it, and channels the river's biome (`paint.water_biome`).
2. **Ground.** After the game's own decoration has run, the mod repaints the delta's top blocks from
   the plan: grass, sand shores, the marsh mix (grass, coarse dirt, packed mud, mud), gravel and sand
   channel floors, mud pond floors. Cold deltas use snow block, snow and gravel instead. Stray bumps
   are flattened. Blocks that belong to a structure (shipwrecks, ruins) are left alone.
3. **Plants.** Reeds, flowers, bushes and lily pads go where the plan says. Trees use the inherited
   biome's own tree types. Dense forest biomes keep fewer of them, there are fewer toward the sea, and
   the biome's normal forest grows on delta land at only 10%.
4. **Structures.** Villages, outposts and their roads (anything that reshapes the ground) are not
   placed on deltas. Shipwrecks and ruins are.

## 7. Finding deltas

`/locate delta` and `/lithodeltas survey` run the same mouth search as step 2, in rings around you,
on several threads and without generating chunks. They only report mouths that pass every check, so a
found delta is one that will really be generated.

## 8. Settings

The Mod Menu screen (River, Delta, Look and Search tabs) edits the most important of these numbers. The
full list with comments is in `config/lithodeltas/world.properties` and `delta-lab.properties`.
Changes apply to land generated afterwards.
