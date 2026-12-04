package me.matl114.hacks.utils.survival.replenish;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.UUID;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;

/**
 * Walks to the given entities one by one, like the old ElytraReplenishManager pickup: Baritone when the entity is far,
 * the adjustment schedular when it is near (within {@value #ADJUST_HORIZONTAL} blocks horizontally and
 * {@value #ADJUST_VERTICAL} vertically). The adjustment schedular only walks, so when it reports the entity
 * unreachable, or the distance has not improved for {@value #STALL_TICKS} ticks, that entity goes to Baritone (which
 * may mine its way there). An entity is reached when the player is within {@value #REACHED_DISTANCE} blocks of it (3D)
 * or it is gone; once reached, waits at most {@value #WAIT_TICKS} ticks for it to disappear (picked up), then goes on.
 * An entity not reached within {@value #GIVE_UP_TICKS} ticks is given up and the run marked failed. Entities can be
 * added while running; done when none is left.
 */
public class PickEntityTask implements Task {
    private static final int WAIT_TICKS = 20;
    private static final int STALL_TICKS = 40;
    private static final int ADJUST_SETTLE_TICKS = 5;
    private static final int GIVE_UP_TICKS = 600;
    private static final double REACHED_DISTANCE = 0.1D;
    private static final double ADJUST_HORIZONTAL = 6.0D;
    private static final double ADJUST_VERTICAL = 1.5D;
    private static final double PROGRESS_EPSILON = 0.05D;
    private static final double BARITONE_GOAL_RADIUS = 1.0D;

    private final Deque<UUID> queue = new ArrayDeque<>();
    private UUID current;
    private boolean reached;
    private int waitTicks;
    private int ticks;
    private int stallTicks;
    private double bestDistance;
    private boolean useBaritone;

    public PickEntityTask(Collection<? extends Entity> entities) {
        add(entities);
    }

    public void add(Collection<? extends Entity> entities) {
        for (Entity entity : entities) {
            queue.addLast(entity.getUUID());
        }
    }

    public boolean isIdle() {
        return current == null && queue.isEmpty();
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        Entity entity = current == null ? null : mc.level.getEntities().get(current);
        while (current == null || entity == null || entity.isRemoved()) {
            current = queue.poll();
            entity = current == null ? null : mc.level.getEntities().get(current);
            reached = false;
            waitTicks = 0;
            ticks = 0;
            stallTicks = 0;
            bestDistance = Double.MAX_VALUE;
            useBaritone = false;
            if (current == null) {
                return true;
            }
        }
        Vec3 target = entity.position();
        double distance = mc.player.position().distanceTo(target);
        if (!reached && distance <= REACHED_DISTANCE) {
            reached = true;
        }
        if (!reached && ++ticks > GIVE_UP_TICKS) {
            manager.markFailed();
            current = null;
            return queue.isEmpty();
        }
        if (distance < bestDistance - PROGRESS_EPSILON) {
            bestDistance = distance;
            stallTicks = 0;
        } else {
            stallTicks++;
        }
        if (reached) {
            if (++waitTicks > WAIT_TICKS) {
                current = null;
                return queue.isEmpty();
            }
            manager.submitAdjustGoal(target);
            return false;
        }
        Vec3 delta = target.subtract(mc.player.position());
        boolean near = delta.horizontalDistanceSqr() <= ADJUST_HORIZONTAL * ADJUST_HORIZONTAL
                && Math.abs(delta.y) <= ADJUST_VERTICAL;
        // the adjustment status is only about this entity once it has been ticked towards it for a while (it keeps
        // the status of the previous goal until then)
        if (near
                && !useBaritone
                && ((ticks > ADJUST_SETTLE_TICKS && manager.isAdjustUnreachable()) || stallTicks >= STALL_TICKS)) {
            useBaritone = true;
            stallTicks = 0;
        }
        if (near && !useBaritone) {
            manager.submitAdjustGoal(target);
        } else {
            // 1.0 (Manhattan, from the standing block centre) is reachable for any drop position, even one lying on
            // a block corner, and stays inside the pickup range (player box expanded by 1 block)
            manager.submitGoal(new GoalNear(target, BARITONE_GOAL_RADIUS));
        }
        return false;
    }
}
