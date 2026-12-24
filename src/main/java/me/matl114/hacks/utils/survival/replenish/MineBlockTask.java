package me.matl114.hacks.utils.survival.replenish;

import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.withinRange;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.modules.mine.QueueMine;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import static me.matl114.hacks.utils.survival.ReplenishManager.goalNear;

/**
 * Mines positions one by one with {@code MineExtra.tickUpdateMiningProgress} and its own {@link GhostHandMode#HOT_BAR_ONLY}
 * ghost hand (not MineExtra's or QueueMine's ghost hand settings) only within InteractExtra's interaction range and when QueueMine's queue is empty (so the two never fight over the current
 * mining position). Out-of-range positions are approached through {@link ReplenishManager#approach(BlockPos)} (nothing else is done out of range), and
 * mining starts as soon as the position is in range without waiting for the walk to end.
 * Subclasses may change the tool per position with {@link #prepareMining} and {@link #onPositionDone} (e.g.
 * {@link MineEnderBlockTask}). On the first tick the positions and their block states are read once (air is
 * skipped). When {@code tickUpdateMiningProgress} reports that it finished the block (an instant START or a STOP
 * packet), the task waits for the ack ({@code SequencedActionManager.isWaitingBlockAction}, START and STOP) without
 * mining. Once no action of the position waits any more, a changed block is done; a block still in its start state, or
 * any block still waiting after {@value #ACK_TIMEOUT_TICKS} ticks, is a failed break: the mining position and progress
 * are reset and it is mined again, up to {@value #MAX_ATTEMPTS} attempts. After that the run is marked failed and the
 * position is skipped. A block that changed without such a finished break (e.g. broken by something else) is done once
 * no action of it waits, or goes through the same ack wait when one does. The walk stops as soon as a position is done. With {@code pickItem}, the item entities within
 * 1.0 of a finished position are captured right then and picked up by a {@link PickEntityTask} while the next position
 * is mined.
 */
public class MineBlockTask implements Task {
    private static final int RETRY_TICKS = 200;
    private static final int MAX_EXPECTED_TICKS = 6000;
    private static final int MAX_ATTEMPTS = 8;
    private static final int ACK_TIMEOUT_TICKS = 30;
    private static final double DROP_CAPTURE_RADIUS = 1.0D;

    private final Supplier<Collection<BlockPos>> positionSupplier;
    private final boolean pickItem;
    private final PickEntityTask pickTask = new PickEntityTask(List.of());
    private List<BlockPos> positions;
    private Map<BlockPos, BlockState> startStates;
    private int index;
    private int ticks;
    private boolean awaitingAck;
    private int ackTicks;
    private int attempts;

    public MineBlockTask(Supplier<Collection<BlockPos>> positions) {
        this(positions, false);
    }

    public MineBlockTask(Supplier<Collection<BlockPos>> positions, boolean pickItem) {
        this.positionSupplier = Objects.requireNonNull(positions, "positions");
        this.pickItem = pickItem;
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (positions == null) {
            positions = new ArrayList<>();
            startStates = new HashMap<>();
            for (BlockPos pos : positionSupplier.get()) {
                if (pos == null) continue;
                BlockPos immutable = pos.immutable();
                BlockState state = mc.level.getBlockState(immutable);
                if (!state.isAir() && startStates.putIfAbsent(immutable, state) == null) {
                    positions.add(immutable);
                }
            }
        }
        while (index < positions.size()) {
            BlockPos pos = positions.get(index);
            boolean changed = !mc.level.getBlockState(pos).equals(startStates.get(pos));
            boolean waiting = SequencedActionManager.INSTANCE.isWaitingBlockAction(pos);
            if (awaitingAck) {
                if (waiting && ++ackTicks < ACK_TIMEOUT_TICKS) break;
                awaitingAck = false;
                if (!waiting && changed) {
                    finishPosition(manager, pos);
                    continue;
                }
                // still the start state after the ack, or no ack within ACK_TIMEOUT_TICKS: the break failed
                if (failBreak(manager, pos)) continue;
                break;
            }
            if (changed) {
                if (waiting) {
                    startAckWait();
                    break;
                }
                finishPosition(manager, pos);
                continue;
            }
            break;
        }
        boolean picking = pickItem && !pickTask.onTick(manager);
        if (index < positions.size()) {
            mineAt(manager, positions.get(index), picking);
            return false;
        }
        return !picking;
    }

    private void startAckWait() {
        awaitingAck = true;
        ackTicks = 0;
    }

    private void finishPosition(ReplenishManager manager, BlockPos done) {
        index++;
        onPositionDone(done);
        ticks = 0;
        attempts = 0;
        if (pickItem) {
            pickTask.add(mc.level.getEntities(
                    EntityTypes.ITEM, new AABB(done).inflate(DROP_CAPTURE_RADIUS), entity -> !entity.isRemoved()));
        }
        manager.stopApproach();
    }

    /** Resets the mining position and progress; returns true when the position was skipped after the last attempt. */
    private boolean failBreak(ReplenishManager manager, BlockPos pos) {
        PlayerInteractionAccess.of(mc.gameMode).resetCurrentMiningPos();
        ticks = 0;
        if (++attempts < MAX_ATTEMPTS) return false;
        manager.markFailed();
        index++;
        attempts = 0;
        onPositionDone(pos);
        manager.stopApproach();
        return true;
    }

    protected void mineAt(ReplenishManager manager, BlockPos pos, boolean picking) {
        // a finished break waits for its ack: nothing to mine
        if (awaitingAck) return;
        boolean inRange = picking ? withinRange(pos) : manager.approach(pos);
        // out of InteractExtra's range: do nothing (never tick the mining progress)
        if (!inRange) return;
        // broken locally, waiting for the server to confirm: nothing to mine
        if (!mc.level.getBlockState(pos).equals(startStates.get(pos))) return;
        if (!QueueMine.INSTANCE.isEmpty()) return;
        LegalMiningMode mode =
                QueueMine.INSTANCE == null ? LegalMiningMode.NONE : QueueMine.INSTANCE.legalMiningMode.get();
        if (!MineExtra.INSTANCE.canHandleMineMode(pos, mode)) return;
        Optional<GhostHandMode> ghostHand = prepareMining(pos);
        if (ghostHand == null) return;
        if (++ticks >= retryTicks(pos)) {
            ticks = 0;
            PlayerInteractionAccess.of(mc.gameMode).resetCurrentMiningPos();
        }
        // 提前检查，挖掘成功之后再发送转头
        if (MineExtra.INSTANCE.tickUpdateMiningProgress(pos, true, ghostHand)) {
            MineExtra.INSTANCE.handleMineMode(pos, mode);
            startAckWait();
        }
    }

    /** Ticks before restarting: the expected break time with the held tool plus {@value #RETRY_TICKS}. */
    private static int retryTicks(BlockPos pos) {
        float delta = WorldUtils.calcBlockBreakingDelta(mc.level.getBlockState(pos), mc.level, pos);
        int expected = delta > 0.0F ? (int) Math.min(Math.ceil(1.0F / delta), MAX_EXPECTED_TICKS) : MAX_EXPECTED_TICKS;
        return RETRY_TICKS + expected;
    }

    /**
     * Called right before mining {@code pos} this tick; returns the ghost hand to mine with, or {@code null} to skip
     * this tick.
     */
    @Nullable
    protected Optional<GhostHandMode> prepareMining(BlockPos pos) {
        // own hotbar-swap ghost hand, independent of MineExtra's / QueueMine's ghost hand settings
        return Optional.of(GhostHandMode.HOT_BAR_ONLY);
    }

    protected void onPositionDone(BlockPos pos) {}

    protected BlockState getStartState(BlockPos pos) {
        return startStates.get(pos);
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        pickTask.onCancel(manager);
    }
}
