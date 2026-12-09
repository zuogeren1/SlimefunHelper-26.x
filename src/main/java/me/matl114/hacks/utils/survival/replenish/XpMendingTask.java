package me.matl114.hacks.utils.survival.replenish;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import me.matl114.hacks.utils.inventory.ReplenishTemplate;
import me.matl114.hacks.utils.survival.MendingManager;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.utils.InventoryUtils;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Repeatedly replenishes XP bottles and mends the matching tools while the estimated XP need decreases, then stores
 * the leftover bottles back into boxes. Skipped when nothing needs mending. Bottles are matched by
 * {@link ReplenishTemplate}, so extra components such as custom_data do not matter.
 */
public class XpMendingTask extends TaskList {
    public static final ReplenishTemplate EXPERIENCE_BOTTLE = ReplenishTemplate.of(Items.EXPERIENCE_BOTTLE);
    private final Predicate<ItemStack> tools;
    private final MendingManager mendingManager = new MendingManager();
    private boolean planned;
    private boolean storing;
    private int previousXp;
    private boolean hadExperienceBottles;

    public XpMendingTask(Predicate<ItemStack> tools) {
        this.tools = Objects.requireNonNull(tools, "tools");
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (!planned) {
            planned = true;
            previousXp = MendingManager.calculateXPCount(tools);
            if (previousXp == 0) {
                return true;
            }
            planMendingRound();
        }
        if (!super.onTick(manager)) {
            return false;
        }
        if (storing) {
            return true;
        }
        int currentXp = MendingManager.calculateXPCount(tools);
        if (currentXp == 0 || currentXp >= previousXp) {
            storing = true;
            setTasks(new StoreItemTask(EXPERIENCE_BOTTLE::match));
        } else {
            previousXp = currentXp;
            planMendingRound();
        }
        return false;
    }

    private void planMendingRound() {
        setTasks(
                new ReplenishTask(Map.of(EXPERIENCE_BOTTLE, MendingManager.requiredBottlesForSupply(tools))),
                new MendTask());
    }

    public MendingManager getMendingManager() {
        return mendingManager;
    }

    public boolean hadExperienceBottles() {
        return hadExperienceBottles;
    }

    private final class MendTask implements Task {
        private CompletableFuture<MendingManager.Result> future;

        @Override
        public boolean onTick(ReplenishManager manager) {
            if (future == null) {
                if (InventoryUtils.computePlayerInventory(Items.EXPERIENCE_BOTTLE) <= 0) {
                    return true;
                }
                hadExperienceBottles = true;
                // bottles cannot be thrown with a container screen open (e.g. the ender chest the box went back to)
                ReplenishManager.closeScreen();
                future = mendingManager.start(tools);
            }
            if (mendingManager.isRunning()) {
                mendingManager.tick();
            }
            if (!future.isDone()) {
                return false;
            }
            if (future.isCompletedExceptionally()) {
                manager.markFailed();
            }
            return true;
        }

        @Override
        public void onCancel(ReplenishManager manager) {
            if (mendingManager.isRunning()) {
                mendingManager.cancel();
            }
        }
    }
}
