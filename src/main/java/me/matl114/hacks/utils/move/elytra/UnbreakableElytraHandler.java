package me.matl114.hacks.utils.move.elytra;

import me.matl114.accessors.events.LivingEntityAccess;
import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

public class UnbreakableElytraHandler implements ElytraHandler {
    private static final Minecraft mc = Minecraft.getInstance();
    private final ElytraExtra extra;

    private boolean pendingWaitResyncElytraUnbreakableTransaction = false;
    // PlayerStateManager.glidingTicks when the current durability period started
    private int periodStartGlidingTicks = 0;

    public UnbreakableElytraHandler(ElytraExtra extra) {
        this.extra = extra;
        extra.unbreakableElytraHandler = this;
    }

    @Override
    public int priority() {
        return -100;
    }

    public boolean shouldElytraUnbreakable() {
        return extra.enableUnbreakableElytra.get()
                && mc.player != null
                && mc.player.getItemBySlot(EquipmentSlot.CHEST).get(DataComponents.UNBREAKABLE) == null;
    }

    public boolean hasPendingUnbreakableStartFallFlying() {
        return shouldElytraUnbreakable() && pendingWaitResyncElytraUnbreakableTransaction;
    }

    @Override
    public boolean hasPendingFallFlyingReset() {
        return hasPendingUnbreakableStartFallFlying();
    }

    public void clearPendingTransaction() {
        this.pendingWaitResyncElytraUnbreakableTransaction = false;
    }

    public int findElytraUnbreakableSwitchSlot() {
        int armorGlideTransactionSlot = extra.armorGlideHandler.armorGlideTransactionSlot;
        if (armorGlideTransactionSlot != -1 && armorGlideTransactionSlot < mc.player.inventoryMenu.slots.size()) {
            ItemStack stackArmorFly = mc.player
                    .inventoryMenu
                    .slots
                    .get(armorGlideTransactionSlot)
                    .getItem();
            if (extra.canStopFallFlying(stackArmorFly)) {
                return armorGlideTransactionSlot;
            }
        }
        int idx = extra.findEmptySlotForElytra();
        if (idx != -1) {
            extra.armorGlideHandler.broadcastSwapBackSlot(idx);
        }
        return idx;
    }

    /** Gliding ticks of the current durability period, counted by PlayerStateManager. */
    private int periodGlidingTicks() {
        return PlayerStateManager.INSTANCE.glidingTicks - periodStartGlidingTicks;
    }

    /** Starts a new durability period from the current gliding tick. */
    private void restartPeriod() {
        periodStartGlidingTicks = PlayerStateManager.INSTANCE.glidingTicks;
    }

    /** Resets the client player's vanilla gliding ticks; the player tick of this game tick increments them to 0. */
    private void resetVanillaGlidingTicks() {
        LivingEntityAccess.of(mc.player).setGlidingTicks(-1);
    }

    @Override
    public void onPreTick(Event<Void> event) {
        // PlayerStateManager has counted this tick's gliding already (its PreTick listener runs first);
        // armor glide does not wear the elytra, and a new glide starts from 0
        if (!mc.player.isFallFlying()
                || extra.isCurrentArmorGliding()
                || PlayerStateManager.INSTANCE.glidingTicks < periodStartGlidingTicks) {
            restartPeriod();
        }

        if (shouldElytraUnbreakable() && ElytraExtra.canContinueGliding() && mc.player.isFallFlying()) {
            if (periodGlidingTicks() >= extra.period.get()) {
                // fix bug: do not override current waiting unbreakable transaction if lagggggg
                if (pendingWaitResyncElytraUnbreakableTransaction
                        && !ElytraExtra.isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
                    // what is wrong with the wifi
                    restartPeriod();
                } else {
                    int slot = findElytraUnbreakableSwitchSlot();
                    if (slot == -1) {
                        extra.tryStartFallFlying();
                        //                Debug.info("send stop glide");
                        pendingWaitResyncElytraUnbreakableTransaction = true;
                        restartPeriod();
                        if (extra.resetVanilla.get()) {
                            resetVanillaGlidingTicks();
                        }
                    } else {
                        extra.switchSlotToArmor(slot);
                        pendingWaitResyncElytraUnbreakableTransaction = true;
                        restartPeriod();
                        if (extra.resetVanilla.get()) {
                            resetVanillaGlidingTicks();
                        }
                    }
                }
            }
        } else {
            pendingWaitResyncElytraUnbreakableTransaction = false;
        }
    }

    @Override
    public void onDataUpdate(Event<MetadataUpdate> event, Event<Boolean> val) {
        if (!val.context()) {
            restartPeriod();
        }
        if (hasPendingUnbreakableStartFallFlying()) {
            val.cancel();
        }
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        if (event.isCancelled() || !hasPendingUnbreakableStartFallFlying()) return;
        event.cancel();
        pendingWaitResyncElytraUnbreakableTransaction = false;
        int slot = ElytraExtra.findElytra();
        if (slot != -1) {
            extra.switchSlotToArmor(slot);
        }
        if (ElytraExtra.canContinueGliding()) {
            extra.tryStartFallFlying(false, -1, () -> {
                if (slot != -1) {
                    extra.flushRockets();
                }
            });
            if (!mc.player.isFallFlying()) {
                EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, true);
            }
        } else {
            extra.clearRockets();
            EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
        }
    }

    @Override
    public void onPreMove(Event<LegalMovementManager> event) {
        if (!mc.player.isFallFlying() && pendingWaitResyncElytraUnbreakableTransaction) {
            pendingWaitResyncElytraUnbreakableTransaction = false;
            // unexpected behaviour:
            if (shouldElytraUnbreakable()) {
                int slot = ElytraExtra.findElytra();
                if (slot != -1) {
                    extra.switchSlotToArmor(slot);
                }
                // cancel stop fallflying only when can continue
                if (ElytraExtra.canContinueGliding()) {
                    extra.logI18N("message.module.elytra-extra.unexpected-unbreakable-state");
                    mc.player.startFallFlying();
                    extra.tryStartFallFlying(false, -1, () -> {
                        if (slot != -1) {
                            extra.flushRockets();
                        }
                    });
                } else {
                    extra.clearRockets();
                }
            }
        }
    }
}