package me.matl114.hacks.utils.interact;

import javax.annotation.Nullable;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.utils.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class ShulkerBoxContainerPlaceManager extends ContainerPlaceManager {
    public ShulkerBoxContainerPlaceManager() {}

    @Override
    protected boolean isContainerBlock(BlockPos pos) {
        return mc.level.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity;
    }

    @Override
    protected boolean canOpen(BlockPos pos, BlockState state) {
        return state.getBlock() instanceof ShulkerBoxBlock && InteractUtils.canShulkerOpen(mc.level, pos, state);
    }

    @Override
    @Nullable
    protected BlockState getBlockPlacement(BlockHitResult hit) {
        return InteractUtils.getBlockPlacement(Blocks.SHULKER_BOX, mc.player, mc.level, hit);
    }

    @Override
    public boolean hasPlaceItem(@Nullable Slot itemSlot) {
        return itemSlot != null
                ? isShulkerBoxItem(itemSlot.getItem())
                : InventoryUtils.findPlayerItem(ShulkerBoxContainerPlaceManager::isShulkerBoxItem, false, false)
                        != null;
    }

    @Override
    protected InteractResult interactPlace(BlockHitResult hit, BlockState targetState, @Nullable Slot itemSlot) {
        Runnable restore;
        if (itemSlot != null) {
            var handler = InvTasks.getCurrentServerScreenHandler(mc.player);
            var screenSlotIndex = handler.findSlot(itemSlot.container, itemSlot.getContainerSlot());
            if (screenSlotIndex.isEmpty() || !isShulkerBoxItem(itemSlot.getItem())) {
                return InteractResult.UNREACHABLE_STATE;
            }
            restore = InvExtra.INSTANCE.swapInventorySlotToHand(screenSlotIndex.getAsInt());
        } else {
            var stack = InventoryUtils.findPlayerItem(ShulkerBoxContainerPlaceManager::isShulkerBoxItem, false, false);
            if (stack == null) return InteractResult.UNREACHABLE_STATE;
            restore = InvExtra.INSTANCE.swapItemToHand(stack.index(), false);
        }
        if (restore == null) return InteractResult.UNREACHABLE_STATE;
        try {
            return Interact.INSTANCE.interactPlaceBlock(hit, targetState);
        } finally {
            InteractionTasks.finishInteractGhostHand(Interact.INSTANCE.blockMode.get(), restore);
        }
    }

    private static boolean isShulkerBoxItem(net.minecraft.world.item.ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof ShulkerBoxBlock;
    }
}
