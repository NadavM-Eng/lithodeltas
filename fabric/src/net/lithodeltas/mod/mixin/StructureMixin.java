package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.lithodeltas.mod.DeltaWorld;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * The delta's terrain takes priority over structures that reshape the ground (villages,
 * outposts and their roads raise land bars across the channels): such a structure is not
 * placed where it would overlap delta land or water. Structures that do not reshape the
 * ground (shipwrecks, ruins) are left alone.
 */
@Mixin(Structure.class)
public abstract class StructureMixin {

    /**
     * Drop a ground-reshaping structure that overlaps a delta.
     *
     * Args:
     *     (Structure.generate's arguments)
     *     callback
     *         Mixin callback with the structure start.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May replace the start with an invalid one.
     *
     * Raises:
     *     None
     */
    @Inject(method = "generate", at = @At("RETURN"), cancellable = true)
    private void lithodeltas$keepOffDeltas(
            Holder<Structure> holder,
            ResourceKey<Level> dimension,
            RegistryAccess registries,
            ChunkGenerator generator,
            BiomeSource biomeSource,
            RandomState randomState,
            StructureTemplateManager templates,
            long seed,
            ChunkPos chunkPos,
            int references,
            LevelHeightAccessor height,
            java.util.function.Predicate<Holder<Biome>> validBiome,
            CallbackInfoReturnable<StructureStart> callback
    ) {
        StructureStart start = callback.getReturnValue();
        Structure self = (Structure) (Object) this;

        if (start == null || !start.isValid() || self.terrainAdaptation() == TerrainAdjustment.NONE) {
            return;
        }

        DeltaWorld world = DeltaWorld.of(randomState);

        if (world != null && world.overlapsDelta(start.getBoundingBox().minX(), start.getBoundingBox().minZ(),
                start.getBoundingBox().maxX(), start.getBoundingBox().maxZ())) {
            callback.setReturnValue(StructureStart.INVALID_START);
        }
    }
}
