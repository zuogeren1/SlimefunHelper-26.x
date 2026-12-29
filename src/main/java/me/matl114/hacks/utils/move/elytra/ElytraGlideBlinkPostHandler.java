package me.matl114.hacks.utils.move.elytra;

import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.managers.Tasks;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;

/**
 * Second half of the elytra glide blink, see {@link ElytraGlideBlinkPreHandler}: runs after every other handler.
 *
 * <p>On a takeoff the pre handler queued, it swaps an elytra in when no handler made the takeoff possible, then keeps
 * the queue for the blink transaction, or sends it when the takeoff failed.
 *
 * <p>On a reset no other handler handled, it continues the glide of a blink transaction, or ends it when the player
 * cannot glide on; on a reset the pre handler queued, it then keeps or sends the queue.
 */
public class ElytraGlideBlinkPostHandler implements ElytraHandler {
    public static final int PRIORITY = Integer.MAX_VALUE;
    private static final Minecraft mc = Minecraft.getInstance();

    private final ElytraExtra extra;

    public ElytraGlideBlinkPostHandler(ElytraExtra extra) {
        this.extra = extra;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public void onTakeOff(Event<Boolean> event) {
        if (!extra.blinkTakeOffQueued) return;
        if (!event.context()) {
            int slot = ElytraExtra.findElytra();
            if (slot != -1) {
                extra.switchSlotToArmor(slot);
                event.context(Boolean.TRUE);
            }
        }
        if (event.context()) {
            // move the takeoff packets into the blink transaction's layer; the sneak resync is queued in front of them,
            // as if it was sent before the takeoff started
            extra.transferMethodQueue(
                    extra.blinkAutoSneakResync.get()
                            ? () -> PlayerInputUtils.of(mc.player)
                                    .sneak(!PlayerStateManager.INSTANCE.lastInput.sneak())
                                    .sendPlayerSneakUpdatePacket()
                            : null);
            extra.startOutboundQueue();
            extra.setDuringElytraGlideBlinkTransaction(true);
            extra.setElytraGlideWaitUntilStateResync(false);
        } else {
            extra.flushImmediately();
        }
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        boolean queued = extra.blinkResetQueued;
        if (!event.isCancelled()) {
            if (extra.hasPendingBlinkStartFallFlying()) {
                event.cancel();
                continueBlinkGlide();
            } else if (queued) {
                // ElytraExtra ends an unhandled reset after the handlers; end it here, before the queue is decided
                event.cancel();
                extra.clearRockets();
                EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
            }
        }
        if (queued) {
            if (mc.player.isFallFlying() && extra.isCurrentTickStartGlideTransaction()) {
                continueBlinkQueue(false);
            } else {
                extra.flushImmediately();
            }
        }
    }

    /**
     * Ends a takeoff {@link ElytraGlideBlinkPreHandler#beginExternalTakeOff} queued: keeps the blink transaction's
     * queue going like a reset when the takeoff succeeded, sends the queue when it failed. The blink layer was not
     * flushed before this takeoff, so the sneak resync bypasses the packets it already holds and is sent at once.
     */
    public void endExternalTakeOff(boolean queued, boolean success) {
        if (!queued) return;
        if (success) {
            continueBlinkQueue(true);
        } else {
            extra.flushImmediately();
        }
    }

    // same as a takeoff: move the method-level packets into the blink transaction's layer, the sneak resync in front
    // of them, then keep queueing there. bypassModule: send the sneak resync past the blink layer too, in front of
    // the packets it already holds
    private void continueBlinkQueue(boolean bypassModule) {
        Runnable sneak = extra.blinkAutoSneakResync.get()
                ? () -> {
                    PlayerInputUtils.of(mc.player)
                            .sneak(!PlayerStateManager.INSTANCE.lastInput.sneak())
                            .sendPlayerSneakUpdatePacket();
                    ClientPlayerEntityAccess.of(mc.player).resyncSneak();
                }
                : null;
        if (bypassModule) {
            extra.transferMethodQueueBypass(sneak);
        } else {
            extra.transferMethodQueue(sneak);
        }
        extra.startOutboundQueue();
        extra.setElytraGlideWaitUntilStateResync(false);
    }

    /**
     * Ends the blink queue after {@code maxBlinkTicks}: sends the queue, then swaps an elytra in and waits for the
     * server to resync the state; sends the queue when the player cannot glide on or stopped gliding. Nothing is held
     * after that, so the packets of this movement tick are sent right behind the queue and the swap.
     */
    @Override
    public void onBeforePacket(Event<LegalMovementManager> event, boolean startFallFlyingThisTick) {
        if (extra.elytraBlinkEnable.get() && mc.player.isFallFlying()) {
            if (extra.canContinueArmorGliding()) {
                int queueStartTick = extra.getElytraGlideBlinkQueueStartTick();
                if (extra.isDuringElytraGlideBlinkTransaction() && queueStartTick > 0) {
                    if (!extra.isElytraGlideWaitUntilStateResync()
                            && Tasks.getTick() > queueStartTick + extra.maxBlinkTicks.get()) {
                        extra.flushImmediately();
                        boolean hasOtherArmorSwitchModule = extra.hasResetFallFlyingQueue()
                                || extra.unbreakableElytraHandler.hasPendingUnbreakableStartFallFlying()
                                || extra.armorGlideHandler.hasPendingArmorStartFallFlying();
                        if (hasOtherArmorSwitchModule
                                && !ElytraExtra.isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
                            extra.setElytraGlideWaitUntilStateResync(true);
                            return;
                        }
                        // current may face server resync, item may be resync to not elytra(the state before the
                        // startQueue)
                        int slot = extra.findEmptySlotForElytra();
                        if (slot == -1) {
                            extra.setDuringElytraGlideBlinkTransaction(false);
                            extra.setElytraGlideWaitUntilStateResync(false);
                            return;
                        }
                        extra.switchSlotToArmor(slot);
                        extra.setElytraGlideWaitUntilStateResync(true);
                    }
                }
            } else {
                extra.flushImmediately();
            }
        } else {
            extra.flushLazy();
        }
    }

    /** Takes off again inside the blink transaction, or ends the transaction when the player cannot glide on. */
    private void continueBlinkGlide() {
        extra.setElytraGlideWaitUntilStateResync(false);
        if (extra.canContinueArmorGliding()) {
            int slot = ElytraExtra.findElytra();
            if (ElytraExtra.hasGlidingEquipments() || slot != -1) {
                if (!ElytraExtra.hasGlidingEquipments()) {
                    extra.switchSlotToArmor(slot);
                }
                extra.tryStartFallFlying(false, -1, extra::flushRockets);
                return;
            }
        }
        extra.clearRockets();
        EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
        extra.setDuringElytraGlideBlinkTransaction(false);
        extra.flushImmediately();
    }
}