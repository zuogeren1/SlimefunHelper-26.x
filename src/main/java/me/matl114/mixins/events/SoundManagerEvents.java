package me.matl114.mixins.events;

import me.matl114.events.RenderListener;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
@Mixin(SoundManager.class)
public abstract class SoundManagerEvents {
    @Inject(method = "apply", at = @At("TAIL"))
    private void slimefunhelper$onSoundApply(CallbackInfo ci) {
        RenderListener.onSoundApply((SoundManager) (Object) this);
    }
}
