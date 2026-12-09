package me.matl114.hacks.utils.survival.replenish;

import static me.matl114.hacks.utils.survival.ReplenishManager.mc;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Supplier;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;

/**
 * {@link MineBlockTask} that mines ender chests with a tool held in the main hand instead of the ghost hand: silk touch
 * first, then the fastest ({@link #findSilkPreferredTool}), so a silk-touch shovel beats a plain pickaxe. The tool is
 * swapped in with the two-argument {@link InvExtra#swapItemToHand(int, boolean)} once the chest is within reach and
 * QueueMine's queue is empty, and swapped back when the chest is mined or the task is cancelled. Other blocks are
 * mined by {@link MineBlockTask} with MineExtra's default ghost hand.
 */
public class MineEnderBlockTask extends MineBlockTask {
    private Runnable restore;
    private ItemStack toolCopy;
    private BlockPos toolPos;

    public MineEnderBlockTask(Supplier<Collection<BlockPos>> positions) {
        super(positions);
    }

    public MineEnderBlockTask(Supplier<Collection<BlockPos>> positions, boolean pickItem) {
        super(positions, pickItem);
    }

    public static boolean shouldUse(BlockState state) {
        return state != null && state.is(Blocks.ENDER_CHEST);
    }

    public static int findSilkPreferredTool(BlockState state) {
        if (mc.player == null) return -1;

        int selectedSlot = InventoryUtils.getSelectedSlot();
        int bestIndex = -1;
        boolean bestHasSilk = false;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < ReplenishManager.INVENTORY_SIZE; index++) {
            ItemStack stack = mc.player.getInventory().getItem(index);
            if (index != selectedSlot && (stack.isEmpty() || !MineExtra.hasEnoughDurability(stack))) continue;

            boolean hasSilk =
                    ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(stack), Enchantments.SILK_TOUCH) > 0;
            double score = MineExtra.scoreTool(mc.player, state, stack, false);
            if (bestIndex < 0
                    || isPreferredTool(index, hasSilk, score, bestIndex, bestHasSilk, bestScore, selectedSlot)) {
                bestIndex = index;
                bestHasSilk = hasSilk;
                bestScore = score;
            }
        }
        return bestIndex;
    }

    private static boolean isPreferredTool(
            int index,
            boolean hasSilk,
            double score,
            int bestIndex,
            boolean bestHasSilk,
            double bestScore,
            int selectedSlot) {
        if (hasSilk != bestHasSilk) return hasSilk;
        int scoreComparison = Double.compare(score, bestScore);
        if (scoreComparison != 0) return scoreComparison > 0;
        boolean selected = index == selectedSlot;
        boolean bestSelected = bestIndex == selectedSlot;
        if (selected != bestSelected) return selected;
        boolean hotbar = index < 9;
        boolean bestHotbar = bestIndex < 9;
        if (hotbar != bestHotbar) return hotbar;
        return index < bestIndex;
    }

    @Override
    protected Optional<GhostHandMode> prepareMining(BlockPos pos) {
        if (!shouldUse(getStartState(pos))) return super.prepareMining(pos);

        if (restore != null
                && (!pos.equals(toolPos)
                        // item only: the durability of the tool may change while mining
                        || !ItemStack.isSameItem(mc.player.getMainHandItem(), toolCopy))) {
            restoreTool();
        }
        if (restore == null) {
            int slot = findSilkPreferredTool(getStartState(pos));
            if (slot < 0) return null;
            toolCopy = mc.player.getInventory().getItem(slot).copy();
            restore = InvExtra.INSTANCE.swapItemToHand(slot, false);
            if (restore == null) return null;
            toolPos = pos;
        }
        return Optional.empty();
    }

    @Override
    protected void onPositionDone(BlockPos pos) {
        if (pos.equals(toolPos)) restoreTool();
    }

    public void restoreTool() {
        if (restore != null) {
            Runnable runnable = restore;
            restore = null;
            toolCopy = null;
            toolPos = null;
            runnable.run();
        }
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        restoreTool();
        super.onCancel(manager);
    }
}
