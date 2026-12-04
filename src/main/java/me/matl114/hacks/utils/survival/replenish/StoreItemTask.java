package me.matl114.hacks.utils.survival.replenish;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.SHULKER_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.boxContents;
import static me.matl114.hacks.utils.survival.ReplenishManager.isShulkerBox;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.queueStore;

/**
 * Stores backpack items matching the predicate into boxes that have room (backpack boxes first, then the ender
 * chest's); every box is mined and picked up right after, a box from the ender chest goes back. What does not fit
 * stays in the backpack.
 */
public class StoreItemTask extends ShulkerRoundTask {
    final Predicate<ItemStack> predicate;

    public StoreItemTask(Predicate<ItemStack> predicate) {
        this.predicate = Objects.requireNonNull(predicate, "predicate");
    }

    private boolean matches(ItemStack stack) {
        return !stack.isEmpty() && !isShulkerBox(stack) && predicate.test(stack);
    }

    @Override
    protected boolean satisfied() {
        return progress() == 0;
    }

    @Nullable
    @Override
    protected Double scoreBox(ItemStack box) {
        List<ItemStack> contents = boxContents(box);
        int freeSlots = SHULKER_SIZE - contents.size();
        if (freeSlots > 0) {
            return (double) freeSlots;
        }
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!matches(stack)) continue;
            for (ItemStack content : contents) {
                if (content.getCount() < content.getMaxStackSize()
                        && ItemStack.isSameItemSameComponents(content, stack)) {
                    return 0.5D;
                }
            }
        }
        return null;
    }

    @Override
    protected void transfer(AbstractContainerMenu box, InventoryOperationTask op) {
        queueStore(box, op, this::matches);
    }

    @Override
    protected int progress() {
        int count = 0;
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (matches(stack)) count += stack.getCount();
        }
        return count;
    }
}
