import net.lithodeltas.delta.*;
import java.nio.file.*;
import java.io.*;
/** Dump a lab delta turned to a real mouth: x z surface region height per delta cell. */
public class Overlay {
  public static void main(String[] a) throws Exception {
    var gen = new DeltaGenerator(DeltaSettings.load(Path.of(a[0])));
    var m = gen.generate(Long.parseLong(a[1])).map();
    double px = Double.parseDouble(a[2]), pz = Double.parseDouble(a[3]), fx = Double.parseDouble(a[4]), fz = Double.parseDouble(a[5]);
    double sx = -fz, sz = fx;
    try (PrintWriter out = new PrintWriter(a[6])) {
      for (int row = 0; row < m.depth; row++) for (int col = 0; col < m.width; col++) {
        int k = m.index(col, row);
        if (m.region[k] == TerrainMap.REGION_MAINLAND && m.surface[k] != TerrainMap.CHANNEL) continue;
        double lx = m.worldX(col), lz = m.worldZ(row);
        out.printf("%.1f %.1f %d %d%n", px + lx * sx + lz * fx, pz + lx * sz + lz * fz, m.surface[k], m.height[k]);
      }
    }
  }
}
