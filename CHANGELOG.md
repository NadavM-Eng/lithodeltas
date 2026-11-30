# Changelog

World generation changes only affect newly generated chunks.

## 0.15.2

- Settings preview: with a recorded delta, the unplaced draft no longer appears first. The last picture stays until the new one is ready.
- New build script that works on any computer (`python fabric/build.py`), public tests, new README and a guide for AI assistants.
- World generation is unchanged from 0.15.1.

## 0.15.1

Settings screen fixes from the first in-game look: each group shown once per tab (Delta tab showed Size and Shape twice), river width in whole blocks, clearer "planner tries" text.

## 0.15.0

Preview of a real delta: /lithodeltas capture records the delta nearest to you (river mouth, world seed, terrain around it) into config/lithodeltas/preview-delta.bin.gz; the settings preview then runs the game's own planner AND placement on it (real delta seed, real river width scaled by River size) and draws it with the real coast and land around it. Settings the preview cannot show are grey, with a note. World generation unchanged (delta seed formula moved into the core word for word).

## 0.14.0

New settings screen of its own (design 1, approved): tabs River, Delta, Look, Finding deltas with groups; slider, value box and reset arrow per setting; one search box over all tabs that forgives typos (Damerau-Levenshtein); Preset menu, Save as preset and Reset all at the top right; live delta preview on the right (draft first, finished delta after; zoom on the delta or whole plan; Other delta); Open map button for Seed Viewer. Cloth Config no longer needed. Planner and world generation unchanged (river scaling moved into the core word for word).

## 0.13.1

Vanilla stony_shore can no longer be inherited (44 of 502 vanilla deltas in the 50,000-block survey copied it); survey files get the date and time in their name so a new run never overwrites an older one.

## 0.13.0

Still Life split undone: one mod again. The delta groups hold the vanilla biomes and the Still Life biomes (optional, skipped when Still Life is missing), so /locate delta groups work on vanilla biomes with or without Still Life. At start the log says whether Still Life is installed (setting compat.optional_biome_mods). The Still Life addon is retired.

## 0.12.0

Still Life split: the delta group tags now hold vanilla biomes (snow look for cold vanilla biomes, fewer trees in dense vanilla forests, /locate delta groups work without Still Life); the Still Life biome lists moved to the Still Life addon (lithodeltas_stilllife 1.0.0). With both installed, every group holds exactly the 0.11.1 biomes plus the vanilla ones.

## 0.11.1

Mod icon shown in Mod Menu; Windows build script (fabric/build.bat + fabric/libraries.txt). No change to generation.

## 0.11.0

Mod Menu: Presets tab with Reset all, load preset and save current settings as a preset.

## 0.10.0

Mod Menu settings screen (River, Delta, Look, Search).

## 0.9.1

Pond filling turned off again (marshes may open into the sea).

## 0.9.0

Fixed the cause of stone ribs and straight land bars (gaps in the bent delta frame); villages/outposts kept off deltas; ponds near the sea filled.

## 0.8.2

Bay rivers get their delta where the narrow river ends; the biome's own forest thinned on deltas; smoother shores.

## 0.8.1

Mouths opening into bays/straits detected; delta plans packed 3x smaller; half the trees.

## 0.8.0

No deltas in the open sea or glacial basins; deltas start 4-8 river widths inland; main channel narrows; snow and gravel in cold deltas; fewer trees, fewer near the sea; smoother shores; shipwrecks stay whole; water colour option.

## 0.7.1

Clearer /locate output; memory fixes; planning about 8x faster, mouth search about 15x faster.

## 0.7.0

/locate delta, /lithodeltas survey, biome group tags, remembered river mouths; no more beach/ocean-looking deltas from nearby beaches.

## 0.6.0

Lithosphere digs its own valley around each delta (no walls); main channel starts at the river's own width.

## 0.5.0

Height-based blending into the surrounding land; ocean transition fixed.

## 0.4.2

Fixes to 0.4.1 (biome colours, delta without a river, river connection).

## 0.4.1

Lusher deltas, trees from the land biome, marsh mix, stepped shores, random lumps flattened.

## 0.3.3

Painting moved to the real ground and repeated after decoration (Still Life painted one block too low).

## 0.3.2

Fix for that crash (biomes read directly).

## 0.3.1

Crash 'Asking for biomes before we have biomes' - do not use.

## 0.3.0

Rivers made bigger in game; painting reworked.

## 0.2.0

Delta land gets the land biome; first surface painting.

## 0.1.1

Fix for the world-creation hang.

## 0.1.0

First Fabric mod: deltas generated automatically at river mouths. Hung world creation (Climate.Sampler seed field) - do not use.
