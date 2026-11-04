import com.mojang.serialization.MapCodec;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
/** Offline stand-in for Still Life's still_life:z density type: the block z coordinate. */
public final class ZFunction implements DensityFunction.SimpleFunction {
  public static final ZFunction INSTANCE = new ZFunction();
  public static final KeyDispatchDataCodec<ZFunction> CODEC = KeyDispatchDataCodec.of(MapCodec.unit(INSTANCE));
  public double compute(DensityFunction.FunctionContext c) { return c.blockZ(); }
  public double minValue() { return -3.0E7; }
  public double maxValue() { return 3.0E7; }
  public KeyDispatchDataCodec<? extends DensityFunction> codec() { return CODEC; }
}
