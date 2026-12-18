package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * ElytraExtra's auto switch: when a takeoff fails for want of an elytra on the chest, swaps one in from the
 * inventory, and swaps the best chest armor back at the next client tick once the player stops gliding.
 */
public class AutoSwitchElytraHandler implements ElytraHandler {
    // after the armor glide handler: a takeoff it already made possible is left alone
    public static final int PRIORITY = 400;
    private static final Minecraft mc = Minecraft.getInstance();

    private final ElytraExtra extra;

    public AutoSwitchElytraHandler(ElytraExtra extra) {
        this.extra = extra;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public void onTakeOff(Event<Boolean> event) {
        if (event.context() || !extra.autoSwitch.get()) return;
        if (ElytraExtra.canContinueGliding() && switchElytraToChest()) {
            event.context(Boolean.TRUE);
        }
    }

    /** Puts an elytra on the chest, marking the auto switch transaction; true when the chest holds one after. */
    private boolean switchElytraToChest() {
        ItemStack stack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (ElytraExtra.isValidElytra(stack)) {
            extra.setAutoSwitchTransaction(false);
            return true;
        }
        int elytraIndex = ElytraExtra.findElytra();
        if (elytraIndex == -1) return false;
        extra.setAutoSwitchTransaction(true);
        extra.switchSlotToArmor(elytraIndex);
        return true;
    }

    /** Ends the auto switch transaction once the player stops gliding: the best chest armor goes back on. */
    @Override
    public void onPreTick(Event<Void> event) {
        if (!extra.autoSwitchTransaction || mc.player.isFallFlying()) return;
        if (ElytraExtra.isValidElytra(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
            int slot = extra.findEmptySlotForElytra();
            if (slot != -1) {
                extra.switchSlotToArmor(slot);
            }
        }
        extra.setAutoSwitchTransaction(false);
    }
}