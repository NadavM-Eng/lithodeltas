# projects/lithodeltas/ — delta generator and Delta Lab

The delta algorithm is plain Java with no Minecraft code. You check it in **Delta Lab**, a browser viewer. The Fabric mod will later reuse `core/` unchanged.

## Start the lab

Double-click **`run.bat`**. It finds a Java 17+ (PATH, then `%USERPROFILE%\.jdks`, then Modrinth's Java), starts the lab and opens your browser at `http://localhost:8765`. Close the black window to stop it.

What you can do there:

- **16–40 seeds at once.** Pick the count in "Seeds per page" (default 20). Use ◀ / ▶ / Random, or type a base seed.
- **Sliders.** They regenerate the grid. A changed slider shows its config value as "(was …)".
- **Views:**
  - **Natural**, using the Mediterranean palette
  - **Colored overview**: blue water, brown dry ground, green marsh, yellow forks, like the approved colored images
  - **Height & depth**
  - **Channel widths**, which shows the real channel widths and the start/end width and depth labels
- **Click a card** to open the large view:
  - Hover any block to see its y level, water depth and channel width/depth.
  - **Cross-section**: click A and B to see the side profile with sea level, widths and depths.
  - **★ Golden / ✗ Rejected** with a note. These are saved to `golden-seeds/`.
  - Compare with an approved concept image.
- **Export to Minecraft** (in the large view):
  - Pick a world from your Modrinth profile, and the direction the sea should face.
  - Export writes a data pack to the project's `exports/` folder and copies it into that world's `datapacks/` folder.
  - In game, with cheats on: `/reload` (the first time: `/datapack enable "file/lithodeltas_exports"` or rejoin the world). Stand where the river mouth should be and run the command the lab shows, for example `/function lithodeltas:seed_9_south/start`.
  - Placing replaces the terrain in that area, so use a copy of a world.
  - Blocks and export settings are in `config/minecraft-export.properties`.
- **Presets.** "Save as preset…" stores all slider values in `config/presets/<name>.properties`. Pick a preset from the dropdown to load it, and use "Reset to config" to go back to the defaults. Presets built from your golden seeds:
  - `small-and-complex`
  - `big-and-extensive`
  - `inland-delta`
  - `nadav-golden-mix` (the first one, from the slider values you used most)

  Each file starts with comments naming the golden seeds and notes it came from.

## Folders

```text
projects/lithodeltas/
├── core/src/net/lithodeltas/delta/   The algorithm (pure Java; the mod will reuse this as-is)
├── lab/src/net/lithodeltas/lab/      Delta Lab web server, batch checker, Java check,
│                                     Minecraft exporter (NBT structure tiles + functions)
├── lab/web/                          The viewer page (packaged into the jar)
├── config/                           delta-lab.properties: every tunable number + slider ranges;
│                                     minecraft-export.properties: block palette + export settings
│   └── presets/                      Named slider presets saved from the lab
├── dist/                             delta-lab.jar (built)
├── run.bat                           Start Delta Lab
├── build.bat / build.sh              Rebuild the jar after code changes (needs a JDK 17+)
└── fabric/                           (later) the Minecraft mod, using core/
```

## How a delta is generated

```text
seed ──► DeltaShape        inland, reach, outlet count, complexity, widths, river angle
     ──► NetworkPlanner    outlets around a rounded lobe → main shaft (river arrives at an angle)
                           → branch groups (recursive); parents narrow after every fork
     ──► NetworkRelaxer    pushes channels apart where the land gap is too small
     ──► (planner)         merge links into neighbouring channels; creeks; turn to world angle
     ──► TerrainBuilder    lobe (LobeShape: narrow at coast, wide out front) with gentle bays,
                           inland plain, levees; land ≤ 2 blocks, marsh, stepped shores,
                           shore-following offshore islands, vegetation
     ──► DeltaValidator    outlets, land gap, taper, smoothness (no zigzag / sharp bends),
                           sea connection, island height
         fail? → same shape, new layout sub-seed (up to validate.max_attempts)
```

Batch check on many seeds (prints pass rate and outlet counts):

```text
java -cp dist/delta-lab.jar net.lithodeltas.lab.BatchCheck config/delta-lab.properties 1 100
```

The latest run (2026-11-03, config 1.0.0) checked seeds 100–199. 99 passed (39 on the first layout, 3.39 layouts per seed on average); 1 still had a too-narrow land gap after 24 layouts. Outlets came out as 3 × 5, 19 × 6, 35 × 7 and 43 × 8. Each seed took about 1.5 s.
