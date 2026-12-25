package me.matl114.mixins.fix;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.world.level.chunk.ChunkGenerator;
//#if MC >= 260400
//$$ import net.minecraft.world.level.levelgen.VerticalAnchor;
//#else
import net.minecraft.world.level.levelgen.WorldGenerationContext;
//#endif
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Environment(EnvType.CLIENT)
//#if MC >= 260400
//$$ @Mixin(VerticalAnchor.Context.class)
//$$ public abstract class HeightContextNullFix {
//$$
//$$     @WrapOperation(
//$$             method = "from(Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/LevelHeightAccessor;)Lnet/minecraft/world/level/levelgen/VerticalAnchor$Context;",
//$$             at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getMinY()I"))
//$$     private static int onMinY(ChunkGenerator instance, Operation<Integer> original) {
//$$         return instance == null ? -9999999 : original.call(instance);
//$$     }
//$$
//$$     @WrapOperation(
//$$             method = "from(Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/LevelHeightAccessor;)Lnet/minecraft/world/level/levelgen/VerticalAnchor$Context;",
//$$             at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getGenDepth()I"))
//$$     private static int onHeight(ChunkGenerator instance, Operation<Integer> original) {
//$$         return instance == null ? 100000000 : original.call(instance);
//$$     }
//$$
//$$     @WrapOperation(
//$$             method = "from(Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/LevelHeightAccessor;)Lnet/minecraft/world/level/levelgen/VerticalAnchor$Context;",
//$$             at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getSeaLevel()I"))
//$$     private static int onSeaLevel(ChunkGenerator instance, Operation<Integer> original) {
//$$         return instance == null ? 0 : original.call(instance);
//$$     }
//$$ }
//#else
@Mixin(WorldGenerationContext.class)
public abstract class HeightContextNullFix {

    @WrapOperation(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getMinY()I"))
    private int onMinY(ChunkGenerator instance, Operation<Integer> original) {
        return instance == null ? -9999999 : original.call(instance);
    }

    @WrapOperation(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getGenDepth()I"))
    private int onHeight(ChunkGenerator instance, Operation<Integer> original) {
        return instance == null ? 100000000 : original.call(instance);
    }

    //#if MC >= 260300
    //$$ // 26.3 起该构造器额外读取 generator.getSeaLevel()，此处一并兜底 null，与 getMinY/getGenDepth 保持一致
    //$$ @WrapOperation(
    //$$         method = "<init>(Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/LevelHeightAccessor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;getSeaLevel()I"))
    //$$ private int onSeaLevel(ChunkGenerator instance, Operation<Integer> original) {
    //$$     return instance == null ? 0 : original.call(instance);
    //$$ }
    //#endif
}
//#endif
