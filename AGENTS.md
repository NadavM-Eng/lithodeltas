# Guide for AI assistants (and new contributors)

This is a Fabric mod for Minecraft 26.2 that adds river deltas to Lithosphere's terrain. Read [README.md](README.md) for what it does and its known problems, and [docs/ALGORITHM.md](docs/ALGORITHM.md) for how deltas are made. If the docs and the code disagree, trust the code.

## Commands

```text
python fabric/build.py       # builds dist/lithodeltas-<version>.jar (needs JDK 25+)
python tests/run_tests.py    # runs every test; Minecraft is not needed
```

There is no Gradle or Loom project. Build dependencies and their checksums are in `fabric/dependencies.json`. When you change a version, get the new checksum from the official source. Never turn the check off.

## How the code fits together

```text
MouthFinder -> RiverScaling -> DeltaGenerator -> DeltaPlacement -> DeltaRaster
(river mouths)  (to river size)  (plan, with retries)  (fit to real land)  (per-block result)
                                                                             |
               DeltaDensity (terrain height), DeltaPainter (biomes, ground, plants)
```

- `core/src/net/lithodeltas/delta/`: the planner. `core/.../world/`: finding mouths, placement and the preview. `core/.../menu/`: settings list, search and edit state. **Nothing in `core/` may import Minecraft or Fabric.**
- `fabric/src/net/lithodeltas/mod/DeltaWorld.java`: connects the two sides. There is one for each `RandomState`.
- `mixin/RandomStateMixin`: widens the rivers and adds the valley hook (`DeltaRiverInput`), then wraps the final terrain density (`DeltaDensity`).
- `mixin/SurfaceMixin`, `DecorationMixin`: paint biomes, ground and plants through `DeltaPainter`.
- `mixin/StructureMixin`: keeps structures that reshape the land off deltas. `TreeMixin` thins trees. `CommandsMixin` adds the commands.
- `config/mouths.properties` is packed into the jar as `world.properties`. `config/menu.properties` defines the settings screen.

## Rules

1. **No design numbers in the code.** Put every adjustable number in a `config/*.properties` file.
2. **Keep changes small.** Don't refactor code you don't need to change.
3. **Follow the code style.** Write small functions with one parameter per line. Every function needs a comment block with `Args:`, `Returns:`, `Side effects:` and `Raises:`.
4. **The same seed and settings must always give the same world**, whatever order chunks are generated in and however many threads are used. Never use time, unseeded randomness or thread order in generation.
5. **World generation runs on many threads.** Protect shared data, and don't load chunks while planning.
6. **Biomes from other mods must be optional** in the tags: `{"id": "...", "required": false}`. Otherwise the whole tag fails to load when that mod isn't installed.
7. **Never add files from Lithosphere, Still Life or other mods**, such as jars, code, data or edited copies. Only use their ids. Their licenses don't allow it.
8. **Write a test for each bug before fixing it**, check that it fails, then fix the bug. Report which tests you ran, and don't claim something works in game unless someone tried it there.
9. **When you release a change**, update the version in `fabric/resources/fabric.mod.json` and add it to `CHANGELOG.md`. Say clearly whether world generation changed.

## Easy mistakes

- **Minecraft 26.2 isn't obfuscated**, so use Mojang's names with no mappings. Many older tutorials don't apply. For example, screens draw with `GuiGraphicsExtractor`, not `GuiGraphics`.
- **Other mods add fields to Minecraft's classes.** Copy them when you rebuild an object (see `copyExtraFields` in `DeltaWorld`). Missing one made world creation hang in 0.1.0.
- **C2ME replaces parts of world generation** and compiles terrain functions. Test with and without it. It calls a different `buildSurface` method, which is why `SurfaceMixin` targets the longer one.
- **Planning a delta is slow** (from under a second to 50 seconds). Reading terrain near a new delta can start that work, so a mod that reads land far away can appear to freeze.
- **The terrain function has two parts that can disagree.** `DeltaDensity` wraps `finalDensity`. `preliminarySurfaceLevel` is only wrapped when `world.wrap_preliminary_surface` is true, and it's false by default because changing it changes world generation. Mods that read only the second one won't see deltas.
- **In `menu.properties`, keep settings from the same group together.** Otherwise the group appears twice. `MenuCoreTest` checks this.
- **With a recorded delta, never show the unplaced draft** in the preview. It looks like a different delta. `SceneTest` checks this.
- **Changes only appear in new chunks.** Test them in a new world.

## Open problem: Voxy SeedGen

We traced this in SeedGen 0.3.0 with lithodeltas 0.15.1. There are two separate causes:

1. **SeedGen gets stuck.** Its startup check reads terrain at points far apart. `DeltaRiverInput` and `DeltaDensity` then plan each new delta straight away, on the thread that asked. The check hadn't finished after 7 minutes.
2. **The delta is missing from its simplified terrain.** SeedGen can't look inside our `DeltaDensity` wrapper, so it uses the terrain in `preliminarySurfaceLevel`, which doesn't include the deltas. At our test delta it found 2 of 44 land points, while its full terrain mode matched exactly.

Fixing only one of these isn't enough. Turning on `world.wrap_preliminary_surface` hasn't been tested as a fix, and it would change world generation. Any fix must keep real chunks the same unless the change log says otherwise.

Not explained yet: a separate test that created `RandomState` outside a running game failed with C2ME 0.4.2-alpha.0.60 (`MethodTooLargeException`). It also failed with lithodeltas 0.13.1, while the same C2ME version worked in real worlds. Don't treat it as a confirmed bug without reproducing it in the game.
