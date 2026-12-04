package me.matl114.hacks.utils.survival.replenish;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.inventory.ReplenishTemplate;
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
 * Like KitReplenish (greedy), without its chain: fills the backpack up to the total count of every template,
 * round by round, from boxes in the backpack or the ender chest.
 */
public class ReplenishTask extends ShulkerRoundTask {
    final Map<ReplenishTemplate, Integer> itemsToReplenish = new LinkedHashMap<>();
    private boolean stopAfterRound;
    private boolean rollbackFailed;

    @Override
    public boolean onTick(ReplenishManager manager) {
        boolean done = super.onTick(manager);
        if (rollbackFailed) {
            manager.markFailed();
            rollbackFailed = false;
        }
        return done;
    }

    public ReplenishTask(List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty() && !isShulkerBox(stack)) {
                itemsToReplenish.merge(ReplenishTemplate.of(stack), stack.getCount(), Integer::sum);
            }
        }
    }

    public ReplenishTask(Map<ReplenishTemplate, Integer> itemsToReplenish) {
        this.itemsToReplenish.putAll(itemsToReplenish);
    }

    /** Missing count per template (only positive entries). */
    private Map<ReplenishTemplate, Integer> missing() {
        Map<ReplenishTemplate, Integer> missing = new LinkedHashMap<>(itemsToReplenish);
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            missing.computeIfPresent(ReplenishTemplate.of(stack), (key, value) -> value - stack.getCount());
        }
        missing.values().removeIf(value -> value <= 0);
        return missing;
    }

    @Override
    protected boolean satisfied() {
        return stopAfterRound || missing().isEmpty();
    }

    @Nullable
    @Override
    protected Double scoreBox(ItemStack box) {
        if (stopAfterRound) return null;
        Map<ReplenishTemplate, Integer> missing = missing();
        double score = 0;
        for (ItemStack content : boxContents(box)) {
            ReplenishTemplate template = ReplenishTemplate.of(content);
            Integer need = missing.get(template);
            if (need == null || need <= 0) continue;
            int supplied = Math.min(need, content.getCount());
            missing.put(template, need - supplied);
            score += supplied * 64.0D / content.getMaxStackSize();
        }
        return score > 0 ? score : null;
    }

    /**
     * Only QUICK_MOVE, as few clicks as possible: per missing template the box's largest stacks first, until the
     * planned amount covers the need (may supply more than needed). Each click checks again when it runs that
     * the template is still missing and the backpack has room.
     */
    @Override
    protected boolean requiresExistingEnderChest() {
        return false;
    }

    @Override
    protected void takeLooseFromEnder(AbstractContainerMenu ender, InventoryOperationTask op) {
        transfer(ender, op);
    }

    @Override
    protected void transfer(AbstractContainerMenu box, InventoryOperationTask op) {
        Container top = InventoryUtils.getTopInventory(box);
        Map<ReplenishTemplate, Integer> planned = missing();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < top.getContainerSize(); i++) {
            ItemStack stack = top.getItem(i);
            if (!stack.isEmpty() && planned.containsKey(ReplenishTemplate.of(stack))) order.add(i);
        }
        order.sort(Comparator.comparingInt((Integer i) -> top.getItem(i).getCount())
                .reversed());
        for (int index : order) {
            ItemStack stack = top.getItem(index);
            ReplenishTemplate template = ReplenishTemplate.of(stack);
            int need = planned.getOrDefault(template, 0);
            if (need <= 0) continue;
            planned.put(template, need - stack.getCount());
            int[] lastEmptySlot = {-1};
            op.submit(() -> {
                ItemStack current = top.getItem(index);
                if (satisfied() || current.isEmpty() || !missing().containsKey(ReplenishTemplate.of(current))) {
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
                boolean clicked = screenSlot >= 0 && hasRoomFor(current) && quickMove(box, screenSlot);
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
            if (!stack.isEmpty() && itemsToReplenish.containsKey(ReplenishTemplate.of(stack))) {
                count += stack.getCount();
            }
        }
        return count;
    }
}
