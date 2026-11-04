package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.lithodeltas.mod.DeltaWorld;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;

/**
 * Before biome features: repair holes under delta water. After them: paint the lab's surfaces
 * again (biome features such as coarse dirt / packed mud disks paint over the delta) and place
 * the lab's plants.
 */
@Mixin(ChunkGenerator.class)
public abstract class DecorationMixin {

    /**
     * Fill holes under delta channels before features are placed.
     *
     * Args:
     *     level
     *         Generation region.
     *     chunk
     *         The chunk.
     *     structures
     *         Structure manager.
     *     callback
     *         Mixin callback.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places blocks.
     *
     * Raises:
     *     None
     */
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void lithodeltas$repair(
            WorldGenLevel level,
            ChunkAccess chunk,
            StructureManager structures,
            CallbackInfo callback
    ) {
        DeltaWorld world = DeltaWorld.of(level.getLevel().getChunkSource().randomState());

        if (world != null) {
            world.painter().repair(level, chunk);
        }
    }

    /**
     * Place the lab's plants after the biome's own features.
     *
     * Args:
     *     level
     *         Generation region.
     *     chunk
     *         The chunk.
     *     structures
     *         Structure manager.
     *     callback
     *         Mixin callback.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Places blocks.
     *
     * Raises:
     *     None
     */
    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void lithodeltas$plants(
            WorldGenLevel level,
            ChunkAccess chunk,
            StructureManager structures,
            CallbackInfo callback
    ) {
        DeltaWorld world = DeltaWorld.of(level.getLevel().getChunkSource().randomState());

        if (world != null) {
            boolean[] skip = world.painter().structureColumns(structures, chunk);

            world.painter().flattenLand(level, chunk, skip);
            world.painter().paintSurface(chunk, skip);
            world.painter().plant(level, chunk, skip);
        }
    }
}
