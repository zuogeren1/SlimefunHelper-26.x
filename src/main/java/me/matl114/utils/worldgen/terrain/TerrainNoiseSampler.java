package me.matl114.utils.worldgen.terrain;

//#if MC >= 260300
//$$ import net.minecraft.resources.Identifier;
//$$ import net.minecraft.util.context.ContextMap;
//$$ import net.minecraft.world.level.block.state.BlockState;
//$$ import net.minecraft.world.level.levelgen.Aquifer;
//$$ import net.minecraft.world.level.levelgen.Beardifier;
//$$ import net.minecraft.world.level.levelgen.NoiseChunk;
//$$ import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
//$$ import net.minecraft.world.level.levelgen.RandomState;
//$$ import net.minecraft.world.level.levelgen.blending.Blender;
//$$ import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
//$$ import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
//$$ import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
//$$ import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
//#endif
//#if MC >= 260400
//$$ import net.minecraft.world.level.block.Blocks;
//$$ import net.minecraft.world.level.levelgen.NoiseColumn;
//#endif
//#if MC >= 260400
//$$ final class TerrainNoiseSampler {
//$$     private static final int CELL_HEIGHT = 8;
//$$     // NoiseColumn marks solids with null, and 26.4 settings no longer carry a default block;
//$$     // this sampler serves the overworld generator, whose previous default block was stone.
//$$     private static final BlockState DEFAULT_BLOCK = Blocks.STONE.defaultBlockState();
//$$
//$$     private TerrainNoiseSampler() {}
//$$
//$$     static NoiseBlocks sample(
//$$             RandomState randomState,
//$$             NoiseGeneratorSettings settings,
//$$             Aquifer.FluidPicker fluidPicker,
//$$             int startX,
//$$             int startZ,
//$$             int width,
//$$             int minY,
//$$             int maxY) {
//$$         // Whole cells preserve the floating-point accumulation order of vanilla interpolation.
//$$         int sampleMinY = Math.floorDiv(minY, CELL_HEIGHT) * CELL_HEIGHT;
//$$         int sampleMaxY = Math.ceilDiv(maxY, CELL_HEIGHT) * CELL_HEIGHT;
//$$         DensityVolume volume = new DensityVolume(width, sampleMaxY - sampleMinY, width, startX, sampleMinY, startZ);
//$$         try (NoiseChunk sampler = new NoiseChunk(
//$$                 randomState,
//$$                 volume,
//$$                 ContextMap.EMPTY,
//$$                 settings.noiseRouter().finalDensity(),
//$$                 settings.aquifers().orElse(null),
//$$                 fluidPicker)) {
//$$             NoiseBlocks.Builder blocks = new NoiseBlocks.Builder(width, minY, maxY);
//$$             for (int z = 0; z < volume.sizeZ(); z++) {
//$$                 for (int x = 0; x < volume.sizeX(); x++) {
//$$                     NoiseColumn column = sampler.prepareColumn(x, z);
//$$                     for (int y = maxY - 1; y >= minY; y--) {
//$$                         BlockState state = column.getBlock(y);
//$$                         blocks.set(x, y, z, state == null ? DEFAULT_BLOCK : state);
//$$                     }
//$$                 }
//$$             }
//$$             return blocks.build();
//$$         }
//$$     }
//$$
//$$     static Aquifer aquifer(
//$$             RandomState randomState,
//$$             NoiseGeneratorSettings settings,
//$$             Aquifer.FluidPicker fluidPicker,
//$$             int startX,
//$$             int startZ,
//$$             int width,
//$$             int minY,
//$$             int maxY) {
//$$         if (settings.aquifers().isEmpty()) {
//$$             return Aquifer.createDisabled(fluidPicker);
//$$         }
//$$         // Deferred carving queries must not keep a buffer pool returned by NoiseChunk.close().
//$$         SamplerContext context = SamplerContext.builder()
//$$                 .setUserFields(ContextMap.builder().set(Beardifier.CONTEXT_KEY, null).build())
//$$                 .enableCaches()
//$$                 .build();
//$$         return settings.aquifers().orElseThrow().create(
//$$                 randomState.samplersWithContext(context),
//$$                 randomState.getOrCreateRandomFactory(Identifier.withDefaultNamespace("aquifer")),
//$$                 new DensityVolume(width, maxY - minY, width, startX, minY, startZ),
//$$                 fluidPicker);
//$$     }
//$$
//$$     static double preliminarySurface(RandomState randomState, NoiseGeneratorSettings settings, int x, int z) {
//$$         return randomState.getSampler(settings.aquifers().orElseThrow().surfaceLevel())
//$$                 .sampleValue(SamplerContext.EMPTY_UNCACHED, x, 0, z);
//$$     }
//$$ }
//#elseif MC >= 260300
//$$
//$$ final class TerrainNoiseSampler {
//$$     private static final int CELL_HEIGHT = 8;
//$$
//$$     private TerrainNoiseSampler() {}
//$$
//$$     static NoiseBlocks sample(
//$$             RandomState randomState,
//$$             NoiseGeneratorSettings settings,
//$$             Aquifer.FluidPicker fluidPicker,
//$$             int startX,
//$$             int startZ,
//$$             int width,
//$$             int minY,
//$$             int maxY) {
//$$         // Whole cells preserve the floating-point accumulation order of vanilla interpolation.
//$$         int sampleMinY = Math.floorDiv(minY, CELL_HEIGHT) * CELL_HEIGHT;
//$$         int sampleMaxY = Math.ceilDiv(maxY, CELL_HEIGHT) * CELL_HEIGHT;
//$$         DensityVolume volume = new DensityVolume(width, sampleMaxY - sampleMinY, width, startX, sampleMinY, startZ);
//$$         try (NoiseChunk sampler = new NoiseChunk(randomState, null, settings, fluidPicker, Blender.empty(), volume)) {
//$$             Aquifer aquifer = sampler.aquifer();
//$$             DensitySampler.Bound density = sampler.cachingSamplers().get(settings.noiseRouter().finalDensity());
//$$             BlockState defaultBlock = settings.defaultBlock();
//$$             NoiseBlocks.Builder blocks = new NoiseBlocks.Builder(width, minY, maxY);
//$$             try (ScopedDensityBuffer values = density.sampleVolume(volume)) {
//$$                 for (int z = 0; z < volume.sizeZ(); z++) {
//$$                     int blockZ = volume.blockZ(z);
//$$                     for (int x = 0; x < volume.sizeX(); x++) {
//$$                         int blockX = volume.blockX(x);
//$$                         for (int y = maxY - 1; y >= minY; y--) {
//$$                             float value = values.get(volume.indexUnchecked(x, y - sampleMinY, z));
//$$                             BlockState state = aquifer.computeSubstance(blockX, y, blockZ, value);
//$$                             blocks.set(x, y, z, state == null ? defaultBlock : state);
//$$                         }
//$$                     }
//$$                 }
//$$             }
//$$             return blocks.build();
//$$         }
//$$     }
//$$
//$$     static Aquifer aquifer(
//$$             RandomState randomState,
//$$             NoiseGeneratorSettings settings,
//$$             Aquifer.FluidPicker fluidPicker,
//$$             int startX,
//$$             int startZ,
//$$             int width,
//$$             int minY,
//$$             int maxY) {
//$$         if (settings.aquifers().isEmpty()) {
//$$             return Aquifer.createDisabled(fluidPicker);
//$$         }
//$$         // Deferred carving queries must not keep a buffer pool returned by NoiseChunk.close().
//$$         SamplerContext context = SamplerContext.builder()
//$$                 .setUserFields(ContextMap.builder().set(Beardifier.CONTEXT_KEY, null).build())
//$$                 .enableCaches()
//$$                 .build();
//$$         return settings.aquifers().orElseThrow().create(
//$$                 randomState.samplersWithContext(context),
//$$                 randomState.getOrCreateRandomFactory(Identifier.withDefaultNamespace("aquifer")),
//$$                 new DensityVolume(width, maxY - minY, width, startX, minY, startZ),
//$$                 fluidPicker);
//$$     }
//$$
//$$     static double preliminarySurface(RandomState randomState, NoiseGeneratorSettings settings, int x, int z) {
//$$         return randomState.getSampler(settings.aquifers().orElseThrow().surfaceLevel())
//$$                 .sampleValue(SamplerContext.EMPTY_UNCACHED, x, 0, z);
//$$     }
//$$ }
//#else
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.jetbrains.annotations.Nullable;

/** Exposes vanilla's protected per-block sample so a sampler can cover only some cell rows. */
final class TerrainNoiseSampler extends NoiseChunk {
    TerrainNoiseSampler(
            int horizontalCellCount,
            RandomState randomState,
            int startBlockX,
            int startBlockZ,
            NoiseSettings shape,
            DensityFunctions.BeardifierOrMarker beardifying,
            NoiseGeneratorSettings settings,
            Aquifer.FluidPicker fluidLevelSampler) {
        super(
                horizontalCellCount,
                randomState,
                startBlockX,
                startBlockZ,
                shape,
                beardifying,
                settings,
                fluidLevelSampler,
                Blender.empty());
    }

    @Nullable
    BlockState sample() {
        return getInterpolatedState();
    }
}
//#endif
