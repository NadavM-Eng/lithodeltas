"""Delta biome groups: writes the 13 climate group tags of the core mod
(fabric/resources/data/lithodeltas/tags/worldgen/biome/delta), vanilla biomes first, then the
Still Life biomes (all optional, so a missing Still Life is skipped), and the test checklist
(docs/DELTA_BIOME_CHECKLIST.md). Back in the core since 0.13.0 (the Still Life split was undone).
Run from the core folder:  python tools/biome_groups.py . <Still Life overworld.json>
cold, dense_trees, no_delta and not_inherited are kept by hand, not written by this script.
Another biome mod could be added the same way: its ids, optional, in each group."""
import json, os, sys

GROUPS = [
 ("desert", "Deserts and dry basins", "sand or red sand ground, few or no trees, cacti and dead bushes; marsh should stay rare and dry-looking",
  "arid_desert painted_arid_desert blooming_desert semiarid_desert wooded_semiarid_desert cold_desert cold_semi_desert desert_wetlands salt_lake painted_basin"),
 ("dry_shrubland", "Dry shrublands and steppes", "coarse dirt / packed mud / dry grass, shrubs, sparse small trees",
  "xeric_shrubland painted_xeric_shrubland yucca_scrubland dry_warm_shrubland warm_shrubland shrub_steppe cold_steppe dry_cold_steppe mixed_forest_steppe"),
 ("mediterranean", "Mediterranean", "the benchmark delta's look: dry grass, olive / cypress style trees, shrubs",
  "mediterranean_steppe wooded_mediterranean_steppe mediterranean_shrubland mediterranean_forest mediterranean_marsh mediterranean_swamp mediterranean_highlands mediterranean_wooded_highlands barren_mediterranean_highlands"),
 ("savanna", "Savannas", "savanna grass colour, acacia / baobab style trees, wide spacing",
  "grassland_savanna wooded_savanna humid_savanna cacti_savanna flooded_savanna savanna_highlands"),
 ("tropical", "Tropical forests and wetlands", "dense jungle trees, vines, bright green; lily pads and mangroves fit well",
  "tropical_rainforest old_growth_tropical_rainforest tropical_deciduous_rainforest old_growth_tropical_deciduous_rainforest flooded_tropical_deciduous_rainforest tropical_broadleaf_forest tropical_dry_forest monsoon_forest tropical_scrubland tropical_thorn_forest tropical_thorn_clearings tropical_wetlands tropical_highlands dry_tropical_highlands mangrove_marsh bayou"),
 ("grassland", "Prairies, grasslands and floodplains", "open grass, flowers, few trees; floodplains already look delta-like",
  "prairie lush_prairie marl_prairie semiarid_prairie wooded_prairie aspen_prairie flooded_prairie flooded_grasslands floodplain prairie_highlands"),
 ("temperate_forest", "Temperate forests and woodlands", "oak / birch / mixed trees, dense canopy, normal grass colour",
  "temperate_forest temperate_mixed_forest old_growth_temperate_forest birch_forest mixed_wood_forest mixed_wood_plains warm_temperate_woodlands warm_temperate_clearings humid_subtropical_woodlands pine_woods pinelands wooded_highlands coniferous_woodlands"),
 ("temperate_rainforest", "Temperate rainforests", "very tall conifers, ferns, moss; dark green",
  "temperate_rainforest sparse_temperate_rainforest coastal_temperate_rainforest old_growth_coastal_temperate_rainforest temperate_rainforest_wetlands temperate_rainforest_highlands"),
 ("wetland", "Marshes, swamps, bogs and fens", "already wet: mud, reeds, willows; check the delta marsh does not clash",
  "temperate_marsh temperate_swamp fen bog mire muskeg aspen_swamp"),
 ("boreal", "Taiga and boreal forests", "spruce / fir / larch / aspen, podzol and coarse dirt, cooler grass colour",
  "aspen_taiga aspen_woodlands aspen_parkland evergreen_taiga cold_taiga cold_taiga_clearings larch_woodlands spruce_fir_forest taiga_shield taiga_highlands boreal_fields wooded_boreal_fields scorched_taiga"),
 ("snowy", "Snowy taiga and tundra", "snow layers on the delta land, frozen water: channels, marsh ponds and the sea edge may freeze",
  "snowy_taiga snowy_taiga_clearings frozen_taiga frozen_taiga_clearings snowy_muskeg frozen_muskeg snowy_tundra frozen_tundra lush_tundra wooded_tundra barren_tundra alpine_tundra boreal_alpine_tundra snowy_boreal_alpine_tundra glacial_basin"),
 ("arctic", "Arctic deserts and glaciers", "snow and ice, almost no plants; ice sheets on the water",
  "arctic_desert arctic_desert_basin barren_arctic_desert arctic_glacier arctic_wetlands"),
 ("mountain", "Mountains and highlands (unlikely at the coast)", "high ground: check the valley still lowers the land to the delta",
  "alpine_heathlands alpine_plains montane_meadows blooming_montane_meadows arid_highlands cold_barren_highlands barren_peaks snowy_peaks snowy_barren_peaks painted_peaks snowy_painted_peaks"),
]
# Vanilla biomes per climate group (user, message 356; SPEC.md "Delta groups").
VANILLA = {
    "grassland": "plains sunflower_plains meadow",
    "temperate_forest": "forest flower_forest birch_forest old_growth_birch_forest dark_forest pale_garden cherry_grove",
    "boreal": "taiga old_growth_pine_taiga old_growth_spruce_taiga",
    "snowy": "snowy_plains snowy_taiga grove snowy_slopes",
    "arctic": "ice_spikes",
    "desert": "desert",
    "dry_shrubland": "badlands eroded_badlands wooded_badlands",
    "savanna": "savanna savanna_plateau windswept_savanna",
    "tropical": "jungle sparse_jungle bamboo_jungle",
    "wetland": "swamp mangrove_swamp",
    "mountain": "windswept_hills windswept_gravelly_hills windswept_forest stony_peaks jagged_peaks",
    "mediterranean": "",
    "temperate_rainforest": "",
}
BEACHES = "arctic_beach arctic_snowy_beach arid_beach cold_tundra_beach dry_temperate_beach humid_temperate_beach mediterranean_beach savanna_beach snowy_beach subtropical_beach taiga_beach temperate_beach tropical_beach tundra_beach warm_temperate_beach"

def main(root, overworld):
    land = set()
    d = json.load(open(overworld))
    for p in d['generator']['biome_source']['biomes']:
        dep = p['parameters']['depth']
        lo, hi = (dep, dep) if isinstance(dep, (int, float)) else (dep[0], dep[1]) if isinstance(dep, list) else (dep['min'], dep['max'])
        b = p['biome']
        if lo <= 0 <= hi and b.startswith('still_life:') and not any(w in b for w in ('ocean', 'beach', '_river')):
            land.add(b.split(':')[1])
    grouped = [b for g in GROUPS for b in g[3].split()]
    missing = sorted(land - set(grouped)); extra = sorted(set(grouped) - land)
    dup = sorted({b for b in grouped if grouped.count(b) > 1})
    if missing or extra or dup:
        sys.exit(f"missing {missing} extra {extra} duplicate {dup}")
    tags = os.path.join(root, 'fabric/resources/data/lithodeltas/tags/worldgen/biome/delta')
    os.makedirs(tags, exist_ok=True)
    for key, *_rest in GROUPS:
        values = ["minecraft:" + b for b in VANILLA[key].split()] + ["still_life:" + b for b in _rest[2].split()]
        json.dump({"replace": False, "values": [{"id": v, "required": False} for v in values]},
                  open(os.path.join(tags, key + '.json'), 'w'), indent=2)
    return land

if __name__ == '__main__':
    land = main(sys.argv[1], sys.argv[2])
    print(len(land), "land biomes, all grouped")


def checklist(csv_path, out_path, origin):
    """Write the delta biome checklist from a /lithodeltas survey CSV."""
    rows = [l.strip().split(',') for l in open(csv_path).read().splitlines()[1:] if l.strip()]
    found = {}
    for x, z, dist, width, biome in rows:
        found.setdefault(biome.split(':')[1], []).append((int(dist), int(x), int(z), float(width)))
    lines = []
    w = lines.append
    w("# Delta biome checklist")
    w("")
    w("A delta takes its look (plants, trees, grass colour) from the land biome beside the river,")
    w("so every land biome group needs at least one delta checked in game. The groups are also")
    w("biome tags shipped with the mod, so `/locate delta #lithodeltas:delta/<group>` finds the")
    w("nearest delta of a group, and `/locate delta still_life:<biome>` the nearest of one biome.")
    w("")
    w(f"Found deltas come from `/lithodeltas survey` on the benchmark seed -4305011466177848549,")
    w(f"{len(rows)} deltas within 20,000 blocks of x {origin[0]}, z {origin[1]} (a square).")
    w("Group membership is Provisional (by biome name and look); the user confirms.")
    w("")
    w("Status: blank = not checked, OK, or a problem note.")
    w("")
    for key, title, look, biomes in GROUPS:
        names = biomes.split()
        n = sum(len(found.get(b, [])) for b in names)
        w(f"## {title} — `#lithodeltas:delta/{key}`")
        w("")
        w(f"What to look for: {look}.")
        w("")
        w(f"Deltas found in the survey: {n}")
        w("")
        w("| Biome | Deltas found | Nearest found (x, z) | Status |")
        w("| --- | --- | --- | --- |")
        for b in names:
            f = sorted(found.get(b, []))
            near = f"{f[0][1]}, {f[0][2]}" if f else "—"
            w(f"| {b} | {len(f)} | {near} |  |")
        w("")
    other = sorted(b for b in found if not any(b in g[3].split() for g in GROUPS))
    if other:
        w("## Not land (should never be inherited)")
        w("")
        w("| Biome | Deltas found |")
        w("| --- | --- |")
        for b in other:
            w(f"| {b} | {len(found[b])} |")
        w("")
    open(out_path, 'w', newline='\r\n').write('\n'.join(lines) + '\n')
