package me.matl114.hacks.utils.move.elytra;

import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.tasks.CounterExecutor;
import me.matl114.managers.Tasks;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;

public class ArmorGlideHandler implements ElytraHandler {
    private static final Minecraft mc = Minecraft.getInstance();
    private final ElytraExtra extra;

    private final CounterExecutor armorGlideAbortCounter = new CounterExecutor();
    public int armorGlideTransactionSlot = -1;
    public boolean armorGlideTransactionAbort = false;
    public boolean pendingDelay3C3UCancel = false;
    // set by onHandleDelayReset when it ended the transaction, read by the onPreMove of the same tick
    private boolean skipArmorFlyProcessing = false;

    public ArmorGlideHandler(ElytraExtra extra) {
        this.extra = extra;
        extra.armorGlideHandler = this;
    }

    @Override
    public int priority() {
        return 0;
    }

    public boolean isCurrentArmorGlidingEnable() {
        return extra.armorFly.get() && armorGlideTransactionSlot != -1;
    }

    public boolean isCurrentArmorGliding() {
        return extra.armorFly.get() && armorGlideTransactionSlot != -1 && !armorGlideTransactionAbort;
    }

    public boolean isCurrentArmorGlidingAbortState() {
        return extra.armorFly.get() && armorGlideTransactionSlot != -1 && armorGlideTransactionAbort;
    }

    public boolean hasPendingArmorStartFallFlying() {
        return extra.armorFly.get() && armorGlideTransactionSlot != -1;
    }

    @Override
    public boolean hasPendingFallFlyingReset() {
        return isCurrentArmorGliding();
    }

    @Override
    public void onDataUpdate(Event<MetadataUpdate> event, Event<Boolean> val) {
        if (isCurrentArmorGliding()) {
            val.cancel();
        }
    }

    @Override
    public boolean shouldDelayOnFallFlyingReset() {
        return isCurrentArmorGliding();
    }

    public boolean shouldApplyOnGroundFly() {
        return mc.player.isFallFlying()
                && extra.armorFly.get()
                && armorGlideTransactionSlot != -1
                && extra.enableOnGroundFly.get();
    }

    @Override
    public void onPreTick(Event<Void> event) {
        onArmorStateTick();
    }

    /** Counts the ticks gliding with the elytra still in the chest slot, then pauses (aborts) or forces armor. */
    public void onArmorStateTick() {
        if (ElytraExtra.checkNull()) return;
        if (extra.armorFly.get() && mc.player.isFallFlying() && armorGlideTransactionSlot != -1) {
            if (extra.armorMode.get() == ElytraExtra.ArmorFlyMode.TICK_LEGACY) {
                armorGlideAbortCounter.reset();
                armorGlideTransactionAbort = false;
                return;
            }
            ItemStack stack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
            if (ElytraExtra.isValidElytra(stack)) {
                armorGlideAbortCounter.count();
                if (!armorGlideTransactionAbort && armorGlideAbortCounter.executeIf(5)) {
                    if (extra.handControl.get()) {
                        armorGlideTransactionAbort = true;
                    } else {
                        // force armor
                        int oldSlot = armorGlideTransactionSlot;
                        armorGlideTransactionSlot = -1;
                        startArmorFlyTransaction(oldSlot);
                        armorGlideAbortCounter.reset();
                    }
                }
            } else {
                armorGlideAbortCounter.reset();
                armorGlideTransactionAbort = false;
            }
        } else {
            armorGlideAbortCounter.reset();
            armorGlideTransactionAbort = false;
        }
    }

    @Override
    public void onTakeOff(Event<Boolean> booleanEvent) {
        this.armorGlideTransactionSlot = -1;
        if (!booleanEvent.context()) {
            if (extra.armorFly.get()) {
                if (ElytraExtra.canContinueGliding()) {
                    // check equipments
                    if (onSwitchItemArmorFallFlying()) {
                        booleanEvent.context(Boolean.TRUE);
                        extra.requestRocketFlush();
                    }
                }
            }
        }
    }

    public boolean onSwitchItemArmorFallFlying() {
        if (!extra.canContinueArmorGliding()) return false;
        ItemStack stack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (!ElytraExtra.isValidElytra(stack)) {
            // switch one
            int elytraIndex = ElytraExtra.findElytra();
            if (elytraIndex != -1) {
                // ARMOR FLIGHT
                extra.switchSlotToArmor(elytraIndex);
                extra.postTickSwapWithChestSlot = elytraIndex;
                armorGlideTransactionSlot = extra.postTickSwapWithChestSlot;
                // mc.player.input.playerInput =
                // PlayerInputUtils.of(mc.player.input.playerInput).sprint(false).sneak(false).jump(true).forward(false).backward(false).right(false).left(false).toPlayerInput();
                return true;
            }
            return false;
        } else {
            extra.postTickSwapWithChestSlot = -1;
            return true;
        }
    }

    public void endArmorFlyTransaction(boolean continueFly) {
        if (armorGlideTransactionSlot != -1) {
            boolean willContinueFly = continueFly && ElytraExtra.canContinueGliding();
            // current ArmoFly
            // switch Elytra on
            // 注意到我们的傻逼延迟任务没有处理干净
            // 我们需要在这里处理干净我们的傻逼延迟业务】
            // 不管是结束飞行还是继续飞行都要
            boolean hasDelayedTakeOffShit = false;
            if (extra.postTickSwapWithChestSlot == -1
                    && extra.isPendingStartFallFlyingTransaction()
                    && !extra.queueResetHandler.hasResetFallFlyingQueue()
                    && !extra.unbreakableElytraHandler.hasPendingUnbreakableStartFallFlying()
                    && hasPendingArmorStartFallFlying()) {
                extra.setPendingStartFallFlyingTransaction(false);
                hasDelayedTakeOffShit = true;
            }
            if (willContinueFly) {
                extra.switchSlotToArmor(armorGlideTransactionSlot);
                if (hasDelayedTakeOffShit) {
                    extra.tryStartFallFlying(false, -1, extra::flushRockets);
                } else {
                    // wait next delay takeoff shit
                    extra.queueResetHandler.requestManualResetFallFlying(
                            extra.closeContinueFly.get().getValue());
                    extra.requestAutoTakeoff();
                }
                //                nextPacketResetFallFlying.add(Tasks.getTick() + closeContinueFly.get().getValue());
                //                mc.getNetworkHandler().sendPacket(new ClientCommandC2SPacket(mc.player,
                // ClientCommandC2SPacket.Mode.START_FALL_FLYING));

            } else {
                if (hasDelayedTakeOffShit) {
                    extra.clearRockets();
                    EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
                }
            }
            onEndArmorFlyTransaction(willContinueFly);
        }
    }

    public void onEndArmorFlyTransaction(boolean willContinueGliding) {
        if (armorGlideTransactionSlot != -1) {
            if (mc.player.onGround()
                    && !mc.player.isFallFlying()
                    && extra.armorFly.get()
                    && extra.landAutoClose.get()) {
                HotKeyUtils.wrapFlagAsToggle(extra.armorFlyPath.add("enable").toPath(), extra.armorFly)
                        .run();
            }
            if (extra.landAutoSneak.get() && !mc.player.isShiftKeyDown()) {
                extra.nextLandingSneak = 2;
            }
            // use autoSwitch for
            if (willContinueGliding) {
                broadcastSwapBackSlot(armorGlideTransactionSlot);
            }
        }
        armorGlideTransactionSlot = -1;
        armorGlideTransactionAbort = false;
        pendingDelay3C3UCancel = false;
    }

    public void broadcastSwapBackSlot(int swapBack) {
        if (mc.player.isFallFlying()) {
            // whatever the auto switch setting: the chest armor goes back once the player stops gliding
            extra.setAutoSwitchTransaction(true);
        }
        if (this.armorGlideTransactionSlot != -1) {
            this.armorGlideTransactionSlot = swapBack;
        }
    }

    private void clearPreviousResyncTransaction() {
        extra.setAutoSwitchTransaction(false);
        extra.unbreakableElytraHandler.clearPendingTransaction();
        extra.queueResetHandler.clear();
    }

    public void startArmorFlyTransaction(int value) {
        if (ElytraExtra.checkNull()) return;
        if (armorGlideTransactionSlot == -1) {
            if (value != -1
                    && value < mc.player.inventoryMenu.slots.size()
                    && extra.canStopFallFlying(
                            mc.player.inventoryMenu.slots.get(value).getItem())) {
                armorGlideTransactionSlot = value;
                clearPreviousResyncTransaction();
                extra.switchSlotToArmor(value);

            } else {
                if (!ElytraExtra.isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
                    int swapBackSlot = ElytraExtra.findElytra();
                    if (swapBackSlot != -1) {
                        this.armorGlideTransactionSlot = swapBackSlot;
                        clearPreviousResyncTransaction();
                    }
                } else if (ElytraExtra.hasGlidingEquipments()) {
                    ItemStack stack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
                    if (ElytraExtra.isValidElytra(stack)) {
                        int slot = extra.findEmptySlotForElytra();
                        if (slot != -1) {
                            armorGlideTransactionSlot = slot;
                            clearPreviousResyncTransaction();
                            extra.switchSlotToArmor(slot);
                        }
                    }
                }
            }
        }
    }

    public void onToggleArmorFly(boolean armorFly) {
        if (mc.player != null && mc.player.isFallFlying()) {
            if (!armorFly) {
                endArmorFlyTransaction(extra.closeContinueFly.get().isPresent());
            } else {
                startArmorFlyTransaction(-1);
            }
        }
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        if (event.isCancelled() || !extra.armorFly.get() || !hasPendingArmorStartFallFlying()) return;
        event.cancel();
        if (extra.armorMode.get() == ElytraExtra.ArmorFlyMode.TICK_3C3U) {
            if (!ElytraExtra.canContinueGliding()) {
                extra.clearRockets();
                EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
                onEndArmorFlyTransaction(false);
                skipArmorFlyProcessing = true;
            } else {
                pendingDelay3C3UCancel = true;
            }
        } else if (onSwitchItemArmorFallFlying()) {
            extra.tryStartFallFlying(false, -1, () -> {
                extra.flushRockets();
                if (extra.postTickSwapWithChestSlot != -1
                        && extra.armorMode.get() != ElytraExtra.ArmorFlyMode.TICK_LEGACY) {
                    final int idx = extra.postTickSwapWithChestSlot;
                    extra.switchSlotToArmor(idx);
                    extra.postTickSwapWithChestSlot = -1;
                }
            });
        } else {
            extra.clearRockets();
            EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
            onEndArmorFlyTransaction(false);
            skipArmorFlyProcessing = true;
        }
    }

    @Override
    public void onBeforePacket(Event<LegalMovementManager> movementManagerEvent, boolean startFallFlyingThisTick) {
        // using elytra glide
        if (startFallFlyingThisTick
                && extra.armorFly.get()
                && !extra.handControl.get()
                && armorGlideTransactionSlot == -1) {
            startArmorFlyTransaction(-1);
        }
        if (isCurrentArmorGliding() && extra.poseFix.get()) {
            mc.player.setPose(Pose.STANDING);
        }
    }

    @Override
    public void onPreMove(Event<LegalMovementManager> movementManagerEvent) {
        boolean skipArmorFlyProcessing = this.skipArmorFlyProcessing;
        this.skipArmorFlyProcessing = false;
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        armor_fly:
        if (player.isFallFlying()) {
            if (skipArmorFlyProcessing) {
                break armor_fly;
            }
            if (extra.armorFly.get()) {
                if (isCurrentArmorGlidingAbortState()) {
                    // postTickSwapWithChestSlot = -1;
                    // trigger flush rockets
                    extra.requestRocketFlush();
                }

                if (extra.armorMode.get() == ElytraExtra.ArmorFlyMode.TICK_LEGACY
                        && extra.postTickSwapWithChestSlot == -1) {
                    // Without a pending reset transaction, keep the legacy one-swap-per-movement-tick behavior.
                    boolean canGlide = ElytraExtra.canContinueGliding();
                    if (canGlide) {
                        if (!ElytraExtra.isValidElytra(player.getItemBySlot(EquipmentSlot.CHEST))) {
                            int idx = ElytraExtra.findElytra();
                            if (idx != -1) {
                                extra.switchSlotToArmor(idx);
                                extra.postTickSwapWithChestSlot = idx;
                                this.armorGlideTransactionSlot = extra.postTickSwapWithChestSlot;
                            }
                        } else {
                            // switch to origin armor
                            extra.switchSlotToArmor(armorGlideTransactionSlot);
                            extra.postTickSwapWithChestSlot = armorGlideTransactionSlot;
                        }
                    } else {
                        onEndArmorFlyTransaction(false);
                        break armor_fly;
                    }
                }
                if (pendingDelay3C3UCancel
                        && PlayerStateManager.INSTANCE.lastStartGlidingTick + extra.armorGlideTakeoffIntervalTicks.get()
                                <= Tasks.getTick()) {
                    pendingDelay3C3UCancel = false;
                    // this takeoff runs outside the handler events: let the elytra blink wrap it like a takeoff
                    ElytraGlideBlinkPreHandler blinkPre = extra.getHandler(ElytraGlideBlinkPreHandler.class);
                    ElytraGlideBlinkPostHandler blinkPost = extra.getHandler(ElytraGlideBlinkPostHandler.class);
                    boolean blinkQueued = blinkPre != null && blinkPre.beginExternalTakeOff();
                    if (onSwitchItemArmorFallFlying()) {
                        extra.tryStartFallFlying(false, -1, extra::flushRockets);
                        if (blinkPost != null) blinkPost.endExternalTakeOff(blinkQueued, true);
                    } else {
                        if (blinkPost != null) blinkPost.endExternalTakeOff(blinkQueued, false);
                        extra.clearRockets();
                        EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
                        onEndArmorFlyTransaction(false);
                        break armor_fly;
                    }
                }
            } else {
                onEndArmorFlyTransaction(false);
            }
        } else {
            onEndArmorFlyTransaction(false);
        }
    }
}