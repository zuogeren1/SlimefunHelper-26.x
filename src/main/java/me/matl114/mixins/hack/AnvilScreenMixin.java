package me.matl114.mixins.hack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.matl114.hacks.ExtraTasks;
import me.matl114.hacks.modules.extra.GuiFix;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.ItemCombinerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Environment(EnvType.CLIENT)
@Mixin(AnvilScreen.class)
public abstract class AnvilScreenMixin extends ItemCombinerScreen<AnvilMenu> {
    public AnvilScreenMixin(
            AnvilMenu handler, Inventory playerInventory, Component title, Identifier texture) {
        super(handler, playerInventory, title, texture);
    }

    // 26.4.1 把 AnvilScreen.keyPressed 并回 AbstractContainerScreen，输入归属改由 Screen#isInputCaptured
    // 依据当前焦点链与 EditBox#capturesInput 现算；无焦点时 EditBox 不再吞键，旧改写已无可挂的调用点。
    //#if MC < 260400
    @ModifyExpressionValue(
            method = "keyPressed",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/EditBox;canConsumeInput()Z"))
    private boolean onKeyPressed(boolean original) {
        if (ExtraTasks.getGuiFix().optimizeInputScreen.get()) {
            return (this.getFocused() != null) && original;
        }
        return original;
    }
    //#endif
}
