package me.matl114.mixins.events;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.matl114.events.Event;
import me.matl114.events.FluidTagContext;
import me.matl114.events.Listener;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 流体推动速度事件（内层）：真正派发 {@code Event<Vec3>}。
 *
 * <p>26.2 的“内层”是 {@code Tracker#applyCurrentTo}，26.3 是
 * {@code CurrentAccumulator#applyTo}，两版的注入点都只有一处
 * {@code Entity#addDeltaMovement(Vec3)}，所以按版本分叉 {@code @Mixin} 目标与 {@code method}。
 *
 * <p>26.4.1 的 {@code CurrentAccumulator} 不再调用 {@code Entity#addDeltaMovement(Vec3)}：
 * 它只由 {@code getImpulse} 返回单种流体的冲量，
 * {@code EntityFluidInteraction#applyCurrentsTo(Entity)} 汇总所有 Tracker 的冲量后调用一次
 * {@code Entity#addDeltaMovement(Vec3)}，外层也不再接收 {@code TagKey<Fluid>}。
 * 因此 26.4.1 改为包住外层这次唯一的动量叠加；单次叠加可能混有多种流体，
 * 事件里的流体标签传 {@code null}。
 *
 * <p>只对**客户端玩家**触发 —— 与原实现里的 {@code checkClientPlayer()} 一致，
 * 否则服务端 tick 的其它实体（怪物等）也会进到这里。
 */
//#if MC >= 260400
//$$ @Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction")
//#elseif MC >= 260300
//$$ @Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction$CurrentAccumulator")
//#else
@Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction$Tracker")
//#endif
public abstract class FluidTrackerMixin {

    @WrapOperation(
            //#if MC >= 260400
            //$$ method = "applyCurrentsTo",
            //#elseif MC >= 260300
            //$$ method = "applyTo",
            //#else
            method = "applyCurrentTo",
            //#endif
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/world/entity/Entity;addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
    private void onFluidPush(Entity instance, Vec3 delta, Operation<Void> original) {
        if (instance != Minecraft.getInstance().player) {
            original.call(instance, delta);
            return;
        }
        //#if MC >= 260400
        //$$ // applyCurrentsTo 汇总所有 Tracker 后只加一次动量，已没有单一流体标签；
        //$$ // 显式转型为 Object，使 varargs 收到 {null} 而不是 null 数组，getArgs(0) 才不会抛异常。
        //$$ Event<Vec3> event = new Event<>(delta, true, true, (Object) null);
        //#else
        Event<Vec3> event = new Event<>(delta, true, true, FluidTagContext.CURRENT.get());
        //#endif
        Listener.getPlayerFluidVelocityPoint().handleValue(event);
        if (event.isCancelled()) {
            return;
        }
        original.call(instance, event.context());
    }
}
