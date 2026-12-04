package me.matl114.hooks.impl.baritone;

import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.interfaces.IGoalRenderPos;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class GoalNearManhattan implements Goal, IGoalRenderPos {

    private final double x;
    private final double y;
    private final double z;
    private final double threshold;

    public GoalNearManhattan(Vec3 pos, double threshold) {
        this(pos.x(), pos.y(), pos.z(), threshold);
    }

    public GoalNearManhattan(double x, double y, double z, double threshold) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.threshold = threshold;
    }

    // Baritone passes the feet block; a player standing in it is at the block's bottom centre (x + 0.5, y, z + 0.5),
    // the position GoalNear.isInGoal(Vec3) measures. Measuring from the block corner instead made goals whose centre
    // has large fractional x/z (e.g. a dropped item at .56/.34 with radius 0.5) impossible for every block.
    @Override
    public boolean isInGoal(int x, int y, int z) {
        double dx = Math.abs(x + 0.5 - this.x);
        double dy = Math.abs(y - this.y);
        double dz = Math.abs(z + 0.5 - this.z);
        return dx + dy + dz <= threshold;
    }

    @Override
    public double heuristic(int x, int y, int z) {
        double dx = x + 0.5 - this.x;
        double dy = y - this.y;
        double dz = z + 0.5 - this.z;

        double manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
        if (manhattan <= threshold) {
            return 0;
        }

        return GoalBlock.calculate(dx, (int) dy, dz);
    }

    @Override
    public double heuristic() {
        return 0;
    }

    @Override
    public BlockPos getGoalPos() {
        return new BlockPos((int) x, (int) y, (int) z);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GoalNearManhattan other)) return false;
        return x == other.x && y == other.y && z == other.z && threshold == other.threshold;
    }

    @Override
    public int hashCode() {
        return (int) Objects.hash(x, y, z, threshold);
    }

    @Override
    public String toString() {
        return String.format("GoalNearManhattan{x=%.2f, y=%.2f, z=%.2f, threshold=%.2f}", x, y, z, threshold);
    }
}
