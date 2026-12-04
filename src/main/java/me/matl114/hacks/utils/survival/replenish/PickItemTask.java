package me.matl114.hacks.utils.survival.replenish;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import static me.matl114.hacks.utils.survival.ReplenishManager.findNearestDrop;

/**
 * Moves onto the drop matching the predicate that is nearest to {@code center} (within {@code radius} of it);
 * done as soon as none is left. A null center means nothing to pick up.
 */
public class PickItemTask implements Task {

    private final Supplier<Vec3> center;
    private final double radius;
    private final Predicate<ItemStack> predicate;

    public PickItemTask(Supplier<Vec3> center, double radius, Predicate<ItemStack> predicate) {
        this.center = Objects.requireNonNull(center, "center");
        this.radius = radius;
        this.predicate = Objects.requireNonNull(predicate, "predicate");
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        Vec3 from = center.get();
        ItemEntity nearest = from == null ? null : findNearestDrop(from, radius, predicate);
        if (nearest != null) {
            manager.submitAdjustGoal(nearest.position());
            return false;
        }
        return true;
    }
}
