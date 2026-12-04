package me.matl114.hacks.utils.survival.replenish;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.mine.QueueMine;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import static me.matl114.hacks.utils.survival.ReplenishManager.goalNear;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.withinReach;

/**
 * Mines positions one by one with QueueMine. On the first tick the positions and their block states are read once
 * (air is skipped). A position is done when its state is no longer the one read at the start and
 * SequencedActionManager has no pending break on it (by then the drop entity exists). With {@code pickItem}, the
 * item entities within 1.0 of a finished position are captured right then and picked up by a {@link PickEntityTask}
 * while the next position is mined; meanwhile the next mine request is still sent, but no walking goal for mining is
 * submitted.
 */
public class MineBlockTask implements Task {
    private static final int RETRY_TICKS = 200;
    private static final double DROP_CAPTURE_RADIUS = 1.0D;

    private final Supplier<Collection<BlockPos>> positionSupplier;
    private final boolean pickItem;
    private final PickEntityTask pickTask = new PickEntityTask(List.of());
    private List<BlockPos> positions;
    private Map<BlockPos, BlockState> startStates;
    private int index;
    private boolean submitted;
    private int ticks;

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
        while (index < positions.size() && isMined(positions.get(index))) {
            BlockPos done = positions.get(index++);
            submitted = false;
            ticks = 0;
            if (pickItem) {
                pickTask.add(mc.level.getEntities(
                        EntityTypes.ITEM, new AABB(done).inflate(DROP_CAPTURE_RADIUS), entity -> !entity.isRemoved()));
            }
        }
        boolean picking = pickItem && !pickTask.onTick(manager);
        if (index < positions.size()) {
            BlockPos pos = positions.get(index);
            if (!submitted || ++ticks % RETRY_TICKS == 0) {
                submitted = true;
                QueueMine.INSTANCE.sumitMine(pos);
            }
            if (!picking && !withinReach(pos)) {
                manager.submitGoal(goalNear(pos));
            }
            return false;
        }
        return !picking;
    }

    private boolean isMined(BlockPos pos) {
        return !mc.level.getBlockState(pos).equals(startStates.get(pos))
                && !SequencedActionManager.INSTANCE.isWaitingBlockBreakResponse(pos);
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        pickTask.onCancel(manager);
    }
}
