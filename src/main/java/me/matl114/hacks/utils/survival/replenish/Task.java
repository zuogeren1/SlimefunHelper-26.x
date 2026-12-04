package me.matl114.hacks.utils.survival.replenish;

import me.matl114.hacks.utils.survival.ReplenishManager;

public interface Task {
    // return whether go to next Task
    public boolean onTick(ReplenishManager manager);

    /** Called when the manager is cancelled while this task runs. */
    default void onCancel(ReplenishManager manager) {}
}
