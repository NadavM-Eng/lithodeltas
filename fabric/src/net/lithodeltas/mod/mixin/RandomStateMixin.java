package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.lithodeltas.mod.DeltaRiverInput;
import net.lithodeltas.mod.DeltaWorld;
import net.lithodeltas.mod.LithoDeltasMod;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * Wraps every new RandomState's terrain functions with the deltas (see DeltaWorld).
 */
@Mixin(RandomState.class)
public abstract class RandomStateMixin {

    @Shadow
    @Final
    @Mutable
    private NoiseRouter router;

    @Shadow
    @Final
    @Mutable
    private Climate.Sampler sampler;

    /**
     * Before a RandomState is built from noise settings, widen Lithosphere's rivers in them.
     *
     * Args:
     *     settings
     *         The noise settings.
     *
     * Returns:
     *     The settings to build from.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    @ModifyVariable(method = "create(Lnet/minecraft/world/level/levelgen/NoiseGeneratorSettings;Lnet/minecraft/core/HolderGetter;J)Lnet/minecraft/world/level/levelgen/RandomState;",
            at = @At("HEAD"), argsOnly = true)
    private static NoiseGeneratorSettings lithodeltas$widenRivers(
            NoiseGeneratorSettings settings
    ) {
        return DeltaWorld.widenSettings(settings, LithoDeltasMod.settings());
    }

    /**
     * After the RandomState is built, swap in the delta-aware router and climate sampler.
     *
     * Args:
     *     settings
     *         The noise settings.
     *     noises
     *         Noise parameter lookup.
     *     seed
     *         World seed.
     *     callback
     *         Mixin callback.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Replaces this RandomState's router and sampler.
     *
     * Raises:
     *     None
     */
    @Inject(method = "<init>", at = @At("TAIL"))
    private void lithodeltas$installDeltas(
            NoiseGeneratorSettings settings,
            HolderGetter<NormalNoise.NoiseParameters> noises,
            long seed,
            CallbackInfo callback
    ) {
        DeltaWorld.Installed installed = DeltaWorld.install((RandomState) (Object) this, settings, router, seed,
                LithoDeltasMod.settings(), sampler);

        DeltaRiverInput.Slot slot = DeltaWorld.takePendingSlot();

        if (installed != null) {
            this.router = installed.router();
            this.sampler = installed.sampler();
            DeltaWorld.of((RandomState) (Object) this).attach(slot);
        }
    }
}
