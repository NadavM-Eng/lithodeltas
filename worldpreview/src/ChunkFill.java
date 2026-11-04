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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.lithodeltas.mod.*;
import net.lithodeltas.delta.DeltaSettings;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
/** Offline chunk terrain fill (the same cell loop as Minecraft's NoiseBasedChunkGenerator), with or without deltas. Writes per-column top y and water. */
public class ChunkFill {
  static Method STATE; static DensityFunctions.BeardifierOrMarker BEARD;
  public static void main(String[] a) throws Exception {
    SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
    PackRepository repo = ServerPacksSource.createPackRepository(Path.of(a[0]), new DirectoryValidator(p -> true));
    repo.reload(); repo.setSelected(List.of("vanilla", "file/lithosphere.zip"));
    var rm = new MultiPackResourceManager(PackType.SERVER_DATA, repo.openAllSelected());
    LayeredRegistryAccess<RegistryLayer> layered = RegistryLayer.createRegistryAccess();
    var pending = TagLoader.loadTagsForExistingRegistries(rm, layered.getLayer(RegistryLayer.STATIC));
    var lookups = TagLoader.buildUpdatedLookups(layered.getAccessForLoading(RegistryLayer.WORLDGEN), pending);
    RegistryAccess.Frozen wg = RegistryDataLoader.load(rm, lookups, RegistryDataLoader.WORLDGEN_REGISTRIES, Runnable::run).join();
    var settings = wg.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
    long seed = Long.parseLong(a[1]);
    RandomState rs = RandomState.create(settings, wg.lookupOrThrow(Registries.NOISE), seed);
    if (a[2].startsWith("pass")) {
      var r = rs.router(); String k = a[2];
      DensityFunction c = k.contains("C") ? new DeltaDensity(r.continents(), null, DeltaDensity.Kind.CONTINENTS) : r.continents();
      DensityFunction ps = k.contains("S") ? new DeltaDensity(r.preliminarySurfaceLevel(), null, DeltaDensity.Kind.SURFACE) : r.preliminarySurfaceLevel();
      DensityFunction f = k.contains("F") ? new DeltaDensity(r.finalDensity(), null, DeltaDensity.Kind.FINAL) : r.finalDensity();
      var rf = RandomState.class.getDeclaredField("router"); rf.setAccessible(true);
      rf.set(rs, new NoiseRouter(r.barrierNoise(), r.fluidLevelFloodednessNoise(), r.fluidLevelSpreadNoise(), r.lavaNoise(), r.temperature(), r.vegetation(), c, r.erosion(), r.depth(), r.ridges(), ps, f, r.veinToggle(), r.veinRidged(), r.veinGap()));
    } else if (!a[2].equals("none")) {
      var mod = new DeltaWorld.Settings(DeltaSettings.load(Path.of(a[2])), DeltaSettings.load(Path.of(a[3])));
      var installed = DeltaWorld.install(rs, settings, rs.router(), seed, mod);
      var rf = RandomState.class.getDeclaredField("router"); rf.setAccessible(true); rf.set(rs, installed.router());
      var sf = RandomState.class.getDeclaredField("sampler"); sf.setAccessible(true); sf.set(rs, installed.sampler());
    }
    var bf = Class.forName("net.minecraft.world.level.levelgen.DensityFunctions$BeardifierMarker").getDeclaredField("INSTANCE"); bf.setAccessible(true); BEARD = (DensityFunctions.BeardifierOrMarker) bf.get(null);
    STATE = NoiseChunk.class.getDeclaredMethod("getInterpolatedState"); STATE.setAccessible(true);
    int cx0 = Math.floorDiv(Integer.parseInt(a[4]), 16), cz0 = Math.floorDiv(Integer.parseInt(a[5]), 16), chunks = Integer.parseInt(a[6]);
    int n = chunks * 16;
    short[] top = new short[n * n]; byte[] wet = new byte[n * n];
    long t = System.currentTimeMillis();
    // plan first (single thread)
    fill(rs, settings, cx0 + chunks / 2, cz0 + chunks / 2, null, null, 0, 0, 0);
    System.out.println("first chunk (with planning) " + (System.currentTimeMillis() - t) + " ms");
    long t1 = System.currentTimeMillis();
    java.util.stream.IntStream.range(0, chunks * chunks).parallel().forEach(i -> {
      try { fill(rs, settings, cx0 + i % chunks, cz0 + i / chunks, top, wet, n, (i % chunks) * 16, (i / chunks) * 16); } catch (Exception e) { throw new RuntimeException(e); }
    });
    System.out.println("filled " + chunks * chunks + " chunks in " + (System.currentTimeMillis() - t1) + " ms");
    try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[7])))) {
      out.writeInt(n); for (int i = 0; i < n * n; i++) { out.writeShort(top[i]); out.writeByte(wet[i]); }
    }
  }
  static void fill(RandomState rs, NoiseGeneratorSettings settings, int chunkX, int chunkZ, short[] top, byte[] wet, int n, int ox, int oz) throws Exception {
    var ns = settings.noiseSettings();
    int cw = ns.getCellWidth(), ch = ns.getCellHeight(), cells = 16 / cw, cellsY = ns.height() / ch, minCellY = Math.floorDiv(ns.minY(), ch);
    Aquifer.FluidStatus lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
    Aquifer.FluidStatus water = new Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
    Aquifer.FluidPicker picker = (x, y, z) -> y < Math.min(-54, settings.seaLevel()) ? lava : water;
    NoiseChunk nc = new NoiseChunk(cells, rs, chunkX * 16, chunkZ * 16, ns, BEARD, settings, picker, Blender.empty());
    int[] topY = new int[256]; boolean[] isWet = new boolean[256]; Arrays.fill(topY, Integer.MIN_VALUE);
    nc.initializeForFirstCellX();
    for (int cellX = 0; cellX < cells; cellX++) {
      nc.advanceCellX(cellX);
      for (int cellZ = 0; cellZ < cells; cellZ++) {
        for (int cellY = cellsY - 1; cellY >= 0; cellY--) {
          nc.selectCellYZ(cellY, cellZ);
          for (int yIn = ch - 1; yIn >= 0; yIn--) {
            int y = (minCellY + cellY) * ch + yIn;
            nc.updateForY(y, (double) yIn / ch);
            for (int xIn = 0; xIn < cw; xIn++) {
              int x = chunkX * 16 + cellX * cw + xIn;
              nc.updateForX(x, (double) xIn / cw);
              for (int zIn = 0; zIn < cw; zIn++) {
                int z = chunkZ * 16 + cellZ * cw + zIn;
                nc.updateForZ(z, (double) zIn / cw);
                BlockState s = (BlockState) STATE.invoke(nc);
                if (s == null) s = settings.defaultBlock();
                int col = (cellX * cw + xIn) + (cellZ * cw + zIn) * 16;
                if (topY[col] == Integer.MIN_VALUE && !s.isAir()) {
                  if (s.getFluidState().isEmpty()) topY[col] = y; else isWet[col] = true;
                }
              }
            }
          }
        }
      }
      nc.swapSlices();
    }
    nc.stopInterpolation();
    if (top != null) for (int col = 0; col < 256; col++) { int i = (oz + col / 16) * n + ox + col % 16; top[i] = (short) topY[col]; wet[i] = (byte) (isWet[col] ? 1 : 0); }
  }
}
