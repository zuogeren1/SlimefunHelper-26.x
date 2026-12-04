package me.matl114.hacks.utils.interact;

import java.util.function.Predicate;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** A manager for blocks that open a work screen on use and keep no contents. */
public final class WorkStationPlaceManager extends ContainerPlaceManager {
    private final Predicate<BlockState> stationBlock;
    private final Block placeBlock;
    private final Predicate<ItemStack> placeItem;

    public WorkStationPlaceManager(
            Predicate<BlockState> stationBlock, Block placeBlock, Predicate<ItemStack> placeItem) {
        this.stationBlock = stationBlock;
        this.placeBlock = placeBlock;
        this.placeItem = placeItem;
    }

    public static WorkStationPlaceManager craftingTable() {
        return of(Blocks.CRAFTING_TABLE);
    }

    public static WorkStationPlaceManager anvil() {
        return new WorkStationPlaceManager(
                state -> state.getBlock() instanceof AnvilBlock,
                Blocks.ANVIL,
                stack -> stack.is(Items.ANVIL) || stack.is(Items.CHIPPED_ANVIL) || stack.is(Items.DAMAGED_ANVIL));
    }

    public static WorkStationPlaceManager smithingTable() {
        return of(Blocks.SMITHING_TABLE);
    }

    public static WorkStationPlaceManager stonecutter() {
        return of(Blocks.STONECUTTER);
    }

    public static WorkStationPlaceManager grindstone() {
        return of(Blocks.GRINDSTONE);
    }

    public static WorkStationPlaceManager loom() {
        return of(Blocks.LOOM);
    }

    public static WorkStationPlaceManager cartographyTable() {
        return of(Blocks.CARTOGRAPHY_TABLE);
    }

    private static WorkStationPlaceManager of(Block block) {
        return new WorkStationPlaceManager(state -> state.is(block), block, stack -> stack.is(block.asItem()));
    }

    @Override
    protected boolean isContainerBlock(BlockPos pos) {
        return stationBlock.test(mc.level.getBlockState(pos));
    }

    @Override
    protected boolean canOpen(BlockPos pos, BlockState state) {
        return stationBlock.test(state) || state.is(placeBlock);
    }

    @Override
    @Nullable
    protected BlockState getBlockPlacement(BlockHitResult hit) {
        return InteractUtils.getBlockPlacement(placeBlock, mc.player, mc.level, hit);
    }

    @Override
    public boolean hasPlaceItem(@Nullable Slot itemSlot) {
        return itemSlot != null
                ? placeItem.test(itemSlot.getItem())
                : InventoryUtils.findPlayerItem(placeItem, false, false) != null;
    }

    @Override
    protected InteractResult interactPlace(BlockHitResult hit, BlockState targetState, @Nullable Slot itemSlot) {
        Runnable restore;
        if (itemSlot != null) {
            var handler = InvTasks.getCurrentServerScreenHandler(mc.player);
            var screenSlotIndex = handler.findSlot(itemSlot.container, itemSlot.getContainerSlot());
            if (screenSlotIndex.isEmpty() || !placeItem.test(itemSlot.getItem())) {
                return InteractResult.UNREACHABLE_STATE;
            }
            restore = InvExtra.INSTANCE.swapInventorySlotToHand(screenSlotIndex.getAsInt());
        } else {
            var stack = InventoryUtils.findPlayerItem(placeItem, false, false);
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
}
