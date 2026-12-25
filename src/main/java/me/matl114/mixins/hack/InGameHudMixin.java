package me.matl114.mixins.hack;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import me.matl114.hacks.modules.render.NoRender;
import me.matl114.hacks.modules.render.RenderExtra;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#if MC >= 260200
import net.minecraft.client.gui.Hud;
//#else
//$$ import net.minecraft.client.gui.Gui;
//#endif
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
//#if MC >= 260200
@Mixin(value = Hud.class, priority = 10)
//#else
//$$ @Mixin(value = Gui.class, priority = 10)
//#endif
public abstract class InGameHudMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Unique
    private boolean tmpValue3;

    @Unique
    private boolean tmpValue;

    @Unique
    private boolean tmpValue2;

    // 26.4.1 的玩家列表提取移到 PlayerTabOverlay.extractRenderState，Hud 只剩调用点，因此在调用前翻转状态。
    //#if MC >= 260400
    //$$ @Inject(
    //$$         method = "extractRenderState",
    //$$         at =
    //$$                 @At(
    //$$                         value = "INVOKE",
    //$$                         target =
    //$$                                 "Lnet/minecraft/client/gui/components/PlayerTabOverlay;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$                         shift = At.Shift.BEFORE))
    //$$ private void rejectWurstHud(GuiGraphicsExtractor context, CallbackInfo ci) {
    //#else
    @Inject(
            at = @At("HEAD"),
            method =
                    "extractTabList(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V")
    private void rejectWurstHud(GuiGraphicsExtractor context, DeltaTracker tickCounter, CallbackInfo ci) {
    //#endif
        if (RenderExtra.INSTANCE.noWurstHud.get()) {
            this.tmpValue3 = true;
//#if MC >= 260200
            this.tmpValue2 = Minecraft.getInstance().gameRenderer.gameRenderState.guiRenderState.isHudHidden;
//#else
//$$             this.tmpValue2 = Minecraft.getInstance().gameRenderer.gameRenderState.optionsRenderState.hideGui;
//#endif
//#if MC >= 260200
            minecraft.gameRenderer.gameRenderState.guiRenderState.isHudHidden = false;
//#else
//$$             minecraft.gameRenderer.gameRenderState.optionsRenderState.hideGui = false;
//#endif
            if (!this.minecraft.debugEntries.isOverlayVisible()) {
                this.tmpValue = true;
                this.minecraft.debugEntries.isOverlayVisible = true; // setF3Enabled(true);
            } else {
                this.tmpValue = false;
            }
        }
    }

    // 26.4.1 的 getScoreboard 调用随玩家列表提取移进 PlayerTabOverlay.extractRenderState，Hud 侧只能在调用该提取前后恢复状态。
    //#if MC >= 260400
    //$$ @Inject(
    //$$         method = "extractRenderState",
    //$$         at =
    //$$                 @At(
    //$$                         value = "INVOKE",
    //$$                         target =
    //$$                                 "Lnet/minecraft/client/gui/components/PlayerTabOverlay;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$                         shift = At.Shift.AFTER))
    //$$ private void resetHudData(GuiGraphicsExtractor context, CallbackInfo ci) {
    //#else
    @Inject(
            method = "extractTabList",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/ClientLevel;getScoreboard()Lnet/minecraft/world/scores/Scoreboard;",
                            shift = At.Shift.AFTER))
    private void resetHudData(GuiGraphicsExtractor context, DeltaTracker tickCounter, CallbackInfo ci) {
    //#endif
        if (tmpValue3) {
            tmpValue3 = false;
//#if MC >= 260200
            minecraft.gameRenderer.gameRenderState.guiRenderState.isHudHidden = this.tmpValue2;
//#else
//$$             minecraft.gameRenderer.gameRenderState.optionsRenderState.hideGui = this.tmpValue2;
//#endif
            if (this.tmpValue) {
                minecraft.debugEntries.isOverlayVisible = false;
            }
        }
    }

    @WrapWithCondition(
            method = "extractCameraOverlays",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractSpyglassOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V"))
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractSpyglassOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V"))
//#endif
//#if MC >= 260200
    private boolean onRenderSpyGlass(Hud instance, GuiGraphicsExtractor context, float scale) {
//#else
//$$     private boolean onRenderSpyGlass(Gui instance, GuiGraphicsExtractor context, float scale) {
//#endif
        if (NoRender.INSTANCE.noItemOverlay()) {
            return false;
        }
        return true;
    }

    @WrapWithCondition(
            method = "extractCameraOverlays",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V",
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V",
//#endif
                            ordinal = 0))
//#if MC >= 260200
    private boolean onRenderHeadItem(Hud instance, GuiGraphicsExtractor context, Identifier texture, float opacity) {
//#else
//$$     private boolean onRenderHeadItem(Gui instance, GuiGraphicsExtractor context, Identifier texture, float opacity) {
//#endif
        if (NoRender.INSTANCE.noItemOverlay()) {
            return false;
        }
        return true;
    }

    @WrapWithCondition(
            method = "extractCameraOverlays",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V",
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V",
//#endif
                            ordinal = 1))
//#if MC >= 260200
    private boolean onRenderFreeze(Hud instance, GuiGraphicsExtractor context, Identifier texture, float opacity) {
//#else
//$$     private boolean onRenderFreeze(Gui instance, GuiGraphicsExtractor context, Identifier texture, float opacity) {
//#endif
        if (NoRender.INSTANCE.noFreezeOverlay()) {
            return false;
        }
        return true;
    }

    @WrapWithCondition(
            method = "extractCameraOverlays",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractPortalOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V"))
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractPortalOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V"))
//#endif
//#if MC >= 260200
    private boolean onRenderPortal(Hud instance, GuiGraphicsExtractor context, float scale) {
//#else
//$$     private boolean onRenderPortal(Gui instance, GuiGraphicsExtractor context, float scale) {
//#endif
        if (NoRender.INSTANCE.noPortalOverlay()) {
            return false;
        }
        return true;
    }

    @WrapWithCondition(
            method = "extractCameraOverlays",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractVignette(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/entity/Entity;)V"))
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractVignette(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/entity/Entity;)V"))
//#endif
//#if MC >= 260200
    private boolean onRenderVignette(Hud instance, GuiGraphicsExtractor context, Entity entity) {
//#else
//$$     private boolean onRenderVignette(Gui instance, GuiGraphicsExtractor context, Entity entity) {
//#endif
        if (NoRender.INSTANCE.noVignetteOverlay()) {
            return false;
        }
        return true;
    }
}
