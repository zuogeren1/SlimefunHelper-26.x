package me.matl114.hacks.utils.survival.replenish;

import java.util.function.Predicate;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.world.item.ItemStack;
import static me.matl114.hacks.utils.survival.ReplenishManager.openEnderChest;
import static me.matl114.hacks.utils.survival.ReplenishManager.queueStore;

/** Opens the ender chest and moves every backpack item matching the predicate into it (as far as it fits). */
public class StoreItemInEnderChestTask extends TaskList {
    public StoreItemInEnderChestTask(Predicate<ItemStack> predicate) {
        OpenScreenTask open = openEnderChest();
        setTasks(
                open,
                new InventoryOperationTask(open::getHandler, (handler, op) -> queueStore(handler, op, predicate)),
                ReplenishManager.closeScreenTask());
    }
}
