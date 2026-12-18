package me.matl114.accessors.access;

import java.util.Map;
import java.util.Optional;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public interface PendingUpdateManagerAccess {
    public static PendingUpdateManagerAccess of(BlockStatePredictionHandler manager) {
        return (PendingUpdateManagerAccess) manager;
    }

    /**
     * {@code pos} 在 sequence {@code sequenceNumber} 预测之前的方块状态：该位置 sequence 不小于
     * {@code sequenceNumber} 的最早一条 pending。之后没有预测改过这个位置时为空，即以当前世界为准。
     */
    public Optional<BlockState> getPendingBlockState(int sequenceNumber, BlockPos pos);

    /**
     * 所有被 sequence 不小于 {@code sequenceNumber} 的预测改过的位置，及其在 {@code sequenceNumber} 预测之前的状态。
     * {@link IndexEntry#index()} 是该位置在这之后第一次被改动时的 sequence。
     */
    public Map<BlockPos, IndexEntry<BlockState>> getPendingBlockStates(int sequenceNumber);

    /**
     * 撤销 sequence 不小于 {@code seq} 的 pending，并修正原版 pending 表（只改 sequence 或移除条目，不改方块状态）。
     * 只应用于撤销临时预测：{@code seq} 之后不应有需要保留的真实预测。
     */
    public void restorePendingUpdate(int seq);

    /** 还原预测 sequence 计数，并撤销 sequence 大于它的 pending（这些 sequence 之后会被重新分配）。 */
    public void restorePredictionSequence(int sequence, boolean pendingSequence);
}
