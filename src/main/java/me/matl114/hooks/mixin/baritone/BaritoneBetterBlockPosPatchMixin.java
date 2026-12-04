package me.matl114.hooks.mixin.baritone;

import baritone.api.utils.BetterBlockPos;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(value = BetterBlockPos.class, remap = false)
public class BaritoneBetterBlockPosPatchMixin {

    @Inject(method = "hashCode", at = @At("HEAD"), require = 0, expect = 0, cancellable = true)
    private void onHashCode(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(super.hashCode());
    }
}
