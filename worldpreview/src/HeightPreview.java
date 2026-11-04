import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.repository.*;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.*;
import net.minecraft.server.RegistryLayer;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.LevelHeightAccessor;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public class HeightPreview {
  public static void main(String[] a) throws Exception {
    SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();

    PackRepository repo = ServerPacksSource.createPackRepository(Path.of(a[0]), new DirectoryValidator(p -> true));
    repo.reload();
    repo.setSelected(List.of("vanilla", "file/lithosphere.zip"));
    var rm = new MultiPackResourceManager(PackType.SERVER_DATA, repo.openAllSelected());
    LayeredRegistryAccess<RegistryLayer> layered = RegistryLayer.createRegistryAccess();
    var pending = TagLoader.loadTagsForExistingRegistries(rm, layered.getLayer(RegistryLayer.STATIC));
    var lookups = TagLoader.buildUpdatedLookups(layered.getAccessForLoading(RegistryLayer.WORLDGEN), pending);
    var wanted = Set.of(Registries.NOISE, Registries.DENSITY_FUNCTION, Registries.NOISE_SETTINGS);
    List<RegistryDataLoader.RegistryData<?>> data = new ArrayList<>();
    data.addAll(RegistryDataLoader.WORLDGEN_REGISTRIES);
    RegistryAccess.Frozen worldgen = RegistryDataLoader.load(rm, lookups, data, Runnable::run).join();
    var settingsReg = worldgen.lookupOrThrow(Registries.NOISE_SETTINGS);
    Holder<NoiseGeneratorSettings> settings = settingsReg.getOrThrow(NoiseGeneratorSettings.OVERWORLD);
    long seed = Long.parseLong(a[1]);
    RandomState rs = RandomState.create(settings.value(), worldgen.lookupOrThrow(Registries.NOISE), seed);
    Biome biome = new Biome.BiomeBuilder().hasPrecipitation(true).temperature(0.5f).downfall(0.5f)
        .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0x3f76e4).build())
        .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build();
    var gen = new NoiseBasedChunkGenerator(new FixedBiomeSource(Holder.direct(biome)), settings);
    var ns = settings.value().noiseSettings();
    LevelHeightAccessor h = LevelHeightAccessor.create(ns.minY(), ns.height());
    int x0 = Integer.parseInt(a[2]), z0 = Integer.parseInt(a[3]), n = Integer.parseInt(a[4]), step = Integer.parseInt(a[5]);
    System.out.println("sea level " + gen.getSeaLevel() + " minY " + ns.minY() + " height " + ns.height());
    long t = System.currentTimeMillis();
    short[] floor = new short[n * n];
    java.util.stream.IntStream.range(0, n).parallel().forEach(iz -> {
      for (int ix = 0; ix < n; ix++) {
        floor[iz * n + ix] = (short) gen.getBaseHeight(x0 + ix * step, z0 + iz * step, Heightmap.Types.OCEAN_FLOOR_WG, h, rs);
      }
    });
    try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[6])))) {
      out.writeInt(n);
      for (short v : floor) out.writeShort(v);
    }
    System.out.println("done in " + (System.currentTimeMillis() - t) + " ms");
  }
}
