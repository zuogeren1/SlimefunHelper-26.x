package me.matl114.mixins.events;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.BlockUpdate;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.ReportedException;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Environment(EnvType.CLIENT)
@Mixin(ClientLevel.class)
public abstract class ClientWorldEvents {
    @WrapOperation(
            method = "tickNonPassenger",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    public void onEntityTick(Entity instance, Operation<Void> original) {
        Event<Entity> entityEvent = new Event<>(instance, true, false);
        Listener.getEntityPreTickListener().handleValue(entityEvent);
        if (entityEvent.isCancelled()) {
            return;
        } else {
            try {
                original.call(instance);
            } catch (Throwable e) {
                if (e instanceof ReportedException crashException
                        && crashException.getCause() instanceof OutOfMemoryError) {
                    throw e;
                }
                if (Listener.handleException(e, Listener.ExceptionType.ENTITY_TICK, instance)) {
                    throw e;
                }
            } finally {
                Listener.getEntityPostTickListener().handleValue(entityEvent);
            }
        }
    }

    // syncBlockState is only reached from BlockStatePredictionHandler.endPredictionsUpTo, called by ClientLevel.handleBlockChangedAck
    @WrapOperation(
            method = "syncBlockState",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/ClientLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean onBlockAckUpdate(
            ClientLevel instance, BlockPos pos, BlockState state, int flags, Operation<Boolean> original) {
        BlockState oldState = instance.getBlockState(pos);
        boolean updated = original.call(instance, pos, state, flags);
        Listener.getBlockAckUpdate().broadcast(new BlockUpdate(instance, pos, oldState, updated ? state : oldState));
        return updated;
    }
}
