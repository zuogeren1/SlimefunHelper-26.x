package me.matl114.hacks.utils.survival.replenish;

import static me.matl114.hacks.utils.survival.ReplenishManager.INVENTORY_SIZE;
import static me.matl114.hacks.utils.survival.ReplenishManager.mc;
import static me.matl114.hacks.utils.survival.ReplenishManager.readyScreen;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.utils.interact.ContainerPlaceManager;
import me.matl114.hacks.utils.survival.ReplenishManager;
import net.minecraft.core.BlockPos;
//#if MC >= 260400
//$$ import net.minecraft.world.entity.player.Inventory;
//#endif
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import static me.matl114.hacks.utils.survival.ReplenishManager.goalNear;
import static me.matl114.hacks.utils.survival.ReplenishManager.withinRange;

/**
 * Opens a container screen with {@link #usingManager}: place-or-open, place an item from a backpack slot, or open the
 * block at a position. Container interaction uses InteractExtra's range; approach walking is used only for known
 * target blocks. By default a failed open is not retried: the task ends with a null {@link #getHandler()} and the
 * caller skips the screen work (e.g. a placed shulker box goes straight to mining). With {@link #withMaxAttempts} a
 * failed open is retried after {@value #RETRY_DELAY_TICKS} ticks, reopening a container block still standing at the
 * known position or requesting again, until that many opens failed. A placed block is submitted to the manager (mined
 * at the end) but not mined here. Done when the screen opens or every attempt failed.
 */
public class OpenScreenTask implements Task {
    private static final int RETRY_DELAY_TICKS = 10;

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
    private boolean failedOpen;
    private boolean done;
    private boolean cancelled;
    private int attempts;
    private int maxAttempts = 1;
    private int retryDelay;
    private AbstractContainerMenu handler;
    private BlockPos pos;

    @Nullable
    private BlockPos reopenPos;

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

    /** Approaches {@code pos} until it is within InteractExtra's range, then opens it. */
    public static OpenScreenTask open(Supplier<ContainerPlaceManager> manager, Supplier<BlockPos> pos) {
        return new OpenScreenTask(manager, Mode.OPEN, null, pos);
    }

    /** Opens at most {@code maxAttempts} times (at least once) before giving up with a null handler. */
    public OpenScreenTask withMaxAttempts(int maxAttempts) {
        this.maxAttempts = Math.max(1, maxAttempts);
        return this;
    }

    @Override
    public boolean onTick(ReplenishManager manager) {
        if (done) {
            return true;
        }
        if (requested && failedOpen) {
            failedOpen = false;
            requested = false;
            if (++attempts >= maxAttempts) {
                done = true;
                return true;
            }
            retryDelay = RETRY_DELAY_TICKS;
            reopenPos = null;
            if (pos != null && usingManager != null && isContainerAt(pos)) {
                reopenPos = pos;
            }
        }
        if (retryDelay > 0) {
            retryDelay--;
            if (reopenPos != null) manager.approach(reopenPos);
            return false;
        }
        if (!requested) {
            if (mode == Mode.OPEN && pos == null) {
                BlockPos target = openPos == null ? null : openPos.get();
                if (target == null) {
                    return fail();
                }
                pos = target.immutable();
            }
            if (reopenPos != null) {
                if (!manager.approach(reopenPos)) return false;
            } else if (mode == Mode.OPEN && !manager.approach(pos)) {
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
                if (h != null) {
                    handler = h;
                    done = true;
                } else {
                    failedOpen = true;
                }
            };
            if (reopenPos != null) {
                usingManager.requestOpen(reopenPos, postInteract, postOpen);
            } else {
                switch (mode) {
                    case PLACE_OR_OPEN -> usingManager.placeOrOpen(false, null, postPlace, postInteract, postOpen);
                    case PLACE -> {
                        int slot = placeSlot == null ? -1 : placeSlot.getAsInt();
                        if (slot < 0 || slot >= INVENTORY_SIZE) {
                            return fail();
                        }
                        usingManager.requestPlace(
                                //#if MC >= 260400
                                //$$ new Slot(
                                //$$         mc.player.getInventory(),
                                //$$         slot,
                                //$$         0,
                                //$$         0,
                                //$$         slot < Inventory.getSelectionSize()
                                //$$                 ? Slot.Section.HOTBAR
                                //$$                 : Slot.Section.INVENTORY),
                                //#else
                                new Slot(mc.player.getInventory(), slot, 0, 0),
                                //#endif
                                false,
                                null,
                                postPlace,
                                postInteract,
                                postOpen);
                    }
                    case OPEN -> usingManager.requestOpen(pos, postInteract, postOpen);
                }
            }
            return done;
        }
        // ContainerPlaceManager always answers postOpen (null on failure), so there is no timeout
        return false;
    }

    private boolean isContainerAt(BlockPos p) {
        return mc.level != null
                && !mc.level.getBlockState(p).isAir()
                && mc.level.getBlockState(p).hasBlockEntity();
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
