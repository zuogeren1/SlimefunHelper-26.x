package me.matl114.hacks.utils.survival.replenish;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.survival.ReplenishManager;

/** Runs its sub tasks in order, one step per tick; done when the last one is done. */
public abstract class TaskList implements Task {
    protected final List<Task> subTask = new ArrayList<>();
    protected int index;

    protected TaskList(Task... tasks) {
        Collections.addAll(subTask, tasks);
    }

    public static TaskList of(Task... tasks) {
        return new TaskList(tasks) {};
    }

    /** Replaces the sub tasks and restarts from the first. */
    protected void setTasks(Task... tasks) {
        subTask.clear();
        Collections.addAll(subTask, tasks);
        index = 0;
    }

    @Nullable
    protected Task currentSubTask() {
        return index < subTask.size() ? subTask.get(index) : null;
    }

    public boolean onTick(ReplenishManager manager) {
        Task current = currentSubTask();
        if (current == null) {
            return true;
        }
        if (current.onTick(manager)) {
            index++;
        }
        return index >= subTask.size();
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        Task current = currentSubTask();
        if (current != null) {
            current.onCancel(manager);
        }
    }
}
