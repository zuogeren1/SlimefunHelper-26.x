package me.matl114.hacks.utils.survival.replenish;

import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.boxContents;
import static me.matl114.hacks.utils.survival.ReplenishManager.countEmptySlots;
import static me.matl114.hacks.utils.survival.ReplenishManager.hasRoomFor;
import static me.matl114.hacks.utils.survival.ReplenishManager.isShulkerBox;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.quickMove;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.utils.InventoryUtils;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Gets {@code count} items matching the predicate into the backpack: loose items from the ender chest first, then
 * from boxes in the backpack or the ender chest. A box from the ender chest goes back right after it is emptied.
 */
public class FindItemTask extends ShulkerRoundTask {
    final Predicate<ItemStack> predicate;
    private final IntSupplier countSupplier;
    private int required = -1;
    private boolean stopAfterRound;

    public FindItemTask(Predicate<ItemStack> predicate, IntSupplier count) {
        this.predicate = Objects.requireNonNull(predicate, "predicate");
        this.countSupplier = Objects.requireNonNull(count, "count");
    }

    private boolean matches(ItemStack stack) {
        return !stack.isEmpty() && !isShulkerBox(stack) && predicate.test(stack);
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (required < 0) {
            required = Math.max(0, countSupplier.getAsInt());
        }
        return super.onTick(manager);
    }

    @Override
    protected boolean requiresExistingEnderChest() {
        return false;
    }

    @Override
    protected boolean satisfied() {
        return stopAfterRound || progress() >= required;
    }

    @Nullable
    @Override
    protected Double scoreBox(ItemStack box) {
        if (stopAfterRound) return null;
        int count = 0;
        for (ItemStack content : boxContents(box)) {
            if (matches(content)) count += content.getCount();
        }
        return count > 0 ? (double) Math.min(count, required) : null;
    }

    @Override
    protected void takeLooseFromEnder(AbstractContainerMenu ender, InventoryOperationTask op) {
        transfer(ender, op);
    }

    @Override
    protected void transfer(AbstractContainerMenu box, InventoryOperationTask op) {
        Container top = InventoryUtils.getTopInventory(box);
        for (int i = 0; i < top.getContainerSize(); i++) {
            int index = i;
            op.submit(() -> {
                ItemStack stack = top.getItem(index);
                if (!matches(stack) || satisfied()) {
                    return false;
                }
                // one QUICK_MOVE fills at most one empty slot; keep the slots the placed blocks come back into
                if (countEmptySlots() <= reservedSlots()) {
                    stopAfterRound = true;
                    return false;
                }
                int screenSlot = ReplenishManager.topScreenSlot(box, index);
                return screenSlot >= 0 && hasRoomFor(stack) && quickMove(box, screenSlot);
            });
        }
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
