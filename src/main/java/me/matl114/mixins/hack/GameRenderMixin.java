package me.matl114.mixins.hack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import me.matl114.hacks.modules.render.HandView;
import me.matl114.hacks.modules.render.NoRender;
import me.matl114.hacks.modules.render.RenderExtra;
import me.matl114.hacks.modules.render.SleepMode;
import me.matl114.utils.render.HandFaceCollector;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
//#if MC < 260300
import net.minecraft.client.player.LocalPlayer;
//#endif
import net.minecraft.client.renderer.GameRenderer;
//#if MC < 260300
import net.minecraft.client.renderer.ItemInHandRenderer;
//#endif
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.GameRenderState;
//#if MC >= 260300
//$$ import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
//$$ import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
//$$ import net.minecraft.client.renderer.state.level.PlayerRenderState;
//#endif
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Environment(EnvType.CLIENT)
@Mixin(GameRenderer.class)
public abstract class GameRenderMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private GameRenderState gameRenderState;

    @Shadow
    protected abstract void extractWindow();

    //#if MC < 260400
    @Shadow
    protected abstract void extractOptions();
    //#endif

    /**
     * 睡眠模式下 {@code GameRenderer.render()} 会被跳过，必须同步截断 {@code extract()} 中的世界与 HUD 提取，
     * 仅保留窗口与选项状态供睡眠界面和尺寸调整使用。否则每帧仍会向 {@code LevelRenderer.renderThreadGizmos}、
     * 区块/粒子/HUD 提取器与第三方缓存模组持续写入却无人消费或调用 {@code endFrame()}，造成高速内存泄漏。
     */
    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"), cancellable = true)
    private void skipExtractWhileSleeping(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        if (SleepMode.INSTANCE != null && SleepMode.INSTANCE.isScreenSleeping()) {
            this.extractWindow();
            //#if MC >= 260400
            //$$ this.minecraft.options.extractRenderState(this.gameRenderState.optionsRenderState);
            //#else
            this.extractOptions();
            //#endif
            //#if MC >= 260300
            //$$ this.gameRenderState.shouldRenderLevel = false;
            //$$ this.gameRenderState.requestedPostEffects.clear();
            //#endif
            SleepMode.INSTANCE.drainPendingGizmos();
            ci.cancel();
        }
    }

    // 26.3 的恶心强度已算进 PlayerRenderState，renderLevel 读出来再与传送门强度取 max；
    // 把这一处读到的值按开关清零即可，传送门带来的眩晕不受影响。
    //#if MC >= 260300
    //$$ @ModifyExpressionValue(
    //$$         method = "renderLevel",
    //$$         at =
    //$$                 @At(
    //$$                         value = "FIELD",
    //$$                         target =
    //$$                                 "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;nauseaEffectIntensity:F"))
    //$$ private float noNauseaWobble(float original) {
    //$$     return NoRender.INSTANCE.noNausea() ? 0.0F : original;
    //$$ }
    //#else
    @ModifyExpressionValue(
            method = "renderLevel",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;lerp(FFF)F"))
    private float noNauseaWobble(float original) {
        return NoRender.INSTANCE.noNausea() ? 0.0F : original;
    }
    //#endif

    //#if MC >= 26.2
    @Inject(method = "nightVisionScale", at = @At("HEAD"), cancellable = true)
    //#else
    //$$ @Inject(method = "getNightVisionScale", at = @At("HEAD"), cancellable = true)
    //#endif
    private static void getNightVisionStrength(
            LivingEntity entity, float tickDelta, CallbackInfoReturnable<Float> cir) {
        if (RenderExtra.INSTANCE.nightVision.get()) {
            cir.setReturnValue(1.0F);
        }
    }

    /**
     * 第一人称手部发光：把这一帧的手部提交换成抓面 collector，提交结束后立刻把壳层与边线重提交回同一个 collector。
     *
     * <p>挂在 {@code submitHandsWithItems} 的那一处调用上，而不是另起一个渲染事件：重提交的面与手部自己的提交进的是
     * 同一个 collector。两者的消费时机并不一致 —— 26.2 与 26.3 由 {@code renderItemInHand} 末尾的 {@code renderAllFeatures}
     * 一并消费，26.1.2 是 {@code renderHandsWithItems} 先在末尾把手部 flush 掉、补交的面留到外层 {@code renderLevel}
     * 才画；两者之间差的那次 model view 由 {@link HandFaceCollector} 在重提交姿势里补回。
     *
     * <p>异常不能冒泡：会跳过 {@code renderItemInHand} 的 {@code modelViewStack.popMatrix}，
     * 之后每一帧的 model view 都被污染，比「不发光」严重得多。
     */
    //#if MC >= 260300
    //$$ @WrapOperation(
    //$$         method = "renderItemInHand",
    //$$         at =
    //$$                 @At(
    //$$                         value = "INVOKE",
    //$$                         target =
    //$$                                 "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;submitHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;)V"))
    //$$ private void captureHandGlow(
    //$$         FirstPersonHandsAndItemsRenderer renderer,
    //$$         float partialTicks,
    //$$         PoseStack poseStack,
    //$$         SubmitNodeCollector submitNodeCollector,
    //$$         PlayerRenderState playerState,
    //$$         FirstPersonHandsAndItemsRenderState state,
    //$$         Operation<Void> original) {
    //$$     HandView handView = HandView.INSTANCE;
    //$$     if (handView == null || !handView.glowEnabled()) {
    //$$         original.call(renderer, partialTicks, poseStack, submitNodeCollector, playerState, state);
    //$$         return;
    //$$     }
    //$$     HandFaceCollector handFaces = handView.getHandFaces();
    //$$     try {
    //$$         original.call(
    //$$                 renderer,
    //$$                 partialTicks,
    //$$                 poseStack,
    //$$                 handFaces.begin(submitNodeCollector),
    //$$                 playerState,
    //$$                 state);
    //$$     } finally {
    //$$         try {
    //$$             handFaces.flush(submitNodeCollector, handView.glowShellColor(), handView.glowBoundaryColor());
    //$$         } catch (Exception failure) {
    //$$             handFaces.clear();
    //$$             handFaces.reportFailure(failure);
    //$$         }
    //$$     }
    //$$ }
    //#else
    //#if MC >= 260200
    @WrapOperation(
            method = "renderItemInHand",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/renderer/ItemInHandRenderer;submitHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/player/LocalPlayer;I)V"))
    //#else
    //$$ @WrapOperation(
    //$$         method = "renderItemInHand",
    //$$         at =
    //$$                 @At(
    //$$                         value = "INVOKE",
    //$$                         target =
    //$$                                 "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/player/LocalPlayer;I)V"))
    //#endif
    private void captureHandGlow(
            ItemInHandRenderer renderer,
            float frameInterp,
            PoseStack poseStack,
            SubmitNodeCollector submitNodeCollector,
            LocalPlayer player,
            int lightCoords,
            Operation<Void> original) {
        HandView handView = HandView.INSTANCE;
        if (handView == null || !handView.glowEnabled()) {
            original.call(renderer, frameInterp, poseStack, submitNodeCollector, player, lightCoords);
            return;
        }
        HandFaceCollector handFaces = handView.getHandFaces();
        try {
            original.call(
                    renderer, frameInterp, poseStack, handFaces.begin(submitNodeCollector), player, lightCoords);
        } finally {
            try {
                handFaces.flush(submitNodeCollector, handView.glowShellColor(), handView.glowBoundaryColor());
            } catch (Exception failure) {
                handFaces.clear();
                handFaces.reportFailure(failure);
            }
        }
    }
    //#endif
}
