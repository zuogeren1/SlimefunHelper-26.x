package me.matl114.hacks.utils.move;

import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.utils.ClientUtils;

import com.mojang.datafixers.util.Pair;
import java.util.*;
import java.util.function.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.accessors.access.ChunkAccess;
import me.matl114.accessors.interfaces.TileInventory;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.modules.inv.KitReplenish;
import me.matl114.hacks.modules.survival.SchedularSettings;
import me.matl114.hacks.utils.config.Vec3;
import me.matl114.hacks.utils.move.goal.GoalDirection;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.survival.StorageManager;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Tasks;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.MathUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.utils.algorithms.StateMachine;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.config.ValueAccessor;
import me.matl114.utils.render.RenderCollector;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.*;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;

@Accessors(fluent = true)
public class PathingSchedular {
    static final Minecraft mc = Minecraft.getInstance();
    public static IndexEntry<PathingSchedular> currentWorkingInstance = null;
    private static final int PATH_STOP_SEARCH_RADIUS = 4;
    private static final int PATH_STOP_SEARCH_VERTICAL = 6;

    public static void ensureStart(PathingSchedular schedular) {
        if (currentWorkingInstance != null && currentWorkingInstance.val() != schedular) {
            currentWorkingInstance.val().engine.end();
            currentWorkingInstance = null;
        }
        currentWorkingInstance = new IndexEntry<>(Tasks.getTick(), schedular);
        schedular.engine.start();
    }

    public static void ensureEnd(PathingSchedular schedular) {
        if (currentWorkingInstance != null && currentWorkingInstance.val() == schedular) {
            schedular.engine.end();
            currentWorkingInstance = null;
        }
    }

    public PathingSchedular() {
        engine = SchedularSettings.INSTANCE.createEngine();
        machine = new StateMachine(
                State.NONE.ordinal(),
                this::update,
                this::onStateNone,
                this::onStateInitializeAndExploreEnvironment,
                this::onStateReplenish,
                this::onStateProcess,
                this::onStateDischarge,
                this::onStateExpandStorage);
        machine.registerListener(State.NONE.ordinal(), this::onResetStateToNone);
        machine.registerListener(State.INITIALIZE_EXPLORE.ordinal(), this::onSwitchInitialize);
    }

    public void reset() {
        machine.setState(State.NONE.ordinal());
    }

    @Nullable
    @Setter
    BooleanSupplier active;

    @Nullable
    @Setter
    Supplier<IPathGoal> processGoal;

    @Nullable
    @Setter
    BooleanSupplier replenish;

    @Nullable
    @Setter
    BooleanSupplier discharge;

    @Nullable
    @Setter
    Predicate<AbstractContainerScreen<?>> replenishAction;
    //    @Nullable
    //    @Setter
    //    Predicate<HandledScreen<?>> dischargeAction;
    @Nullable
    @Setter
    Predicate<ItemStack> dischargePlayerInventory;

    @Nullable
    @Setter
    Supplier<Iterable<ContainerPosition>> containerSourceOverride;

    // centre of the container scan (scannChestRange around it); null, or supplying null, scans around the player
    @Nullable
    @Setter
    Supplier<BlockPos> storageOrigin;

    // false: containers are not scanned, explored, stored into, expanded or taken from; a storage state in progress
    // is left at once (its container screen closed). Null: always active
    @Nullable
    @Setter
    BooleanSupplier storageActive;

    private boolean isStorageActive() {
        return storageActive == null || storageActive.getAsBoolean();
    }

    @Nullable
    @Setter
    BiPredicate<ContainerPosition, Container> replenishmentSourcePredicate;

    @Nullable
    @Setter
    BiPredicate<ContainerPosition, Container> dischargeSourcePredicate;

    final StateMachine machine;

    @Nonnull
    @Setter
    @Getter
    PathingEngine engine;

    @Setter
    boolean enable;

    LocalPlayer player;

    @Nonnull
    BlockPos startPos = BlockPos.ZERO;

    @Setter
    @Getter
    HashSet<ContainerPosition> replenishSource = new HashSet<>();

    @Setter
    @Getter
    HashSet<ContainerPosition> dischargeSource = new HashSet<>();

    @Setter
    @Getter
    HashSet<ContainerPosition> optionalHasShulkerBoxOrChestSource = new HashSet<>();

    @Getter
    final StorageManager storageManager = new StorageManager();

    final HashSet<ContainerPosition> classifiedSource = new HashSet<>();
    boolean storageScanned = false;

    // walking to a container: it is given up when Baritone shows no reaction to it (engine.isGoalUnreachable), or, as a
    // fallback, when Baritone is idle (not searching or walking) while the player is out of interact range and has
    // not got closer for CONTAINER_REACH_IDLE_TICKS; a long walk or dig toward it is never cut short
    private static final int CONTAINER_REACH_IDLE_TICKS = 100;
    private static final double CONTAINER_REACH_PROGRESS = 0.3D;
    private ContainerPosition reachTarget;
    private int reachStallTicks;
    private double reachBestDistance;

    RenderCollector<AABB> renderCollector = RenderCollectors.createBoxCollector(true, false, false);

    @Setter
    @Getter
    boolean autoAfk = false;

    private BooleanSupplier canMine = () -> false;

    public PathingSchedular mine(boolean bool) {
        canMine = () -> bool;
        return this;
    }

    public PathingSchedular mine(BooleanSupplier supplier) {
        canMine = supplier;
        return this;
    }

    public int update(StateMachine machine, int state) {
        if (!enable) {
            machine.markForEndState();
            return State.NONE.ordinal();
        }
        if (!isStorageActive()
                && (state == State.INITIALIZE_EXPLORE.ordinal()
                        || state == State.REPLENISH.ordinal()
                        || state == State.DISCHARGE.ordinal()
                        || state == State.REPLENISH_CHEST_OR_SHULKER.ordinal())) {
            if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen && screen instanceof TileInventory) {
                screen.onClose();
            }
            currentDischargeActionTarget = null;
            currentReplenishActionTarget = null;
            currentExpansionActionTarget = null;
            currentWaitingOpenContainer = null;
            resetContainerReach();
            return State.PROCESS.ordinal();
        }
        return state;
    }

    public void onResetStateToNone(boolean bl) {
        if (bl) {
            replenishSource.clear();
            dischargeSource.clear();
            optionalHasShulkerBoxOrChestSource.clear();
            storageManager.clear();
            classifiedSource.clear();
            storageScanned = false;
            renderCollector.clear();
            startPos = BlockPos.ZERO;
            currentDischargeActionTarget = null;
            currentReplenishActionTarget = null;
            currentWaitingOpenContainer = null;
            currentExpansionActionTarget = null;
            resetContainerReach();
            engine.sumitGoal(null);
        }
    }

    /**
     * Walks toward {@code target} until it is within interact range. Returns false and marks the container
     * unreachable once Baritone shows no reaction to it (see {@link PathingEngine#isGoalUnreachable()}), or once
     * Baritone has stayed idle without the player getting closer for CONTAINER_REACH_IDLE_TICKS; true while it is in
     * range or still being approached.
     */
    private boolean reachContainer(ContainerPosition target) {
        BlockPos pos = target.getFirst().getPos();
        if (InteractExtra.INSTANCE.isWithinInteractRange(player.position(), pos)) {
            // in range: opening may take a while, which is not a walking stall
            resetContainerReach();
            return true;
        }
        // submit first: the failure state below must belong to this container's goal, not a previous one
        pathToOrNearStop(pos, 1.5);
        double distance = player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(pos));
        if (!Objects.equals(reachTarget, target)) {
            reachTarget = target;
            reachStallTicks = 0;
            reachBestDistance = distance;
        } else if (distance < reachBestDistance - CONTAINER_REACH_PROGRESS) {
            reachBestDistance = distance;
            reachStallTicks = 0;
        } else if (engine.isPathing()) {
            // Baritone is searching or walking (or digging) toward it: not stuck
            reachStallTicks = 0;
        } else {
            reachStallTicks++;
        }
        if (engine.isGoalUnreachable() || reachStallTicks > CONTAINER_REACH_IDLE_TICKS) {
            storageManager.markUnreachable(target);
            SchedularSettings.INSTANCE.logUnreachableContainer(pos);
            resetContainerReach();
            engine.sumitGoal(null);
            return false;
        }
        return true;
    }

    private void resetContainerReach() {
        reachTarget = null;
        reachStallTicks = 0;
        reachBestDistance = 0.0D;
    }

    public int onStateNone(StateMachine machine) {
        startPos = player.getOnPos().offset(0, 1, 0);
        if (enable) {
            // storage off: no scan yet (onStateProcess scans once storage is turned on)
            return isStorageActive() ? State.INITIALIZE_EXPLORE.ordinal() : State.PROCESS.ordinal();
        }
        return State.NONE.ordinal();
    }

    // a freshly crafted shulker box carries no container component at all, which also means empty
    private boolean isEmptyShulkerBox(ItemStack stack) {
        return stack.getItem() instanceof BlockItem bi
                && bi.getBlock() instanceof ShulkerBoxBlock
                && (!ItemStackUtils.hasInPatch(stack, DataComponents.CONTAINER)
                        || stack.get(DataComponents.CONTAINER)
                                .nonEmptyItemCopyStream()
                                .findFirst()
                                .isEmpty());
    }

    private void analysisContainer(ContainerPosition pos, Container handledScreen) {
        if (replenishmentSourcePredicate != null && replenishmentSourcePredicate.test(pos, handledScreen)) {
            replenishSource.add(pos);
        }
        if (dischargeSourcePredicate != null && dischargeSourcePredicate.test(pos, handledScreen)) {
            dischargeSource.add(pos);
        } else {
            boolean hasNoEmpty = false;
            for (var re : InventoryUtils.iterable(handledScreen)) {
                if (!re.isEmpty()) {
                    hasNoEmpty = true;
                    break;
                }
            }
            if (!hasNoEmpty) {
                dischargeSource.add(pos);
            }
        }
        if (SchedularSettings.INSTANCE.enableAutoExpandShulker.get()
                && InventoryUtils.findItem(handledScreen, this::isEmptyShulkerBox, false) != null) {
            optionalHasShulkerBoxOrChestSource.add(pos);
        }
        if (SchedularSettings.INSTANCE.enableAutoExpandChest.get()
                && InventoryUtils.findItem(handledScreen, Items.CHEST) != null) {
            optionalHasShulkerBoxOrChestSource.add(pos);
        }
    }

    public void onSwitchInitialize(boolean bl) {}

    private boolean isContainerStillValid(ContainerPosition pos) {
        return storageManager.contains(pos);
    }

    public int onStateInitializeAndExploreEnvironment(StateMachine machine) {
        if (!storageScanned) {
            boolean needCalculateReplenishment = false;
            if (replenish != null) {
                needCalculateReplenishment = SchedularSettings.INSTANCE.enableAutoReplenish.get();
            }
            boolean needCalculateDischarge = false;
            if (discharge != null) {
                needCalculateDischarge = SchedularSettings.INSTANCE.enableAutoDischarge.get();
            }
            if (needCalculateReplenishment || needCalculateDischarge) {
                if (containerSourceOverride != null) {
                    storageManager.addStorages(containerSourceOverride.get());
                } else {
                    BlockPos origin = storageOrigin != null ? storageOrigin.get() : null;
                    net.minecraft.world.phys.Vec3 currentPos =
                            origin != null ? net.minecraft.world.phys.Vec3.atBottomCenterOf(origin) : player.position();
                    Vec3 expansion = SchedularSettings.INSTANCE.scannChestRange.get();
                    AABB box = new AABB(currentPos, currentPos).inflate(expansion.x(), expansion.y(), expansion.z());
                    net.minecraft.world.phys.Vec3 pos0 = box.getMinPosition();
                    net.minecraft.world.phys.Vec3 pos1 = box.getMaxPosition();
                    ChunkPos chunk0 = MathUtils.toChunkPos(pos0);
                    ChunkPos chunk1 = MathUtils.toChunkPos(pos1);
                    for (var x = chunk0.x; x <= chunk1.x; x++) {
                        for (var z = chunk0.z; z <= chunk1.z; z++) {
                            net.minecraft.world.level.chunk.ChunkAccess chunk =
                                    mc.level.getChunkSource().getChunkNow(x, z);
                            if (chunk != null) {
                                for (var re : ChunkAccess.of(chunk).blockEntityEntries()) {
                                    BlockPos pos = re.getKey();
                                    ContainerPosition containerPosition = ContainerPosition.resolve(mc.level, pos);
                                    if (box.intersects(containerPosition.getBoundingBox())) {
                                        storageManager.addStorage(containerPosition);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // the cached contents (ChestHistory) may be stale: other players, hoppers or the user may have changed a
            // container since it was last opened, so every container is re-opened once at the start of a session
            storageManager.invalidateAll();
            storageScanned = true;
        }
        for (ContainerPosition pos : storageManager.accessibleStream().toList()) {
            if (!classifiedSource.contains(pos)) {
                analysisContainer(pos, storageManager.getCachedInventory(pos));
                classifiedSource.add(pos);
            }
        }
        ContainerPosition target = storageManager.nearest(storageManager.exploreStream());
        if (target == null && !storageManager.hasPendingExplore()) {
            if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen && screen instanceof TileInventory) {
                screen.onClose();
            }
            return State.PROCESS.ordinal();
        }
        if (target == null) {
            machine.markForEndState();
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen && screen instanceof TileInventory) {
            screen.onClose();
        }
        // an unreachable container leaves the explore stream; the next tick takes the next one
        if (reachContainer(target)
                && InteractExtra.INSTANCE.isWithinInteractRange(
                        mc.player.position(), target.getFirst().getPos())) {
            storageManager.explore(target);
        }
        machine.markForEndState();
        return State.INITIALIZE_EXPLORE.ordinal();
    }

    ContainerPosition currentReplenishActionTarget;

    public int onStateReplenish(StateMachine machine) {
        if (currentReplenishActionTarget != null && !isContainerStillValid(currentReplenishActionTarget)) {
            replenishSource.remove(currentReplenishActionTarget);
            currentReplenishActionTarget = null;
        }
        if (replenishSource != null && !replenishSource.isEmpty()) {
            if (currentReplenishActionTarget == null) {
                currentReplenishActionTarget = storageManager.nearest(storageManager
                        .queryContainers(stack -> !stack.isEmpty())
                        .filter(replenishSource::contains));
            }
        }
        if (currentReplenishActionTarget != null) {
            BlockPos leftPos = currentReplenishActionTarget.getFirst().getPos();
            if (ClientUtils.getScreen(mc) instanceof TileInventory tile
                    && Objects.equals(tile.getContainerPosition(), currentReplenishActionTarget)) {
                AbstractContainerScreen<?> screen = tile.castHandled();
                if (replenishAction != null) {
                    if (!replenishAction.test(screen)) {
                        replenishSource.remove(currentReplenishActionTarget);
                        currentReplenishActionTarget = null;
                        screen.onClose();
                    }
                } else {
                    Container topInventory = InventoryUtils.getTopInventory(screen);
                    if (topInventory.isEmpty()) {
                        replenishSource.remove(currentReplenishActionTarget);
                        currentReplenishActionTarget = null;
                        screen.onClose();
                    } else {
                        int actionLimit = SchedularSettings.INSTANCE.defaultInventoryActionPerTick.get();
                        for (var re = 0; re < topInventory.getContainerSize(); ++re) {
                            if (!topInventory.getItem(re).isEmpty()) {
                                mc.gameMode.handleContainerInput(
                                        screen.getMenu().containerId, re, 0, ContainerInput.QUICK_MOVE, mc.player);
                                if (--actionLimit == 0) {
                                    break;
                                }
                            }
                        }
                    }
                }
            } else if (!reachContainer(currentReplenishActionTarget)) {
                replenishSource.remove(currentReplenishActionTarget);
                currentReplenishActionTarget = null;
            } else if (InteractExtra.INSTANCE.isWithinInteractRange(player.position(), leftPos)) {
                storageManager.explore(currentReplenishActionTarget);
            }
            machine.markForEndState();
            return State.PROCESS.ordinal();
        }
        if (storageManager.exploreStream().findAny().isPresent()) {
            machine.markForEndState();
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        SchedularSettings.INSTANCE.logNoContainer();
        machine.markForEndState();
        if (SchedularSettings.INSTANCE.containerSourceHotReload.get()) {
            SchedularSettings.INSTANCE.logReloadContainer();
            return State.NONE.ordinal();
        } else {
            return State.PROCESS.ordinal();
        }
    }

    public int onStateProcess(StateMachine machine) {
        if (isStorageActive() && !storageScanned) {
            // the scan was skipped while storage was off: scan before any storage action
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        if (!isStorageActive()) {
            IPathGoal goalBlock = processGoal != null ? processGoal.get() : null;
            engine.sumitGoal(goalBlock);
            machine.markForEndState();
            return State.PROCESS.ordinal();
        }
        if (discharge != null && discharge.getAsBoolean()) {
            return State.DISCHARGE.ordinal();
        }
        if (replenish != null && replenish.getAsBoolean()) {
            return State.REPLENISH.ordinal();
        }
        IPathGoal goalBlock = processGoal != null ? processGoal.get() : null;
        if (goalBlock != null) {
            engine.sumitGoal(goalBlock);
        } else {
            if (autoAfk) {
                pathToOrNearStop(startPos, 1.0);
            } else {
                engine.sumitGoal(null);
            }
        }
        machine.markForEndState();
        return State.PROCESS.ordinal();
    }

    ContainerPosition currentDischargeActionTarget;

    private Predicate<ItemStack> dischargeStackPredicate() {
        return dischargePlayerInventory != null
                ? dischargePlayerInventory
                : stack -> !stack.isEmpty() && stack.getMaxDamage() == 0;
    }

    private boolean hasDischargeableInventoryStack(Predicate<ItemStack> stackPredicate) {
        Predicate<IndexEntry<ItemStack>> combinedPlayerInventoryFinder =
                entry -> entry.index() >= SchedularSettings.INSTANCE.hotbarProtectRange.get()
                        && stackPredicate.test(entry.val());
        return InventoryUtils.findInventory(mc.player.getInventory(), combinedPlayerInventoryFinder, false) != null;
    }

    private ContainerPosition findDischargeActionTarget(Predicate<ItemStack> stackPredicate) {
        if (dischargeSource == null || dischargeSource.isEmpty()) {
            return null;
        }
        return storageManager.nearest(storageManager
                .queryContainers(stack -> stack.isEmpty()
                        || (stack.getCount() < stack.getMaxStackSize()
                                && InventoryUtils.streamInventory(mc.player.getInventory())
                                        .filter(stackPredicate)
                                        .anyMatch(sample -> ItemStack.isSameItemSameComponents(stack, sample))))
                .filter(dischargeSource::contains));
    }

    /** Returns whether storage, exploration, or enabled expansion can accept a dischargeable inventory stack. */
    public boolean canStoreMore() {
        if (mc.player == null) {
            return false;
        }
        Predicate<ItemStack> stackPredicate = dischargeStackPredicate();
        if (!hasDischargeableInventoryStack(stackPredicate)) {
            return false;
        }
        if (findDischargeActionTarget(stackPredicate) != null
                || storageManager.exploreStream().findAny().isPresent()) {
            return true;
        }
        boolean expansionEnabled = SchedularSettings.INSTANCE.enableAutoExpandChest.get()
                || SchedularSettings.INSTANCE.enableAutoExpandShulker.get();
        if (!expansionEnabled) {
            return false;
        }
        return InventoryUtils.findPlayerItem(this::canUseToExpandStorage, false, false) != null
                || (optionalHasShulkerBoxOrChestSource != null && !optionalHasShulkerBoxOrChestSource.isEmpty());
    }

    /** Average centre of the known storage containers in the current world, or null when none is known. */
    @Nullable
    public net.minecraft.world.phys.Vec3 storageCenter() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return null;
        }
        double x = 0.0D;
        double y = 0.0D;
        double z = 0.0D;
        int count = 0;
        for (ContainerPosition storage : storageManager.getStorages()) {
            if (!Objects.equals(storage.world(), client.level.dimension())) {
                continue;
            }
            net.minecraft.world.phys.Vec3 center = storage.getCenterPosition();
            x += center.x;
            y += center.y;
            z += center.z;
            count++;
        }
        return count == 0 ? null : new net.minecraft.world.phys.Vec3(x / count, y / count, z / count);
    }

    public int onStateDischarge(StateMachine machine) {
        if (currentDischargeActionTarget != null && !isContainerStillValid(currentDischargeActionTarget)) {
            dischargeSource.remove(currentDischargeActionTarget);
            currentDischargeActionTarget = null;
        }
        Predicate<ItemStack> stackPredicate = dischargeStackPredicate();
        if (!hasDischargeableInventoryStack(stackPredicate)) {
            // everything is stored: close the container this discharge opened, or the caller stays blocked by it
            if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen && screen instanceof TileInventory) {
                screen.onClose();
            }
            currentDischargeActionTarget = null;
            machine.markForEndState();
            return State.PROCESS.ordinal();
        }

        if (dischargeSource != null && !dischargeSource.isEmpty()) {
            if (currentDischargeActionTarget == null) {
                currentDischargeActionTarget = findDischargeActionTarget(stackPredicate);
            }
            if (currentDischargeActionTarget != null) {
                BlockPos leftPos = currentDischargeActionTarget.getFirst().getPos();
                if (ClientUtils.getScreen(mc) instanceof TileInventory tile
                        && Objects.equals(tile.getContainerPosition(), currentDischargeActionTarget)) {
                    AbstractContainerScreen<?> screen = tile.castHandled();
                    Container topInventory = InventoryUtils.getTopInventory(screen);
                    Container downInventory = InventoryUtils.getBottomInventory(screen);
                    int size = topInventory.getContainerSize();
                    int op = SchedularSettings.INSTANCE.defaultInventoryActionPerTick.get();
                    boolean hasOp = false;
                    for (int i = 0; i < downInventory.getContainerSize(); ++i) {
                        ItemStack stack = downInventory.getItem(i);
                        if (!stack.isEmpty() && stackPredicate.test(stack)) {
                            if (InventoryUtils.findItem(
                                            topInventory,
                                            item -> item.count() == 0
                                                    || (item.count() < item.getMaxStackSize()
                                                            && ItemStack.isSameItemSameComponents(item, stack)),
                                            true)
                                    != null) {
                                mc.gameMode.handleContainerInput(
                                        screen.getMenu().containerId,
                                        i + size,
                                        0,
                                        ContainerInput.QUICK_MOVE,
                                        mc.player);
                                hasOp = true;
                                if (--op == 0) {
                                    break;
                                }
                            }
                        }
                    }
                    boolean canHasOp = InventoryUtils.findItem(
                                    topInventory,
                                    item -> item.count() == 0 || item.count() < item.getMaxStackSize(),
                                    true)
                            != null;
                    if (canHasOp) {
                        if (!hasOp) {
                            currentDischargeActionTarget = null;
                            screen.onClose();
                        }
                    } else {
                        dischargeSource.remove(currentDischargeActionTarget);
                        currentDischargeActionTarget = null;
                        screen.onClose();
                    }
                } else if (!reachContainer(currentDischargeActionTarget)) {
                    dischargeSource.remove(currentDischargeActionTarget);
                    currentDischargeActionTarget = null;
                } else if (InteractExtra.INSTANCE.isWithinInteractRange(player.position(), leftPos)) {
                    storageManager.explore(currentDischargeActionTarget);
                }
                return State.DISCHARGE.ordinal();
            }
        }
        if (storageManager.exploreStream().findAny().isPresent()) {
            machine.markForEndState();
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        // containers in reach that were never scanned (placed later, or outside the scan range) come before a box
        if (addContainersInReach()) {
            machine.markForEndState();
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        if (dischargeSource != null && !dischargeSource.isEmpty()) {
            SchedularSettings.INSTANCE.logNoSuitableContainer();
        } else {
            SchedularSettings.INSTANCE.logNoContainer();
        }
        machine.markForEndState();
        if (SchedularSettings.INSTANCE.enableAutoExpandChest.get()
                || SchedularSettings.INSTANCE.enableAutoExpandShulker.get()) {
            SchedularSettings.INSTANCE.logExpandContainer();
            return State.REPLENISH_CHEST_OR_SHULKER.ordinal();
        }
        if (SchedularSettings.INSTANCE.containerSourceHotReload.get()) {
            SchedularSettings.INSTANCE.logReloadContainer();
            return State.NONE.ordinal();
        } else {
            return State.PROCESS.ordinal();
        }
    }

    /**
     * Adds the containers within interact range of the player that the StorageManager does not manage yet (it only
     * takes valid containers that can be opened); true when one was added, so it is explored next.
     */
    private boolean addContainersInReach() {
        if (mc.level == null || player == null) {
            return false;
        }
        net.minecraft.world.phys.Vec3 playerPos = player.position();
        double reach = InteractExtra.INSTANCE.getBlockReachDistance() + 1.0D;
        ChunkPos chunk0 = MathUtils.toChunkPos(playerPos.add(-reach, 0.0D, -reach));
        ChunkPos chunk1 = MathUtils.toChunkPos(playerPos.add(reach, 0.0D, reach));
        boolean added = false;
        for (int x = chunk0.x; x <= chunk1.x; x++) {
            for (int z = chunk0.z; z <= chunk1.z; z++) {
                net.minecraft.world.level.chunk.LevelChunk chunk =
                        mc.level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    continue;
                }
                for (var entry : ChunkAccess.of(chunk).blockEntityEntries()) {
                    BlockPos pos = entry.getKey();
                    if (!InteractExtra.INSTANCE.isWithinInteractRange(playerPos, pos)) {
                        continue;
                    }
                    ContainerPosition containerPosition = ContainerPosition.resolve(mc.level, pos);
                    if (!storageManager.contains(containerPosition) && storageManager.addStorage(containerPosition)) {
                        added = true;
                    }
                }
            }
        }
        return added;
    }

    private int findHotbarSlot(ItemStack stackToFind) {
        for (int slot = 0; slot < 9; slot++) {
            if (ItemStack.isSameItemSameComponents(mc.player.getInventory().getItem(slot), stackToFind)) {
                return slot;
            }
        }
        return -1;
    }

    private boolean canUseToExpandStorage(ItemStack stack) {
        if (SchedularSettings.INSTANCE.enableAutoExpandShulker.get() && isEmptyShulkerBox(stack)) {
            return true;
        }
        if (SchedularSettings.INSTANCE.enableAutoExpandChest.get()
                && stack.getItem() instanceof BlockItem bi
                && bi.getBlock() instanceof ChestBlock) {
            return true;
        }
        return false;
    }

    ContainerPosition currentExpansionActionTarget;
    BlockPos currentWaitingOpenContainer;
    int waitingOpenTicks;
    private static final int PLACE_WAIT_TICKS = 10;

    public int onStateExpandStorage(StateMachine machine) {
        if (currentExpansionActionTarget != null && !isContainerStillValid(currentExpansionActionTarget)) {
            optionalHasShulkerBoxOrChestSource.remove(currentExpansionActionTarget);
            currentExpansionActionTarget = null;
        }
        if (currentWaitingOpenContainer != null) {
            if (mc.level.getBlockEntity(currentWaitingOpenContainer) != null) {
                if (ClientUtils.getScreen(mc) instanceof TileInventory tileInventory
                        && tileInventory.getContainerPosition() != null
                        && tileInventory.getContainerPosition().contains(currentWaitingOpenContainer)) {
                    currentWaitingOpenContainer = null;
                    storageManager.addStorage(tileInventory.getContainerPosition());
                    dischargeSource.add(tileInventory.getContainerPosition());
                    machine.markForEndState();
                    return State.DISCHARGE.ordinal();
                } else {
                    BlockPos pos = currentWaitingOpenContainer;
                    if (!SequencedActionManager.INSTANCE.isWaitingBlockResponse(pos)) {
                        Interact.INSTANCE.interactBlock(pos);
                    }
                }
                return State.REPLENISH_CHEST_OR_SHULKER.ordinal();
            } else if (++waitingOpenTicks > PLACE_WAIT_TICKS) {
                // placement was rejected or never arrived: try again (another spot may be found)
                currentWaitingOpenContainer = null;
            } else {
                machine.markForEndState();
                return State.REPLENISH_CHEST_OR_SHULKER.ordinal();
            }
        }
        // explorable containers within interact range go into the StorageManager first; a box is placed only after
        if (addContainersInReach()) {
            machine.markForEndState();
            return State.INITIALIZE_EXPLORE.ordinal();
        }
        IndexEntry<ItemStack> container = InventoryUtils.findPlayerItem(this::canUseToExpandStorage, false, false);
        if (container != null) {
            boolean isShulker = isEmptyShulkerBox(container.val());
            Pair<BlockPos, BlockHitResult> searchPos = (isShulker
                            ? KitReplenish.INSTANCE.searchAvailableShulkerPosition()
                            : KitReplenish.INSTANCE.searchAvailableChestLikePosition(false))
                    .findFirst()
                    .orElse(null);
            if (searchPos != null) {
                // Keep the expansion item in a hotbar cache slot and hold it for placement.
                ItemStack expansionStack = container.val().copy();
                Runnable hotbarSwap = InvExtra.INSTANCE.swapItemToHotbarCache(container.index());
                if (hotbarSwap != null) {
                    int hotbarSlot = findHotbarSlot(expansionStack);
                    if (hotbarSlot >= 0) {
                        InventoryUtils.setSelectedSlot(hotbarSlot);
                        Interact.INSTANCE.interactBlock(searchPos.getSecond());
                        currentWaitingOpenContainer = searchPos.getFirst();
                        waitingOpenTicks = 0;
                    }
                }
                machine.markForEndState();
            } else {
                engine.sumitGoal(new GoalDirection(Direction.NORTH));
            }
            machine.markForEndState();
            return State.REPLENISH_CHEST_OR_SHULKER.ordinal();
        } else {
            if (currentExpansionActionTarget != null && !isContainerStillValid(currentExpansionActionTarget)) {
                optionalHasShulkerBoxOrChestSource.remove(currentExpansionActionTarget);
                currentExpansionActionTarget = null;
            }
            if (optionalHasShulkerBoxOrChestSource != null && !optionalHasShulkerBoxOrChestSource.isEmpty()) {
                if (currentExpansionActionTarget == null) {
                    currentExpansionActionTarget = storageManager.nearest(optionalHasShulkerBoxOrChestSource.stream());
                }
                if (ClientUtils.getScreen(mc) instanceof TileInventory tileInventory
                        && Objects.equals(tileInventory.getContainerPosition(), currentExpansionActionTarget)) {
                    AbstractContainerScreen<?> screen = tileInventory.castHandled();
                    Container topInventory = InventoryUtils.getTopInventory(screen);
                    int size = topInventory.getContainerSize();
                    boolean hasExpansion = false;
                    for (int i = 0; i < size; i++) {
                        ItemStack stack = topInventory.getItem(i);
                        if (canUseToExpandStorage(stack)) {
                            hasExpansion = true;
                            takeExpansionItem(screen, i, size);
                            break;
                        }
                    }
                    if (!hasExpansion) {
                        optionalHasShulkerBoxOrChestSource.remove(currentExpansionActionTarget);
                        currentExpansionActionTarget = null;
                    }
                } else {
                    BlockPos leftPos = currentExpansionActionTarget.getFirst().getPos();
                    pathToOrNearStop(leftPos, 1.5);
                    if (InteractExtra.INSTANCE.isWithinInteractRange(player.position(), leftPos)) {
                        storageManager.explore(currentExpansionActionTarget);
                    }
                }
                machine.markForEndState();
                return State.REPLENISH_CHEST_OR_SHULKER.ordinal();
            } else {
                SchedularSettings.INSTANCE.logNoContainer();
                machine.markForEndState();
                return State.PROCESS.ordinal();
            }
        }
    }

    /**
     * Moves the chest / shulker box in container slot {@code slot} into the player inventory. A full inventory
     * (the usual case: expansion starts when nothing is left to store into) cannot take it by quick-move, so it is
     * swapped with a stack the discharge would store anyway: pick the box up, click that stack (cursor now holds it)
     * and put it down into the freed container slot.
     */
    private void takeExpansionItem(AbstractContainerScreen<?> screen, int slot, int topSize) {
        int syncId = screen.getMenu().containerId;
        Container bottom = InventoryUtils.getBottomInventory(screen);
        boolean hasEmpty = false;
        int swapSlot = -1;
        Predicate<ItemStack> storable = dischargePlayerInventory != null
                ? dischargePlayerInventory
                : stack -> !stack.isEmpty() && stack.getMaxDamage() == 0;
        for (int j = 0; j < bottom.getContainerSize(); ++j) {
            ItemStack stack = bottom.getItem(j);
            if (stack.isEmpty()) {
                hasEmpty = true;
                break;
            }
            if (swapSlot < 0 && storable.test(stack)) {
                swapSlot = j;
            }
        }
        if (hasEmpty || swapSlot < 0) {
            mc.gameMode.handleContainerInput(syncId, slot, 0, ContainerInput.QUICK_MOVE, mc.player);
            return;
        }
        mc.gameMode.handleContainerInput(syncId, slot, 0, ContainerInput.PICKUP, mc.player);
        mc.gameMode.handleContainerInput(syncId, topSize + swapSlot, 0, ContainerInput.PICKUP, mc.player);
        mc.gameMode.handleContainerInput(syncId, slot, 0, ContainerInput.PICKUP, mc.player);
    }

    public static IPathGoal pathToOrNearStopGoal(BlockPos pos, double distance) {
        if (pos == null) {
            return null;
        }
        BlockPos stopPos = findNearbyStandableStop(pos);
        if (stopPos != null) {
            if (net.minecraft.world.phys.Vec3.atCenterOf(stopPos).distanceToSqr(mc.player.position())
                    < MathUtils.s2(distance)) {
                return null;
            }
            return new GoalNear(stopPos, distance);
        }
        AABB blockBox = new AABB(pos);
        if (blockBox.distanceToSqr(mc.player.getEyePosition()) < MathUtils.s2(distance)) {
            return null;
        }
        return new GoalNear(pos, distance);
    }

    public void pathToOrNearStop(BlockPos pos, double distance) {
        engine.sumitGoal(pathToOrNearStopGoal(pos, distance));
    }

    @Nullable
    private static BlockPos findNearbyStandableStop(BlockPos targetPos) {
        return findNearbyStandableStop(targetPos, pos -> true);
    }

    @Nullable
    public static BlockPos findNearbyStandableStop(BlockPos targetPos, Predicate<BlockPos> acceptable) {
        if (mc.level == null || mc.player == null) {
            return null;
        }
        int maxY = Math.min(mc.level.getMaxY() - 2, targetPos.getY() + PATH_STOP_SEARCH_VERTICAL);
        int minY = mc.level.getMinY();
        if (maxY < minY) {
            return null;
        }
        BlockPos.MutableBlockPos supportPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos standPos = new BlockPos.MutableBlockPos();
        double bestScore = Double.POSITIVE_INFINITY;
        BlockPos bestPos = null;
        for (int radius = 0; radius <= PATH_STOP_SEARCH_RADIUS; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    int x = targetPos.getX() + dx;
                    int z = targetPos.getZ() + dz;
                    for (int y = maxY; y >= minY; y--) {
                        supportPos.set(x, y, z);
                        standPos.set(x, y + 1, z);
                        if (!isValidLandingSpot(supportPos, standPos) || !acceptable.test(standPos)) {
                            continue;
                        }
                        double score = net.minecraft.world.phys.Vec3.atCenterOf(standPos)
                                        .distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(targetPos))
                                + radius * 0.01;
                        if (score < bestScore) {
                            bestScore = score;
                            bestPos = standPos.immutable();
                        }
                        break;
                    }
                }
            }
            if (bestPos != null) {
                return bestPos;
            }
        }
        return null;
    }

    /** Whether a player can stand with feet at {@code standPos}: a solid block below and two passable blocks. */
    public static boolean isStandablePos(BlockPos standPos) {
        return standPos != null && isValidLandingSpot(standPos.below(), standPos);
    }

    private static boolean isValidLandingSpot(BlockPos supportPos, BlockPos standPos) {
        if (mc.level == null || mc.player == null) {
            return false;
        }
        if (supportPos.getY() < mc.level.getMinY() || standPos.getY() >= mc.level.getMaxY()) {
            return false;
        }
        var supportState = mc.level.getBlockState(supportPos);
        if (supportState.isAir() || supportState.liquid()) {
            return false;
        }
        var supportShape = supportState.getCollisionShape(mc.level, supportPos, CollisionContext.of(mc.player));
        if (supportShape.isEmpty()) {
            return false;
        }
        if (!isPassableForPath(standPos)) {
            return false;
        }
        BlockPos abovePos = new BlockPos(standPos.getX(), standPos.getY() + 1, standPos.getZ());
        return isPassableForPath(abovePos);
    }

    private static boolean isPassableForPath(BlockPos pos) {
        if (mc.level == null || mc.player == null) {
            return false;
        }
        var state = mc.level.getBlockState(pos);
        if (state.liquid()) {
            return false;
        }
        return state.getCollisionShape(mc.level, pos, CollisionContext.of(mc.player))
                .isEmpty();
    }

    public boolean canRun() {
        return currentWorkingInstance == null
                || currentWorkingInstance.val() == this
                || currentWorkingInstance.index() < Tasks.getTick() - 10;
    }

    public boolean isPathing() {
        return engine.isPathing();
    }

    /** Whether {@code goal} is the current goal and Baritone found no path to it. */
    public boolean isGoalUnreachable(IPathGoal goal) {
        return Objects.equals(engine.getCurrentGoal(), goal) && engine.isGoalUnreachable();
    }

    /**
     * Whether a discharge can still find a place for the items: storage not scanned yet, containers left to
     * explore, a current or known discharge container, or a chest / empty shulker box to expand the storage.
     */
    public boolean hasDischargeContainer() {
        if (!storageScanned || currentDischargeActionTarget != null || !dischargeSource.isEmpty()) {
            return true;
        }
        if (storageManager.hasPendingExplore()
                || storageManager.exploreStream().findAny().isPresent()) {
            return true;
        }
        if (!SchedularSettings.INSTANCE.enableAutoExpandChest.get()
                && !SchedularSettings.INSTANCE.enableAutoExpandShulker.get()) {
            return false;
        }
        return currentWaitingOpenContainer != null
                || !optionalHasShulkerBoxOrChestSource.isEmpty()
                || InventoryUtils.findPlayerItem(this::canUseToExpandStorage, false, false) != null;
    }

    public boolean isProcessing() {
        return machine.getState() == State.PROCESS.ordinal();
    }

    public static boolean isCurrentPathing() {
        return currentWorkingInstance != null && currentWorkingInstance.val().isPathing();
    }

    public void disable() {
        enable = false;
        ensureEnd(this);
        reset();
    }

    public void tickPathing(LocalPlayer player) {
        renderCollector.clear();
        if (active != null) {
            enable = active.getAsBoolean();
        }
        if (!enable) {
            disable();
            return;
        }
        if (canRun()) {
            engine.setCanMine(canMine.getAsBoolean());
            ensureStart(this);
        } else {
            engine.sumitGoal(null);
            return;
        }
        if (this.player != player) {
            this.player = player;
            machine.setState(State.NONE.ordinal());
        }
        storageManager.tick();
        if (SchedularSettings.INSTANCE.holdReset.get().isAllPressed()) {
            reset();
            SchedularSettings.INSTANCE.logHoldReset();
        } else if (SchedularSettings.INSTANCE.pause.get()) {
            SchedularSettings.INSTANCE.logPause();
            engine.sumitGoal(null);
        } else {
            machine.step();
        }
        replenishSource.removeIf(pos -> !storageManager.contains(pos));
        dischargeSource.removeIf(pos -> !storageManager.contains(pos));
        optionalHasShulkerBoxOrChestSource.removeIf(pos -> !storageManager.contains(pos));
        classifiedSource.removeIf(pos -> !storageManager.contains(pos));
        if (SchedularSettings.INSTANCE.enableRender.get()) {
            int replenishColor =
                    SchedularSettings.INSTANCE.colorReplenishment.get().withAlpha(255);
            int dischargeColor = SchedularSettings.INSTANCE.colorDischarge.get().withAlpha(255);
            int supportColor =
                    SchedularSettings.INSTANCE.colorShulkerSupport.get().withAlpha(255);
            int goalColor = SchedularSettings.INSTANCE.colorGoal.get().withAlpha(255);
            for (var pos : replenishSource) {
                renderCollector.submit(pos.getBoundingBox(), replenishColor);
            }
            for (var pos : dischargeSource) {
                renderCollector.submit(pos.getBoundingBox(), dischargeColor);
            }
            for (var pos : optionalHasShulkerBoxOrChestSource) {
                renderCollector.submit(pos.getBoundingBox(), supportColor);
            }
            IPathGoal goal = engine.getCurrentGoal();
            if (goal != null) {
                net.minecraft.world.phys.Vec3 sample = goal.sample();
                if (sample != null) {
                    renderCollector.submit(new AABB(sample.add(-0.4, 0, -0.4), sample.add(0.4, 0.8, 0.4)), goalColor);
                }
            }
        }
    }

    public void renderPathing(Event<Render3D> event) {
        if (!SchedularSettings.INSTANCE.enableRender.get()) {
            return;
        }
        RenderUtils.startDrawVirtual(event.context.stack());
        try {
            renderCollector.render3D(event.context.stack(), event.context.partialTicks());
        } finally {
            RenderUtils.stopDrawVirtual(event.context.stack());
        }
    }

    static enum State {
        NONE,
        INITIALIZE_EXPLORE,
        REPLENISH,
        PROCESS,
        DISCHARGE,
        REPLENISH_CHEST_OR_SHULKER;
    }

    public interface PathingEngine {
        void tick();

        void sumitGoal(IPathGoal pos);

        IPathGoal getCurrentGoal();

        void start();

        void end();

        boolean isPathing();

        /**
         * True once the submitted goal counts as unreachable: Baritone has shown no reaction to it (no rotation
         * override, no WASD control) for NO_REACTION_MILLIS of real time since it was submitted or last reacted.
         * Cleared by submitting a different goal.
         */
        default boolean isGoalUnreachable() {
            return false;
        }

        void setCanMine(boolean canMine);
    }

    public static class NonePathingEngine implements PathingEngine {
        IPathGoal currentGoal = null;
        boolean canMine;

        @Override
        public void tick() {}

        @Override
        public void sumitGoal(IPathGoal pos) {}

        @Override
        public IPathGoal getCurrentGoal() {
            return currentGoal;
        }

        @Override
        public void start() {}

        @Override
        public void end() {}

        @Override
        public boolean isPathing() {
            return false;
        }

        @Override
        public void setCanMine(boolean canMine) {
            this.canMine = canMine;
        }
    }

    public static class BaritonePathingEngine implements PathingEngine {
        // a submitted goal Baritone shows no reaction to (no rotation override, no WASD control) for this long in
        // real time counts as unreachable: it is not resubmitted again until another goal is submitted
        static final long NO_REACTION_MILLIS = 5000L;
        // a goal Baritone dropped (idle, goal not reached) is resubmitted at most this often
        static final long RESUBMIT_MILLIS = 250L;
        IPathGoal lastSumitGoal = null;
        boolean canMine = false;
        boolean storedValue;
        boolean started = false;
        long submitMillis;
        long lastReactionMillis;

        @Override
        public void tick() {}

        /** Baritone steers the player: it overrides the move rotation or drives the movement keys. */
        private static boolean isBaritoneReacting(BaritoneHooks hooks) {
            if (mc.player == null) {
                return false;
            }
            if (hooks.isBaritoneControllingMovement()) {
                return true;
            }
            Rotation rotation = hooks.getBaritoneCurrentMoveRot(mc.player);
            return rotation.yaw() != null || rotation.pitch() != null;
        }

        private void observeReaction(BaritoneHooks hooks, long now) {
            if (lastSumitGoal != null && isBaritoneReacting(hooks)) {
                lastReactionMillis = now;
            }
        }

        @Override
        public void sumitGoal(IPathGoal pos) {
            if (pos != null && pos.isInGoal(mc.player.position())) {
                pos = null;
            }
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            long now = System.currentTimeMillis();
            if (Objects.equals(pos, lastSumitGoal)) {
                if (pos == null) {
                    if (!hooks.isBaritoneGoalPathingActive()) {
                        return;
                    }
                } else {
                    observeReaction(hooks, now);
                    if (now - lastReactionMillis >= NO_REACTION_MILLIS) {
                        // given up: no reaction for NO_REACTION_MILLIS since the submit / the last reaction
                        return;
                    }
                    if (hooks.isBaritoneGoalPathingActive() || now - submitMillis < RESUBMIT_MILLIS) {
                        return;
                    }
                }
            } else {
                // a new goal: the no-reaction time counts from its submit
                lastReactionMillis = now;
            }
            lastSumitGoal = pos;
            submitMillis = now;
            hooks.setBaritoneCurrentGoal(pos);
        }

        @Override
        public boolean isGoalUnreachable() {
            if (lastSumitGoal == null) {
                return false;
            }
            long now = System.currentTimeMillis();
            observeReaction(BaritoneHooks.getInstance(), now);
            return now - lastReactionMillis >= NO_REACTION_MILLIS;
        }

        @Override
        public IPathGoal getCurrentGoal() {
            return lastSumitGoal;
        }

        @Override
        public void start() {
            if (!started) {
                started = true;
                ValueAccessor<Boolean> bl = BaritoneHooks.getInstance().getSetting("allowBreak");
                storedValue = bl.getValue();
                bl.setValue(canMine);
            }
        }

        @Override
        public void end() {
            if (started) {
                started = false;
                ValueAccessor<Boolean> bl = BaritoneHooks.getInstance().getSetting("allowBreak");
                bl.setValue(storedValue);
            }
        }

        @Override
        public boolean isPathing() {
            return lastSumitGoal != null && BaritoneHooks.getInstance().isBaritoneGoalPathingActive();
        }

        @Override
        public void setCanMine(boolean canMine) {
            if (this.canMine == canMine) {
                return;
            }
            this.canMine = canMine;
            if (started) {
                ValueAccessor<Boolean> bl = BaritoneHooks.getInstance().getSetting("allowBreak");
                bl.setValue(canMine);
            }
        }
    }
}
