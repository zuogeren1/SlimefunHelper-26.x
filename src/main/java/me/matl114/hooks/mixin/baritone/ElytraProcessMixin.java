package me.matl114.hooks.mixin.baritone;

import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.process.ElytraProcess;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.matl114.events.Event;
import me.matl114.hacks.modules.survival.BaritoneFix;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.hooks.interfaces.baritone.BaritoneFuture;
import me.matl114.hooks.interfaces.baritone.BaritoneLanding;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(ElytraProcess.class)
public abstract class ElytraProcessMixin {

    @Inject(
            method = {"a()Z", "shouldLandForSafety()Z"},
            at = @At("HEAD"),
            require = 0,
            cancellable = true,
            remap = false)
    private void hookShouldLandForSafety(CallbackInfoReturnable<Boolean> ci) {
        if (BaritoneFix.INSTANCE.disableInventoryCheck.get()) {
            ci.setReturnValue(!BaritoneFix.INSTANCE.checkCanContinueFlyingCustom());
        }
    }

    @WrapWithCondition(
            method = "onTick",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lbaritone/process/ElytraProcess;logDirect(Ljava/lang/String;)V",
                            ordinal = 4),
            require = 0,
            remap = false)
    private boolean hookLogDirect(ElytraProcess instance, String string) {
        if (BaritoneFix.INSTANCE.enableEmergencyLandingFix.get()) {
            return false;
        }
        return true;
    }

    @ModifyExpressionValue(
            method = {"a(Lnet/minecraft/core/BlockPos;Z)V", "pathTo0(Lnet/minecraft/core/BlockPos;Z)V"},
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/world/level/Level;dimension()Lnet/minecraft/resources/ResourceKey;"),
            require = 0)
    private ResourceKey<Level> hookGetRegistryKey(ResourceKey<Level> original) {
        if (BaritoneFix.INSTANCE.enableDimensionFix.get() && original != Level.NETHER) {
            return Level.NETHER;
        }
        return original;
    }

    @Unique
    private BaritoneFuture landingFuture;

    @Inject(
            method = "onTick",
            at =
                    @At(
                            value = "FIELD",
                            target = "Lbaritone/api/Settings;elytraAllowEmergencyLand:Lbaritone/api/Settings$Setting;",
                            shift = At.Shift.BEFORE),
            cancellable = true,
            require = 0,
            remap = false)
    private void hookAllowEmergencyLand(boolean par1, boolean par2, CallbackInfoReturnable<PathingCommand> cir) {
        BaritoneFuture future = new BaritoneFuture();
        Event<BaritoneFuture> event = new Event<>(future, true, false, BaritoneLanding.EMERGENCY);
        BaritoneHooks.getLandingEvent().handleValue(event);
        if (event.isCancelled()) {
            future.onCancel();
            cir.setReturnValue(new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL));
            return;
        }
        landingFuture = future;
    }

    @Inject(
            method = "onTick",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lbaritone/process/ElytraProcess;logDirect(Ljava/lang/String;)V",
                            ordinal = 5),
            cancellable = true,
            require = 0,
            remap = false)
    private void hookLogDirect(boolean par1, boolean par2, CallbackInfoReturnable<PathingCommand> cir) {
        BaritoneFuture future = new BaritoneFuture();
        Event<BaritoneFuture> event = new Event<>(future, true, false, BaritoneLanding.PATH_COMPLETE);
        BaritoneHooks.getLandingEvent().handleValue(event);
        if (event.isCancelled()) {
            future.onCancel();
            cir.setReturnValue(new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL));
            return;
        }
        landingFuture = future;
    }

    @WrapWithCondition(
            method = "onTick",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lbaritone/process/ElytraProcess;logDirect(Ljava/lang/String;)V",
                            ordinal = 9),
            require = 0,
            remap = false)
    private boolean hookLanding(ElytraProcess instance, String s) {
        if (landingFuture != null) {
            landingFuture.onComplete();
            landingFuture = null;
        }
        return true;
    }

    @Inject(
            method = "onTick",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/client/player/LocalPlayer;isFallFlying()Z",
                            ordinal = 1),
            cancellable = true,
            require = 0,
            remap = false)
    private void hookPauseElytraProcess(boolean par1, boolean par2, CallbackInfoReturnable<PathingCommand> cir) {
        if (BaritoneFix.INSTANCE.shouldPauseBaritoneElytra()) {
            cir.setReturnValue(new PathingCommand(null, PathingCommandType.REQUEST_PAUSE));
        }
    }
    //    @Unique
    //    Box cachedBox;

    //    @Inject(method = "onTick", at = @At(value = "INVOKE", target =
    // "Lbaritone/process/elytra/ElytraBehavior$SolverContext;<init>(Lbaritone/process/elytra/ElytraBehavior;Z)V", shift
    // = At.Shift.BEFORE), require = 0)
    //    private void hookElytraBehaviorSolverBox(boolean par1, boolean par2, CallbackInfoReturnable<PathingCommand>
    // cir) {
    //        if(BaritoneFix.INSTANCE.fixErrorFly.get()){
    //            Box box1 = BaritoneFix.INSTANCE.processBoxOfElytraFlight();
    //            if(box1 != null){
    //                var pl =  Minecraft.getInstance().player;
    //                cachedBox = pl.getBoundingBox();
    //                pl.setBoundingBox(box1);
    //            }
    //        }
    //    }
    //    @Inject(method = "onTick", at = @At(value = "INVOKE", target =
    // "Lbaritone/process/elytra/ElytraBehavior$SolverContext;<init>(Lbaritone/process/elytra/ElytraBehavior;Z)V", shift
    // = At.Shift.AFTER), require =  0)
    //    private void hookElytraBehaviorSolverBox2(boolean par1, boolean par2, CallbackInfoReturnable<PathingCommand>
    // cir){
    //        if(cachedBox != null){
    //            Minecraft.getInstance().player.setBoundingBox(cachedBox);
    //            cachedBox = null;
    //        }
    //    }

    @WrapOperation(
            method = "onTick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;onGround()Z"),
            require = 0)
    private boolean onAutoJumpRewrite(LocalPlayer instance, Operation<Boolean> original) {
        if (BaritoneFix.INSTANCE.handleAutoJump()) {
            return false;
        }
        return original.call(instance);
    }

    @Inject(method = "pathTo(Lnet/minecraft/core/BlockPos;)V", at = @At("HEAD"), require = 0, cancellable = true)
    private void pathToPre(BlockPos par1, CallbackInfo ci) {
        if (!BaritoneHooks.getElytraPrePathingEvent().fireEvent(par1)) {
            ci.cancel();
        }
    }

    @Inject(method = "pathTo(Lnet/minecraft/core/BlockPos;)V", at = @At("RETURN"), require = 0)
    private void pathTo(BlockPos par1, CallbackInfo ci) {
        BaritoneHooks.getElytraPathingEvent().broadcast(par1);
    }
}
