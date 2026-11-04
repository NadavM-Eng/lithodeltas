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
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.lithodeltas.world.*;
import net.lithodeltas.delta.DeltaSettings;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Offline check: run the mouth finder on a real world seed and print/plot the mouths. */
public class MouthScan {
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
    RandomState rs = RandomState.create(settings.value(), wg.lookupOrThrow(Registries.NOISE), Long.parseLong(a[1]));
    NormalNoise rivers = rs.getOrCreateNoise(ResourceKey.create(Registries.NOISE, Identifier.parse("lithosphere:rivers")));
    DensityFunction cont = rs.router().continents();
    net.minecraft.world.level.biome.Biome biome = new net.minecraft.world.level.biome.Biome.BiomeBuilder().hasPrecipitation(true).temperature(0.5f).downfall(0.5f)
        .specialEffects(new net.minecraft.world.level.biome.BiomeSpecialEffects.Builder().waterColor(0x3f76e4).build())
        .mobSpawnSettings(net.minecraft.world.level.biome.MobSpawnSettings.EMPTY).generationSettings(net.minecraft.world.level.biome.BiomeGenerationSettings.EMPTY).build();
    var gen = new NoiseBasedChunkGenerator(new net.minecraft.world.level.biome.FixedBiomeSource(Holder.direct(biome)), settings);
    var ns = settings.value().noiseSettings();
    var heightAccess = net.minecraft.world.level.LevelHeightAccessor.create(ns.minY(), ns.height());
    TerrainSampler sampler = new TerrainSampler() {
      public int groundHeight(int x, int z) { return gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, heightAccess, rs) - 1; }
      public double river(double x, double z) { return rivers.getValue(x * 0.7, 0, z * 0.7); }
      public double continents(double x, double z) { return cont.compute(new DensityFunction.SinglePointContext((int) Math.floor(x), 0, (int) Math.floor(z))); }
    };
    DeltaSettings ms = DeltaSettings.load(Path.of(a[2]));
    int minX = Integer.parseInt(a[3]), minZ = Integer.parseInt(a[4]), size = Integer.parseInt(a[5]);
    long t = System.currentTimeMillis();
    List<RiverMouth> mouths = new MouthFinder(sampler, ms).find(minX, minZ, minX + size, minZ + size);
    System.out.println("scan " + size + "x" + size + " took " + (System.currentTimeMillis() - t) + " ms, mouths " + mouths.size());
    try (PrintWriter out = new PrintWriter(a[6])) {
      for (RiverMouth m : mouths) {
        String line = String.format(Locale.ROOT, "%.0f %.0f river %.2f %.2f sea %.2f %.2f width %.1f", m.position().x(), m.position().z(),
            m.riverDirection().x(), m.riverDirection().z(), m.seaDirection().x(), m.seaDirection().z(), m.width());
        System.out.println(line); out.println(line);
      }
    }
  }
}
