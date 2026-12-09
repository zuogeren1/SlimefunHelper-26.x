package me.matl114.hacks.utils.survival;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.inv.AutoOpenScreen;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.interact.ContainerPlaceManager;
import me.matl114.hacks.utils.inventory.ReplenishTemplate;
import me.matl114.hacks.utils.move.AdjustmentSchedular;
import me.matl114.hacks.utils.move.PathingSchedular;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.survival.replenish.FindItemTask;
import me.matl114.hacks.utils.survival.replenish.InventoryOperationTask;
import me.matl114.hacks.utils.survival.replenish.MineEnderBlockTask;
import me.matl114.hacks.utils.survival.replenish.OpenScreenTask;
import me.matl114.hacks.utils.survival.replenish.ReplenishTask;
import me.matl114.hacks.utils.survival.replenish.StoreItemInEnderChestTask;
import me.matl114.hacks.utils.survival.replenish.StoreItemTask;
import me.matl114.hacks.utils.survival.replenish.Task;
import me.matl114.hacks.utils.survival.replenish.XpMendingTask;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Runs queued tasks one after another, then mines and picks up every block the tasks placed
 * ({@link #submitPlacePos}) and marks itself finished.
 *
 * <p>Tasks are polled from a queue by {@link #tick()} and are single use: create new task objects for every run. A
 * running task may insert tasks to run immediately afterward or append tasks to the end of the queue. The
 * manager owns the pathing and adjustment schedulers; in {@code onTick} the task submits this tick's goals with
 * {@link #submitGoal} (walk, via Baritone) and {@link #submitAdjustGoal} (short adjustment, e.g. onto a drop). Goals
 * are cleared before every tick, so a task submits them again each tick it needs them. Every container click goes
 * through {@link InvTasks#getClickExecutor()} and re-checks, when it runs, that its screen is still the open one.
 *
 * <p>A manager can be started again after it finished or was cancelled; every {@link #start()} returns a new future
 * that completes when that run ends (exceptionally with {@link ReplenishFailedException} when a task reported a
 * failure, or with the cancel reason). Subclasses build the tasks of each run with {@link #setTaskSequence} (e.g. in
 * {@link #onStart()}) and see the end of a run in {@link #onFinish}.
 */
public class ReplenishManager {
    public static final Minecraft mc = Minecraft.getInstance();

    public static final int INVENTORY_SIZE = 36;
    public static final int SHULKER_SIZE = 27;
    static final double BOX_PICKUP_RADIUS = 6.0D;
    static final double FINAL_PICKUP_RADIUS = 6.0D;
    // the adjustment box must cover every drop the tasks look for
    static final double DROP_ADJUST_RANGE = 12.0D;
    // stop 1-2 blocks from an approached target
    static final double APPROACH_DISTANCE = 1.5D;
    public static final int ENDER_CHEST_OPEN_ATTEMPTS = 5;

    private List<Task> taskSequence;
    private final Deque<Task> taskQueue = new ArrayDeque<>();
    private Task currentTask;
    /** Placed block per position, recorded when placed; a position counts as placed while that block is there. */
    private final Map<BlockPos, Block> placedBlocks = new LinkedHashMap<>();

    private final PathingSchedular pathingSchedular = new PathingSchedular().mine(true);
    private final AdjustmentSchedular adjustmentSchedular = new AdjustmentSchedular();
    private Task cleanupTask;
    private boolean started;
    private boolean finished;
    private boolean failed;
    private BlockPos startPos;
    private BlockPos lastProgressPos;
    private ResourceKey<Level> startWorld;
    private IPathGoal goal;
    private Vec3 adjustGoal;

    @Nullable
    private BlockPos approachTarget;

    private boolean approachTouched;
    private CompletableFuture<Void> future;
    /** Baritone's blocksToDisallowBreaking before this run added the storage blocks; null while not protecting. */
    @Nullable
    private List<Block> savedDisallowBreaking;

    {
        pathingSchedular.active(() -> goal != null).processGoal(() -> goal);
        adjustmentSchedular.adjustRange(DROP_ADJUST_RANGE).center(() -> adjustGoal);
    }

    public ReplenishManager(List<Task> taskSequence) {
        this.taskSequence = List.copyOf(taskSequence);
    }

    /** For subclasses that set the tasks of each run with {@link #setTaskSequence}. */
    protected ReplenishManager() {
        this.taskSequence = List.of();
    }

    public static ReplenishManager of(Task... tasks) {
        return new ReplenishManager(List.of(tasks));
    }

    // ------------------------------------------------------------------ lifecycle

    /** Replaces the tasks of the next run; not allowed while a run is in progress. */
    protected void setTaskSequence(List<Task> tasks) {
        if (isRunning()) {
            throw new IllegalStateException("ReplenishManager is running");
        }
        this.taskSequence = List.copyOf(tasks);
        taskQueue.clear();
        taskQueue.addAll(taskSequence);
        currentTask = null;
    }

    /** Inserts one task immediately after the current task. */
    public void insertTask(Task task) {
        taskQueue.addFirst(Objects.requireNonNull(task, "task"));
    }

    /** Inserts tasks immediately after the current task, in the order given. */
    public void insertTasks(List<Task> tasks) {
        Objects.requireNonNull(tasks, "tasks");
        for (int i = tasks.size() - 1; i >= 0; i--) {
            taskQueue.addFirst(Objects.requireNonNull(tasks.get(i), "task"));
        }
    }

    /** Adds one task to the end of the queue. */
    public void appendTask(Task task) {
        taskQueue.addLast(Objects.requireNonNull(task, "task"));
    }

    /**
     * Starts a run from the first task (after {@link #onStart()}); cancels any running run first.
     */
    public CompletableFuture<Void> start() {
        if (isRunning()) {
            cancel(new CancellationException("replenish restarted"));
        }
        placedBlocks.clear();
        cleanupTask = null;
        failed = false;
        currentTask = null;
        taskQueue.clear();
        goal = null;
        adjustGoal = null;
        approachTarget = null;
        approachTouched = false;
        future = new CompletableFuture<>();
        startPos = mc.player == null ? null : mc.player.blockPosition().immutable();
        lastProgressPos = startPos;
        startWorld = mc.level == null ? null : mc.level.dimension();
        protectStorageBlocks();
        onStart();
        finished = false;
        taskQueue.clear();
        taskQueue.addAll(taskSequence);
        started = true;
        return future;
    }

    public void tick() {
        if (!isRunning() || mc.player == null || mc.level == null) {
            return;
        }
        lastProgressPos = mc.player.blockPosition().immutable();
        goal = null;
        adjustGoal = null;
        approachTouched = false;
        if (currentTask == null) {
            currentTask = taskQueue.pollFirst();
        }
        if (currentTask != null) {
            if (currentTask.onTick(this)) {
                stopApproach();
                currentTask = null;
            }
        } else if (clearAllPlacedBlock()) {
            finish(null);
            return;
        }
        if (!approachTouched) approachTarget = null;
        tickMovement();
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isFinished() {
        return finished;
    }

    /** A run is in progress (started and not finished or cancelled). */
    public boolean isRunning() {
        return started && !finished;
    }

    /** Whether an unfinished run can continue after reconnecting near its starting position. */
    public boolean restoreProgress() {
        return isRunning()
                && startPos != null
                && startWorld != null
                && mc.player != null
                && mc.level != null
                && startWorld.equals(mc.level.dimension())
                && AABB.ofSize(Vec3.atCenterOf(startPos), 16, 16, 16).contains(mc.player.position());
    }

    /** Whether the current world and position still match the last tick of this run. */
    public boolean canContinue() {
        return isRunning()
                && lastProgressPos != null
                && startWorld != null
                && mc.player != null
                && mc.level != null
                && startWorld.equals(mc.level.dimension())
                && AABB.ofSize(Vec3.atCenterOf(lastProgressPos), 16, 16, 16).contains(mc.player.position());
    }

    /** Some task reported a failure (timeout, block not mined, ...); the sequence still ran to the end. */
    public boolean isFailed() {
        return failed;
    }

    /** The future of the current or last run; null before the first start. */
    @Nullable
    public CompletableFuture<Void> getFuture() {
        return future;
    }

    /** Stops the current task; placed blocks are left where they are. */
    public void cancel() {
        cancel(new CancellationException("replenish cancelled"));
    }

    /** Stops the current task and completes the run's future with {@code reason}; placed blocks stay. */
    public void cancel(Throwable reason) {
        if (!isRunning()) {
            return;
        }
        Task current = activeTask();
        if (current != null) {
            current.onCancel(this);
        }
        failed = true;
        finish(reason);
    }

    private void finish(@Nullable Throwable reason) {
        finished = true;
        goal = null;
        adjustGoal = null;
        approachTarget = null;
        approachTouched = false;
        pathingSchedular.disable();
        restoreStorageBlocks();
        closeScreen();
        onFinish(failed, reason);
        CompletableFuture<Void> current = future;
        if (current == null) {
            return;
        }
        if (reason != null) {
            current.completeExceptionally(reason);
        } else if (failed) {
            current.completeExceptionally(new ReplenishFailedException("replenish finished with failures"));
        } else {
            current.complete(null);
        }
    }

    /**
     * The walking goals use Baritone with breaking allowed, which could dig through the ender chest, crafting table or
     * shulker boxes this run placed (an ender chest mined without Silk Touch is lost). While a run is active these
     * block types are added to Baritone's blocksToDisallowBreaking; the run itself mines them with
     * MineBlockTask/MineExtra (ender chests with MineEnderBlockTask preferring Silk Touch).
     */
    private void protectStorageBlocks() {
        // BaritoneHooks exposes Block-list settings as EntrySet<Block>
        ValueAccessor<EntrySet<Block>> setting = BaritoneHooks.getInstance().getSetting("blocksToDisallowBreaking");
        if (setting == null || savedDisallowBreaking != null) {
            return;
        }
        EntrySet<Block> original = setting.getValue();
        savedDisallowBreaking = original == null ? List.of() : List.copyOf(original.list());
        List<Block> protectedBlocks = new ArrayList<>(savedDisallowBreaking);
        List<Block> storage = new ArrayList<>(List.of(Blocks.ENDER_CHEST, Blocks.CRAFTING_TABLE, Blocks.SHULKER_BOX));
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof ShulkerBoxBlock) storage.add(block);
        }
        for (Block block : storage) {
            if (!protectedBlocks.contains(block)) protectedBlocks.add(block);
        }
        setting.setValue(new EntrySet<>(BuiltInRegistries.BLOCK, protectedBlocks));
    }

    private void restoreStorageBlocks() {
        if (savedDisallowBreaking == null) {
            return;
        }
        ValueAccessor<EntrySet<Block>> setting = BaritoneHooks.getInstance().getSetting("blocksToDisallowBreaking");
        if (setting != null) {
            setting.setValue(new EntrySet<>(BuiltInRegistries.BLOCK, new ArrayList<>(savedDisallowBreaking)));
        }
        savedDisallowBreaking = null;
    }

    /** Called by {@link #start()} before the first task runs; subclasses may {@link #setTaskSequence} here. */
    protected void onStart() {}

    /**
     * Called when a run ends, before its future completes.
     *
     * @param failed a task reported a failure, or the run was cancelled
     * @param cancelReason the cancel reason, or null when the run ended normally
     */
    protected void onFinish(boolean failed, @Nullable Throwable cancelReason) {}

    public static class ReplenishFailedException extends RuntimeException {
        public ReplenishFailedException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ services for tasks

    /** Records a block placed by a task; it is mined and picked up at the end unless a task mined it already. */
    public void submitPlacePos(BlockPos pos) {
        if (pos == null || mc.level == null) {
            return;
        }
        BlockPos immutable = pos.immutable();
        placedBlocks.put(immutable, mc.level.getBlockState(immutable).getBlock());
    }

    /** The block recorded for {@code pos} is still there (any non-air block, when nothing was recorded). */
    public boolean isPlaced(BlockPos pos) {
        if (pos == null || mc.level == null) {
            return false;
        }
        Block recorded = placedBlocks.get(pos);
        var state = mc.level.getBlockState(pos);
        return recorded == null ? !state.isAir() && state.getFluidState().isEmpty() : state.is(recorded);
    }

    /** Blocks this run placed that are still standing; each comes back as an item when it is mined. */
    public int countPlacedBlocks() {
        int count = 0;
        for (BlockPos pos : placedBlocks.keySet()) {
            if (isPlaced(pos)) count++;
        }
        return count;
    }

    public void markFailed() {
        failed = true;
    }

    @Nullable
    public BlockPos getStartPos() {
        return startPos;
    }

    // ------------------------------------------------------------------ movement

    @Nullable
    private Task activeTask() {
        if (!isRunning()) {
            return null;
        }
        return currentTask != null ? currentTask : cleanupTask;
    }

    /** Walks towards {@code goal} (Baritone) in this tick; call from {@code onTick}, again every tick it is needed. */
    public void submitGoal(@Nullable IPathGoal goal) {
        this.goal = goal;
    }

    /** Moves towards {@code pos} with the adjustment schedular in this tick (e.g. onto a drop); call every tick. */
    public void submitAdjustGoal(@Nullable Vec3 pos) {
        this.adjustGoal = pos;
    }

    /** The adjustment schedular found no walkable way to its current goal (it only walks, never mines). */
    public boolean isAdjustUnreachable() {
        return adjustmentSchedular.status() == AdjustmentSchedular.Status.UNREACHABLE;
    }

    private void tickMovement() {
        if (goal != null) {
            pathingSchedular.enable(true);
            pathingSchedular.tickPathing(mc.player);
        } else {
            pathingSchedular.disable();
        }
        if (adjustGoal != null) {
            adjustmentSchedular.tickAdjustment(mc.player);
        }
    }

    /**
     * Block by block, nearest first: one {@link MineEnderBlockTask} with pickItem mines each recorded block that is
     * still placed and picks up its drop while mining the next. True when done.
     */
    private boolean clearAllPlacedBlock() {
        if (cleanupTask == null) {
            List<BlockPos> remaining = new ArrayList<>();
            for (BlockPos pos : placedBlocks.keySet()) {
                if (isPlaced(pos)) remaining.add(pos);
            }
            remaining.sort(
                    Comparator.comparingDouble(pos -> mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))));
            cleanupTask = new MineEnderBlockTask(() -> remaining, true);
        }
        return cleanupTask.onTick(this);
    }

    // ------------------------------------------------------------------ factories

    /** Replenishes the backpack to the total counts of {@code stacks} (merged by {@link ReplenishTemplate}). */
    public static Task replenishItem(List<ItemStack> stacks) {
        return new ReplenishTask(stacks);
    }

    /**
     * Replenishes the backpack to the given count per {@link ReplenishTemplate}; components outside the template
     * (e.g. custom_data added by a protocol translator) do not matter.
     */
    public static Task replenishItem(Map<ReplenishTemplate, Integer> counts) {
        return new ReplenishTask(counts);
    }

    /** Replenishes the backpack to {@code count} items matching {@code template}. */
    public static Task replenishItem(ReplenishTemplate template, int count) {
        return new ReplenishTask(Map.of(template, count));
    }

    /** Gets at least one item matching {@code predicate} into the backpack. */
    public static Task findItem(Predicate<ItemStack> predicate) {
        return new FindItemTask(predicate, () -> 1);
    }

    /** Gets {@code count} items matching {@code predicate} into the backpack (count read when the task starts). */
    public static Task findItem(Predicate<ItemStack> predicate, IntSupplier count) {
        return new FindItemTask(predicate, count);
    }

    /** Places the first backpack shulker box matching {@code predicate} and opens it; the box stays placed. */
    public static OpenScreenTask openShulker(Predicate<ItemStack> predicate) {
        return OpenScreenTask.place(
                ReplenishManager::shulkerBoxManager,
                () -> findBackpackSlot(stack -> isShulkerBox(stack) && predicate.test(stack)));
    }

    /**
     * Opens a nearby ender chest or places one; a placed one is mined at the end. Tries up to
     * {@value #ENDER_CHEST_OPEN_ATTEMPTS} opens; after that the handler is null (treated as an exhausted ender chest).
     */
    public static OpenScreenTask openEnderChest() {
        return OpenScreenTask.placeOrOpen(ReplenishManager::enderChestManager)
                .withMaxAttempts(ENDER_CHEST_OPEN_ATTEMPTS);
    }

    /** Stores backpack items matching {@code predicate} into shulker boxes as far as they fit. */
    public static Task storeItem(Predicate<ItemStack> predicate) {
        return new StoreItemTask(predicate);
    }

    /** Puts backpack items matching {@code predicate} directly into the ender chest. */
    public static Task storeInEnderChest(Predicate<ItemStack> predicate) {
        return new StoreItemInEnderChestTask(predicate);
    }

    /**
     * Closes the current screen when it is not the player's own (a container left open by an InventoryOperationTask);
     * put right after every container operation so the following steps do not get stuck behind an open screen.
     */
    public static Task closeScreenTask() {
        return manager -> {
            closeScreen();
            return true;
        };
    }

    public static Task customize(BooleanSupplier runnable) {
        return (m) -> runnable.getAsBoolean();
    }

    /**
     * Runs the task made by {@code task} only when {@code condition} holds on this task's first tick; otherwise done
     * at once. The task is created on that first tick, so it sees the state left by the earlier tasks.
     */
    public static Task when(BooleanSupplier condition, Supplier<? extends Task> task) {
        return new Task() {
            private Task delegate;
            private boolean decided;

            @Override
            public boolean onTick(ReplenishManager manager) {
                if (!decided) {
                    decided = true;
                    delegate = condition.getAsBoolean() ? task.get() : null;
                }
                return delegate == null || delegate.onTick(manager);
            }

            @Override
            public void onCancel(ReplenishManager manager) {
                if (delegate != null) {
                    delegate.onCancel(manager);
                }
            }
        };
    }

    /** Takes XP bottles, mends the tools matching {@code toolsToBeMending}, then stores the leftover bottles. */
    public static Task xpMending(Predicate<ItemStack> toolsToBeMending) {
        return new XpMendingTask(toolsToBeMending);
    }

    // ------------------------------------------------------------------ helpers

    /** Queues one click per backpack slot: moves the stack into the open container when it matches and fits. */
    public static void queueStore(AbstractContainerMenu handler, InventoryOperationTask op, Predicate<ItemStack> predicate) {
        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            int index = i;
            op.submit(() -> {
                ItemStack stack = inventory.getItem(index);
                if (stack.isEmpty() || !predicate.test(stack)) {
                    return false;
                }
                int screenSlot = handler.findSlot(inventory, index).orElse(-1);
                boolean stored = screenSlot >= 0
                        && canStore(InventoryUtils.getTopInventory(handler), stack)
                        && quickMove(handler, screenSlot);
                return stored;
            });
        }
    }

    /**
     * Screen slot of index {@code index} of {@link InventoryUtils#getTopInventory(AbstractContainerMenu)}: the top inventory is
     * always the screen's first slots, so it is the index itself. Do not use {@code handler.findSlot(top, index)}:
     * for screens other than generic containers (e.g. shulker boxes) getTopInventory returns a new SlotInventory
     * wrapper that no slot belongs to, so getSlotIndex finds nothing. -1 when the index is not a top slot.
     */
    public static int topScreenSlot(AbstractContainerMenu handler, int index) {
        return index >= 0
                        && index < handler.slots.size()
                        && !(handler.getSlot(index).container instanceof Inventory)
                ? index
                : -1;
    }

    public static boolean quickMove(AbstractContainerMenu handler, int screenSlot) {
        if (mc.player == null || mc.gameMode == null) {
            return false;
        }
        if (handler.getSlot(screenSlot).getItem().isEmpty()) {
            return false;
        }
        mc.gameMode.handleContainerInput(handler.containerId, screenSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
        return true;
    }

    public static boolean isServerHandler(AbstractContainerMenu handler) {
        return mc.player != null && mc.gameMode != null && InvTasks.getCurrentHandler() == handler;
    }

    /** The player screen is open on both sides; otherwise closes the open screen and returns false. */
    public static boolean readyScreen() {
        if (InvTasks.getCurrentHandler() == mc.player.inventoryMenu) {
            return true;
        }
        closeScreen();
        return false;
    }

    public static void closeScreen() {
        InvTasks.closeServerScreen();
    }

    @Nullable
    public static ContainerPlaceManager enderChestManager() {
        return AutoOpenScreen.INSTANCE == null ? null : AutoOpenScreen.INSTANCE.getEnderChestManager();
    }

    @Nullable
    public static ContainerPlaceManager shulkerBoxManager() {
        return AutoOpenScreen.INSTANCE == null ? null : AutoOpenScreen.INSTANCE.getShulkerBoxManager();
    }

    public static boolean enderChestAvailable() {
        ContainerPlaceManager manager = enderChestManager();
        return manager != null && (manager.searchBlocks().findAny().isPresent() || manager.hasPlaceItem(null));
    }

    /**
     * Whether {@code pos} is within InteractExtra's interaction range (the same check ContainerPlaceManager uses), not
     * the raw block reach attribute.
     */
    public static boolean withinRange(@Nullable BlockPos pos) {
        return pos != null
                && mc.player != null
                && InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), pos);
    }

    /** Goal near {@code pos}, or null when the target is unknown. */
    @Nullable
    public static IPathGoal goalNear(@Nullable BlockPos pos) {
        return pos == null ? null : PathingSchedular.pathToOrNearStopGoal(pos, APPROACH_DISTANCE);
    }

    /**
     * Range check plus walking for one target, call every tick the target is needed. Returns whether the target is
     * within range now. A target out of range starts a walk (goalNear) that keeps going while the same target is passed
     * every tick, also after it came into range, so the caller acts as soon as it is in range without waiting for the
     * walk to end. The walk stops in the tick the target is no longer passed (target done) or another target is passed.
     */
    public boolean approach(@Nullable BlockPos pos) {
        if (pos == null) return false;
        approachTouched = true;
        boolean inRange = withinRange(pos);
        if (!pos.equals(approachTarget)) {
            if (inRange) {
                approachTarget = null;
                return true;
            }
            approachTarget = pos.immutable();
        }
        submitGoal(goalNear(pos));
        return inRange;
    }

    /** Ends the walk of approach() at once (e.g. the approached block was mined). */
    public void stopApproach() {
        approachTarget = null;
        goal = null;
        pathingSchedular.disable();
    }

    public static int findBackpackSlot(Predicate<ItemStack> predicate) {
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            if (predicate.test(mc.player.getInventory().getItem(i))) return i;
        }
        return -1;
    }

    /** Empty backpack slots (main inventory and hotbar). */
    public static int countEmptySlots() {
        int count = 0;
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) count++;
        }
        return count;
    }

    public static int indexOfStack(ItemStack stack) {
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            if (mc.player.getInventory().getItem(i) == stack) return i;
        }
        return -1;
    }

    /** Shulker box stacks currently in the backpack, by identity. */
    public static Set<ItemStack> backpackShulkers() {
        Set<ItemStack> boxes = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (isShulkerBox(stack)) boxes.add(stack);
        }
        return boxes;
    }

    public static List<ItemStack> boxContents(ItemStack box) {
        ItemContainerContents container = box.get(DataComponents.CONTAINER);
        if (container == null) {
            return List.of();
        }
        List<ItemStack> contents = new ArrayList<>();
        container.nonEmptyItemCopyStream().forEach(contents::add);
        return contents;
    }

    public static boolean hasRoomFor(ItemStack stack) {
        for (int i = 0; i < INVENTORY_SIZE; i++) {
            ItemStack current = mc.player.getInventory().getItem(i);
            if (current.isEmpty()
                    || current.getCount() < current.getMaxStackSize()
                            && ItemStack.isSameItemSameComponents(current, stack)) {
                return true;
            }
        }
        return false;
    }

    public static boolean canStore(Container inventory, ItemStack stack) {
        for (ItemStack item : InventoryUtils.iterable(inventory)) {
            if (item.isEmpty()
                    || item.getCount() < item.getMaxStackSize() && ItemStack.isSameItemSameComponents(item, stack)) {
                return true;
            }
        }
        return false;
    }

    /** The matching item entity nearest to {@code center} within {@code radius}, or null. */
    @Nullable
    public static ItemEntity findNearestDrop(Vec3 center, double radius, Predicate<ItemStack> predicate) {
        double radiusSquared = radius * radius;
        return mc
                .level
                .getEntities(
                        EntityTypes.ITEM,
                        new AABB(center, center).inflate(radius),
                        entity -> !entity.isRemoved()
                                && !entity.getItem().isEmpty()
                                && predicate.test(entity.getItem())
                                && entity.position().distanceToSqr(center) <= radiusSquared)
                .stream()
                .min(Comparator.comparingDouble(entity -> entity.position().distanceToSqr(center)))
                .orElse(null);
    }

    @Nullable
    public static BlockPos nearest(Collection<BlockPos> positions) {
        return positions.stream()
                .min(Comparator.comparingDouble(pos -> mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))))
                .orElse(null);
    }

    public static boolean isShulkerBox(ItemStack stack) {
        return stack != null
                && !stack.isEmpty()
                && stack.getItem() instanceof BlockItem blockItem
                && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }
}
