import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.repository.*;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.minecraft.resources.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.*;
import net.minecraft.server.RegistryLayer;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.LevelHeightAccessor;
import net.lithodeltas.mod.*;
import net.lithodeltas.delta.DeltaSettings;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Offline: the world's terrain heights with the mod's deltas installed, as the game would generate them. */
public class WorldDeltaPreview {
  public static void main(String[] a) throws Exception {
    SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
    PackRepository repo = ServerPacksSource.createPackRepository(Path.of(a[0]), new DirectoryValidator(p -> true));
    repo.reload(); repo.setSelected(List.of("vanilla", "file/lithosphere.zip"));
    var rm = new MultiPackResourceManager(PackType.SERVER_DATA, repo.openAllSelected());
    LayeredRegistryAccess<RegistryLayer> layered = RegistryLayer.createRegistryAccess();
    var pending = TagLoader.loadTagsForExistingRegistries(rm, layered.getLayer(RegistryLayer.STATIC));
    var lookups = TagLoader.buildUpdatedLookups(layered.getAccessForLoading(RegistryLayer.WORLDGEN), pending);
    RegistryAccess.Frozen wg = RegistryDataLoader.load(rm, lookups, RegistryDataLoader.WORLDGEN_REGISTRIES, Runnable::run).join();
    var settings = wg.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
    long seed = Long.parseLong(a[1]);
    RandomState rs = RandomState.create(settings.value(), wg.lookupOrThrow(Registries.NOISE), seed);
    var mod = new DeltaWorld.Settings(DeltaSettings.load(Path.of(a[2])), DeltaSettings.load(Path.of(a[3])));
    var installed = DeltaWorld.install(rs, settings.value(), rs.router(), seed, mod);
    var rf = RandomState.class.getDeclaredField("router"); rf.setAccessible(true); if (System.getenv("NODELTA") == null) rf.set(rs, installed.router());
    if (System.getenv("PASSTHROUGH") != null) { var r = rs.router(); rf.set(rs, new NoiseRouter(r.barrierNoise(), r.fluidLevelFloodednessNoise(), r.fluidLevelSpreadNoise(), r.lavaNoise(), r.temperature(), r.vegetation(), r.continents(), r.erosion(), r.depth(), r.ridges(), r.preliminarySurfaceLevel(), new DeltaDensity(r.finalDensity(), null, DeltaDensity.Kind.FINAL), r.veinToggle(), r.veinRidged(), r.veinGap())); }
    var sf = RandomState.class.getDeclaredField("sampler"); sf.setAccessible(true); sf.set(rs, installed.sampler());
    Biome biome = new Biome.BiomeBuilder().hasPrecipitation(true).temperature(0.5f).downfall(0.5f)
        .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0x3f76e4).build())
        .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build();
    var gen = new NoiseBasedChunkGenerator(new FixedBiomeSource(Holder.direct(biome)), settings);
    var ns = settings.value().noiseSettings();
    LevelHeightAccessor h = LevelHeightAccessor.create(ns.minY(), ns.height());
    int x0 = Integer.parseInt(a[4]), z0 = Integer.parseInt(a[5]), n = Integer.parseInt(a[6]), step = Integer.parseInt(a[7]);
    long t = System.currentTimeMillis();
    var world = installed.router().finalDensity();
    // warm up: plan deltas once (single thread) so the timing below is terrain only
    rs.router().finalDensity().compute(new DensityFunction.SinglePointContext(x0 + n * step / 2, 62, z0 + n * step / 2));
    System.out.println("planning took " + (System.currentTimeMillis() - t) + " ms");
    for (int rep = 0; rep < 3; rep++) {
      long b0 = System.nanoTime();
      for (int i = 0; i < 20; i++) gen.getBaseHeight(-2400 + i * 3, 3270, Heightmap.Types.OCEAN_FLOOR_WG, h, rs);
      long b1 = System.nanoTime();
      for (int i = 0; i < 20; i++) gen.getBaseHeight(-2000 + i * 3, 4000 + i, Heightmap.Types.OCEAN_FLOOR_WG, h, rs);
      long b2 = System.nanoTime();
      System.out.println("per column: in delta " + (b1 - b0) / 20e6 + " ms, far away " + (b2 - b1) / 20e6 + " ms");
    }
    if (n == 0) return;
    short[] floor = new short[n * n];
    java.util.stream.IntStream.range(0, n).parallel().forEach(iz -> {
      for (int ix = 0; ix < n; ix++)
        floor[iz * n + ix] = (short) (gen.getBaseHeight(x0 + ix * step, z0 + iz * step, Heightmap.Types.OCEAN_FLOOR_WG, h, rs) - 1);
    });
    try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[8])))) {
      out.writeInt(n); for (short v : floor) out.writeShort(v);
    }
    System.out.println("done in " + (System.currentTimeMillis() - t) + " ms");
  }
}
