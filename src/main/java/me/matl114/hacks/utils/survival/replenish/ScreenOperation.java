package me.matl114.hacks.utils.survival.replenish;

import net.minecraft.world.inventory.AbstractContainerMenu;

/** Submits the clicks of one open screen to {@code op} (between its start and finish). */
public interface ScreenOperation {
    void queue(AbstractContainerMenu handler, InventoryOperationTask op);
}
