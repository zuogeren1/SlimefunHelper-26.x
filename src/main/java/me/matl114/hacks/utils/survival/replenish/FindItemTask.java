package me.matl114.hacks.utils.survival.replenish;

import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.utils.InventoryUtils;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.boxContents;
import static me.matl114.hacks.utils.survival.ReplenishManager.hasRoomFor;
import static me.matl114.hacks.utils.survival.ReplenishManager.isShulkerBox;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.quickMove;

/**
 * Gets {@code count} items matching the predicate into the backpack: loose items from the ender chest first, then
 * from boxes in the backpack or the ender chest. A box from the ender chest goes back right after it is emptied.
 */
public class FindItemTask extends ShulkerRoundTask {
    final Predicate<ItemStack> predicate;
    private final IntSupplier countSupplier;
    private int required = -1;
    private boolean stopAfterRound;
    private boolean rollbackFailed;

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
        boolean done = super.onTick(manager);
        if (rollbackFailed) {
            manager.markFailed();
            rollbackFailed = false;
        }
        return done;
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
            int[] lastEmptySlot = {-1};
            op.submit(() -> {
                ItemStack stack = top.getItem(index);
                if (!matches(stack) || satisfied()) {
                    return false;
                }
                for (int slot = INVENTORY_SIZE - 1; slot >= 0; slot--) {
                    if (mc.player.getInventory().getItem(slot).isEmpty()) {
                        lastEmptySlot[0] = slot;
                        break;
                    }
                }
                if (lastEmptySlot[0] < 0) {
                    stopAfterRound = true;
                    return false;
                }
                int screenSlot = ReplenishManager.topScreenSlot(box, index);
                boolean clicked = screenSlot >= 0 && hasRoomFor(stack) && quickMove(box, screenSlot);
                if (!clicked) lastEmptySlot[0] = -1;
                return clicked;
            });
            op.submit(() -> {
                if (lastEmptySlot[0] < 0) return false;
                ItemStack moved = mc.player.getInventory().getItem(lastEmptySlot[0]);
                if (moved.isEmpty()) return false;
                stopAfterRound = true;
                var screenSlot = box.findSlot(mc.player.getInventory(), lastEmptySlot[0]);
                if (screenSlot.isEmpty() || !quickMove(box, screenSlot.getAsInt())) {
                    rollbackFailed = true;
                    return false;
                }
                return true;
            });
            op.submit(() -> {
                if (stopAfterRound
                        && lastEmptySlot[0] >= 0
                        && !mc.player.getInventory().getItem(lastEmptySlot[0]).isEmpty()) {
                    rollbackFailed = true;
                }
                return false;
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
