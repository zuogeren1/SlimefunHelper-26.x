package me.matl114.mixins.access;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import me.matl114.accessors.access.PendingUpdateManagerAccess;
import me.matl114.utils.collections.IndexEntry;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Environment(EnvType.CLIENT)
@Mixin(BlockStatePredictionHandler.class)
public abstract class PendingUpdateManagerMixin implements PendingUpdateManagerAccess {

    @Shadow
    @Final
    private Long2ObjectOpenHashMap<BlockStatePredictionHandler.ServerVerifiedState> serverVerifiedStates;

    @Shadow
    private int currentSequenceNr;

    @Shadow
    private boolean isPredicting;

    /**
     * 位置 -> 该位置每个预测 sequence 的 pending（sequence 升序，每个 sequence 一条），
     * blockState 为这个 sequence 第一次改动之前的状态。与原版条目一一对应：原版条目的 sequence 恒为表中最后一条的 sequence。
     */
    @Unique
    private final Long2ObjectOpenHashMap<List<IndexEntry<BlockState>>> sequencePendings =
            new Long2ObjectOpenHashMap<>();

    @Inject(method = "retainKnownServerState", at = @At("HEAD"))
    private void recordSequencePending(BlockPos pos, BlockState state, LocalPlayer player, CallbackInfo ci) {
        List<IndexEntry<BlockState>> pendings =
                sequencePendings.computeIfAbsent(pos.asLong(), key -> new ArrayList<>());
        // <pos, seq> 唯一：同一 sequence 只记第一次改动之前的状态；按 sequence 升序插入
        int index = pendings.size();
        while (index > 0 && pendings.get(index - 1).index() >= this.currentSequenceNr) {
            if (pendings.get(index - 1).index() == this.currentSequenceNr) {
                return;
            }
            index--;
        }
        pendings.add(index, new IndexEntry<>(this.currentSequenceNr, state));
    }

    /**
     * 有 pending 时收到服务端方块更新：原版用它覆盖唯一一条记录的状态，作为最早 pending 之前的基准。
     * 这里同样只覆盖最早一条的状态，不新增条目，保持 <pos, seq> 唯一。
     */
    @Inject(method = "updateKnownServerState", at = @At("HEAD"))
    private void updateSequencePending(BlockPos pos, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        List<IndexEntry<BlockState>> pendings = sequencePendings.get(pos.asLong());
        if (pendings != null && !pendings.isEmpty() && serverVerifiedStates.containsKey(pos.asLong())) {
            pendings.set(0, new IndexEntry<>(pendings.getFirst().index(), state));
        }
    }

    /** 与原版一致：已确认的 sequence 不再 pending。 */
    @Inject(method = "endPredictionsUpTo", at = @At("HEAD"))
    private void dropProcessedPendings(int maxProcessableSequence, ClientLevel world, CallbackInfo ci) {
        var iterator = sequencePendings.values().iterator();
        while (iterator.hasNext()) {
            List<IndexEntry<BlockState>> pendings = iterator.next();
            pendings.removeIf(pending -> pending.index() <= maxProcessableSequence);
            if (pendings.isEmpty()) {
                iterator.remove();
            }
        }
    }

    /** 该位置 sequence 不小于 {@code sequenceNumber} 的最早一条，即 {@code sequenceNumber} 预测之前的状态。 */
    @Unique
    private static IndexEntry<BlockState> firstPendingFrom(
            List<IndexEntry<BlockState>> pendings, int sequenceNumber) {
        for (IndexEntry<BlockState> pending : pendings) {
            if (pending.index() >= sequenceNumber) {
                return pending;
            }
        }
        return null;
    }

    @Unique
    public Optional<BlockState> getPendingBlockState(int sequenceNumber, BlockPos pos) {
        List<IndexEntry<BlockState>> pendings = sequencePendings.get(pos.asLong());
        IndexEntry<BlockState> pending = pendings == null ? null : firstPendingFrom(pendings, sequenceNumber);
        return pending == null ? Optional.empty() : Optional.of(pending.val());
    }

    @Unique
    public Map<BlockPos, IndexEntry<BlockState>> getPendingBlockStates(int sequenceNumber) {
        Map<BlockPos, IndexEntry<BlockState>> states = new HashMap<>();
        for (var entry : sequencePendings.long2ObjectEntrySet()) {
            IndexEntry<BlockState> pending = firstPendingFrom(entry.getValue(), sequenceNumber);
            if (pending != null) {
                states.put(BlockPos.of(entry.getLongKey()), pending);
            }
        }
        return states;
    }

    @Unique
    public void restorePendingUpdate(int seq) {
        dropPendingsFrom(seq);
    }

    @Unique
    public void restorePredictionSequence(int sequence, boolean pendingSequence) {
        this.currentSequenceNr = sequence;
        this.isPredicting = pendingSequence;
        // 大于它的 sequence 之后会被重新分配，残留的记录必须清掉
        dropPendingsFrom(sequence + 1);
    }

    /**
     * 撤销 sequence 不小于 {@code seq} 的 pending，并据此修正原版条目：被撤销的预测只会新建原版条目或刷新其 sequence，
     * 不改其方块状态。所以还有剩余记录的位置，把原版条目的 sequence 还原为剩余最后一条的；没有剩余记录的位置，
     * 原版条目是被撤销的预测新建的，直接移除。
     */
    @Unique
    private void dropPendingsFrom(int seq) {
        var iterator = sequencePendings.long2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            List<IndexEntry<BlockState>> pendings = entry.getValue();
            if (!pendings.removeIf(pending -> pending.index() >= seq)) {
                continue;
            }
            long pos = entry.getLongKey();
            BlockStatePredictionHandler.ServerVerifiedState vanilla = serverVerifiedStates.get(pos);
            if (pendings.isEmpty()) {
                iterator.remove();
                if (vanilla != null) {
                    serverVerifiedStates.remove(pos);
                }
            } else if (vanilla != null) {
                vanilla.sequence = pendings.getLast().index();
            }
        }
    }
}
