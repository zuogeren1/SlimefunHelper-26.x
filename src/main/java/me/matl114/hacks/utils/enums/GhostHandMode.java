package me.matl114.hacks.utils.enums;

import me.matl114.managers.config.ConfigEnum;
import me.matl114.utils.InventoryUtils;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

public enum GhostHandMode implements ConfigEnum {
    INV_SWAP(InventoryUtils.getPlayerInvSize()),
    HOT_BAR_ONLY(9),
    // 主手：快捷栏内的物品切换快捷栏，其余物品走物品栏切换；副手照旧
    MIXED(InventoryUtils.getPlayerInvSize()),
    INV_CLICK(InventoryUtils.getPlayerInvSize()),
    HOT_BAR_CACHED(InventoryUtils.getPlayerInvSize());
    ;

    final int searchSize;

    GhostHandMode(int size) {
        searchSize = size;
    }

    @Override
    public String getConfigEnumType() {
        return "ghost_hand_mode";
    }

    public int getSearchSize(boolean offHand) {
        return offHand ? InventoryUtils.getPlayerInvSize() : searchSize;
    }

    public boolean isAcceptable(int index) {
        return index == 40 || index < searchSize;
    }

    /**
     * Whether the item in a screen slot may be swapped into the hand. In {@link #HOT_BAR_ONLY} the main hand only
     * takes the player's hotbar (or offhand); other modes, and the offhand, take any slot of the open screen. A slot of
     * another container must also accept the item back, or the restore swap could not return it (an output slot).
     */
    public boolean isSlotAcceptable(Slot slot, boolean offHand) {
        if (slot.container instanceof Inventory) {
            return offHand || isAcceptable(slot.getContainerSlot());
        }
        return (offHand || this != HOT_BAR_ONLY) && slot.mayPlace(slot.getItem());
    }

    public GhostHandMode getPreferredMode(int index) {
        return isAcceptable(index) ? this : INV_SWAP;
    }
}
