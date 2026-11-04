package net.lithodeltas.mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.DeltaSettings;
import net.lithodeltas.world.DeltaPlacement;
import net.lithodeltas.world.DeltaRaster;
import net.lithodeltas.world.MouthFinder;
import net.lithodeltas.world.RiverMouth;
import net.lithodeltas.world.TerrainSampler;
import net.lithodeltas.world.ValleyField;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * The deltas of one world: finds mouths near the chunks being generated, plans a delta for
 * each (once, cached per world seed) and answers "how much delta is in this column".
 *
 * Mouths are searched region by region (world.region_size blocks), only when a chunk near
 * the region is generated. Plans are shared by every RandomState with the same seed, so
 * other mods that build their own copy (Voxy, C2ME, Streams Reflowing) see the same deltas.
 */
public final class DeltaWorld {

    /** One column's delta values. */
    public record Column(
            float weight,
            float top,
            boolean land,
            boolean carveOnly,
            float realTop,
            float blend,
            float valley,
            double landContinents
    ) {
    }

    /** One column's strongest delta: the raster and the index in it. */
    public record Cell(
            DeltaRaster raster,
            int index,
            float weight
    ) {
    }

    private static final Column NONE = new Column(0, 0, false, false, 0, 0, 0, 0);
    /** Plans per seed, held weakly: they live as long as some world of that seed does. */
    private static final Map<Long, java.lang.ref.WeakReference<Plans>> PLANS = new HashMap<>();
    /** Per thread: the last chunk and column asked for (one per thread, whatever the world). */
    private static final ThreadLocal<ChunkCache> CACHE = ThreadLocal.withInitial(ChunkCache::new);
    private static volatile java.nio.file.Path cacheFolder;
    private static final ThreadLocal<DeltaRiverInput.Slot> PENDING_SLOT = new ThreadLocal<>();
    private static final ThreadLocal<ValleyField> PLANNING = new ThreadLocal<>();
    private static final Map<RandomState, DeltaWorld> WORLDS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private final Settings settings;
    private final Plans plans;
    private final TerrainSampler sampler;
    private final DeltaPainter painter;
    private final double valleyFloorNoise;
    private volatile net.minecraft.world.level.biome.BiomeSource biomeSource;
    private volatile Climate.Sampler biomeClimate;

    /** Settings loaded from the three config files. */
    public record Settings(
            DeltaSettings lab,
            DeltaSettings world
    ) {
    }

    /**
     * Wrap a freshly built RandomState's terrain functions with the deltas.
     *
     * Args:
     *     state
     *         The RandomState being built.
     *     generatorSettings
     *         Its noise settings (only worlds with world.sea_level get deltas).
     *     router
     *         Its wired noise router.
     *     seed
     *         The world seed.
     *     settings
     *         The mod settings, or null if not loaded (then nothing changes).
     *     original
     *         The RandomState's own climate sampler (fields other mods added to it, such as
     *         Fabric API's seed, are copied to the new one).
     *
     * Returns:
     *     The router to use (wrapped, or the same one if this world gets no deltas), and the
     *     matching climate sampler.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static Installed install(
            RandomState state,
            NoiseGeneratorSettings generatorSettings,
            NoiseRouter router,
            long seed,
            Settings settings,
            Climate.Sampler original
    ) {
        return install(state, generatorSettings, router, seed, settings, original, null);
    }

    /**
     * Install the deltas, sampling the terrain through an uncompiled copy of the router
     * (faster for single columns: the mod adds its own column caches to it).
     *
     * Args:
     *     state
     *         The RandomState being built.
     *     generatorSettings
     *         Its noise settings.
     *     router
     *         Its router (possibly compiled by other mods).
     *     seed
     *         World seed.
     *     settings
     *         Mod settings.
     *     original
     *         Its climate sampler.
     *     plain
     *         The router before other mods changed it (null = use router).
     *
     * Returns:
     *     The wrapped router and sampler, or null if this is not a delta world.
     *
     * Side effects:
     *     Registers the delta world for the RandomState.
     *
     * Raises:
     *     None
     */
    public static Installed install(
            RandomState state,
            NoiseGeneratorSettings generatorSettings,
            NoiseRouter router,
            long seed,
            Settings settings,
            Climate.Sampler original,
            NoiseRouter plain
    ) {
        boolean wanted = settings != null
                && settings.world().flag("world.enabled")
                && generatorSettings.seaLevel() == settings.world().integer("world.sea_level");

        if (!wanted) {
            return null;
        }

        NormalNoise rivers;

        try {
            rivers = state.getOrCreateNoise(ResourceKey.create(Registries.NOISE,
                    Identifier.parse(settings.world().text("world.rivers_noise"))));
        } catch (RuntimeException missing) {
            return null;
        }

        DeltaWorld world = new DeltaWorld(settings, seed, rivers, plain != null ? plain : router);
        WORLDS.put(state, world);
        NoiseRouter wrapped = new NoiseRouter(
                router.barrierNoise(),
                router.fluidLevelFloodednessNoise(),
                router.fluidLevelSpreadNoise(),
                router.lavaNoise(),
                router.temperature(),
                router.vegetation(),
                router.continents(),
                router.erosion(),
                router.depth(),
                router.ridges(),
                surface(router.preliminarySurfaceLevel(), world, settings),
                new DeltaDensity(router.finalDensity(), world, DeltaDensity.Kind.FINAL),
                router.veinToggle(),
                router.veinRidged(),
                router.veinGap());
        Climate.Sampler fresh = new Climate.Sampler(
                wrapped.temperature(),
                wrapped.vegetation(),
                wrapped.continents(),
                wrapped.erosion(),
                wrapped.depth(),
                wrapped.ridges(),
                generatorSettings.spawnTarget());
        copyExtraFields(original, fresh);

        return new Installed(wrapped, fresh);
    }

    /**
     * The preliminary surface level, wrapped only if world.wrap_preliminary_surface is on.
     * Off by default: wrapping it made chunk generation about 7 times slower in the offline
     * test (2026-11-03), and the aquifer still fills the delta's channels without it.
     *
     * Args:
     *     original
     *         The router's preliminary surface level.
     *     world
     *         The deltas.
     *     settings
     *         Mod settings.
     *
     * Returns:
     *     The function to use.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static DensityFunction surface(
            DensityFunction original,
            DeltaWorld world,
            Settings settings
    ) {
        if (!settings.world().flag("world.wrap_preliminary_surface")) {
            return original;
        }

        return new DeltaDensity(original, world, DeltaDensity.Kind.SURFACE);
    }

    /**
     * Noise settings with Lithosphere's rivers widened, used before Minecraft (and density
     * function compilers such as C2ME's) build the terrain from them. Widening the already
     * built router did nothing in game (2026-11-03): the compiled functions hide the noise.
     *
     * Args:
     *     original
     *         The noise settings a RandomState is created from.
     *     settings
     *         The mod settings, or null.
     *
     * Returns:
     *     The settings to use (the same object when nothing changes).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static NoiseGeneratorSettings widenSettings(
            NoiseGeneratorSettings original,
            Settings settings
    ) {
        boolean wanted = settings != null
                && settings.world().flag("world.enabled")
                && original.seaLevel() == settings.world().integer("world.sea_level");

        if (!wanted) {
            return original;
        }

        NoiseRouter widened = widenRivers(original.noiseRouter(), settings.world());
        DeltaRiverInput.Slot slot = new DeltaRiverInput.Slot();
        widened = addValleyInput(widened, settings.world(), slot);
        PENDING_SLOT.set(slot);

        return new NoiseGeneratorSettings(
                original.noiseSettings(),
                original.defaultBlock(),
                original.defaultFluid(),
                widened,
                original.surfaceRule(),
                original.spawnTarget(),
                original.seaLevel(),
                original.disableMobGeneration(),
                original.aquifersEnabled(),
                original.oreVeinsEnabled(),
                original.useLegacyRandomSource());
    }

    /**
     * Wrap every use of Lithosphere's rivers noise in the terrain (final density and the
     * preliminary surface; not the climate, so biomes stay the same) with DeltaRiverInput.
     *
     * Args:
     *     router
     *         The router (rivers already widened).
     *     world
     *         World settings.
     *     slot
     *         Where this RandomState's delta world will be attached.
     *
     * Returns:
     *     The router with the valley input in place.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static NoiseRouter addValleyInput(
            NoiseRouter router,
            DeltaSettings world,
            DeltaRiverInput.Slot slot
    ) {
        ResourceKey<NormalNoise.NoiseParameters> key = ResourceKey.create(Registries.NOISE,
                Identifier.parse(world.text("world.rivers_noise")));
        DensityFunction.Visitor visitor = function -> isNoise(function, key) ? new DeltaRiverInput(function, slot) : function;

        return new NoiseRouter(
                router.barrierNoise(),
                router.fluidLevelFloodednessNoise(),
                router.fluidLevelSpreadNoise(),
                router.lavaNoise(),
                router.temperature(),
                router.vegetation(),
                router.continents(),
                router.erosion(),
                router.depth(),
                router.ridges(),
                router.preliminarySurfaceLevel().mapAll(visitor),
                router.finalDensity().mapAll(visitor),
                router.veinToggle(),
                router.veinRidged(),
                router.veinGap());
    }

    /**
     * Take the valley slot prepared for the RandomState being built on this thread.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The slot, or null.
     *
     * Side effects:
     *     Clears it.
     *
     * Raises:
     *     None
     */
    public static DeltaRiverInput.Slot takePendingSlot() {
        DeltaRiverInput.Slot slot = PENDING_SLOT.get();
        PENDING_SLOT.remove();

        return slot;
    }

    /**
     * Attach this world to a valley slot.
     *
     * Args:
     *     slot
     *         The slot (ignored if null).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     The slot's nodes start shaping valleys.
     *
     * Raises:
     *     None
     */
    public void attach(
            DeltaRiverInput.Slot slot
    ) {
        if (slot != null) {
            slot.world = this;
        }
    }

    /**
     * Valley strength at a column: while a delta is being planned on this thread, that
     * delta's own field (so planning never waits on itself); otherwise the strongest of the
     * planned deltas here.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     Strength in 0..1.
     *
     * Side effects:
     *     May plan nearby deltas the first time (not while planning).
     *
     * Raises:
     *     None
     */
    public double valley(
            int x,
            int z
    ) {
        ValleyField planning = PLANNING.get();

        if (planning != null) {
            return planning.at(x, z);
        }

        return column(x, z).valley();
    }

    /**
     * Rivers-noise size the valley pulls toward (Lithosphere's ground is at about the water
     * level there).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double valleyFloorNoise() {
        return valleyFloorNoise;
    }

    /**
     * Make Lithosphere's rivers wider: every use of the rivers noise in the terrain is divided
     * by rivers.size_multiplier, so the band around zero where rivers are carved (and their
     * valleys) becomes that many times wider. The river paths stay the same.
     *
     * Args:
     *     router
     *         The wired router.
     *     world
     *         World settings.
     *
     * Returns:
     *     The router with widened rivers (the same router if the multiplier is 1).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static NoiseRouter widenRivers(
            NoiseRouter router,
            DeltaSettings world
    ) {
        double multiplier = world.num("rivers.size_multiplier");

        if (multiplier == 1) {
            return router;
        }

        ResourceKey<NormalNoise.NoiseParameters> key = ResourceKey.create(Registries.NOISE,
                Identifier.parse(world.text("world.rivers_noise")));
        DensityFunction.Visitor visitor = function -> {
            boolean river = isNoise(function, key);

            if (!river) {
                return function;
            }

            return net.minecraft.world.level.levelgen.DensityFunctions.mul(
                    net.minecraft.world.level.levelgen.DensityFunctions.constant(1 / multiplier), function);
        };

        return router.mapAll(visitor);
    }

    /**
     * Whether a density function is a plain "noise" node reading a given noise.
     * (The node class is not public, so it is recognised by name and read reflectively.)
     *
     * Args:
     *     function
     *         The node.
     *     key
     *         The noise to look for.
     *
     * Returns:
     *     True if the node reads that noise.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static boolean isNoise(
            DensityFunction function,
            ResourceKey<NormalNoise.NoiseParameters> key
    ) {
        if (!function.getClass().getName().endsWith("DensityFunctions$Noise")) {
            return false;
        }

        try {
            java.lang.reflect.Method accessor = function.getClass().getDeclaredMethod("noise");
            accessor.setAccessible(true);
            DensityFunction.NoiseHolder holder = (DensityFunction.NoiseHolder) accessor.invoke(function);

            return holder.noiseData().is(key);
        } catch (ReflectiveOperationException failure) {
            return false;
        }
    }

    /**
     * The delta view installed on a RandomState, if any.
     *
     * Args:
     *     state
     *         The RandomState.
     *
     * Returns:
     *     The delta world, or null.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static DeltaWorld of(
            RandomState state
    ) {
        return WORLDS.get(state);
    }

    /**
     * The painter of this world (biomes, surfaces, repairs, plants).
     *
     * Args:
     *     None
     *
     * Returns:
     *     The painter.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public DeltaPainter painter() {
        return painter;
    }

    /**
     * The strongest delta at a column.
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The raster cell, or null outside every delta.
     *
     * Side effects:
     *     Plans the deltas near this column the first time (cached).
     *
     * Raises:
     *     None
     */
    public Cell cell(
            int x,
            int z
    ) {
        Cell best = null;

        for (DeltaRaster raster : rastersFor(x >> 4, z >> 4)) {
            int index = raster.indexOf(x, z);

            if (index >= 0 && raster.weight(index) > 0 && (best == null || raster.weight(index) > best.weight())) {
                best = new Cell(raster, index, raster.weight(index));
            }
        }

        return best;
    }

    /**
     * The biome of a delta's upstream land (looked up once per delta).
     *
     * Args:
     *     raster
     *         The delta.
     *     source
     *         The world's biome source.
     *     sampler
     *         Climate sampler.
     *
     * Returns:
     *     The biome holder.
     *
     * Side effects:
     *     Caches the result.
     *
     * Raises:
     *     None
     */
    public net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> landBiome(
            DeltaRaster raster,
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler sampler
    ) {
        long key = ((long) raster.minX() << 32) ^ (raster.minZ() & 0xffffffffL);

        return plans.biomes.computeIfAbsent(key, ignored -> firstLandBiome(raster.biomeSamples(), source, sampler));
    }

    /**
     * The biome that colours a delta's water when paint.water_biome = surrounding: the sea's
     * biome in front of the mouth for sea water, the river's biome upstream for channels and
     * ponds.
     *
     * Args:
     *     raster
     *         The delta.
     *     sea
     *         True for sea water, false for channels and ponds.
     *     source
     *         The world's biome source.
     *     sampler
     *         Climate sampler.
     *
     * Returns:
     *     The biome holder.
     *
     * Side effects:
     *     Caches the result.
     *
     * Raises:
     *     None
     */
    public net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> waterBiome(
            DeltaRaster raster,
            boolean sea,
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler sampler
    ) {
        long key = (((long) raster.minX() << 32) ^ (raster.minZ() & 0xffffffffL)) * 31 + (sea ? 1 : 2);

        return plans.waterBiomes.computeIfAbsent(key, ignored -> {
            net.lithodeltas.delta.Vec2 point = sea ? raster.seaSample() : raster.riverSample();
            int y = settings.world().integer("paint.biome_sample_y");

            return source.getNoiseBiome((int) Math.floor(point.x()) >> 2, y >> 2, (int) Math.floor(point.z()) >> 2, sampler);
        });
    }

    /**
     * Remember the world's biome source (the first time any chunk gets its biomes), so
     * planning can skip mouths whose delta would inherit no real land biome.
     *
     * Args:
     *     source
     *         The world's biome source.
     *     sampler
     *         Climate sampler.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Stores them once.
     *
     * Raises:
     *     None
     */
    public void useBiomeSource(
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler sampler
    ) {
        if (biomeSource == null) {
            biomeClimate = sampler;
            biomeSource = source;
        }
    }

    /**
     * Whether a mouth may get a delta at all: its inherited biome must be real land (not
     * beach, ocean or river within the sample range) and not in paint.no_delta_tag.
     *
     * Args:
     *     mouth
     *         The mouth.
     *     source
     *         The world's biome source.
     *     climate
     *         Climate sampler.
     *
     * Returns:
     *     True if allowed.
     *
     * Side effects:
     *     Caches the inherited biome.
     *
     * Raises:
     *     None
     */
    public boolean allowsDelta(
            RiverMouth mouth,
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler climate
    ) {
        net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome = deltaBiome(mouth, source, climate);
        net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> skip = tag("paint.biome_skip_tag");
        net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> never = tag("paint.no_delta_tag");

        return !biome.is(skip) && !biome.is(never);
    }

    /**
     * Whether a delta's inherited land biome is in the tag named by a setting (false until
     * the world's biome source is known).
     *
     * Args:
     *     raster
     *         The delta.
     *     key
     *         Setting key naming the tag.
     *
     * Returns:
     *     True if it is.
     *
     * Side effects:
     *     Looks up and caches the inherited biome.
     *
     * Raises:
     *     None
     */
    public boolean inheritsTag(
            DeltaRaster raster,
            String key
    ) {
        if (biomeSource == null) {
            return false;
        }

        return landBiome(raster, biomeSource, biomeClimate).is(tag(key));
    }

    /**
     * A biome tag named by a setting.
     *
     * Args:
     *     key
     *         Setting key.
     *
     * Returns:
     *     The tag key.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> tag(
            String key
    ) {
        return net.minecraft.tags.TagKey.create(Registries.BIOME, Identifier.parse(settings.world().text(key)));
    }

    /**
     * The biome at the first sample point that is real land (not in paint.biome_skip_tag),
     * or at the first point if none is.
     *
     * Args:
     *     points
     *         Sample points, best first.
     *     source
     *         The world's biome source.
     *     sampler
     *         Climate sampler.
     *
     * Returns:
     *     The biome holder.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> firstLandBiome(
            List<net.lithodeltas.delta.Vec2> points,
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler sampler
    ) {
        int y = settings.world().integer("paint.biome_sample_y");
        net.minecraft.tags.TagKey<net.minecraft.world.level.biome.Biome> skip = net.minecraft.tags.TagKey.create(
                Registries.BIOME, Identifier.parse(settings.world().text("paint.biome_skip_tag")));
        net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> first = null;

        for (net.lithodeltas.delta.Vec2 point : points) {
            int x = (int) Math.floor(point.x());
            int z = (int) Math.floor(point.z());
            net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome =
                    source.getNoiseBiome(x >> 2, y >> 2, z >> 2, sampler);

            if (first == null) {
                first = biome;
            }

            if (!biome.is(skip)) {
                return biome;
            }
        }

        if (settings.world().flag("world.debug_log")) {
            System.out.println("[lithodeltas] no land biome beside the river near " + points.get(0) + "; using "
                    + first.unwrapKey().map(Object::toString).orElse("?"));
        }

        return first;
    }

    /**
     * The tree features a biome grows (from its vegetation step), looked up once per biome.
     *
     * Args:
     *     biome
     *         The biome.
     *
     * Returns:
     *     Configured features that contain a tree (empty if the biome has no trees).
     *
     * Side effects:
     *     Caches the result.
     *
     * Raises:
     *     None
     */
    public List<net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?>> treesOf(
            net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome
    ) {
        return plans.trees.computeIfAbsent(biome, ignored -> {
            List<net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?>> trees = new ArrayList<>();
            int step = net.minecraft.world.level.levelgen.GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
            var steps = biome.value().getGenerationSettings().features();

            if (step >= steps.size()) {
                return trees;
            }

            for (var placed : steps.get(step)) {
                boolean hasTree = placed.value().getFeatures()
                        .anyMatch(feature -> feature.value().feature() instanceof net.minecraft.world.level.levelgen.feature.TreeFeature);

                if (hasTree) {
                    trees.add(placed.value().feature().value());
                }
            }

            return trees;
        });
    }

    /**
     * Copy fields that other mods added to Climate.Sampler (not part of the record, for
     * example Fabric API's biome seed) from the original sampler to the new one.
     *
     * Args:
     *     from
     *         The original sampler.
     *     to
     *         The new sampler.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes fields of the new sampler.
     *
     * Raises:
     *     IllegalStateException
     *         If a field cannot be copied.
     */
    private static void copyExtraFields(
            Climate.Sampler from,
            Climate.Sampler to
    ) {
        java.util.Set<String> recordFields = new java.util.HashSet<>();

        for (java.lang.reflect.RecordComponent component : Climate.Sampler.class.getRecordComponents()) {
            recordFields.add(component.getName());
        }

        for (java.lang.reflect.Field field : Climate.Sampler.class.getDeclaredFields()) {
            boolean extra = !recordFields.contains(field.getName())
                    && !java.lang.reflect.Modifier.isStatic(field.getModifiers());

            if (!extra) {
                continue;
            }

            try {
                field.setAccessible(true);
                field.set(to, field.get(from));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("lithodeltas: cannot copy Climate.Sampler." + field.getName(), failure);
            }
        }
    }

    /** A wrapped router and the climate sampler built from it. */
    public record Installed(
            NoiseRouter router,
            Climate.Sampler sampler
    ) {
    }

    /**
     * Create the delta view of one RandomState.
     *
     * Args:
     *     settings
     *         Mod settings.
     *     seed
     *         World seed.
     *     rivers
     *         Lithosphere's rivers noise for this world.
     *     router
     *         The unwrapped router (real terrain, used to find mouths and coasts).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DeltaWorld(
            Settings settings,
            long seed,
            NormalNoise rivers,
            NoiseRouter router
    ) {
        this.settings = settings;
        this.plans = plansFor(seed, settings);
        double riverScale = 1 / settings.world().num("rivers.size_multiplier");
        this.sampler = new RealTerrain(rivers, riverScale, router.continents(), router.finalDensity(), settings.world());
        this.painter = new DeltaPainter(this, settings.world());
        this.valleyFloorNoise = settings.world().num("world.valley_floor_noise");
    }

    /**
     * Slope of the delta's terrain value per block above/below its surface.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The slope.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double densitySlope() {
        return settings.world().num("world.density_slope");
    }

    /**
     * Range the real terrain value is clamped to before it is blended with the delta.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The clamp.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double densityClamp() {
        return settings.world().num("world.density_clamp");
    }

    /**
     * How far below the surface the real terrain (caves) is kept unchanged in the fade ring.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Blocks.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public double keepRealBelow() {
        return settings.world().num("world.keep_real_below");
    }

    /**
     * The delta values of a column (strongest delta wins where two overlap).
     *
     * Args:
     *     x
     *         Block x.
     *     z
     *         Block z.
     *
     * Returns:
     *     The column's values (weight 0 outside every delta).
     *
     * Side effects:
     *     Plans the deltas near this column's chunk the first time (cached).
     *
     * Raises:
     *     None
     */
    public Column column(
            int x,
            int z
    ) {
        ChunkCache local = CACHE.get();

        if (local.owner.get() != this) {
            local.owner = new java.lang.ref.WeakReference<>(this);
            local.rasters = null;
            local.column = null;
        }

        if (local.x == x && local.z == z && local.column != null) {
            return local.column;
        }

        int chunkX = x >> 4;
        int chunkZ = z >> 4;

        if (local.rasters == null || local.chunkX != chunkX || local.chunkZ != chunkZ) {
            local.rasters = rastersFor(chunkX, chunkZ);
            local.chunkX = chunkX;
            local.chunkZ = chunkZ;
        }

        Column best = NONE;
        float strongestValley = 0;

        for (DeltaRaster raster : local.rasters) {
            int index = raster.indexOf(x, z);

            if (index >= 0) {
                strongestValley = Math.max(strongestValley, raster.valley(index));
            }

            if (index >= 0 && raster.weight(index) > best.weight()) {
                best = new Column(raster.weight(index), raster.top(index), raster.isLand(index),
                        raster.carveOnly(index), raster.realTop(index), raster.blend(index),
                        0, raster.landContinents());
            }
        }

        if (strongestValley > 0) {
            best = new Column(best.weight(), best.top(), best.land(), best.carveOnly(), best.realTop(), best.blend(),
                    strongestValley, best.landContinents());
        }

        local.x = x;
        local.z = z;
        local.column = best;

        return best;
    }

    /**
     * Every planned delta that touches a chunk.
     *
     * Args:
     *     chunkX
     *         Chunk x.
     *     chunkZ
     *         Chunk z.
     *
     * Returns:
     *     The deltas (rasters) overlapping the chunk.
     *
     * Side effects:
     *     Scans regions and plans deltas the first time they are needed.
     *
     * Raises:
     *     None
     */
    private List<DeltaRaster> rastersFor(
            int chunkX,
            int chunkZ
    ) {
        int regionSize = settings.world().integer("world.region_size");
        int reach = settings.world().integer("world.delta_reach");
        int minX = chunkX * 16;
        int minZ = chunkZ * 16;
        int firstRegionX = Math.floorDiv(minX - reach, regionSize);
        int lastRegionX = Math.floorDiv(minX + 16 + reach, regionSize);
        int firstRegionZ = Math.floorDiv(minZ - reach, regionSize);
        int lastRegionZ = Math.floorDiv(minZ + 16 + reach, regionSize);
        List<DeltaRaster> found = new ArrayList<>();

        for (int regionX = firstRegionX; regionX <= lastRegionX; regionX++) {
            for (int regionZ = firstRegionZ; regionZ <= lastRegionZ; regionZ++) {
                for (RiverMouth mouth : mouthsIn(regionX, regionZ)) {
                    boolean near = Math.abs(mouth.position().x() - (minX + 8)) <= reach + 8
                            && Math.abs(mouth.position().z() - (minZ + 8)) <= reach + 8;

                    if (!near) {
                        continue;
                    }

                    DeltaRaster raster = rasterFor(mouth);

                    if (raster != null && raster.overlaps(minX, minZ, minX + 16, minZ + 16)) {
                        found.add(raster);
                    }
                }
            }
        }

        return found;
    }

    /**
     * The mouths whose position lies in one region (scanned once per world seed).
     *
     * Args:
     *     regionX
     *         Region x.
     *     regionZ
     *         Region z.
     *
     * Returns:
     *     The mouths.
     *
     * Side effects:
     *     Scans the region the first time.
     *
     * Raises:
     *     None
     */
    public List<RiverMouth> mouthsIn(
            int regionX,
            int regionZ
    ) {
        long key = ((long) regionX << 32) ^ (regionZ & 0xffffffffL);

        return plans.regions.computeIfAbsent(key, ignored -> {
            List<RiverMouth> cached = plans.disk == null ? null : plans.disk.get(key);

            if (cached != null) {
                return cached;
            }

            List<RiverMouth> found = scanRegion(regionX, regionZ);

            if (plans.disk != null) {
                plans.disk.put(regionX, regionZ, found);
            }

            return found;
        });
    }

    /**
     * Scan one region for mouths (with a margin, keeping only mouths inside the region).
     *
     * Args:
     *     regionX
     *         Region x.
     *     regionZ
     *         Region z.
     *
     * Returns:
     *     The mouths inside the region.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private List<RiverMouth> scanRegion(
            int regionX,
            int regionZ
    ) {
        int size = settings.world().integer("world.region_size");
        int margin = settings.world().integer("world.scan_margin");
        int minX = regionX * size;
        int minZ = regionZ * size;
        List<RiverMouth> inside = new ArrayList<>();

        if (!mayHaveCoast(minX - margin, minZ - margin, minX + size + margin, minZ + size + margin)) {
            return inside;
        }

        MouthFinder finder = new MouthFinder(sampler, settings.world());

        for (RiverMouth mouth : finder.find(minX - margin, minZ - margin, minX + size + margin, minZ + size + margin)) {
            boolean ours = mouth.coast().x() >= minX && mouth.coast().x() < minX + size
                    && mouth.coast().z() >= minZ && mouth.coast().z() < minZ + size;

            if (ours) {
                inside.add(mouth);
            }
        }

        return inside;
    }

    /**
     * Quick check whether the coast can cross an area at all (continents sampled on a coarse
     * grid), so areas far inland or far out at sea are not scanned for mouths.
     *
     * Args:
     *     minX
     *         West edge.
     *     minZ
     *         North edge.
     *     maxX
     *         East edge.
     *     maxZ
     *         South edge.
     *
     * Returns:
     *     False only when every sample is clearly on one side of the coast.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean mayHaveCoast(
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {
        int step = settings.world().integer("mouths.prefilter_step");
        double band = settings.world().num("mouths.prefilter_band");
        double coast = settings.world().num("mouths.coast_threshold");
        boolean below = false;
        boolean above = false;

        for (int x = minX; x <= maxX; x += step) {
            for (int z = minZ; z <= maxZ; z += step) {
                double value = sampler.continents(x, z);

                below |= value < coast + band;
                above |= value > coast - band;

                if (below && above) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * The land biome a mouth's delta inherits, found without planning the delta.
     *
     * Args:
     *     mouth
     *         The mouth.
     *     source
     *         The world's biome source.
     *     climate
     *         Climate sampler.
     *
     * Returns:
     *     The biome holder.
     *
     * Side effects:
     *     Caches the result.
     *
     * Raises:
     *     None
     */
    public net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> deltaBiome(
            RiverMouth mouth,
            net.minecraft.world.level.biome.BiomeSource source,
            Climate.Sampler climate
    ) {
        long key = ((long) Math.round(mouth.position().x()) << 32) ^ (Math.round(mouth.position().z()) & 0xffffffffL);

        return plans.mouthBiomes.computeIfAbsent(key, ignored ->
                firstLandBiome(new DeltaPlacement(settings.world(), sampler).biomeSamples(mouth), source, climate));
    }

    /**
     * Whether a mouth really gets a delta (its planning succeeds).
     *
     * Args:
     *     mouth
     *         The mouth.
     *
     * Returns:
     *     True if the delta is planned.
     *
     * Side effects:
     *     Plans the delta the first time (cached).
     *
     * Raises:
     *     None
     */
    public boolean hasDelta(
            RiverMouth mouth
    ) {
        return rasterFor(mouth) != null;
    }

    /**
     * The shared plans for a seed (made the first time; dropped by the garbage collector once
     * no world of that seed is left).
     *
     * Args:
     *     seed
     *         World seed.
     *     settings
     *         Mod settings (for the mouth cache).
     *
     * Returns:
     *     The plans.
     *
     * Side effects:
     *     May read the mouth cache file; forgets plans of seeds no longer in use.
     *
     * Raises:
     *     None
     */
    private static Plans plansFor(
            long seed,
            Settings settings
    ) {
        synchronized (PLANS) {
            PLANS.values().removeIf(reference -> reference.get() == null);

            java.lang.ref.WeakReference<Plans> reference = PLANS.get(seed);
            Plans plans = reference == null ? null : reference.get();

            if (plans == null) {
                plans = new Plans(seed, cacheFolder != null && settings.world().flag("world.mouth_cache")
                        ? new MouthCache(cacheFolder, seed, settings.world()) : null);
                PLANS.put(seed, new java.lang.ref.WeakReference<>(plans));
            }

            return plans;
        }
    }

    /**
     * Forget all shared plans (after the settings changed, so new worlds plan afresh).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Clears the plan registry (worlds already open keep theirs).
     *
     * Raises:
     *     None
     */
    public static void forgetPlans() {
        synchronized (PLANS) {
            PLANS.clear();
        }
    }

    /**
     * Where mouth caches are kept (set once by the mod; offline tools leave it unset).
     *
     * Args:
     *     folder
     *         The cache folder.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Later worlds read and write mouth caches there.
     *
     * Raises:
     *     None
     */
    public static void useCacheFolder(
            java.nio.file.Path folder
    ) {
        cacheFolder = folder;
    }

    /**
     * Whether an area overlaps a delta (delta weight at least world.structure_block_weight at
     * any point of a world.structure_check_step grid, including the area's edges).
     *
     * Args:
     *     minX
     *         West edge.
     *     minZ
     *         North edge.
     *     maxX
     *         East edge.
     *     maxZ
     *         South edge.
     *
     * Returns:
     *     True if it overlaps.
     *
     * Side effects:
     *     May plan nearby deltas (cached).
     *
     * Raises:
     *     None
     */
    public boolean overlapsDelta(
            int minX,
            int minZ,
            int maxX,
            int maxZ
    ) {
        int step = settings.world().integer("world.structure_check_step");
        double threshold = settings.world().num("world.structure_block_weight");

        for (int x = minX; ; x = Math.min(maxX, x + step)) {
            for (int z = minZ; ; z = Math.min(maxZ, z + step)) {
                if (column(x, z).weight() >= threshold) {
                    return true;
                }

                if (z >= maxZ) {
                    break;
                }
            }

            if (x >= maxX) {
                return false;
            }
        }
    }

    /**
     * The world's settings.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The settings.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public Settings settings() {
        return settings;
    }

    /**
     * The planned delta of a mouth (generated and placed once per world seed).
     *
     * Args:
     *     mouth
     *         The mouth.
     *
     * Returns:
     *     The placed delta, or null if planning failed.
     *
     * Side effects:
     *     Generates the delta the first time.
     *
     * Raises:
     *     None
     */
    private DeltaRaster rasterFor(
            RiverMouth mouth
    ) {
        long key = ((long) Math.round(mouth.position().x()) << 32) ^ (Math.round(mouth.position().z()) & 0xffffffffL);

        DeltaRaster raster = plans.rasters.computeIfAbsent(key, ignored -> plan(mouth)).orElse(null);

        if (raster != null) {
            plans.touch(key, settings.world().integer("world.max_planned_deltas"));
        }

        return raster;
    }

    /**
     * Generate a lab delta sized to the river and lay it on the mouth.
     *
     * Args:
     *     mouth
     *         The mouth.
     *
     * Returns:
     *     The placed delta, or empty if anything failed.
     *
     * Side effects:
     *     Logs failures to standard error.
     *
     * Raises:
     *     None
     */
    private java.util.Optional<DeltaRaster> plan(
            RiverMouth mouth
    ) {
        if (biomeSource != null && !allowsDelta(mouth, biomeSource, biomeClimate)) {
            return java.util.Optional.empty();
        }

        try {
            DeltaSettings lab = scaledToRiver(mouth.width());
            long deltaSeed = plans.seed ^ (Math.round(mouth.position().x()) * 341873128712L)
                    ^ (Math.round(mouth.position().z()) * 132897987541L);
            DeltaGenerator.Result result = new DeltaGenerator(lab).generate(deltaSeed);

            return java.util.Optional.of(new DeltaPlacement(settings.world(), sampler).place(result.map(), mouth));
        } catch (RuntimeException failure) {
            System.err.println("[lithodeltas] delta planning failed at " + mouth.position() + ": " + failure);

            return java.util.Optional.empty();
        }
    }

    /**
     * Lab settings scaled to a river's width: the whole delta grows with the river.
     *
     * Args:
     *     riverWidth
     *         Measured river width in blocks.
     *
     * Returns:
     *     Lab settings with size and channel widths multiplied, and the lab's random river
     *     arrival angle replaced (the real river sets the direction).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private DeltaSettings scaledToRiver(
            double riverWidth
    ) {
        DeltaSettings world = settings.world();
        double factor = riverWidth / world.num("world.reference_river_width");
        factor = Math.max(world.num("world.river_scale_min"), Math.min(world.num("world.river_scale_max"), factor));
        Map<String, String> overrides = new HashMap<>();
        String[] keys = {
                "delta.size_multiplier",
                "channel.main.width_start",
                "channel.main.width_end",
                "channel.branch.width_start",
                "channel.branch.width_end"
        };

        for (String key : keys) {
            overrides.put(key, Double.toString(settings.lab().num(key) * factor));
        }

        overrides.put("delta.river_angle_max_degrees", world.text("world.river_angle_max_degrees"));

        if (world.flag("world.main_channel_from_river")) {
            double start = settings.lab().num("channel.main.width_start");
            double end = settings.lab().num("channel.main.width_end");
            overrides.put("channel.main.width_start", Double.toString(riverWidth));
            overrides.put("channel.main.width_end", Double.toString(riverWidth * end / start
                    * world.num("world.main_channel_end_ratio")));
        }

        // The first split starts a multiple of the river's width before the coast (the lab
        // multiplies its inland range by the size multiplier, so divide that back out).
        double size = settings.lab().num("delta.size_multiplier") * factor;
        double inlandMin = world.num("world.inland_min_widths") * riverWidth / size;
        double inlandMax = world.num("world.inland_max_widths") * riverWidth / size;
        double extra = Math.max(0, inlandMax - settings.lab().num("delta.inland.max"));

        overrides.put("delta.inland.min", Double.toString(inlandMin));
        overrides.put("delta.inland.max", Double.toString(inlandMax));
        overrides.put("delta.total.min", Double.toString(settings.lab().num("delta.total.min") + extra / 2));
        overrides.put("delta.total.max", Double.toString(settings.lab().num("delta.total.max") + extra));
        overrides.put("veg.tree_chance_delta", world.text("world.tree_chance"));

        overrides.put("veg.tree_chance_delta",
                Double.toString(settings.lab().num("veg.tree_chance_delta") * world.num("world.tree_density")));

        for (String key : world.text("world.lush_keys").split(",")) {
            String trimmed = key.trim();
            overrides.put(trimmed, Double.toString(settings.lab().num(trimmed) * world.num("world.lushness")));
        }

        return settings.lab().withOverrides(overrides);
    }

    /** Per-seed shared caches. */
    private static final class Plans {

        private final long seed;
        private final MouthCache disk;
        private final Map<Long, List<RiverMouth>> regions = new ConcurrentHashMap<>();
        private final Map<Long, java.util.Optional<DeltaRaster>> rasters = new ConcurrentHashMap<>();
        private final Map<Long, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> biomes =
                new ConcurrentHashMap<>();
        private final Map<Long, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> mouthBiomes =
                new ConcurrentHashMap<>();
        private final Map<Long, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> waterBiomes =
                new ConcurrentHashMap<>();
        private final Map<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>,
                List<net.minecraft.world.level.levelgen.feature.ConfiguredFeature<?, ?>>> trees =
                new ConcurrentHashMap<>();

        /** Planned deltas by mouth key, least recently used first (guarded by itself). */
        private final java.util.LinkedHashMap<Long, Boolean> recent = new java.util.LinkedHashMap<>(16, 0.75f, true);

        Plans(
                long seed,
                MouthCache disk
        ) {
            this.seed = seed;
            this.disk = disk;
        }

        /**
         * Mark a planned delta as just used and forget the least recently used ones beyond
         * the limit (they are planned again if needed).
         *
         * Args:
         *     key
         *         Mouth key.
         *     limit
         *         How many planned deltas to keep.
         *
         * Returns:
         *     None
         *
         * Side effects:
         *     May drop planned deltas from memory.
         *
         * Raises:
         *     None
         */
        void touch(
                long key,
                int limit
        ) {
            synchronized (recent) {
                recent.put(key, Boolean.TRUE);

                while (recent.size() > limit) {
                    Long eldest = recent.keySet().iterator().next();

                    recent.remove(eldest);
                    rasters.remove(eldest);
                }
            }
        }
    }

    /** Per-thread cache of the last chunk and column asked for. */
    private static final class ChunkCache {

        private java.lang.ref.WeakReference<DeltaWorld> owner = new java.lang.ref.WeakReference<>(null);
        private int chunkX;
        private int chunkZ;
        private List<DeltaRaster> rasters;
        private int x = Integer.MIN_VALUE;
        private int z = Integer.MIN_VALUE;
        private Column column;
    }

    /** Reads the real (unwrapped) terrain for the mouth finder and placement. */
    private static final class RealTerrain implements TerrainSampler {

        private final NormalNoise rivers;
        private final double riverScale;
        private final DensityFunction continents;
        private final DensityFunction finalDensity;
        private final DeltaSettings world;
        private final double xzScale;
        private final int scanTop;
        private final int scanBottom;
        private final int scanStep;

        RealTerrain(
                NormalNoise rivers,
                double riverScale,
                DensityFunction continents,
                DensityFunction finalDensity,
                DeltaSettings world
        ) {
            this.rivers = rivers;
            this.riverScale = riverScale;
            this.continents = continents;
            this.finalDensity = world.flag("world.ground_scan_column_cache")
                    ? ColumnCache.wrapAll(finalDensity) : finalDensity;
            this.world = world;
            this.xzScale = world.num("world.rivers_xz_scale");
            this.scanTop = world.integer("world.ground_scan_top");
            this.scanBottom = world.integer("world.ground_scan_bottom");
            this.scanStep = world.integer("world.ground_scan_step");
        }

        @Override
        public double river(
                double x,
                double z
        ) {
            return rivers.getValue(x * xzScale, 0, z * xzScale) * riverScale;
        }

        @Override
        public double continents(
                double x,
                double z
        ) {
            return continents.compute(new DensityFunction.SinglePointContext((int) Math.floor(x), 0, (int) Math.floor(z)));
        }

        @Override
        public int groundHeight(
                int x,
                int z
        ) {
            return groundHeight(x, z, ValleyField.NONE);
        }

        @Override
        public int groundHeight(
                int x,
                int z,
                ValleyField valley
        ) {
            ValleyField before = PLANNING.get();
            PLANNING.set(valley);

            try {
                return scanGround(x, z);
            } finally {
                if (before == null) {
                    PLANNING.remove();
                } else {
                    PLANNING.set(before);
                }
            }
        }

        private int scanGround(
                int x,
                int z
        ) {
            int top = scanTop;
            int bottom = scanBottom;
            int coarse = scanStep;

            ColumnCache.startScan();

            for (int y = top; y > bottom; y -= coarse) {
                if (finalDensity.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0) {
                    for (int fine = Math.min(top, y + coarse - 1); fine > y; fine--) {
                        if (finalDensity.compute(new DensityFunction.SinglePointContext(x, fine, z)) > 0) {
                            return fine;
                        }
                    }

                    return y;
                }
            }

            return bottom;
        }
    }
}
