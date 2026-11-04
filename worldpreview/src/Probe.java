import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.repository.*;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.RegistryLayer;
import net.minecraft.tags.TagLoader;
import java.nio.file.*;
import java.util.*;
public class Probe {
  public static void main(String[] a) throws Exception {
    SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
    PackRepository repo = ServerPacksSource.createPackRepository(Path.of(a[0]), new DirectoryValidator(p -> true));
    repo.reload();
    System.out.println("available " + repo.getAvailableIds());
  }
}
