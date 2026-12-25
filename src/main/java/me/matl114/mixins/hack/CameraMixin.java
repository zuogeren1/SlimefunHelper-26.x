package me.matl114.mixins.hack;

import me.matl114.hacks.modules.render.NoRender;
import net.minecraft.client.Camera;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class CameraMixin {
    // 26.4.1 的流体雾判定收进 Camera#calculateFogType（private）并在 update 时缓存到 fogType，
    // 等价于旧版 getFluidInCamera 的返回值；在源头返回 NONE 才能同时影响 FOV 修正与雾渲染。
    //#if MC >= 260400
    //$$ @Inject(method = "calculateFogType", at = @At("HEAD"), cancellable = true)
    //#else
    @Inject(method = "getFluidInCamera", at = @At("HEAD"), cancellable = true)
    //#endif
    private void onGetSubmersionType(CallbackInfoReturnable<FogType> cir) {
        if (NoRender.INSTANCE.noLiquidOverlay()) {
            cir.setReturnValue(FogType.NONE);
        }
    }
}
