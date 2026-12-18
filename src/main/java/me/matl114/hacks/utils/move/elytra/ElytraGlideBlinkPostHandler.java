package me.matl114.hacks.utils.move.elytra;

import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.Minecraft;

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
    public static final int PRIORITY = 500;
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
            if (extra.blinkAutoSneakResync.get()) {
                extra.shutdownTemp();
                PlayerInputUtils.of(mc.player)
                        .sneak(!PlayerStateManager.INSTANCE.lastInput.sneak())
                        .sendPlayerSneakUpdatePacket();
            }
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
                if (extra.blinkAutoSneakResync.get()) {
                    extra.shutdownTemp();
                    PlayerInputUtils.of(mc.player)
                            .sneak(!PlayerStateManager.INSTANCE.lastInput.sneak())
                            .sendPlayerSneakUpdatePacket();
                    ClientPlayerEntityAccess.of(mc.player).resyncSneak();
                }
                extra.startOutboundQueue();
                extra.setElytraGlideWaitUntilStateResync(false);
            } else {
                extra.flushImmediately();
            }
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