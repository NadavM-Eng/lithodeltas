package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.lithodeltas.mod.DeltaWorld;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;

/**
 * Thins the land biome's own trees on delta land (the biome's decoration runs on the delta
 * like anywhere else, so a forest biome would cover the delta in trees).
 */
@Mixin(TreeFeature.class)
public abstract class TreeMixin {

    /**
     * Skip a tree on delta land unless the delta allows it.
     *
     * Args:
     *     context
     *         Where and how the tree would be placed.
     *     callback
     *         Mixin callback (returns false = no tree).
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May cancel the tree.
     *
     * Raises:
     *     None
     */
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void lithodeltas$thinTrees(
            FeaturePlaceContext<TreeConfiguration> context,
            CallbackInfoReturnable<Boolean> callback
    ) {
        DeltaWorld world = DeltaWorld.of(context.level().getLevel().getChunkSource().randomState());

        if (world != null && !world.painter().allowsBiomeTree(context.origin().getX(), context.origin().getZ())) {
            callback.setReturnValue(false);
        }
    }
}
