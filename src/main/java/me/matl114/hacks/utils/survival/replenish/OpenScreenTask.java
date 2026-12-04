package me.matl114.hacks.utils.survival.replenish;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.utils.interact.ContainerPlaceManager;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.goalNear;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.readyScreen;
import static me.matl114.hacks.utils.survival.ReplenishManager.withinReach;

/**
 * Opens a container screen with {@link #usingManager}: place-or-open (existing one nearby first), place an item
 * from a backpack slot, or open the block at a position. A placed block is submitted to the manager (mined at the
 * end) but not mined here. Done when the screen is open or the request failed (ContainerPlaceManager always calls
 * {@code postOpen}, with null on failure, so there is no timeout); {@link #getHandler()} is null on failure.
 */
public class OpenScreenTask implements Task {
    public enum Mode {
        PLACE_OR_OPEN,
        PLACE,
        OPEN
    }

    private final Supplier<ContainerPlaceManager> managerSupplier;
    private final Mode mode;
    private final IntSupplier placeSlot;
    private final Supplier<BlockPos> openPos;
    ContainerPlaceManager usingManager;
    private boolean requested;
    private boolean done;
    private boolean cancelled;
    private AbstractContainerMenu handler;
    private BlockPos pos;
    private boolean placed;

    public OpenScreenTask(
            Supplier<ContainerPlaceManager> managerSupplier,
            Mode mode,
            @Nullable IntSupplier placeSlot,
            @Nullable Supplier<BlockPos> openPos) {
        this.managerSupplier = Objects.requireNonNull(managerSupplier, "managerSupplier");
        this.mode = Objects.requireNonNull(mode, "mode");
        this.placeSlot = placeSlot;
        this.openPos = openPos;
    }

    public static OpenScreenTask placeOrOpen(Supplier<ContainerPlaceManager> manager) {
        return new OpenScreenTask(manager, Mode.PLACE_OR_OPEN, null, null);
    }

    /** {@code backpackSlot} is read when the task starts; a negative slot fails the task. */
    public static OpenScreenTask place(Supplier<ContainerPlaceManager> manager, IntSupplier backpackSlot) {
        return new OpenScreenTask(manager, Mode.PLACE, backpackSlot, null);
    }

    /** Walks within reach of {@code pos} first, then opens it. */
    public static OpenScreenTask open(Supplier<ContainerPlaceManager> manager, Supplier<BlockPos> pos) {
        return new OpenScreenTask(manager, Mode.OPEN, null, pos);
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (done) {
            return true;
        }
        if (!requested) {
            if (mode == Mode.OPEN && pos == null) {
                BlockPos target = openPos == null ? null : openPos.get();
                if (target == null) {
                    return fail();
                }
                pos = target.immutable();
            }
            if (mode == Mode.OPEN && !withinReach(pos)) {
                manager.submitGoal(goalNear(pos));
                return false;
            }
            if (!readyScreen()) {
                return false;
            }
            usingManager = managerSupplier.get();
            if (usingManager == null) {
                return fail();
            }
            requested = true;
            Consumer<BlockPos> postPlace = p -> {
                if (cancelled || p == null) return;
                pos = p.immutable();
                placed = true;
                manager.submitPlacePos(pos);
            };
            Consumer<BlockPos> postInteract = p -> {
                if (!cancelled && p != null) pos = p.immutable();
            };
            Consumer<AbstractContainerMenu> postOpen = h -> {
                if (cancelled) {
                    // The run was cancelled while the open request was in flight: close the screen it opened.
                    InvTasks.closeServerScreen();
                    return;
                }
                handler = h;
                done = true;
            };
            switch (mode) {
                case PLACE_OR_OPEN -> usingManager.placeOrOpen(false, postPlace, postInteract, postOpen);
                case PLACE -> {
                    int slot = placeSlot == null ? -1 : placeSlot.getAsInt();
                    if (slot < 0 || slot >= INVENTORY_SIZE) {
                        return fail();
                    }
                    usingManager.requestPlace(
                            new Slot(mc.player.getInventory(), slot, 0, 0), false, postPlace, postInteract, postOpen);
                }
                case OPEN -> usingManager.requestOpen(pos, postInteract, postOpen);
            }
            return done;
        }
        // ContainerPlaceManager always answers postOpen (null on failure), so there is no timeout
        return false;
    }

    private boolean fail() {
        cancelled = true;
        done = true;
        return true;
    }

    @Override
    public void onCancel(ReplenishManager manager) {
        cancelled = true;
    }

    /** The opened screen handler, or null when opening failed. */
    @Nullable
    public AbstractContainerMenu getHandler() {
        return handler;
    }

    /** Position of the opened (or placed) block, null when unknown. */
    @Nullable
    public BlockPos getPos() {
        return pos;
    }

    /** The block was placed by this task (not an existing one). */
    public boolean isPlaced() {
        return placed;
    }

    public boolean isSuccess() {
        return handler != null;
    }
}
