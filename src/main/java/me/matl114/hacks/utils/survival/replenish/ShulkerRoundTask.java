package me.matl114.hacks.utils.survival.replenish;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.utils.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.backpackShulkers;
import static me.matl114.hacks.utils.survival.ReplenishManager.enderChestAvailable;
import static me.matl114.hacks.utils.survival.ReplenishManager.findBackpackSlot;
import static me.matl114.hacks.utils.survival.ReplenishManager.indexOfStack;
import static me.matl114.hacks.utils.survival.ReplenishManager.isShulkerBox;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.openEnderChest;
import static me.matl114.hacks.utils.survival.ReplenishManager.quickMove;

/**
 * Round based shulker work: each round uses one box, from the backpack first, otherwise taken from the ender
 * chest. A round places the box, moves items (subclass), mines the box at once, picks it up and, when it came from
 * the ender chest, puts it straight back. Rounds go on until {@link #satisfied()}, no useful box is found, or a
 * round moved nothing.
 */
public abstract class ShulkerRoundTask extends TaskList {
    private enum Step {
        PLAN,
        FETCH,
        ROUND
    }

    private Step step = Step.PLAN;
    private boolean enderExhausted;
    private OpenScreenTask enderChestOpenTask;
    private Set<ItemStack> boxesBefore = Collections.emptySet();
    private int progressBefore;
    private OptionalInt cachedTempSlot = OptionalInt.empty();

    @Nullable
    private ReplenishManager manager;

    /** Nothing left to do. */
    protected abstract boolean satisfied();

    /** How useful a box (item stack) is; null when it is of no use. */
    @Nullable
    protected abstract Double scoreBox(ItemStack box);

    /** Queues the clicks of one round on the opened box. */
    protected abstract void transfer(AbstractContainerMenu box, InventoryOperationTask op);

    /** A value that changes whenever a round moved something. */
    protected abstract int progress();

    /**
     * Backpack slots a transfer keeps empty: one for every block this run placed that is still standing (the open
     * box, a placed ender chest), since each is mined and picked up later; at least one.
     */
    protected int reservedSlots() {
        return Math.max(1, manager == null ? 1 : manager.countPlacedBlocks());
    }

    /** Queues clicks taking loose items straight from the opened ender chest (before taking a box). */
    protected void takeLooseFromEnder(AbstractContainerMenu ender, InventoryOperationTask op) {}

    /** Whether to require an already available ender chest before trying to open or place one. */
    protected boolean requiresExistingEnderChest() {
        return true;
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        this.manager = manager;
        switch (step) {
            case PLAN -> {
                if (satisfied()) {
                    return true;
                }
                int boxIndex = bestBackpackBox(Collections.emptySet());
                if (boxIndex >= 0) {
                    startRound(boxIndex, false, Collections.emptySet());
                    return false;
                }
                if (enderExhausted || (requiresExistingEnderChest() && !enderChestAvailable())) {
                    return true;
                }
                boxesBefore = backpackShulkers();
                OpenScreenTask open = ReplenishManager.openEnderChest();
                enderChestOpenTask = open;
                setTasks(
                        open,
                        new InventoryOperationTask(open::getHandler, (handler, op) -> {
                            takeLooseFromEnder(handler, op);
                            op.submit(() -> takeBestBox(handler));
                        }),
                        ReplenishManager.closeScreenTask());
                step = Step.FETCH;
                return false;
            }
            case FETCH -> {
                if (!super.onTick(manager)) {
                    return false;
                }
                if (enderChestOpenTask == null || enderChestOpenTask.getHandler() == null) {
                    enderExhausted = true;
                    return true;
                }
                int boxIndex = bestBackpackBox(boxesBefore);
                if (boxIndex < 0) {
                    // nothing useful in the ender chest (or no room to take it)
                    enderExhausted = true;
                    step = Step.PLAN;
                    return satisfied() || bestBackpackBox(Collections.emptySet()) < 0;
                }
                startRound(boxIndex, true, boxesBefore);
                return false;
            }
            case ROUND -> {
                if (!super.onTick(manager)) {
                    return false;
                }
                cachedTempSlot = OptionalInt.empty();
                step = Step.PLAN;
                // a round that moved nothing would pick the same box again
                return progress() == progressBefore;
            }
        }
        return true;
    }

    private void startRound(int boxIndex, boolean fromEnder, Set<ItemStack> before) {
        progressBefore = progress();
        ItemStack box = mc.player.getInventory().getItem(boxIndex);
        OpenScreenTask open = OpenScreenTask.place(ReplenishManager::shulkerBoxManager, () -> indexOfStack(box));
        Supplier<Collection<BlockPos>> boxPos = () -> open.getPos() == null ? List.of() : List.of(open.getPos());
        List<Task> tasks = new ArrayList<>(List.of(
                open,
                new InventoryOperationTask(open::getHandler, this::transfer),
                ReplenishManager.closeScreenTask(),
                new MineBlockTask(boxPos, true)));
        if (fromEnder) {
            if (cachedTempSlot.isPresent()) {
                tasks.add(returnCachedBox(before));
            } else {
                // this round's box: a shulker box in the backpack that was not there before the round
                tasks.add(new StoreItemInEnderChestTask(stack -> isShulkerBox(stack) && !before.contains(stack)));
            }
        }
        setTasks(tasks.toArray(Task[]::new));
        step = Step.ROUND;
    }

    private Task returnCachedBox(Set<ItemStack> before) {
        OpenScreenTask open = openEnderChest();
        return TaskList.of(
                open,
                new InventoryOperationTask(open::getHandler, (handler, op) -> {
                    op.submit(() -> {
                        if (cachedTempSlot.isEmpty()
                                || isShulkerBox(handler.getSlot(cachedTempSlot.getAsInt())
                                        .getItem())) return false;
                        int selected = InventoryUtils.getSelectedSlot();
                        ItemStack held = mc.player.getInventory().getItem(selected);
                        if (isShulkerBox(held) && !before.contains(held)) return false;
                        int boxIndex = findBackpackSlot(stack -> isShulkerBox(stack) && !before.contains(stack));
                        if (boxIndex < 0) return false;
                        OptionalInt slot = handler.findSlot(mc.player.getInventory(), boxIndex);
                        if (slot.isEmpty()) return false;
                        mc.gameMode.handleContainerInput(
                                handler.containerId, slot.getAsInt(), selected, ContainerInput.SWAP, mc.player);
                        return true;
                    });
                    op.submit(() -> {
                        int selected = InventoryUtils.getSelectedSlot();
                        if (cachedTempSlot.isEmpty()) return false;
                        int cachedSlot = cachedTempSlot.getAsInt();
                        if (isShulkerBox(handler.getSlot(cachedSlot).getItem())) {
                            int boxIndex = findBackpackSlot(stack -> isShulkerBox(stack) && !before.contains(stack));
                            if (boxIndex < 0) return false;
                            OptionalInt boxSlot = handler.findSlot(mc.player.getInventory(), boxIndex);
                            if (boxSlot.isEmpty() || !quickMove(handler, boxSlot.getAsInt())) return false;
                        } else {
                            mc.gameMode.handleContainerInput(
                                    handler.containerId, cachedSlot, selected, ContainerInput.SWAP, mc.player);
                        }
                        cachedTempSlot = OptionalInt.empty();
                        return true;
                    });
                }),
                ReplenishManager.closeScreenTask(),
                manager -> {
                    if (cachedTempSlot.isPresent()) manager.markFailed();
                    return true;
                });
    }

    /** Best useful box in the backpack, skipping the stacks in {@code skip} (identity). */
    private int bestBackpackBox(Set<ItemStack> skip) {
        int best = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!isShulkerBox(stack) || skip.contains(stack)) continue;
            Double score = scoreBox(stack);
            if (score != null && score > bestScore) {
                best = i;
                bestScore = score;
            }
        }
        return best;
    }

    /** Runs inside the click executor: moves the best useful box of the open ender chest into the backpack. */
    private boolean takeBestBox(AbstractContainerMenu handler) {
        Container top = InventoryUtils.getTopInventory(handler);
        int best = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < top.getContainerSize(); i++) {
            ItemStack stack = top.getItem(i);
            if (!isShulkerBox(stack)) continue;
            Double score = scoreBox(stack);
            if (score != null && score > bestScore) {
                best = i;
                bestScore = score;
            }
        }
        if (best < 0) {
            return false;
        }
        int screenSlot = ReplenishManager.topScreenSlot(handler, best);
        if (screenSlot < 0) return false;
        if (findBackpackSlot(ItemStack::isEmpty) >= 0) return quickMove(handler, screenSlot);
        int selected = InventoryUtils.getSelectedSlot();
        mc.gameMode.handleContainerInput(handler.containerId, screenSlot, selected, ContainerInput.SWAP, mc.player);
        cachedTempSlot = OptionalInt.of(screenSlot);
        return true;
    }
}
