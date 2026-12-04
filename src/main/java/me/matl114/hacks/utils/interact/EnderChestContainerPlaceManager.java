package me.matl114.hacks.utils.interact;

import javax.annotation.Nullable;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.utils.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class EnderChestContainerPlaceManager extends ContainerPlaceManager {
    public EnderChestContainerPlaceManager() {}

    @Override
    protected boolean isContainerBlock(BlockPos pos) {
        return mc.level.getBlockState(pos).is(Blocks.ENDER_CHEST);
    }

    @Override
    protected boolean canOpen(BlockPos pos, BlockState state) {
        return InteractUtils.canEnderChestOpen(mc.level, pos);
    }

    @Override
    @Nullable
    protected BlockState getBlockPlacement(BlockHitResult hit) {
        return InteractUtils.getBlockPlacement(Blocks.ENDER_CHEST, mc.player, mc.level, hit);
    }

    @Override
    public boolean hasPlaceItem(@Nullable Slot itemSlot) {
        return InventoryUtils.findPlayerItem(stack -> stack.is(Items.ENDER_CHEST), false, false) != null;
    }

    @Override
    protected InteractResult interactPlace(BlockHitResult hit, BlockState targetState, @Nullable Slot itemSlot) {
        var stack = InventoryUtils.findPlayerItem(item -> item.is(Items.ENDER_CHEST), false, false);
        if (stack == null) return InteractResult.UNREACHABLE_STATE;
        Runnable restore = InvExtra.INSTANCE.swapItemToHand(stack.index(), false);
        if (restore == null) return InteractResult.UNREACHABLE_STATE;
        try {
            return Interact.INSTANCE.interactPlaceBlock(hit, targetState);
        } finally {
            InteractionTasks.finishInteractGhostHand(Interact.INSTANCE.blockMode.get(), restore);
        }
    }
}
