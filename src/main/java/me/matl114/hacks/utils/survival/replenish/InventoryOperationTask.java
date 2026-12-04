package me.matl114.hacks.utils.survival.replenish;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.world.inventory.AbstractContainerMenu;
import static me.matl114.hacks.utils.survival.ReplenishManager.isServerHandler;

/**
 * Container clicks of one open screen: {@link #start} marks the work begun on a handler, {@link #submit} hands one
 * click (one task) to the click executor, wrapped so it runs only while that handler is still the server's open
 * screen, and {@link #finish} queues {@code () -> working = false, return false} behind them, so {@code working}
 * clears once every task submitted before it has run (whether it clicked or not). As a {@link Task} it is done
 * when {@code working} is clear. Built with a handler supplier and an operation, its first tick does start /
 * operation / finish by itself (nothing to do when the handler is null or no longer open). It does not close the
 * screen.
 */
public class InventoryOperationTask implements Task {
    private final Supplier<AbstractContainerMenu> handlerSupplier;
    private final ScreenOperation operation;
    private AbstractContainerMenu handler;
    private boolean started;
    private boolean finishSubmitted;
    private boolean working;
    private boolean cancelled;

    /** For manual use: the caller calls {@link #start}, {@link #submit} and {@link #finish}. */
    public InventoryOperationTask() {
        this.handlerSupplier = null;
        this.operation = null;
    }

    public InventoryOperationTask(Supplier<AbstractContainerMenu> handlerSupplier, ScreenOperation operation) {
        this.handlerSupplier = Objects.requireNonNull(handlerSupplier, "handlerSupplier");
        this.operation = Objects.requireNonNull(operation, "operation");
    }

    /** Begins the work on {@code handler}; submitted clicks only run while it is the server's open screen. */
    public void start(AbstractContainerMenu handler) {
        if (started) {
            throw new IllegalStateException("InventoryOperationTask already started");
        }
        this.handler = Objects.requireNonNull(handler, "handler");
        started = true;
        working = true;
    }

    /** Submits one click; it returns whether it clicked (counts against the executor's rate). */
    public void submit(BooleanSupplier click) {
        if (!started || finishSubmitted) {
            throw new IllegalStateException("submit outside start() .. finish()");
        }
        AbstractContainerMenu current = handler;
        InvTasks.getClickExecutor().execute(() -> !cancelled && isServerHandler(current) && click.getAsBoolean());
    }

    /** Submits one click that always counts as a click. */
    public void submit(Runnable click) {
        submit(() -> {
            click.run();
            return true;
        });
    }

    /** Marks the end of the submitted clicks; {@code working} clears after all of them ran. */
    public void finish() {
        if (!started || finishSubmitted) {
            throw new IllegalStateException("finish outside start() .. finish()");
        }
        finishSubmitted = true;
        InvTasks.getClickExecutor().execute(() -> {
            working = false;
            return false;
        });
    }

    public boolean isWorking() {
        return working;
    }

    @Nullable
    public AbstractContainerMenu getHandler() {
        return handler;
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (!started) {
            if (operation == null) {
                // manual use: waits for the caller's start()
                return false;
            }
            AbstractContainerMenu opened = handlerSupplier.get();
            if (opened == null || !isServerHandler(opened)) {
                return true;
            }
            start(opened);
            operation.queue(opened, this);
            finish();
        }
        return finishSubmitted && !working;
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        cancelled = true;
    }
}
