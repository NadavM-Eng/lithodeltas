package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.lithodeltas.mod.DeltaWorld;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Before the surface rules run: give delta land the upstream land biome.
 * After they run: paint the lab's surfaces on the delta.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class SurfaceMixin {

    /**
     * Paint delta biomes before the surface is built.
     *
     * Args:
     *     region
     *         Generation region.
     *     structures
     *         Structure manager.
     *     state
     *         The world's RandomState.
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
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At("HEAD"))
    private void lithodeltas$biomes(
            WorldGenRegion region,
            StructureManager structures,
            RandomState state,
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
     *     region
     *         Generation region.
     *     structures
     *         Structure manager.
     *     state
     *         The world's RandomState.
     *     chunk
     *         The chunk.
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
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At("TAIL"))
    private void lithodeltas$surface(
            WorldGenRegion region,
            StructureManager structures,
            RandomState state,
            ChunkAccess chunk,
            CallbackInfo callback
    ) {
        DeltaWorld world = DeltaWorld.of(state);

        if (world != null) {
            world.painter().paintSurface(chunk);
        }
    }
}
