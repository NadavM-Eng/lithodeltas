package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.lithodeltas.mod.DeltaWorld;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * When a chunk's biomes are made: give delta land the upstream land biome (here, not at the
 * surface step, so neighbouring chunks never see the beach biome at their edges).
 * After the surface rules run (the overload C2ME calls directly): paint the lab's surfaces.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class SurfaceMixin {

    /**
     * Paint delta biomes right after the chunk's biomes are generated.
     *
     * Args:
     *     blender
     *         Old-chunk blender.
     *     state
     *         The world's RandomState.
     *     structures
     *         Structure manager.
     *     chunk
     *         The chunk.
     *     callback
     *         Mixin callback.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes chunk biomes.
     *
     * Raises:
     *     None
     */
    @Inject(method = "doCreateBiomes", at = @At("TAIL"))
    private void lithodeltas$biomes(
            net.minecraft.world.level.levelgen.blending.Blender blender,
            RandomState state,
            StructureManager structures,
            ChunkAccess chunk,
            CallbackInfo callback
    ) {
        DeltaWorld world = DeltaWorld.of(state);

        if (world != null) {
            NoiseBasedChunkGenerator self = (NoiseBasedChunkGenerator) (Object) this;
            world.painter().paintBiomes(chunk, self.getBiomeSource(), state.sampler());
        }
    }

    /**
     * Paint the lab's surfaces after the surface rules.
     *
     * Args:
     *     chunk
     *         The chunk.
     *     context
     *         Generation context.
     *     state
     *         The world's RandomState.
     *     structures
     *         Structure manager.
     *     biomes
     *         Biome manager.
     *     blender
     *         Old-chunk blender.
     *     possible
     *         Possible biomes.
     *     callback
     *         Mixin callback.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes top blocks.
     *
     * Raises:
     *     None
     */
    @Inject(method = "buildSurface(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/biome/BiomeManager;Lnet/minecraft/world/level/levelgen/blending/Blender;Ljava/util/Set;)V",
            at = @At("TAIL"))
    private void lithodeltas$surface(
            ChunkAccess chunk,
            net.minecraft.world.level.levelgen.WorldGenerationContext context,
            RandomState state,
            StructureManager structures,
            net.minecraft.world.level.biome.BiomeManager biomes,
            net.minecraft.world.level.levelgen.blending.Blender blender,
            java.util.Set<?> possible,
            CallbackInfo callback
    ) {
        DeltaWorld world = DeltaWorld.of(state);

        if (world != null) {
            world.painter().paintSurface(chunk);
        }
    }
}
