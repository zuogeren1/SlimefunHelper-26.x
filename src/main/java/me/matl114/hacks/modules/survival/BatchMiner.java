package me.matl114.hacks.modules.survival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.Render3D;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.interact.InteractTweaks.ItemStackSelector;
import me.matl114.hacks.modules.interact.InteractTweaks.UseContextSelector;
import me.matl114.hacks.modules.interact.InteractTweaks;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.MineBot;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.move.AdjustmentSchedular;
import me.matl114.hacks.utils.move.PathingSchedular;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalList;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.tasks.StateExecutor;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.algorithms.StateMachine;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Mines whitelisted blocks around the start: within explore-radius of the start, the target nearest the player
 * is walked to with Baritone and mined, together with every target in reach;
 * with no target left nearby the nearest drop is picked up. A full inventory walks back to the start and stores into
 * the containers there (or expands them with shulker boxes / chests); shovels are replenished from them.
 */
public class BatchMiner extends BaseModule {
    // the target search (column tops, rings outward) runs at most this often
    private static final int WIDE_SEARCH_COOLDOWN = 20;
    // the wider search looks at this many blocks from the top of each column
    private static final int WIDE_COLUMN_DEPTH = 4;
    private static final int NO_CONTAINER_WARN_TICKS = 200;
    // a falling drop's goal is the feet block over the ground below it, searched this far down
    private static final int DROP_LAND_SEARCH = 24;
    // drops farther from the player than this horizontally are never submitted as a goal
    private static final double DROP_MAX_HORIZONTAL = 10.0D;
    // the nearest this many drops are submitted together as one Baritone goal (composite of their feet blocks)
    private static final int DROP_GOAL_COUNT = 5;
    // duration of an auto-eat use request
    private static final int EAT_RETRY_TICKS = 40;
    /** Longest Baritone pause per refresh while eating; it lifts by itself if EATING is somehow never left. */
    private static final int EAT_PAUSE_TICKS = 40;

    public static BatchMiner INSTANCE;

    public BatchMiner() {
        super("BatchMine");
        INSTANCE = this;
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "survival-mine-utils.batch-mine");
    public final FlagRef enable = flagBuilder(root.addEnable()).build();
    public final FlagRef log = flagBuilder(root.add("log")).defaultValue(true).build();
    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final NBTRef<EntrySet<Block>> blockWhitelist = builder(root.add("whitelist"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(new Regex("^(sand|red_sand|gravel)$"), BuiltInRegistries.BLOCK))
            .build();

    // only targets within this horizontal distance of the start are mined
    public final IntRef exploreRadius = intBuilder(root.add("explore-radius"))
            .defaultValue(64)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final ModulePath collect = root.add("drops-and-collects");

    public final FlagRef collectDrops =
            flagBuilder(collect.add("collect-drops"), true).build();

    // on: Baritone walks to the nearby drops first (mining in reach goes on); off: drops only once no target is near
    public final FlagRef collectWhileMining =
            flagBuilder(collect.add("collect-while-mining")).build();

    // once the target items on the ground around the start plus those in the inventory reach this count, Baritone
    // walks to the nearby drops first, as with collect-while-mining
    public final IntRef collectThreshold = intBuilder(collect.add("collect-threshold"))
            .defaultValue(1024)
            .validator(Configs.INT_POSITIVE)
            .build();

    // on: after pickup-plan-ticks of mining, a pickup-only phase (COLLECT) walks to the nearest drops without mining
    // until the inventory is full enough to go back (return-fill-ratio); off: COLLECT is never entered
    public final FlagRef separatePickup =
            flagBuilder(collect.add("separate-pickup")).build();

    public final IntRef pickupPlanTicks = intBuilder(collect.add("pickup-plan-ticks"))
            .defaultValue(1200)
            .validator(Configs.INT_POSITIVE)
            .build();

    // COLLECT (separate-pickup) leaves out drops of fewer items than this, and is not entered for them alone
    public final IntRef collectMinCount = intBuilder(collect.add("collect-min-count"))
            .defaultValue(4)
            .validator(Configs.INT_POSITIVE)
            .build();

    // COLLECT ends after this many ticks at most and mining goes on
    public final IntRef collectMaxTicks = intBuilder(collect.add("collect-max-ticks"))
            .defaultValue(600)
            .validator(Configs.INT_POSITIVE)
            .build();

    // the target items fill this share of the inventory room: walk back to the start and store (no need to wait for
    // a full inventory); required-empty-slots still triggers it too
    public final DoubleRef returnFillRatio = doubleBuilder(collect.add("return-fill-ratio"))
            .defaultValue(0.9)
            .validator(Configs.doubleRange(0.0D, 1.0D))
            .build();

    public final ModulePath storage = root.add("storage-settings");

    // on: a full inventory (or no usable shovel) walks back to the start to store, expand and take shovels (STORE);
    // off: STORE is never entered and mining goes on with a full inventory; containers are not scanned or opened
    public final FlagRef autoStore =
            flagBuilder(storage.add("auto-store"), true).build();

    // on: store target blocks into the containers at the start when inventory space is low; pause if none is
    // available; off: never store and keep mining even when the inventory is full
    public final FlagRef enableStorage =
            flagBuilder(storage.add("enable-storage"), true).build();

    public final IntRef requiredEmptySlots = intBuilder(storage.add("required-empty-slots"))
            .defaultValue(1)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final FlagRef autoReplenishShovel =
            flagBuilder(storage.add("auto-replenish-shovel"), true).build();

    public final IntRef minShovels = intBuilder(storage.add("min-shovels"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final ModulePath eating = root.add("food-level");

    // food level at or below eat-food-level: Baritone's goal is cleared, nothing is mined, and the best food is eaten
    public final FlagRef autoEat = flagBuilder(eating.add("auto-eat"), true).build();

    public final IntRef eatFoodLevel = intBuilder(eating.add("eat-food-level"))
            .defaultValue(8)
            .validator(Configs.intRange(0, 19))
            .build();

    // the only foods eaten automatically and taken from the containers at the start
    public final NBTRef<EntrySet<Item>> availableFood = builder(
                    eating.add("available-food"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(
                    BuiltInRegistries.ITEM,
                    List.of(
                            Items.COOKED_BEEF,
                            Items.COOKED_PORKCHOP,
                            Items.COOKED_MUTTON,
                            Items.COOKED_CHICKEN,
                            Items.COOKED_SALMON,
                            Items.COOKED_COD,
                            Items.COOKED_RABBIT,
                            Items.BREAD,
                            Items.BAKED_POTATO,
                            Items.GOLDEN_CARROT,
                            Items.CARROT,
                            Items.APPLE,
                            Items.PUMPKIN_PIE)))
            .build();

    public final ModulePath mining = root.add("mining-settings");

    public final EnumRef<LegalMiningMode> legalMiningMode = builder(
                    mining.add("legal-mining-mode"), LegalMiningMode.class)
            .defaultValue(LegalMiningMode.NONE)
            .build();

    public final NBTRef<AnimationOption> swingHand = builder(mining.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.mine(false))
            .build();

    public final FlagRef rotate = flagBuilder(mining.add("rotate")).build();

    public final FlagRef considerCooldown = builder(mining.add("consider-cooldown"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef doubleBreak =
            flagBuilder(mining.add("use-double-break")).build();

    // as MineBot: at most this many blocks mined (break packets sent) per tick
    public final IntRef maxInstantMine = intBuilder(mining.add("max-instant-mine"))
            .defaultValue(30)
            .validator(Configs.INT_POSITIVE)
            .build();

    // as MineBot: once a tick hit max-instant-mine, mining waits this many ticks (0: no wait)
    public final IntRef instantMineInterval = intBuilder(mining.add("instant-mine-interval"))
            .defaultValue(2)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    private final PathingSchedular pathingSchedular = new PathingSchedular();
    // the start: centre of the mined area and of the storage. Kept over a disconnect (cleared only when the module
    // is turned off), so after reconnecting the module goes on with the same storage
    private BlockPos anchor;
    private final StateExecutor farFromStorageState = new StateExecutor();
    private final StateMachine machine = createStateMachine();
    private Stage stageBeforePausing = Stage.PICKUP;
    private boolean resumingFromPause;
    private BlockPos target;
    // replenishingState
    private boolean replenishing;
    private final Set<ItemEntity> ignoredDrops = new HashSet<>();
    private BlockPos lastMinePos;
    // the first drop being walked to (Baritone goal on its feet block, see dropFeetPos)
    private ItemEntity collectTarget;
    private boolean storeRequested;
    // STORE has walked back to the storage at the start (reset whenever STORE is entered); the discharge waits for it
    private boolean storageReached;
    private final TimerExecutor noContainerTimer = new TimerExecutor();
    // this tick the path goes to the nearby drops before the next target (collect-while-mining or collect-threshold)
    private boolean pathToDropsFirst;
    // ticks in PICKUP (mining) since it was entered; separate-pickup plans a COLLECT after pickup-plan-ticks
    private int miningTicks;
    // ticks in COLLECT since it was entered (collect-max-ticks)
    private int collectTicks;
    private final TimerExecutor instantMineTimer = new TimerExecutor();
    private int wideSearchCooldown;
    // the goal processGoal last handed to Baritone; AdjustmentSchedular walks toward it while Baritone does not steer
    private IPathGoal lastGoal;
    private Vec3 adjustCenter;
    private final AdjustmentSchedular adjustmentSchedular = new AdjustmentSchedular()
            .adjustRange(256.0D)
            .availableRange(0.3D)
            .ignorePathing(true)
            .center(() -> adjustCenter);

    private StateMachine createStateMachine() {
        StateMachine.StateAction[] actions = new StateMachine.StateAction[Stage.values().length];
        actions[Stage.PICKUP.ordinal()] =
                stateMachine -> pickupAction(stateMachine).ordinal();
        actions[Stage.COLLECT.ordinal()] =
                stateMachine -> collectAction(stateMachine).ordinal();
        actions[Stage.STORE.ordinal()] =
                stateMachine -> storeAction(stateMachine).ordinal();
        actions[Stage.FULL_STORAGE_IDLE.ordinal()] =
                stateMachine -> idleAction(stateMachine).ordinal();
        actions[Stage.EATING.ordinal()] =
                stateMachine -> eatingAction(stateMachine).ordinal();
        actions[Stage.PAUSING.ordinal()] =
                stateMachine -> pausingAction(stateMachine).ordinal();
        StateMachine stateMachine = new StateMachine(Stage.PICKUP.ordinal(), this::onTickStateUpdate, actions);
        stateMachine.registerListener(Stage.STORE.ordinal(), entering -> {
            if (entering && !resumingFromPause) {
                storageReached = false;
            }
        });
        stateMachine.registerListener(Stage.PICKUP.ordinal(), entering -> {
            if (entering && !resumingFromPause) {
                miningTicks = 0;
            }
        });
        stateMachine.registerListener(Stage.COLLECT.ordinal(), entering -> {
            if (entering && !resumingFromPause) {
                collectTicks = 0;
            }
        });
        stateMachine.registerListener(Stage.PAUSING.ordinal(), entering -> {
            if (entering) {
                pathingSchedular.disable();
            }
        });
        // Baritone is paused (not stopped) while eating, so its goal and mining continue afterwards
        stateMachine.registerListener(Stage.EATING.ordinal(), entering -> {
            if (entering) {
                BaritoneHooks.getInstance().setPausing(EAT_PAUSE_TICKS);
            } else {
                BaritoneHooks.getInstance().resetPausing();
            }
        });
        return stateMachine;
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-block.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        clearState();
    }

    private void clearState() {
        anchor = null;
        clearRunState();
    }

    // everything but the storage position (anchor)
    private void clearRunState() {
        if (currentStage() == Stage.EATING) {
            BaritoneHooks.getInstance().resetPausing();
        }
        machine.setState(Stage.PICKUP.ordinal());
        stageBeforePausing = Stage.PICKUP;
        resumingFromPause = false;
        lastMinePos = null;
        ignoredDrops.clear();
        target = null;
        replenishing = false;
        collectTarget = null;
        storeRequested = false;
        storageReached = false;
        pathToDropsFirst = false;
        miningTicks = 0;
        collectTicks = 0;
        wideSearchCooldown = 0;
        lastGoal = null;
        adjustCenter = null;
        farFromStorageState.state(false);
        pathingSchedular.disable();
    }

    private void onServerLeave() {
        clearRunState();
    }

    private void onRender(Event<Render3D> event) {
        if (enable.get()) {
            pathingSchedular.renderPathing(event);
            adjustmentSchedular.renderAdjustment(event);
        }
    }

    private void onPreInputEvent() {
        if (!enable.get() || checkNull()) {
            return;
        }
        if (anchor == null && !startRuntime()) {
            return;
        }
        machine.step();
    }

    private boolean startRuntime() {
        if (!BaritoneHooks.getInstance().isBaritoneAPISupported()) {
            logI18N("message.module.batch-mine.no-baritone");
            enable.set(false);
            return false;
        }
        anchor = mc.player.blockPosition();
        return true;
    }

    private void tickPathing() {
        refreshTarget();
        pathToDropsFirst = collectDrops.get() && (collectWhileMining.get() || isCollectThresholdReached());
        Stage stage = currentStage();
        List<ItemEntity> collectTargets;
        if (stage == Stage.COLLECT
                || stage == Stage.PICKUP && collectDrops.get() && (target == null || pathToDropsFirst)) {
            collectTargets = updateDrop();
        } else {
            collectTarget = null;
            collectTargets = List.of();
        }
        lastGoal = computeGoal(collectTargets);
        pathingSchedular.tickPathing(mc.player);
        tickAdjustment();
        if (isWaitingForContainer()) {
            noContainerTimer.run(NO_CONTAINER_WARN_TICKS, () -> {
                if (log.get()) {
                    logI18N("message.module.batch-mine.no-container");
                }
            });
        }
    }

    /** Eat until saturation is full or no eligible food remains. */
    private Stage eatingAction(StateMachine stateMachine) {
        stateMachine.markForEndState();
        // Keep Baritone paused without ticking pathing, so its goal resumes after eating.
        BaritoneHooks.getInstance().setPausing(EAT_PAUSE_TICKS);
        if (!autoEat.get() || isSaturationFull()) {
            return Stage.PICKUP;
        }
        if (mc.player.isUsingItem()) {
            return Stage.EATING;
        }
        IndexEntry<ItemStack> food = selectFood();
        if (food == null) {
            return Stage.PICKUP;
        }
        InteractTweaks interactTweaks = InteractTweaks.INSTANCE;
        if (interactTweaks != null) {
            interactTweaks.requestHoldUseItem(
                    UseContextSelector.item(new ItemStackSelector(food.val().getItem(), null)), EAT_RETRY_TICKS);
        }
        return Stage.EATING;
    }

    private boolean shouldEat() {
        return autoEat.get()
                && mc.player.getFoodData().getFoodLevel() <= eatFoodLevel.get()
                && !isSaturationFull()
                && selectFood() != null;
    }

    private boolean isSaturationFull() {
        return mc.player.getFoodData().getSaturationLevel() >= 20.0F;
    }

    @Nullable
    private IndexEntry<ItemStack> selectFood() {
        return InventoryUtils.findBestPlayerItem(
                stack -> {
                    if (stack.isEmpty() || !availableFood.get().test(stack.getItem())) {
                        return null;
                    }
                    FoodProperties food = stack.get(DataComponents.FOOD);
                    return food != null && mc.player.canEat(food.canAlwaysEat())
                            ? (double) food.saturation() * food.nutrition()
                            : null;
                },
                GhostHandMode.INV_SWAP.getSearchSize(false),
                false,
                false);
    }

    /**
     * Holds the fastest tool with usable durability for {@code target} (speed as MineBot computes it). The 2-arg
     * swapItemToHand selects a hotbar slot, or swaps a backpack slot into the hand, and keeps it there.
     */
    private void holdBestTool(@Nullable BlockPos target) {
        if (target == null) {
            return;
        }
        BlockState state = mc.level.getBlockState(target);
        IndexEntry<ItemStack> best = InventoryUtils.findBestPlayerItem(
                item -> MineExtra.hasEnoughDurability(item) ? MineExtra.scoreTool(state, item, false) : null,
                GhostHandMode.INV_SWAP.getSearchSize(false),
                false,
                true);
        if (best == null || best.index() == InventoryUtils.getSelectedSlot()) {
            return;
        }
        InvExtra.INSTANCE.swapItemToHand(best.index(), false);
    }

    private boolean isMineable(BlockState state) {
        if (state == null || state.isAir() || state.liquid()) {
            return false;
        }
        return state.getBlock().defaultDestroyTime() >= 0.0F && blockWhitelist.get().test(state.getBlock());
    }

    private void refreshTarget() {
        if (target != null && !isTargetBlock(target)) {
            setTarget(null);
        }
        if (target == null) {
            setTarget(findWideTarget());
        }
    }

    /**
     * Nearest target, ring by ring outward from the player up to the far edge of
     * explore-radius; per column only the top WIDE_COLUMN_DEPTH blocks (by the WORLD_SURFACE heightmap) are looked at.
     * Runs at most every WIDE_SEARCH_COOLDOWN ticks.
     */
    @Nullable
    private BlockPos findWideTarget() {
        if (anchor == null || wideSearchCooldown-- > 0) {
            return null;
        }
        wideSearchCooldown = WIDE_SEARCH_COOLDOWN;
        BlockPos playerPos = mc.player.blockPosition();
        int px = playerPos.getX();
        int pz = playerPos.getZ();
        int maxRing = exploreRadius.get() + (int) Math.ceil(Math.hypot(px - anchor.getX(), pz - anchor.getZ()));
        Vec3 eyes = mc.player.getEyePosition();
        for (int ring = 0; ring <= maxRing; ring++) {
            BlockPos best = null;
            double bestCost = Double.MAX_VALUE;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    int x = px + dx;
                    int z = pz + dz;
                    if (Math.hypot(x - anchor.getX(), z - anchor.getZ()) > exploreRadius.get()
                            || !mc.level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
                        continue;
                    }
                    int top = mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    for (int y = top - 1; y >= top - WIDE_COLUMN_DEPTH; y--) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (isTargetBlock(pos)) {
                            double cost = eyes.distanceTo(Vec3.atCenterOf(pos));
                            if (cost < bestCost) {
                                best = pos;
                                bestCost = cost;
                            }
                            break;
                        }
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private void setTarget(@Nullable BlockPos target) {
        if (Objects.equals(this.target, target)) {
            return;
        }
        this.target = target;
    }

    private boolean isTargetBlock(BlockPos pos) {
        if (anchor == null
                || !mc.level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                || Math.hypot(pos.getX() - anchor.getX(), pos.getZ() - anchor.getZ()) > exploreRadius.get()
                || !isMineable(mc.level.getBlockState(pos))
                || isKept(pos)) {
            return false;
        }
        // Require an open face so Baritone can approach the block instead of targeting through a solid wall.
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.relative(direction);
            BlockState state = mc.level.getBlockState(neighbor);
            if (!state.liquid() && state.getCollisionShape(mc.level, neighbor).isEmpty()) {
                return true;
            }
        }
        return false;
    }
    /** Targets left in place around the anchor. */
    private boolean isKept(BlockPos pos) {
        return (anchor != null
                && Math.abs(pos.getX() - anchor.getX()) <= 10
                && Math.abs(pos.getZ() - anchor.getZ()) <= 10);
    }

    @Nullable
    private ItemEntity findDrop(int minCount) {
        List<ItemEntity> drops = findDrops(1, minCount);
        return drops.isEmpty() ? null : drops.get(0);
    }

    // COLLECT leaves out drops of fewer than collect-min-count items
    private int dropMinCount() {
        return currentStage() == Stage.COLLECT ? collectMinCount.get() : 1;
    }

    /** The nearest {@code limit} drops of at least {@code minCount} items to pick up, nearest first. */
    private List<ItemEntity> findDrops(int limit, int minCount) {
        AABB box = new AABB(mc.player.position(), mc.player.position()).inflate(DROP_MAX_HORIZONTAL);
        List<ItemEntity> drops = mc.level.getEntities(EntityTypes.ITEM, box, item -> !item.isRemoved());
        Vec3 playerPos = mc.player.position();
        return drops.stream()
                .filter(item -> {
                    ItemStack stack = item.getItem();
                    // drops farther than DROP_MAX_HORIZONTAL horizontally are not walked to
                    return Math.hypot(item.getX() - playerPos.x, item.getZ() - playerPos.z) <= DROP_MAX_HORIZONTAL
                            && stack.getCount() >= minCount
                            && !ignoredDrops.contains(item)
                            && shouldDischargeStack(stack)
                            && canTakeItem(stack);
                })
                .sorted(Comparator.comparingDouble(item -> item.distanceToSqr(mc.player)))
                .limit(limit)
                .toList();
    }

    /**
     * Picks the nearest DROP_GOAL_COUNT drops; Baritone walks to whichever of their feet blocks is cheapest
     * (processGoal). Drops the player has reached are ignored for further pathing.
     */
    private List<ItemEntity> updateDrop() {
        List<ItemEntity> collectTargets = new ArrayList<>();
        for (ItemEntity item : findDrops(DROP_GOAL_COUNT, dropMinCount())) {
            BlockPos feet = dropFeetPos(item);
            if (isDropInPickupBox(item) || mc.player.blockPosition().equals(feet)) {
                ignoredDrops.add(item);
            } else {
                collectTargets.add(item);
            }
        }
        collectTarget = collectTargets.isEmpty() ? null : collectTargets.get(0);
        return collectTargets;
    }

    /**
     * The feet block from which {@code item} is picked up: the block it is in, or, while it is in the air, the first
     * block below it with ground (a block with a collision shape, or liquid) under it, so a falling drop keeps one
     * goal. Null when no ground is found within DROP_LAND_SEARCH blocks or the chunk is not loaded.
     */
    @Nullable
    private BlockPos dropFeetPos(ItemEntity item) {
        BlockPos pos = item.blockPosition();
        for (int i = 0; i <= DROP_LAND_SEARCH; i++) {
            BlockPos below = pos.below();
            if (!mc.level.getChunkSource().hasChunk(below.getX() >> 4, below.getZ() >> 4)) {
                return null;
            }
            BlockState state = mc.level.getBlockState(below);
            if (!state.getCollisionShape(mc.level, below).isEmpty()
                    || !state.getFluidState().isEmpty()) {
                return pos;
            }
            pos = below;
        }
        return null;
    }

    private boolean isDropInPickupBox(ItemEntity item) {
        return mc.player.getBoundingBox().inflate(1.0D, 0.5D, 1.0D).intersects(item.getBoundingBox());
    }

    @Nullable
    private BlockPos findMinePos(List<BlockPos> candidates) {
        BlockPos highest = null;
        for (BlockPos pos : candidates) {
            if (isMinePos(pos) && (highest == null || pos.getY() > highest.getY())) {
                highest = pos;
            }
        }
        return highest;
    }

    private boolean isMinePos(BlockPos pos) {
        if (pos == null
                || !isTargetBlock(pos)
                || !InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), pos)
                || Objects.equals(
                        PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos(), pos)) {
            return false;
        }
        return true;
    }

    private int onMineCommon(Supplier<BlockPos> posFinder, Predicate<BlockPos> stillValid) {
        int tryMine = 0;
        Vec2 originPy = new Vec2(mc.player.getXRot(), mc.player.getYRot());
        MineBot.MiningSettings settings = new MineBot.MiningSettings(
                considerCooldown.get(),
                false,
                false,
                doubleBreak.get(),
                swingHand.get().swing(),
                rotate.get(),
                legalMiningMode.get(),
                GhostHandMode.INV_SWAP);
        while (tryMine < maxInstantMine.get()) {
            if (!stillValid.test(lastMinePos)) {
                lastMinePos = posFinder.get();
            }
            if (lastMinePos == null) {
                break;
            }
            if (!isUsableTool(mc.player.getMainHandItem())) {
                break;
            }
            tryMine++;
            MineBot.TickMineResult result = MineBot.INSTANCE.tickMine(lastMinePos, settings);
            if (result != MineBot.TickMineResult.CONTINUE) {
                break;
            }
            lastMinePos = posFinder.get();
        }
        if (mc.player.getXRot() != originPy.x || mc.player.getYRot() != originPy.y) {
            mc.player.setXRot(originPy.x);
            mc.player.setYRot(originPy.y);
            ClientPlayerEntityAccess.of(mc.player).resyncRot();
        }
        // as MineBot: a tick that used up max-instant-mine starts the instant-mine-interval wait
        if (tryMine > 1 && tryMine >= maxInstantMine.get() && instantMineInterval.get() > 0) {
            instantMineTimer.mark();
        }
        return tryMine;
    }

    // instant-mine-interval: true while mining still waits after a tick that hit max-instant-mine
    private boolean isInstantMineWaiting() {
        return !instantMineTimer.canRun(instantMineInterval.get());
    }

    private int onTickStateUpdate(StateMachine stateMachine, int state) {
        resumingFromPause = false;
        ignoredDrops.removeIf(item -> !EntityUtils.isEntityValid(item));
        if (state == Stage.PAUSING.ordinal()) {
            return state;
        }
        boolean awayFromStorage = isAwayFromStorage();
        farFromStorageState.state(awayFromStorage, () -> {
            if (awayFromStorage && log.get()) {
                logI18N("message.module.batch-mine.far-from-storage");
            }
        });
        if (awayFromStorage) {
            stageBeforePausing = Stage.values()[state];
            return Stage.PAUSING.ordinal();
        }
        if (state == Stage.EATING.ordinal()) {
            return state;
        }
        if (!autoStore.get()) {
            // auto-store off: leave storage states at once
            if (state == Stage.STORE.ordinal() || state == Stage.FULL_STORAGE_IDLE.ordinal()) {
                storeRequested = false;
                replenishing = false;
                return Stage.PICKUP.ordinal();
            }
            return state;
        }
        if (state == Stage.FULL_STORAGE_IDLE.ordinal()) {
            return fillRatio() < returnFillRatio.get() ? Stage.PICKUP.ordinal() : state;
        }
        return state != Stage.STORE.ordinal() && enableStorage.get() && shouldReturn() ? Stage.STORE.ordinal() : state;
    }

    // back to the start to store: too few empty slots, or the target items fill return-fill-ratio of the inventory
    private boolean shouldReturn() {
        return countEmptyInventorySlots() < requiredEmptySlots.get() || fillRatio() >= returnFillRatio.get();
    }

    private Stage currentStage() {
        return Stage.values()[machine.getState()];
    }

    private Stage idleAction(StateMachine stateMachine) {
        stateMachine.markForEndState();
        tickPathing();
        return Stage.FULL_STORAGE_IDLE;
    }

    private Stage pausingAction(StateMachine stateMachine) {
        stateMachine.markForEndState();
        if (isAwayFromStorage()) {
            return Stage.PAUSING;
        }
        farFromStorageState.state(false);
        resumingFromPause = true;
        return stageBeforePausing;
    }

    private Stage pickupAction(StateMachine stateMachine) {
        if (shouldEat()) {
            return Stage.EATING;
        }
        stateMachine.markForEndState();
        tickPathing();
        if (autoStore.get() && countUsableShovels() == 0 && (enableStorage.get() || autoReplenishShovel.get())) {
            replenishing = autoReplenishShovel.get() && shouldReplenish();
            return Stage.STORE;
        }
        if (!needsStorage() && countUsableShovels() > 0 && !isInstantMineWaiting()) {
            List<BlockPos> candidates = InteractExtra.INSTANCE.getCurrentInteractBlocksAround(mc.player.position());
            BlockPos minePos = findMinePos(candidates);
            holdBestTool(minePos);
            onMineCommon(() -> findMinePos(candidates), this::isMinePos);
        }
        // separate-pickup: after pickup-plan-ticks of mining, pick up what lies around (entering PICKUP again resets
        // the ticks); without a drop to pick up it mines on and plans again later
        if (separatePickup.get() && ++miningTicks >= pickupPlanTicks.get()) {
            if (findDrop(collectMinCount.get()) != null) {
                return Stage.COLLECT;
            }
            miningTicks = 0;
        }
        return Stage.PICKUP;
    }

    /**
     * Pickup only (separate-pickup): Baritone walks to the nearest drop, nothing is mined. Ends in STORE once the
     * inventory is full enough to go back (updateStage), or back in PICKUP when no drop is left to pick up.
     */
    private Stage collectAction(StateMachine stateMachine) {
        if (shouldEat()) {
            return Stage.EATING;
        }
        stateMachine.markForEndState();
        tickPathing();
        // no drop to pick up within reach of the search (10 blocks horizontally), or collect-max-ticks over: mine on
        if (!separatePickup.get()
                || ++collectTicks > collectMaxTicks.get()
                || collectTarget == null && findDrop(collectMinCount.get()) == null) {
            return Stage.PICKUP;
        }
        return Stage.COLLECT;
    }

    private Stage storeAction(StateMachine stateMachine) {
        stateMachine.markForEndState();
        tickPathing();
        if (enableStorage.get() && !storageReached) {
            // the storage is at the start: walk back there first (storageGoal); only then does the discharge run,
            // so containers are never looked for or placed where the inventory happened to fill up
            if (anchor != null && !isAtStorage() && !pathingSchedular.isGoalUnreachable(storageGoal())) {
                return Stage.STORE;
            }
            storageReached = true;
        }
        if (enableStorage.get() && pathingSchedular.canStoreMore()) {
            storeRequested = true;
            return Stage.STORE;
        }
        storeRequested = false;
        // replenish step: shovels, and one stack of food when the backpack has none (see shouldReplenish)
        if (shouldReplenish()) {
            replenishing = true;
            return Stage.STORE;
        }
        replenishing = false;
        return fillRatio() >= returnFillRatio.get() ? Stage.FULL_STORAGE_IDLE : Stage.PICKUP;
    }

    private boolean canTakeItem(ItemStack target) {
        if (countEmptyInventorySlots() > 0) {
            return true;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.getItem() == target.getItem() && stack.getCount() < stack.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    /**
     * While Baritone has the goal but does not steer yet (BaritoneHooks reads no rotation override: still searching for
     * a path), AdjustmentSchedular walks straight toward it (WASD, jumping one block up), so the player does not stand
     * still meanwhile.
     */
    private void tickAdjustment() {
        adjustCenter = null;
        if (lastGoal == null || !pathingSchedular.isPathing()) {
            return;
        }
        if (BaritoneHooks.getInstance().getBaritoneCurrentMoveRot(mc.player).yaw() != null) {
            return;
        }
        adjustCenter = nearestSample(lastGoal);
        if (adjustCenter != null) {
            adjustmentSchedular.tickAdjustment(mc.player);
        }
    }

    @Nullable
    private Vec3 nearestSample(IPathGoal goal) {
        if (goal instanceof GoalList list) {
            Vec3 best = null;
            for (IPathGoal member : list.goals()) {
                Vec3 sample = member.sample();
                if (sample != null
                        && (best == null
                                || sample.distanceToSqr(mc.player.position())
                                        < best.distanceToSqr(mc.player.position()))) {
                    best = sample;
                }
            }
            return best;
        }
        return goal.sample();
    }

    @Nullable
    private IPathGoal computeGoal(List<ItemEntity> collectTargets) {
        if (anchor == null
                || currentStage() == Stage.EATING
                || currentStage() == Stage.FULL_STORAGE_IDLE
                || isWaitingForContainer()) {
            return null;
        }
        if (currentStage() == Stage.STORE) {
            if (enableStorage.get() && !storageReached) {
                GoalNear goal = storageGoal();
                return goal.isInGoal(mc.player.position()) ? null : goal;
            }
            return null;
        }
        if (currentStage() == Stage.COLLECT) {
            return collectTarget != null ? dropGoal(collectTargets) : null;
        }
        // drops first (collect-while-mining / collect-threshold): mining in reach goes on while walking to them
        if (pathToDropsFirst && collectTarget != null) {
            return dropGoal(collectTargets);
        }
        if (target != null) {
            if (InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), target)) {
                return null;
            }
            GoalNear goal = new GoalNear(target, 2.0);
            return goal.isInGoal(mc.player.position()) ? null : goal;
        }
        return collectTarget != null ? dropGoal(collectTargets) : null;
    }

    @Nullable
    private IPathGoal dropGoal(List<ItemEntity> collectTargets) {
        // one goal per distinct feet block, in block order (not distance order), so the composite only changes, and
        // Baritone only re-plans, when the set of drops does
        List<BlockPos> feetBlocks = new ArrayList<>();
        for (ItemEntity item : collectTargets) {
            BlockPos feet = dropFeetPos(item);
            if (feet != null && !feetBlocks.contains(feet)) {
                feetBlocks.add(feet);
            }
        }
        if (feetBlocks.isEmpty()) {
            return null;
        }
        feetBlocks.sort(Comparator.<BlockPos>comparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ));
        List<IPathGoal> goals = new ArrayList<>();
        for (BlockPos feet : feetBlocks) {
            goals.add(new GoalBlockPos(feet));
        }
        IPathGoal goal = goals.size() == 1 ? goals.get(0) : new GoalList(goals);
        return goal.isInGoal(mc.player.position()) ? null : goal;
    }

    /**
     * Whether the target items on the ground within explore-radius of the start plus the target items in the
     * inventory reach collect-threshold.
     */
    private boolean isCollectThresholdReached() {
        double radius = exploreRadius.get() + DROP_MAX_HORIZONTAL;
        AABB box = new AABB(anchor).inflate(radius, radius, radius);
        int count = 0;
        for (ItemEntity item : mc.level.getEntities(
                EntityTypes.ITEM, box, item -> !item.isRemoved() && shouldDischargeStack(item.getItem()))) {
            count += item.getItem().getCount();
        }
        return count + countInventoryTargetItems() >= collectThreshold.get();
    }

    private int countInventoryTargetItems() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (shouldDischargeStack(stack)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private GoalNear storageGoal() {
        return new GoalNear(anchor, 2.0);
    }

    private boolean isAtStorage() {
        Vec3 center = Vec3.atBottomCenterOf(anchor);
        Vec3 p = mc.player.position();
        double dx = center.x - p.x;
        double dz = center.z - p.z;
        return storageGoal().isInGoal(p) || Math.abs(center.y - p.y) < 2.5 && dx * dx + dz * dz <= 2.5 * 2.5;
    }

    // the inventory must be stored: mining stops
    private boolean needsStorage() {
        return enableStorage.get()
                && autoStore.get()
                && (storeRequested || countEmptyInventorySlots() < requiredEmptySlots.get());
    }

    // PathingSchedular's discharge (finding, opening and placing containers) runs only once STORE has walked back to
    // the storage at the start
    private boolean shouldDischarge() {
        return autoStore.get() && needsStorage() && currentStage() == Stage.STORE && storageReached;
    }

    // storage is needed but no container can take the items: pathing pauses until one appears
    private boolean isWaitingForContainer() {
        return shouldDischarge() && !pathingSchedular.hasDischargeContainer();
    }

    private int countEmptyInventorySlots() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private double fillRatio() {
        if (mc.player == null) {
            return 0.0D;
        }
        int items = 0;
        int room = 0;
        int emptySlots = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) {
                emptySlots++;
            } else if (shouldDischargeStack(stack)) {
                items += stack.getCount();
                room += stack.getMaxStackSize() - stack.getCount();
            }
        }
        room += emptySlots * 64;
        int total = items + room;
        return total == 0 ? 0.0D : (double) items / total;
    }

    private boolean shouldDischargeStack(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return false;
        }
        return blockWhitelist.get().test(blockItem.getBlock());
    }

    private boolean isUsableShovel(ItemStack stack) {
        return !stack.isEmpty() && stack.is(ItemTags.SHOVELS) && isUsableTool(stack);
    }

    private boolean isWornShovel(ItemStack stack) {
        return !stack.isEmpty() && stack.is(ItemTags.SHOVELS) && !isUsableTool(stack);
    }

    private boolean isUsableTool(ItemStack stack) {
        return !stack.isEmpty() && (!stack.isDamageableItem() || stack.getMaxDamage() - stack.getDamageValue() >= 10);
    }

    private int countUsableShovels() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            if (isUsableShovel(mc.player.getInventory().getItem(i))) {
                count++;
            }
        }
        return count;
    }

    private boolean shouldReplenish() {
        return autoReplenishShovel.get() && countUsableShovels() < minShovels.get() || needsFoodReplenish();
    }

    /**
     * Food is restocked in the replenish step only when auto-eat is on, the backpack holds no available-food at all,
     * and a known container has some (otherwise STORE would wait for food that is not there).
     */
    private boolean needsFoodReplenish() {
        return autoEat.get() && !hasAvailableFood() && hasFoodSource();
    }

    private boolean hasAvailableFood() {
        Inventory inventory = mc.player.getInventory();
        for (int index = 0; index <= 35; index++) {
            if (isAvailableFood(inventory.getItem(index))) {
                return true;
            }
        }
        return isAvailableFood(inventory.getItem(Inventory.SLOT_OFFHAND));
    }

    private boolean isAvailableFood(ItemStack stack) {
        return !stack.isEmpty()
                && stack.get(DataComponents.FOOD) != null
                && availableFood.get().test(stack.getItem());
    }

    // a replenish source whose cached contents hold available-food
    private boolean hasFoodSource() {
        for (ContainerPosition pos : pathingSchedular.replenishSource()) {
            Container inventory = pathingSchedular.storageManager().getCachedInventory(pos);
            if (inventory != null && InventoryUtils.findItem(inventory, this::isAvailableFood, false) != null) {
                return true;
            }
        }
        return false;
    }

    private boolean isReplenishmentActive() {
        return autoStore.get() && currentStage() == Stage.STORE && replenishing && shouldReplenish();
    }

    /**
     * Takes from an open replenish container: usable shovels up to min-shovels, then, when the backpack has no
     * available-food, one stack of it (one quick move). False when this container has nothing that is still needed.
     */
    private boolean replenishShovelAction(AbstractContainerScreen<?> screen) {
        boolean needShovel = autoReplenishShovel.get() && countUsableShovels() < minShovels.get();
        boolean needFood = autoEat.get() && !hasAvailableFood();
        if (!needShovel && !needFood) {
            screen.onClose();
            return true;
        }
        Container topInventory = InventoryUtils.getTopInventory(screen);
        for (int i = 0; i < topInventory.getContainerSize(); i++) {
            ItemStack stack = topInventory.getItem(i);
            if (needShovel && isUsableShovel(stack) || needFood && isAvailableFood(stack)) {
                mc.gameMode.handleContainerInput(
                        screen.getMenu().containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
                return true;
            }
        }
        return false;
    }

    {
        pathingSchedular
                // Baritone may dig: it digs the player out of a pit (floating sand collapsing under them) or toward
                // a walled-in container
                .mine(true)
                // containers are looked for around the start, wherever the player is when the schedular (re)scans
                .storageOrigin(() -> anchor)
                // auto-store off: containers are not even scanned or opened
                .storageActive(() -> autoStore.get())
                .active(this::isPathingEnabled)
                .processGoal(() -> lastGoal)
                .discharge(this::shouldDischarge)
                // stored: the target items and the worn-out shovels (too little durability to be used)
                .dischargePlayerInventory(stack -> shouldDischargeStack(stack) || isWornShovel(stack))
                // Keep auto-replenishment inside its state so it cannot interrupt storing.
                .replenish(this::isReplenishmentActive)
                .replenishmentSourcePredicate(
                        (pos, inv) -> InventoryUtils.findItem(inv, this::isUsableShovel, false) != null
                                || InventoryUtils.findItem(inv, this::isAvailableFood, false) != null)
                .replenishAction(this::replenishShovelAction);
    }

    private boolean isAwayFromStorage() {
        if (anchor == null) {
            return false;
        }
        double dx = mc.player.getX() - (anchor.getX() + 0.5D);
        double dz = mc.player.getZ() - (anchor.getZ() + 0.5D);
        return dx * dx + dz * dz > 256.0D * 256.0D;
    }

    private boolean isPathingEnabled() {
        return enable.get() && anchor != null;
    }

    private enum Stage {
        // mining (and picking up drops as before)
        PICKUP,
        // separate-pickup: picking up only
        COLLECT,
        STORE,
        FULL_STORAGE_IDLE,
        EATING,
        PAUSING
    }
}
