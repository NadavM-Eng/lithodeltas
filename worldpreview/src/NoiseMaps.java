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
import java.io.*;
import java.nio.file.*;
import java.util.*;
public class NoiseMaps {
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
    var rivers = rs.getOrCreateNoise(ResourceKey.create(Registries.NOISE, Identifier.parse("lithosphere:rivers")));
    DensityFunction cont = rs.router().continents();
    DensityFunction depth = rs.router().depth();
    int x0 = Integer.parseInt(a[2]), z0 = Integer.parseInt(a[3]), n = Integer.parseInt(a[4]), step = Integer.parseInt(a[5]);
    long t = System.currentTimeMillis();
    try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[6])))) {
      out.writeInt(n);
      for (int iz = 0; iz < n; iz++) for (int ix = 0; ix < n; ix++) {
        int x = x0 + ix * step, z = z0 + iz * step;
        out.writeFloat((float) rivers.getValue(x * 0.7, 0, z * 0.7));
        out.writeFloat((float) cont.compute(new DensityFunction.SinglePointContext(x, 0, z)));
      }
    }
    System.out.println("done in " + (System.currentTimeMillis() - t) + " ms");
  }
}
