package me.matl114.hacks.modules.survival;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import javax.annotation.Nullable;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.RecipeTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractTweaks.ItemStackSelector;
import me.matl114.hacks.modules.interact.InteractTweaks.UseContextSelector;
import me.matl114.hacks.modules.interact.InteractTweaks;
import me.matl114.hacks.modules.inv.AutoOpenScreen;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.utils.config.BoundedPrimitiveFlagMap;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.move.goal.GoalXZ;
import me.matl114.hacks.utils.recipes.NetworkRecipe;
import me.matl114.hacks.utils.recipes.WrapRecipe;
import me.matl114.hacks.utils.survival.MendingManager;
import me.matl114.hacks.utils.survival.ReplenishManager;
import me.matl114.hacks.utils.survival.replenish.InventoryOperationTask;
import me.matl114.hacks.utils.survival.replenish.OpenScreenTask;
import me.matl114.hacks.utils.survival.replenish.Task;
import me.matl114.hacks.utils.survival.replenish.TaskList;
import me.matl114.hacks.utils.survival.replenish.XpMendingTask;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hacks.utils.world.OreType;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTParsable;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.NBTType;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.algorithms.StateMachine;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.config.ValueAccessor;
import me.matl114.versioned.api.VItem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

public class InfMiner extends BaseModule {
    public static InfMiner INSTANCE;

    private final Minecraft mc = Minecraft.getInstance();
    private static final Phase[] PHASES = Phase.values();
    private static final int MIN_Y_ABOVE_BOTTOM = 4;
    /** Sub-chunks checked around the player while mining (x, y and z). */
    private static final int DANGER_CHECK_RADIUS = 2;
    /** An escape target must be safe this many sub-chunks around it (x/z): 2 sub-chunks more than the trigger. */
    private static final int ESCAPE_SAFE_RADIUS = DANGER_CHECK_RADIUS + 2;
    /** Sub-chunks searched along each axis direction for an escape target before the ring search. */
    private static final int ESCAPE_DIRECTION_SEARCH = 16;
    /** Longest Baritone pause per refresh while eating; it lifts by itself if EATING is somehow never left. */
    private static final int EAT_PAUSE_TICKS = 40;

    private final StateMachine machine = createMachine();
    /** Transition requested by an async callback; applied before the next step (setState throws mid-step). */
    private Phase queuedPhase;

    private boolean started;
    private EscapeSession escapeSession;
    private int lastDangerCheckTick;

    private static final class EscapeSession {
        private int targetSectionX;
        private int targetSectionZ;
        private int lastResubmitTick;
    }

    private TimerExecutor lastInvOperationWhileMining = new TimerExecutor();
    private List<Block> activeTargets = List.of();
    private MiningTargets miningTargets = new MiningTargets(Set.of());
    private Integer previousMinY;
    private MinerSupply supplyTask;
    private boolean supplyNeedsRestore;

    public InfMiner() {
        super("InfMiner");
        INSTANCE = this;
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "survival-mine-utils.inf-miner");
    public final FlagRef enable = flagBuilder(root.addEnable()).build();
    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final FlagRef log = flagBuilder(root.add("log"), true).build();

    public final ModulePath mining = root.add("mining-methods");

    public final NBTRef<InfMinerOreTypes> oreTypes = builder(mining.add("ore-types"), InfMinerOreTypes.class)
            .defaultValue(new InfMinerOreTypes())
            .build();
    public final NBTRef<EntrySet<Block>> extraMineTarge = builder(
                    mining.add("extra-mine-target"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.BLOCK, List.of()))
            .build();
    public final NBTRef<EntrySet<Item>> whiteListedBlock = builder(
                    mining.add("white-listed-block"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, List.of()))
            .build();
    public final NBTRef<EntrySet<Item>> specialDrops = builder(mining.add("special-drops"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, List.of()))
            .build();
    public final FlagRef silkTouch =
            flagBuilder(mining.add("silk-touch"), false).build();

    public final ModulePath mendingMining = root.add("mending-mining");

    public final FlagRef autoMending =
            flagBuilder(mendingMining.add("auto-mending"), true).build();
    public final DoubleRef mendingThreshold = doubleBuilder(mendingMining.add("mending-threshold"))
            .defaultValue(0.2)
            .validator(Configs.doubleRange(0, 1))
            .build();
    public final DoubleRef mendingExitThreshold = doubleBuilder(mendingMining.add("mending-exit-threshold"))
            .defaultValue(0.9)
            .validator(Configs.doubleRange(0, 1))
            .build();

    public final ModulePath foodLevel = root.add("food-level");

    public final FlagRef eating = flagBuilder(foodLevel.add("eating"), true).build();
    public final FlagRef eatingSupply =
            flagBuilder(foodLevel.add("eating-supply"), true).build();
    public final FlagRef autoEat = flagBuilder(foodLevel.add("auto-eat"), true).build();
    public final IntRef eatFoodLevel = intBuilder(foodLevel.add("eat-food-level"))
            .defaultValue(14)
            .validator(Configs.intRange(0, 19))
            .build();
    public final NBTRef<EntrySet<Item>> availableFood = builder(
                    foodLevel.add("available-food"), EntrySet.<Item>parameter())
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

    public final ModulePath danger = root.add("danger-escape");

    public final FlagRef dangerCheck =
            flagBuilder(danger.add("danger-check"), true).build();

    public final ModulePath replenish = root.add("replenish");

    public final FlagRef autoStore =
            flagBuilder(replenish.add("auto-store"), true).build();
    public final IntRef requiredEmptySlots = intBuilder(replenish.add("required-empty-slots"))
            .defaultValue(2)
            .validator(Configs.intRange(1, 36))
            .build();
    public final FlagRef xpMending =
            flagBuilder(replenish.add("xp-mending"), false).build();

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-block.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundPlayerActionPacket.class), this::onPlayerAction);
        registerListener(
                Listener.getPacketPostScheduleSendPoint().getChannel(ServerboundPlayerActionPacket.class),
                this::onPlayerActionPostScheduleSend);
        registerListener(Listener.getServerLeavePoint(), this::resetRuntime);
        registerListener(Listener.getPlayerRespawnPoint(), this::resetRuntime);
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        resetRuntime();
    }

    public Phase getPhase() {
        return PHASES[machine.getState()];
    }

    public boolean isEating() {
        return getPhase() == Phase.EATING;
    }

    public List<Block> getActiveTargets() {
        return List.copyOf(activeTargets);
    }

    /**
     * Phases are driven by a {@link StateMachine}: the updater checks hunger (MINING / MENDING may switch to EATING),
     * then the action of the current phase runs. An action that returns another phase without ending the step lets
     * that phase's action run in the same tick (EATING right after the hunger check, MINING right after PAUSED).
     */
    private StateMachine createMachine() {
        StateMachine.StateAction[] actions = new StateMachine.StateAction[PHASES.length];
        actions[Phase.NONE.ordinal()] = stateMachine -> tickNone(stateMachine).ordinal();
        actions[Phase.MINING.ordinal()] = stateMachine -> tickMine(stateMachine).ordinal();
        actions[Phase.MENDING.ordinal()] =
                stateMachine -> tickMending(stateMachine).ordinal();
        actions[Phase.EATING.ordinal()] =
                stateMachine -> tickEatingState(stateMachine).ordinal();
        actions[Phase.STORING.ordinal()] =
                stateMachine -> tickStoring(stateMachine).ordinal();
        actions[Phase.PAUSED.ordinal()] =
                stateMachine -> tickPaused(stateMachine).ordinal();
        actions[Phase.ESCAPE.ordinal()] =
                stateMachine -> tickEscapeState(stateMachine).ordinal();
        StateMachine created = new StateMachine(Phase.NONE.ordinal(), this::onTickStateUpdate, actions);
        created.registerListener(Phase.MENDING.ordinal(), entering -> {
            if (entering && log.get()) {
                logI18N("message.module.inf-miner.enter-mending");
            }
        });
        // Baritone is paused (not stopped) while eating; its mine process continues afterwards
        created.registerListener(Phase.EATING.ordinal(), entering -> {
            if (entering) {
                BaritoneHooks.getInstance().setPausing(EAT_PAUSE_TICKS);
            } else {
                BaritoneHooks.getInstance().resetPausing();
            }
        });
        created.registerListener(Phase.ESCAPE.ordinal(), entering -> {
            if (!entering) {
                BaritoneHooks.getInstance().setBaritoneCurrentGoal(null);
                escapeSession = null;
            }
        });
        return created;
    }

    private void onPreInput() {
        if (!enable.get()) {
            machine.setState(Phase.NONE.ordinal());
            return;
        }
        if (checkNull()) {
            return;
        }
        if (!started && !startRuntime()) {
            return;
        }
        machine.step();
    }

    private int onTickStateUpdate(StateMachine stateMachine, int state) {
        Phase phase = PHASES[state];
        if (supplyNeedsRestore && supplyTask != null && supplyTask.isRunning() && supplyTask.restoreProgress()) {
            supplyNeedsRestore = false;
            phase = Phase.STORING;
        }
        List<Block> baseTargets = getBaseTargets();
        updateMiningTargets(buildTargets(baseTargets, phase == Phase.MENDING));
        if (queuedPhase != null) {
            phase = queuedPhase;
            queuedPhase = null;
        }
        if ((phase == Phase.MINING || phase == Phase.MENDING) && mc.player.getBlockY() <= mc.level.getMinY() + 3) {
            phase = Phase.ESCAPE;
        }
        return phase.ordinal();
    }

    private boolean shouldEat() {
        return eating.get() && autoEat.get() && mc.player.getFoodData().getFoodLevel() < eatFoodLevel.get();
    }

    private Phase tickNone(StateMachine stateMachine) {
        if (enable.get()) {
            return Phase.MINING;
        }
        stateMachine.markForEndState();
        return Phase.NONE;
    }

    private Phase tickEatingState(StateMachine stateMachine) {
        stateMachine.markForEndState();
        BaritoneHooks.getInstance().setPausing(EAT_PAUSE_TICKS);
        return tickEating();
    }

    private Phase tickStoring(StateMachine stateMachine) {
        stateMachine.markForEndState();
        if (supplyTask != null) {
            supplyTask.tick();
        }
        return Phase.STORING;
    }

    private Phase tickEscapeState(StateMachine stateMachine) {
        stateMachine.markForEndState();
        if (escapeSession == null) {
            escapeSession = new EscapeSession();
            prepareEscape();
        }
        return tickEscape(Tasks.getTick());
    }

    private Phase tickPaused(StateMachine stateMachine) {
        BaritoneHooks.getInstance().stopMine();
        if ((!shouldEat() || MinerItems.hasAvailableFood(availableFood.get()))
                && !getBaseTargets().isEmpty()
                && hasMiningOrMendingPickaxe()) {
            // not ended: MINING runs in this tick
            return Phase.MINING;
        }
        stateMachine.markForEndState();
        return Phase.PAUSED;
    }

    private Phase tickMine(StateMachine stateMachine) {
        if (shouldEat()) {
            return Phase.EATING;
        }
        return tickMiningPhase(Phase.MINING, stateMachine);
    }

    private Phase tickMending(StateMachine stateMachine) {
        if (shouldEat()) {
            return Phase.EATING;
        }
        return tickMiningPhase(Phase.MENDING, stateMachine);
    }

    /** MINING and MENDING; switching between the two happens inside one tick. */
    private Phase tickMiningPhase(Phase phase, StateMachine stateMachine) {
        if (activeTargets.isEmpty()) {
            return pause("message.module.inf-miner.no-targets");
        }
        int tick = Tasks.getTick();
        // only while mining: never interrupts eating, storing or supply (other phases)
        if (dangerCheck.get() && tick - lastDangerCheckTick >= 20) {
            lastDangerCheckTick = tick;
            SectionPos section = SectionPos.of(mc.player.blockPosition());
            if (isDangerAround(section.x(), section.y(), section.z())) {
                return Phase.ESCAPE;
            }
        }

        List<Block> base = getBaseTargets();
        List<Block> mendingTargets = buildTargets(base, true);
        boolean canMine;
        if (phase == Phase.MENDING) {
            canMine = containsXpTarget(mendingTargets) && tickMendingPickaxe();
            if (!canMine) {
                return Phase.MINING;
            }
        } else {
            canMine = tickMiningPickaxe();
            if (!canMine && autoMending.get() && containsXpTarget(mendingTargets) && tickMendingPickaxe()) {
                return Phase.MENDING;
            }
        }
        updateMiningTargets(phase == Phase.MENDING ? mendingTargets : base);
        handleJunk(base, activeTargets);
        boolean noUsablePickaxe = !canMine;
        boolean repairSupply = phase == Phase.MINING && noUsablePickaxe && xpMending.get() && needsPickaxeRepair();
        boolean backpackFull = autoStore.get() && MinerItems.emptyBackpackSlots() < requiredEmptySlots.get();
        if (repairSupply || backpackFull) {
            startSupply(base, activeTargets);
            return Phase.STORING;
        }
        stateMachine.markForEndState();
        if (noUsablePickaxe) {
            return pause("message.module.inf-miner.paused-no-pickaxe");
        }
        if (!BaritoneHooks.getInstance().isMineProcessActive()) {
            BaritoneHooks.getInstance().startMine(activeTargets);
        }
        if (phase == Phase.MENDING) {
            craftQuartzIfNeeded(base, activeTargets);
        }
        return phase;
    }

    private boolean startRuntime() {
        BaritoneHooks hooks = BaritoneHooks.getInstance();
        if (!hooks.isBaritoneAPISupported()) {
            logI18N("message.module.inf-miner.no-baritone");
            enable.set(false);
            return false;
        }
        ValueAccessor<Integer> minYSetting = hooks.getSetting("minYLevelWhileMining");
        previousMinY = minYSetting.getValue();
        if (previousMinY < MIN_Y_ABOVE_BOTTOM) {
            minYSetting.setValue(MIN_Y_ABOVE_BOTTOM);
        }
        started = true;
        return true;
    }

    private void resetRuntime() {
        BaritoneHooks hooks = BaritoneHooks.getInstance();
        if (getPhase() == Phase.ESCAPE) {
            hooks.setBaritoneCurrentGoal(null);
        }
        hooks.stopMine();
        supplyNeedsRestore = supplyTask != null && supplyTask.isRunning();
        if (previousMinY != null) {
            hooks.<Integer>getSetting("minYLevelWhileMining").setValue(previousMinY);
        }
        previousMinY = null;
        machine.setState(Phase.NONE.ordinal());
        queuedPhase = null;
        started = false;
        escapeSession = null;
        lastDangerCheckTick = 0;
        lastInvOperationWhileMining = new TimerExecutor();
        activeTargets = List.of();
    }

    private Phase tickEating() {
        if (!eating.get() || !autoEat.get() || mc.player.getFoodData().getFoodLevel() >= 20) {
            return Phase.MINING;
        }
        if (mc.player.isUsingItem()) {
            return Phase.EATING;
        }
        IndexEntry<ItemStack> food = MinerItems.selectFood(availableFood.get());
        if (food == null) {
            if (mc.player.getFoodData().getFoodLevel() <= eatFoodLevel.get() && eatingSupply.get()) {
                startSupply(getBaseTargets(), activeTargets);
                return Phase.STORING;
            }
            return Phase.MINING;
        }
        InteractTweaks interactTweaks = InteractTweaks.INSTANCE;
        if (interactTweaks != null) {
            interactTweaks.requestHoldUseItem(
                    UseContextSelector.item(new ItemStackSelector(food.val().getItem(), null)), 40);
        }
        return Phase.EATING;
    }

    private Phase tickEscape(int tick) {
        if ((mc.player.getBlockX() >> 4) == escapeSession.targetSectionX
                && (mc.player.getBlockZ() >> 4) == escapeSession.targetSectionZ) {
            BaritoneHooks.getInstance().setBaritoneCurrentGoal(null);
            if (log.get()) {
                logI18N("message.module.inf-miner.escape-done");
            }
            return Phase.MINING;
        }
        if (!BaritoneHooks.getInstance().isBaritoneGoalPathingActive() && tick - escapeSession.lastResubmitTick >= 40) {
            submitEscapeGoal(tick);
        }
        return Phase.ESCAPE;
    }

    /** Danger trigger while mining: the player's sub-chunk and {@value #DANGER_CHECK_RADIUS} around it. */
    private boolean isDangerAround(int sectionX, int sectionY, int sectionZ) {
        return isDangerAround(sectionX, sectionY, sectionZ, DANGER_CHECK_RADIUS);
    }

    /**
     * Any sub-chunk within {@code horizontalRadius} (x/z) and {@value #DANGER_CHECK_RADIUS} (y) of the given one is deep
     * dark or unloaded, or a piglin brute / wither / warden is in that range.
     */
    private boolean isDangerAround(int sectionX, int sectionY, int sectionZ, int horizontalRadius) {
        if (mc.level == null) {
            return true;
        }
        int bottomY = mc.level.getMinY();
        int topY = mc.level.getMinY() + mc.level.getHeight();
        for (int x = sectionX - horizontalRadius; x <= sectionX + horizontalRadius; x++) {
            for (int y = sectionY - DANGER_CHECK_RADIUS; y <= sectionY + DANGER_CHECK_RADIUS; y++) {
                int sectionMinY = y << 4;
                int sectionMaxY = sectionMinY + 16;
                if (sectionMaxY <= bottomY || sectionMinY > topY) {
                    continue;
                }
                for (int z = sectionZ - horizontalRadius; z <= sectionZ + horizontalRadius; z++) {
                    if (!mc.level.getChunkSource().hasChunk(x, z)) {
                        return true;
                    }
                    BlockPos center = new BlockPos((x << 4) + 8, sectionMinY + 8, (z << 4) + 8);
                    if (mc.level.getBiome(center).is(Biomes.DEEP_DARK)) {
                        return true;
                    }
                }
            }
        }

        int minX = (sectionX - horizontalRadius) << 4;
        int minY = Math.max((sectionY - DANGER_CHECK_RADIUS) << 4, bottomY);
        int minZ = (sectionZ - horizontalRadius) << 4;
        int maxY = Math.min(((sectionY + DANGER_CHECK_RADIUS + 1) << 4), topY + 1);
        int width = (2 * horizontalRadius + 1) << 4;
        AABB box = new AABB(minX, minY, minZ, minX + width, maxY, minZ + width);
        return !mc.level
                .getEntities(
                        (Entity) null,
                        box,
                        entity -> entity.getType() == EntityTypes.PIGLIN_BRUTE
                                || entity.getType() == EntityTypes.WITHER
                                || entity.getType() == EntityTypes.WARDEN)
                .isEmpty();
    }

    /** Picks the escape target and submits the goal; the caller switches to ESCAPE. */
    private void prepareEscape() {
        BaritoneHooks hooks = BaritoneHooks.getInstance();
        hooks.stopMine();
        SectionPos current = SectionPos.of(mc.player.blockPosition());
        int sectionX = current.x();
        int sectionY = current.y();
        int sectionZ = current.z();

        if (mc.player.getBlockY() <= mc.level.getMinY() + 3) {
            escapeSession.targetSectionX = sectionX + 1;
            escapeSession.targetSectionZ = sectionZ;
            submitEscapeGoal(Tasks.getTick());
            if (log.get()) {
                logI18N("message.module.inf-miner.enter-escape");
            }
            return;
        }

        int bestDistance = Integer.MAX_VALUE;
        int bestX = sectionX;
        int bestZ = sectionZ;
        int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // A target must be safe over a wider range than the trigger check, so that arriving at its edge (escape ends on
        // entering the target sub-chunk) and mining one step back does not trigger the escape again.
        for (int[] direction : directions) {
            for (int distance = 1; distance <= ESCAPE_DIRECTION_SEARCH; distance++) {
                int candidateX = sectionX + direction[0] * distance;
                int candidateZ = sectionZ + direction[1] * distance;
                if (!isDangerAround(candidateX, sectionY, candidateZ, ESCAPE_SAFE_RADIUS)) {
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        bestX = candidateX;
                        bestZ = candidateZ;
                    }
                    break;
                }
            }
        }

        if (bestDistance == Integer.MAX_VALUE) {
            boolean foundSafeSection = false;
            for (int ring = 1; ring <= 16 && !foundSafeSection; ring++) {
                for (int dx = -ring; dx <= ring && !foundSafeSection; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                            continue;
                        }
                        bestX = sectionX + dx;
                        bestZ = sectionZ + dz;
                        if (!isDangerAround(bestX, sectionY, bestZ, ESCAPE_SAFE_RADIUS)) {
                            foundSafeSection = true;
                            break;
                        }
                    }
                }
            }
        }
        escapeSession.targetSectionX = bestX;
        escapeSession.targetSectionZ = bestZ;
        submitEscapeGoal(Tasks.getTick());
        if (log.get()) {
            logI18N("message.module.inf-miner.enter-escape");
        }
    }

    private void submitEscapeGoal(int tick) {
        BaritoneHooks.getInstance()
                .setBaritoneCurrentGoal(
                        new GoalXZ(escapeSession.targetSectionX * 16 + 8, escapeSession.targetSectionZ * 16 + 8));
        escapeSession.lastResubmitTick = tick;
    }

    private List<Block> getBaseTargets() {
        List<Block> matching = new ArrayList<>();
        if (mc.level == null) {
            return matching;
        }
        InfMinerOreTypes selected = oreTypes.get();
        if (selected == null) return matching;
        for (OreType type : OreType.values()) {
            if (selected.getState(type)) {
                for (Block block : type.blocks()) {
                    if (MinerItems.generatesIn(block, mc.level.dimension())) matching.add(block);
                }
            }
        }
        for (Block block : extraMineTarge.get().list()) {
            if (!matching.contains(block)) matching.add(block);
        }
        return matching;
    }

    private void updateMiningTargets(List<Block> targets) {
        miningTargets = MiningTargets.from(targets);
        if (!activeTargets.equals(targets)) {
            BaritoneHooks.getInstance().stopMine();
            activeTargets = targets;
        }
    }

    private List<Block> buildTargets(List<Block> base, boolean forMending) {
        List<Block> result = new ArrayList<>(base);
        if (!forMending || mc.level == null) {
            return result;
        }
        if (containsXpTarget(base)) {
            return result;
        }
        if (mc.level.dimension().equals(Level.NETHER)) {
            addTargetIfMissing(result, Blocks.NETHER_QUARTZ_ORE);
        } else if (mc.level.dimension().equals(Level.OVERWORLD)) {
            if (mc.player.getY() <= 32) {
                addTargetIfMissing(result, Blocks.DIAMOND_ORE);
                addTargetIfMissing(result, Blocks.DEEPSLATE_DIAMOND_ORE);
            }
        }
        return result;
    }

    private static void addTargetIfMissing(List<Block> blocks, Block block) {
        if (!blocks.contains(block)) {
            blocks.add(block);
        }
    }

    private record MiningTargets(Set<OreType> oreTypes) {
        private static MiningTargets from(List<Block> targets) {
            Set<OreType> types = new java.util.HashSet<>();
            for (Block block : targets) {
                OreType.forBlock(block).ifPresent(types::add);
            }
            return new MiningTargets(Set.copyOf(types));
        }

        public boolean isWhiteListed(Item item) {
            return oreTypes.stream().anyMatch(type -> type.relative(item));
        }
    }

    private static boolean containsXpTarget(List<Block> blocks) {
        return blocks.stream().anyMatch(MinerItems::dropsXp);
    }

    private Phase pause(String messageKey) {
        BaritoneHooks.getInstance().stopMine();
        if (log.get()) {
            logI18N(messageKey);
        }
        return Phase.PAUSED;
    }

    /** Starts the storing and supply task; its completion queues the next phase. */
    private void startSupply(List<Block> base, List<Block> active) {
        if (supplyTask != null) {
            supplyTask.cancel(new CancellationException("replaced by a new supply task"));
        }
        BaritoneHooks.getInstance().stopMine();
        if (log.get()) {
            logI18N("message.module.inf-miner.enter-storing");
        }
        List<Block> capturedActive = List.copyOf(active);
        List<Block> capturedBase = List.copyOf(base);
        MinerSupply currentTask = new MinerSupply(
                stack -> MinerItems.isStorable(this, stack, capturedActive, capturedBase),
                stack -> !MinerItems.isAlwaysStorableResource(this, stack)
                        && MinerItems.isDiscardableJunk(this, stack, capturedBase, capturedActive),
                requiredEmptySlots.get(),
                stack -> xpMending.get() && MinerItems.needsMending(stack),
                () -> xpMending.get() && needsPickaxeRepair(),
                () -> eating.get()
                        && autoEat.get()
                        && eatingSupply.get()
                        && !MinerItems.hasAvailableFood(availableFood.get()),
                stack -> MinerItems.isAvailableFood(stack, availableFood.get()));
        supplyTask = currentTask;
        supplyNeedsRestore = false;
        currentTask
                .start()
                .whenComplete((ignored, error) -> mc.execute(() -> {
                    if (supplyTask != currentTask) {
                        return;
                    }
                    Throwable failure = error;
                    while (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null) {
                        failure = failure.getCause();
                    }
                    if (failure instanceof CancellationException) {
                        return;
                    }
                    supplyTask = null;
                    supplyNeedsRestore = false;
                    if (!enable.get() || !started || getPhase() != Phase.STORING) {
                        return;
                    }
                    if (currentTask.isXpSupplyNeeded() && !currentTask.hadExperienceBottles()) {
                        queuedPhase = pause("message.module.inf-miner.paused-no-xp");
                        return;
                    }
                    if (currentTask.isSupplyAttempted()) {
                        if (eating.get() && autoEat.get() && eatingSupply.get()) {
                            boolean hasFood = MinerItems.hasAvailableFood(availableFood.get());
                            if (!hasFood || currentTask.isFoodSupplyFailed()) {
                                if (log.get()) {
                                    logI18N("message.module.inf-miner.no-food");
                                }
                            }
                            if (!hasFood && shouldEat()) {
                                queuedPhase = Phase.PAUSED;
                                return;
                            }
                        }
                    }
                    boolean hasRoom = MinerItems.emptyBackpackSlots() >= requiredEmptySlots.get();
                    MinerSupply.Result result = failure instanceof ReplenishManager.ReplenishFailedException
                            ? MinerSupply.Result.FAILED
                            : currentTask.getResult();
                    if (result == MinerSupply.Result.STORED || (result == MinerSupply.Result.FAILED && hasRoom)) {
                        queuedPhase = hasMiningOrMendingPickaxe()
                                ? Phase.MINING
                                : pause("message.module.inf-miner.paused-no-pickaxe");
                    } else {
                        queuedPhase = pause("message.module.inf-miner.paused-full");
                    }
                }));
    }

    /** No pickaxe is healthy enough for normal mining, and some pickaxe has Mending. */
    private boolean needsPickaxeRepair() {
        return !MinerItems.hasHealthyPickaxe(mendingThreshold.get())
                && InventoryUtils.findPlayerItem(
                                stack -> MinerItems.isPickaxe(stack) && MinerItems.isMending(stack),
                                41,
                                false,
                                false,
                                false,
                                false)
                        != null;
    }

    private boolean hasMiningOrMendingPickaxe() {
        if (MinerItems.hasHealthyPickaxe(mendingThreshold.get())) return true;
        if (!autoMending.get()) return false;
        IndexEntry<ItemStack> candidate = MinerItems.selectMendingMiningPickaxe();
        return candidate != null
                && MinerItems.selectRepairTarget(candidate, mendingThreshold.get(), mendingExitThreshold.get()) != null
                && containsXpTarget(buildTargets(getBaseTargets(), true));
    }

    private boolean tickMiningPickaxe() {
        IndexEntry<ItemStack> pick = MinerItems.selectNormalPickaxe(silkTouch.get(), mendingThreshold.get());
        if (pick == null) return false;
        if (pick.index() != 0) {
            ItemStack current = mc.player.getInventory().getItem(0);
            if (!MinerItems.isPickaxe(current)
                    || !MinerItems.isHealthy(current, mendingThreshold.get())
                    || MinerItems.isSilk(current) != MinerItems.isSilk(pick.val())
                    || Double.compare(
                                    MineExtra.scoreTool(Blocks.OBSIDIAN.defaultBlockState(), current, false),
                                    MineExtra.scoreTool(Blocks.OBSIDIAN.defaultBlockState(), pick.val(), false))
                            != 0) {
                InvExtra.INSTANCE.swapInventoryToHand(pick.index(), 0);
            }
        }
        ItemStack held = mc.player.getMainHandItem();
        if (MinerItems.isPickaxe(held)
                && MinerItems.isSilk(held) != silkTouch.get()
                && InventoryUtils.getSelectedSlot() != 0) {
            InvExtra.INSTANCE.swapItemToHand(0, false);
        }
        return true;
    }

    private boolean tickMendingPickaxe() {
        IndexEntry<ItemStack> miningCandidate = currentMendingMiningPickaxe();
        if (miningCandidate == null
                || MinerItems.selectRepairTarget(miningCandidate, mendingThreshold.get(), mendingExitThreshold.get())
                        == null) {
            return false;
        }
        if (!silkTouch.get()) {
            holdNonSilkRepairPickaxe();
            ItemStack inSlotZero = mc.player.getInventory().getItem(0);
            if (!MinerItems.isPickaxe(inSlotZero)
                    || !MinerItems.isUsable(inSlotZero)
                    || MinerItems.isSilk(inSlotZero)) {
                if (miningCandidate.index() != 0) {
                    InvExtra.INSTANCE.swapInventoryToHand(miningCandidate.index(), 0);
                }
            }
            return true;
        }
        ItemStack miningStack = miningCandidate.val();
        int miningIndex = miningCandidate.index();
        ItemStack inRepairSlot = mc.player.getInventory().getItem(1);
        if (!MinerItems.isPickaxe(inRepairSlot)
                || !MinerItems.isMending(inRepairSlot)
                || !MinerItems.isSilk(inRepairSlot)
                || MinerItems.remainingRatio(inRepairSlot) >= mendingExitThreshold.get()) {
            IndexEntry<ItemStack> target = MinerItems.selectRepairTarget(
                    miningCandidate, mendingThreshold.get(), mendingExitThreshold.get(), true);
            if (target != null && target.val() != miningStack) {
                if (target.index() != 1) {
                    InvExtra.INSTANCE.swapInventoryToHand(target.index(), 1);
                    if (miningIndex == 1) miningIndex = target.index();
                }
            }
        }
        if (miningIndex != 0) {
            InvExtra.INSTANCE.swapInventoryToHand(miningIndex, 0);
        }
        return true;
    }

    private @Nullable IndexEntry<ItemStack> currentMendingMiningPickaxe() {
        ItemStack inSlotZero = mc.player.getInventory().getItem(0);
        if (MinerItems.isPickaxe(inSlotZero)
                && MinerItems.isUsable(inSlotZero)
                && MinerItems.isMending(inSlotZero)
                && !MinerItems.isSilk(inSlotZero)) {
            return new IndexEntry<>(0, inSlotZero);
        }
        return MinerItems.selectMendingMiningPickaxe();
    }

    private void onPlayerAction(Event<ServerboundPlayerActionPacket> event) {
        if (!enable.get() || !started || event.isCancelled() || mc.player == null) {
            return;
        }
        ServerboundPlayerActionPacket packet = event.context();
        Phase phase = getPhase();
        if (phase == Phase.STORING && packet.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            holdSilkForContainer(packet.getPos());
            return;
        }
        if (phase != Phase.MENDING) {
            return;
        }
        if (packet.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                || packet.getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            if (silkTouch.get()
                    && MinerItems.isPickaxe(mc.player.getMainHandItem())
                    && MinerItems.isSilk(mc.player.getMainHandItem())
                    && InventoryUtils.getSelectedSlot() != 0) {
                InvExtra.INSTANCE.swapItemToHand(0, false);
            }
        }
    }

    private void onPlayerActionPostScheduleSend(Event<ServerboundPlayerActionPacket> event) {
        if (event.context().getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK
                && mc.player != null
                && MinerItems.isPickaxe(mc.player.getMainHandItem())
                && !MinerItems.isSilk(mc.player.getMainHandItem())) {
            restoreRepairTarget();
        }
    }

    /** Container blocks (ender chest, shulker box, crafting table) are broken with the best usable silk-touch tool. */
    private void holdSilkForContainer(BlockPos pos) {
        if (mc.level == null || pos == null) {
            return;
        }
        Block block = mc.level.getBlockState(pos).getBlock();
        if (!(block instanceof BaseEntityBlock) && block != Blocks.CRAFTING_TABLE) {
            return;
        }
        var state = mc.level.getBlockState(pos);
        Inventory inventory = mc.player.getInventory();
        IndexEntry<ItemStack> best = null;
        double bestSpeed = Double.NEGATIVE_INFINITY;
        int bestRemaining = -1;
        for (int slot = 0; slot <= 36; slot++) {
            int index = slot == 36 ? Inventory.SLOT_OFFHAND : slot;
            ItemStack stack = inventory.getItem(index);
            if (!MinerItems.isSilk(stack) || !MinerItems.isUsable(stack)) continue;
            double speed = MineExtra.scoreTool(state, stack, false);
            int remaining = MinerItems.remaining(stack);
            if (best == null || speed > bestSpeed || (speed == bestSpeed && remaining > bestRemaining)) {
                best = new IndexEntry<>(index, stack);
                bestSpeed = speed;
                bestRemaining = remaining;
            }
        }
        if (best != null && mc.player.getMainHandItem() != best.val()) {
            InvExtra.INSTANCE.swapItemToHand(best.index(), false);
        }
    }

    private void restoreRepairTarget() {
        if (!enable.get()
                || !started
                || getPhase() != Phase.MENDING
                || mc.player == null
                || !MinerItems.isPickaxe(mc.player.getMainHandItem())) {
            return;
        }
        if (!silkTouch.get()) {
            return;
        }
        ItemStack miningStack = mc.player.getInventory().getItem(0);
        int slot = MinerItems.isPickaxe(miningStack) && MinerItems.remainingRatio(miningStack) < mendingThreshold.get()
                ? 0
                : isSilkRepairTarget(mc.player.getInventory().getItem(1)) ? 1 : 0;
        if (InventoryUtils.getSelectedSlot() != slot) {
            InvExtra.INSTANCE.swapItemToHand(slot, false);
        }
    }

    private boolean isSilkRepairTarget(ItemStack stack) {
        return MinerItems.isPickaxe(stack)
                && MinerItems.isMending(stack)
                && MinerItems.isSilk(stack)
                && MinerItems.remainingRatio(stack) < mendingExitThreshold.get();
    }

    private void holdNonSilkRepairPickaxe() {
        boolean holdingPickaxe = MinerItems.isPickaxe(mc.player.getMainHandItem());
        ItemStack inSlotZero = mc.player.getInventory().getItem(0);
        if (isNonSilkRepairPickaxe(inSlotZero)) {
            if (holdingPickaxe && InventoryUtils.getSelectedSlot() != 0) {
                InvExtra.INSTANCE.swapItemToHand(0, false);
            }
            return;
        }
        IndexEntry<ItemStack> other = InventoryUtils.findBestPlayerInventory(
                entry -> entry.index() != 0 && isNonSilkRepairPickaxe(entry.val())
                        ? -MinerItems.remainingRatio(entry.val())
                        : null,
                41,
                false,
                false);
        if (other != null) {
            InvExtra.INSTANCE.swapInventoryToHand(other.index(), 0);
            if (holdingPickaxe && InventoryUtils.getSelectedSlot() != 0) {
                InvExtra.INSTANCE.swapItemToHand(0, false);
            }
        }
    }

    private boolean isNonSilkRepairPickaxe(ItemStack stack) {
        return MinerItems.isPickaxe(stack)
                && MinerItems.isMending(stack)
                && !MinerItems.isSilk(stack)
                && MinerItems.isUsable(stack)
                && MinerItems.remainingRatio(stack) < mendingExitThreshold.get();
    }

    private void handleJunk(List<Block> base, List<Block> active) {
        if (mc.player == null || InvTasks.getCurrentHandler() != mc.player.inventoryMenu) {
            return;
        }
        AbstractContainerMenu handler = mc.player.inventoryMenu;
        List<Block> capturedActive = List.copyOf(active);
        int index = findJunkToThrow(base, capturedActive);
        if (index >= 0) {
            ItemStack expectedStack = mc.player.getInventory().getItem(index);
            int throwIndex = index;
            InvTasks.getClickExecutor().execute(() -> {
                if (!enable.get()
                        || !started
                        || mc.player == null
                        || InvTasks.getCurrentHandler() != handler
                        || mc.player.getInventory().getItem(throwIndex) != expectedStack
                        || expectedStack.isEmpty()
                        || !MinerItems.isDiscardableJunk(this, expectedStack, base, capturedActive)) {
                    return false;
                }
                if (!lastInvOperationWhileMining.canRun(5)) return false;
                MovTasks.getMovExtra().sendPacketsForInventoryAction();
                lastInvOperationWhileMining.mark();
                mc.gameMode.handleContainerInput(
                        handler.containerId,
                        InvTasks.getScreenSlotByInventoryIndex(throwIndex),
                        1,
                        ContainerInput.THROW,
                        mc.player);
                return true;
            });
        }
    }

    private int findJunkToThrow(List<Block> base, List<Block> active) {
        List<IndexEntry<ItemStack>> junkStacks = new ArrayList<>();
        Inventory inventory = mc.player.getInventory();
        for (int index = 0; index <= 35; index++) {
            ItemStack stack = inventory.getItem(index);
            if (!stack.isEmpty() && MinerItems.isDiscardableJunk(this, stack, base, active)) {
                junkStacks.add(new IndexEntry<>(index, stack));
            }
        }
        return junkStacks.stream()
                .min(Comparator.comparingInt(
                                (IndexEntry<ItemStack> entry) -> entry.val().getCount())
                        .thenComparingInt(entry -> junkPriority(entry.val())))
                .map(IndexEntry::index)
                .orElse(-1);
    }

    private static int junkPriority(ItemStack stack) {
        if (stack.is(Items.QUARTZ_BLOCK)) return 0;
        if (!(stack.getItem() instanceof BlockItem blockItem)) {
            return 1;
        }
        String path = BuiltInRegistries.BLOCK.getKey(blockItem.getBlock()).getPath();
        return path.contains("stone")
                        || path.contains("deepslate")
                        || path.contains("netherrack")
                        || path.contains("tuff")
                ? 0
                : 1;
    }

    /** Called only from MENDING (the phase may switch to MENDING in this tick, before the machine commits it). */
    private void craftQuartzIfNeeded(List<Block> base, List<Block> active) {
        if (!active.contains(Blocks.NETHER_QUARTZ_ORE)
                || base.contains(Blocks.NETHER_QUARTZ_ORE)
                || base.contains(Blocks.QUARTZ_BLOCK)
                || InventoryUtils.computePlayerInventory(
                                stack -> stack.is(Items.QUARTZ) ? 1.0 : null,
                                InventoryUtils.getPlayerBackpackSize(),
                                false)
                        < 2
                || MinerItems.countInBackpack(Items.QUARTZ) < 4
                || mc.player == null
                || InvTasks.getCurrentHandler() != mc.player.inventoryMenu) {
            return;
        }
        AbstractContainerMenu handler = mc.player.inventoryMenu;
        InvTasks.getClickExecutor().execute(() -> {
            if (!enable.get()
                    || !started
                    || InvTasks.getCurrentHandler() != handler
                    || InventoryUtils.computePlayerInventory(
                                    stack -> stack.is(Items.QUARTZ) ? 1.0 : null,
                                    InventoryUtils.getPlayerBackpackSize(),
                                    false)
                            < 2
                    || MinerItems.countInBackpack(Items.QUARTZ) < 4) {
                return false;
            }
            WrapRecipe recipe = findCompressRecipe(Items.QUARTZ, Items.QUARTZ_BLOCK);
            if (recipe == null) return false;
            if (!lastInvOperationWhileMining.canRun(5)) return false;
            MovTasks.getMovExtra().sendPacketsForInventoryAction();
            lastInvOperationWhileMining.mark();
            recipe.place(mc.player.inventoryMenu, true);
            MovTasks.getMovExtra().sendPacketsForInventoryAction();
            mc.gameMode.handleContainerInput(handler.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
            return true;
        });
    }

    public enum Phase {
        NONE,
        MINING,
        MENDING,
        EATING,
        STORING,
        PAUSED,
        ESCAPE
    }

    @Nullable
    private static WrapRecipe findCompressRecipe(Item inputItem, Item outputItem) {
        for (WrapRecipe recipe : RecipeTasks.getAllRecipe().values()) {
            if (recipe.getResultItem() == null || !recipe.getResultItem().is(outputItem)) continue;
            if (recipe instanceof NetworkRecipe networkRecipe) {
                ItemStack workType = networkRecipe.workType();
                if (workType != null && !workType.is(Items.CRAFTING_TABLE)) continue;
            }
            List<Ingredient> ingredients = recipe.getIngredients().stream()
                    .filter(ingredient -> !ingredient.isEmpty())
                    .toList();
            if (ingredients.size() != 4 && ingredients.size() != 9) continue;
            ItemStack input = new ItemStack(inputItem);
            if (ingredients.stream().anyMatch(ingredient -> !ingredient.test(input))) continue;
            return recipe;
        }
        return null;
    }

    public static class InfMinerOreTypes extends BoundedPrimitiveFlagMap<OreType>
            implements NBTParsable<InfMinerOreTypes> {
        public static final NBTType<InfMinerOreTypes> TYPE =
                createEnumMap("infmineroretypes", OreType.class, InfMinerOreTypes::new);

        public InfMinerOreTypes(List<OreType> keys, Map<OreType, Boolean> map, NBTType<Boolean> type) {
            super(keys, map, type);
        }

        public InfMinerOreTypes() {
            super(OreType.class);
            toMap().put(OreType.DIAMOND, true);
            toMap().put(OreType.NETHERITE, true);
        }

        @Override
        public NBTType<InfMinerOreTypes> type() {
            return TYPE.cast();
        }
    }

    /**
     * Runs InfMiner supply in order: frees a backpack slot with junk, crafts compressible items, stores storable
     * items, records whether enough room remains, optionally supplies XP for mending, optionally supplies food, then
     * lets ReplenishManager clean up every block placed by its tasks.
     */
    public static final class MinerSupply extends ReplenishManager {
        private static final Minecraft mc = Minecraft.getInstance();
        private static final int THROW_INTERVAL_TICKS = 10;
        /** One recipe-book placement with craftAll fills the grid for at most this many crafts. */
        private static final int CRAFTS_PER_PLACEMENT = 64;

        public enum Result {
            STORED,
            STILL_FULL,
            FAILED
        }

        private final Predicate<ItemStack> storable;
        private final Predicate<ItemStack> junk;
        private final int requiredEmptySlots;
        private final Predicate<ItemStack> needsMending;
        private final BooleanSupplier needsRepair;
        private final BooleanSupplier needsFood;
        private final Predicate<ItemStack> availableFood;
        private boolean supplyAttempted;
        private boolean foodSupplyFailed;
        private boolean xpSupplyNeeded;
        private XpMendingTask xpTask;
        private boolean roomAfterStoring;
        private Set<OreType> compressibleTypes = Set.of();
        private Result result = Result.STILL_FULL;

        public MinerSupply(
                Predicate<ItemStack> storable,
                Predicate<ItemStack> junk,
                int requiredEmptySlots,
                Predicate<ItemStack> needsMending,
                BooleanSupplier needsRepair,
                BooleanSupplier needsFood,
                Predicate<ItemStack> availableFood) {
            this.storable = Objects.requireNonNull(storable, "storable");
            this.junk = Objects.requireNonNull(junk, "junk");
            this.requiredEmptySlots = requiredEmptySlots;
            this.needsMending = Objects.requireNonNull(needsMending, "needsMending");
            this.needsRepair = Objects.requireNonNull(needsRepair, "needsRepair");
            this.needsFood = Objects.requireNonNull(needsFood, "needsFood");
            this.availableFood = Objects.requireNonNull(availableFood, "availableFood");
        }

        @Override
        protected void onStart() {
            supplyAttempted = false;
            foodSupplyFailed = false;
            xpSupplyNeeded = false;
            xpTask = null;
            roomAfterStoring = false;
            compressibleTypes = Set.of();
            result = Result.STILL_FULL;
            setTaskSequence(List.of(
                    freeSlotTask(),
                    ReplenishManager.when(this::hasAllowedInputAndCraftingTable, this::craftTask),
                    ReplenishManager.storeItem(storable),
                    ReplenishManager.customize(() -> {
                        roomAfterStoring = MinerItems.emptyBackpackSlots() >= requiredEmptySlots;
                        supplyAttempted = roomAfterStoring;
                        return true;
                    }),
                    ReplenishManager.when(() -> roomAfterStoring && needsXpSupply(), this::xpTask),
                    ReplenishManager.when(() -> roomAfterStoring && needsFood.getAsBoolean(), this::foodTask)));
        }

        @Override
        protected void onFinish(boolean failed, @Nullable Throwable cancelReason) {
            result = failed
                    ? Result.FAILED
                    : MinerItems.emptyBackpackSlots() >= requiredEmptySlots ? Result.STORED : Result.STILL_FULL;
        }

        public boolean isSupplyAttempted() {
            return supplyAttempted;
        }

        public boolean isFoodSupplyFailed() {
            return foodSupplyFailed;
        }

        public boolean isXpSupplyNeeded() {
            return xpSupplyNeeded;
        }

        public boolean hadExperienceBottles() {
            return xpTask != null && xpTask.hadExperienceBottles();
        }

        private Task xpTask() {
            xpSupplyNeeded = true;
            xpTask = new XpMendingTask(needsMending);
            return xpTask;
        }

        public Result getResult() {
            return result;
        }

        private Task freeSlotTask() {
            return new Task() {
                private int ticks;
                private int lastThrowTick = -THROW_INTERVAL_TICKS;

                @Override
                public boolean onTick(ReplenishManager manager) {
                    if (MinerItems.emptyBackpackSlots() > 0) {
                        return true;
                    }
                    int index = findJunkIndex();
                    if (index < 0) {
                        return true;
                    }
                    int tick = ticks++;
                    if (tick - lastThrowTick < THROW_INTERVAL_TICKS) {
                        return false;
                    }
                    lastThrowTick = tick;
                    ItemStack expected = mc.player.getInventory().getItem(index);
                    InvTasks.getClickExecutor().execute(() -> {
                        if (mc.player == null
                                || mc.gameMode == null
                                || InvTasks.getCurrentHandler() != mc.player.inventoryMenu
                                || mc.player.getInventory().getItem(index) != expected
                                || expected.isEmpty()
                                || !junk.test(expected)) {
                            return false;
                        }
                        mc.gameMode.handleContainerInput(
                                mc.player.inventoryMenu.containerId,
                                InvTasks.getScreenSlotByInventoryIndex(index),
                                1,
                                ContainerInput.THROW,
                                mc.player);
                        return true;
                    });
                    return false;
                }
            };
        }

        private int findJunkIndex() {
            for (int preferred = 1; preferred >= 0; preferred--) {
                for (int index = 0; index < 36; index++) {
                    ItemStack stack = mc.player.getInventory().getItem(index);
                    if (!stack.isEmpty() && junk.test(stack) && (preferred == 1) == isPreferredJunk(stack)) {
                        return index;
                    }
                }
            }
            return -1;
        }

        private static boolean isPreferredJunk(ItemStack stack) {
            return stack.is(Items.STONE)
                    || stack.is(Items.COBBLESTONE)
                    || stack.is(Items.DEEPSLATE)
                    || stack.is(Items.COBBLED_DEEPSLATE)
                    || stack.is(Items.NETHERRACK);
        }

        private boolean hasAllowedInputAndCraftingTable() {
            if (!hasAllowedInput()) {
                return false;
            }
            var manager = AutoOpenScreen.INSTANCE == null ? null : AutoOpenScreen.INSTANCE.getCraftingTableManager();
            return manager != null && (manager.searchBlocks().findAny().isPresent() || manager.hasPlaceItem(null));
        }

        private boolean hasAllowedInput() {
            compressibleTypes = MinerItems.compressibleTypes();
            return !compressibleTypes.isEmpty();
        }

        /** XP supply runs when no pickaxe is usable and a Mending pickaxe can be repaired. */
        private boolean needsXpSupply() {
            return needsRepair.getAsBoolean() && MendingManager.calculateXPCount(needsMending) > 0;
        }

        /** Opens (or places) a crafting table and submits every craft of this supply in one operation. */
        private Task craftTask() {
            OpenScreenTask open = OpenScreenTask.placeOrOpen(
                    () -> AutoOpenScreen.INSTANCE == null ? null : AutoOpenScreen.INSTANCE.getCraftingTableManager());
            return TaskList.of(
                    open,
                    new InventoryOperationTask(open::getHandler, this::queueCrafts),
                    ReplenishManager.closeScreenTask());
        }

        /**
         * Pre-computes the crafts from the backpack in recipe order, carrying outputs into later recipes
         * (nuggets -> ingots -> blocks), and submits ceil(crafts / 64) clicks per recipe: each click places the recipe
         * with craftAll and shift-clicks the output slot.
         */
        private void queueCrafts(AbstractContainerMenu handler, InventoryOperationTask operation) {
            if (!(handler instanceof CraftingMenu craftingHandler)) {
                return;
            }
            Map<Item, Integer> counts = new HashMap<>();
            Map<Item, Integer> occupiedSlots = new HashMap<>();
            for (OreType type : compressibleTypes) {
                if (type.nugget().isPresent() && type.ingot().isPresent()) {
                    queueCompression(
                            type.nugget().get(), type.ingot().get(), counts, occupiedSlots, craftingHandler, operation);
                }
                if (type != OreType.NETHERITE
                        && type.ingot().isPresent()
                        && type.compressBlock().isPresent()) {
                    queueCompression(
                            type.ingot().get(),
                            type.compressBlock().get().asItem(),
                            counts,
                            occupiedSlots,
                            craftingHandler,
                            operation);
                }
                if (type.raw().isPresent() && type.compressRawBlock().isPresent()) {
                    queueCompression(
                            type.raw().get(),
                            type.compressRawBlock().get().asItem(),
                            counts,
                            occupiedSlots,
                            craftingHandler,
                            operation);
                }
            }
        }

        private void queueCompression(
                Item inputItem,
                Item outputItem,
                Map<Item, Integer> counts,
                Map<Item, Integer> occupiedSlots,
                CraftingMenu craftingHandler,
                InventoryOperationTask operation) {
            int input = counts.computeIfAbsent(inputItem, MinerItems::countInBackpack);
            int crafts = input / 9;
            if (crafts <= 0 || occupiedSlots.computeIfAbsent(inputItem, MinerItems::occupiedBackpackSlots) < 2) return;
            WrapRecipe recipe = findCompressRecipe(inputItem, outputItem);
            if (recipe == null) return;
            counts.put(inputItem, input - crafts * 9);
            int outputCount = counts.computeIfAbsent(outputItem, MinerItems::countInBackpack) + crafts;
            counts.put(outputItem, outputCount);
            int outputStackSize = new ItemStack(outputItem).getMaxStackSize();
            occupiedSlots.put(
                    outputItem,
                    Math.max(
                            occupiedSlots.computeIfAbsent(outputItem, MinerItems::occupiedBackpackSlots),
                            (outputCount + outputStackSize - 1) / outputStackSize));
            int placements = (crafts + CRAFTS_PER_PLACEMENT - 1) / CRAFTS_PER_PLACEMENT;
            for (int i = 0; i < placements; i++) {
                operation.submit(() -> {
                    recipe.place(craftingHandler, true);
                    mc.gameMode.handleContainerInput(craftingHandler.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
                    return true;
                });
            }
        }

        /** One FindItemTask for any available food (not the best one); food supply fails when still none after it. */
        private Task foodTask() {
            if (MinerItems.emptyBackpackSlots() <= 1) {
                foodSupplyFailed = true;
                return manager -> true;
            }
            return TaskList.of(ReplenishManager.findItem(availableFood, () -> 1), manager -> {
                if (needsFood.getAsBoolean()) {
                    foodSupplyFailed = true;
                }
                return true;
            });
        }
    }

    public static final class MinerItems {
        private static final Set<Block> XP_ORES = createXpOres();

        private static boolean isStorable(InfMiner miner, ItemStack stack, List<Block> active, List<Block> base) {
            if (stack.isEmpty() || (stack.getCount() < stack.getMaxStackSize() && !isCompressedResult(stack))) {
                return false;
            }
            return isAlwaysStorableResource(miner, stack)
                    || (!miner.whiteListedBlock.get().test(stack.getItem())
                            && !isPickaxe(stack)
                            && stack.get(DataComponents.FOOD) == null
                            && !isUtilityBlock(stack)
                            && !stack.is(Items.EXPERIENCE_BOTTLE)
                            && !stack.is(Items.TOTEM_OF_UNDYING)
                            && !isDiscardableJunk(miner, stack, base, active));
        }

        private static boolean isCompressedResult(ItemStack stack) {
            Item item = stack.getItem();
            for (OreType type : OreType.values()) {
                if (type.compressBlock().map(block -> block.asItem() == item).orElse(false)
                        || type.compressRawBlock()
                                .map(block -> block.asItem() == item)
                                .orElse(false)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isAlwaysStorableResource(InfMiner miner, ItemStack stack) {
            return !stack.isEmpty()
                    && (OreType.forItem(stack.getItem()).isPresent()
                            || miner.specialDrops.get().test(stack.getItem()));
        }

        /** A damaged Mending pickaxe: the tools XP bottles repair. */
        private static boolean needsMending(ItemStack stack) {
            return isPickaxe(stack) && isMending(stack) && stack.isDamaged();
        }

        /**
         * Junk is an item that has no important components, is not a mining product, is not a block entity and is not
         * whitelisted.
         */
        private static boolean isDiscardableJunk(
                InfMiner miner, ItemStack stack, List<Block> base, List<Block> active) {
            if (stack.isEmpty()) return false;
            // whitelist
            if (miner.whiteListedBlock.get().test(stack.getItem())
                    || miner.specialDrops.get().test(stack.getItem())) return false;
            if (hasImportantComponents(stack)) return false;
            // block entities and the blocks the supply task needs
            if (isUtilityBlock(stack)) return false;
            // mining products
            if (OreType.DIAMOND.relative(stack.getItem()) || OreType.NETHERITE.relative(stack.getItem())) return false;
            if (isDropOf(stack, base)) return false;
            if (miner.miningTargets.isWhiteListed(stack.getItem())) return false;
            // products of ores that are not being mined are junk
            if (OreType.forItem(stack.getItem()).isPresent()) return true;
            // BlockItem is a subclass of Item, but other Item subclasses may behave specially, so they are kept.
            return stack.getItem() instanceof BlockItem || stack.getItem().getClass() == Item.class;
        }

        /**
         * Components that make an item worth keeping when they are present with a non-default value: effects (totem,
         * potion, food), equipment and tool behaviour, enchantments, stored contents, and custom data such as a name,
         * lore or plugin data (Slimefun items).
         */
        private static final Set<DataComponentType<?>> IMPORTANT_COMPONENTS = Set.of(
                DataComponents.DEATH_PROTECTION,
                DataComponents.POTION_CONTENTS,
                DataComponents.SUSPICIOUS_STEW_EFFECTS,
                DataComponents.FOOD,
                DataComponents.CONSUMABLE,
                DataComponents.USE_COOLDOWN,
                DataComponents.TOOL,
                DataComponents.WEAPON,
                DataComponents.BLOCKS_ATTACKS,
                DataComponents.MAX_DAMAGE,
                DataComponents.EQUIPPABLE,
                DataComponents.ATTRIBUTE_MODIFIERS,
                DataComponents.ENCHANTMENTS,
                DataComponents.STORED_ENCHANTMENTS,
                DataComponents.CONTAINER,
                DataComponents.BUNDLE_CONTENTS,
                DataComponents.ENTITY_DATA,
                DataComponents.FIREWORKS,
                DataComponents.JUKEBOX_PLAYABLE,
                DataComponents.LODESTONE_TRACKER,
                DataComponents.CUSTOM_NAME,
                DataComponents.LORE,
                DataComponents.CUSTOM_DATA);

        /** Whether the stack cannot stack (max stack size 1) or carries an important component, see above. */
        private static boolean hasImportantComponents(ItemStack stack) {
            if (stack.getMaxStackSize() == 1) return true;
            DataComponentMap components = stack.getComponents();
            for (DataComponentType<?> type : IMPORTANT_COMPONENTS) {
                Object value = components.get(type);
                if (value != null && !Objects.equals(value, DataComponents.COMMON_ITEM_COMPONENTS.get(type))) {
                    return true;
                }
            }
            return false;
        }

        private static Set<Block> createXpOres() {
            Set<Block> blocks = new java.util.HashSet<>();
            for (OreType type : OreType.values()) {
                for (Block block : type.blocks()) {
                    if (type.dropsXp(block)) blocks.add(block);
                }
            }
            return Set.copyOf(blocks);
        }

        public static final Set<Block> OVERWORLD_ORES = Set.of(
                Blocks.COAL_ORE,
                Blocks.DEEPSLATE_COAL_ORE,
                Blocks.DIAMOND_ORE,
                Blocks.DEEPSLATE_DIAMOND_ORE,
                Blocks.EMERALD_ORE,
                Blocks.DEEPSLATE_EMERALD_ORE,
                Blocks.LAPIS_ORE,
                Blocks.DEEPSLATE_LAPIS_ORE,
                Blocks.REDSTONE_ORE,
                Blocks.DEEPSLATE_REDSTONE_ORE,
                Blocks.IRON_ORE,
                Blocks.DEEPSLATE_IRON_ORE,
                Blocks.GOLD_ORE,
                Blocks.DEEPSLATE_GOLD_ORE,
                Blocks.COPPER_ORE,
                Blocks.DEEPSLATE_COPPER_ORE);

        public static final Set<Block> NETHER_ORES =
                Set.of(Blocks.NETHER_QUARTZ_ORE, Blocks.NETHER_GOLD_ORE, Blocks.ANCIENT_DEBRIS);

        public static Set<OreType> compressibleTypes() {
            Set<OreType> types = EnumSet.noneOf(OreType.class);
            for (OreType type : OreType.values()) {
                if (type.nugget().isPresent()
                        && type.ingot().isPresent()
                        && canCompress(type.nugget().get(), type.ingot().get())) {
                    types.add(type);
                }
                if (type != OreType.NETHERITE
                        && type.ingot().isPresent()
                        && type.compressBlock().isPresent()
                        && canCompress(
                                type.ingot().get(), type.compressBlock().get().asItem())) {
                    types.add(type);
                }
                if (type.raw().isPresent()
                        && type.compressRawBlock().isPresent()
                        && canCompress(
                                type.raw().get(), type.compressRawBlock().get().asItem())) {
                    types.add(type);
                }
            }
            return types;
        }

        private static boolean canCompress(Item input, Item output) {
            return countInBackpack(input) >= 9
                    && occupiedBackpackSlots(input) >= 2
                    && findCompressRecipe(input, output) != null;
        }

        private MinerItems() {}

        public static @Nullable IndexEntry<ItemStack> selectFood(Predicate<Item> availableFood) {
            Player player = Minecraft.getInstance().player;
            return InventoryUtils.findBestPlayerItem(
                    stack -> {
                        if (!isAvailableFood(stack, availableFood)) return null;
                        FoodProperties food = stack.get(DataComponents.FOOD);
                        return food != null && player.canEat(food.canAlwaysEat())
                                ? (double) food.saturation() * food.nutrition()
                                : null;
                    },
                    GhostHandMode.INV_SWAP.getSearchSize(false),
                    false,
                    false);
        }

        public static boolean isAvailableFood(ItemStack stack, Predicate<Item> availableFood) {
            return !stack.isEmpty()
                    && stack.get(DataComponents.FOOD) != null
                    && availableFood.test(stack.getItem());
        }

        public static boolean hasAvailableFood(Predicate<Item> availableFood) {
            return InventoryUtils.findPlayerItem(stack -> isAvailableFood(stack, availableFood), false, false) != null;
        }

        public static boolean isPickaxe(ItemStack stack) {
            return stack != null && !stack.isEmpty() && stack.is(ItemTags.PICKAXES);
        }

        public static int remaining(ItemStack stack) {
            if (stack == null) {
                return 0;
            }
            return stack.isDamageableItem() ? stack.getMaxDamage() - stack.getDamageValue() : Integer.MAX_VALUE;
        }

        public static double remainingRatio(ItemStack stack) {
            if (stack == null) {
                return 0.0;
            }
            if (!stack.isDamageableItem()) {
                return 1.0;
            }
            return remaining(stack) / (double) stack.getMaxDamage();
        }

        public static boolean isSilk(ItemStack stack) {
            return stack != null
                    && !stack.isEmpty()
                    && ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(stack), Enchantments.SILK_TOUCH) > 0;
        }

        public static boolean isMending(ItemStack stack) {
            return stack != null
                    && !stack.isEmpty()
                    && ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(stack), Enchantments.MENDING) > 0;
        }

        public static boolean isUsable(ItemStack stack) {
            return stack != null && !stack.isEmpty() && MineExtra.hasEnoughDurability(stack);
        }

        public static boolean isHealthy(ItemStack stack, double healthyRatio) {
            return isUsable(stack) && remainingRatio(stack) >= healthyRatio;
        }

        public static boolean hasHealthyPickaxe(double healthyRatio) {
            return InventoryUtils.findPlayerItem(
                            stack -> isPickaxe(stack) && isHealthy(stack, healthyRatio), 41, false, false, false, false)
                    != null;
        }

        public static boolean hasUsablePickaxe() {
            return InventoryUtils.findPlayerItem(
                            stack -> isPickaxe(stack) && isUsable(stack), 41, false, false, false, false)
                    != null;
        }

        public static @Nullable IndexEntry<ItemStack> selectNormalPickaxe(boolean preferSilk, double healthyRatio) {
            IndexEntry<ItemStack> selected = bestNormalPickaxe(healthyRatio, preferSilk);
            if (selected == null) {
                selected = bestNormalPickaxe(healthyRatio, null);
            }
            return selected;
        }

        private static @Nullable IndexEntry<ItemStack> bestNormalPickaxe(double healthyRatio, @Nullable Boolean silk) {
            ToDoubleFunction<ItemStack> speed =
                    stack -> MineExtra.scoreTool(Blocks.OBSIDIAN.defaultBlockState(), stack, false);
            IndexEntry<ItemStack> fastest = InventoryUtils.findBestPlayerItem(
                    stack -> isSearchablePickaxe(stack, healthyRatio, silk) ? speed.applyAsDouble(stack) : null,
                    41,
                    false,
                    false);
            if (fastest == null) return null;
            double bestSpeed = speed.applyAsDouble(fastest.val());
            return InventoryUtils.findBestPlayerItem(
                    stack -> isSearchablePickaxe(stack, healthyRatio, silk)
                                    && Double.compare(speed.applyAsDouble(stack), bestSpeed) == 0
                            ? (double) remaining(stack)
                            : null,
                    41,
                    false,
                    false);
        }

        private static boolean isSearchablePickaxe(ItemStack stack, double healthyRatio, @Nullable Boolean silk) {
            return isPickaxe(stack) && isHealthy(stack, healthyRatio) && (silk == null || isSilk(stack) == silk);
        }

        public static @Nullable IndexEntry<ItemStack> selectMendingMiningPickaxe() {
            return InventoryUtils.findBestPlayerItem(
                    stack -> isPickaxe(stack) && isUsable(stack) && isMending(stack) && !isSilk(stack)
                            ? (double) remaining(stack)
                            : null,
                    41,
                    false,
                    false);
        }

        public static @Nullable IndexEntry<ItemStack> selectRepairTarget(
                IndexEntry<ItemStack> miningPick, double healthyRatio, double exitRatio) {
            return selectRepairTarget(miningPick, healthyRatio, exitRatio, false);
        }

        public static @Nullable IndexEntry<ItemStack> selectRepairTarget(
                IndexEntry<ItemStack> miningPick, double healthyRatio, double exitRatio, boolean requireSilk) {
            Predicate<ItemStack> candidate = stack -> isPickaxe(stack)
                    && isMending(stack)
                    && (!requireSilk || isSilk(stack))
                    && remainingRatio(stack) < exitRatio;
            if (miningPick != null) {
                IndexEntry<ItemStack> current = InventoryUtils.findPlayerInventory(
                        entry -> entry.index() == miningPick.index()
                                && candidate.test(entry.val())
                                && remainingRatio(entry.val()) < healthyRatio,
                        41,
                        false,
                        false,
                        false,
                        false);
                if (current != null) return current;
            }
            IndexEntry<ItemStack> lowest = InventoryUtils.findBestPlayerItem(
                    stack -> candidate.test(stack) ? -remainingRatio(stack) : null, 41, false, false);
            if (lowest == null || isSilk(lowest.val())) return lowest;
            IndexEntry<ItemStack> silkAtSameRatio = InventoryUtils.findPlayerItem(
                    stack -> candidate.test(stack)
                            && isSilk(stack)
                            && Double.compare(remainingRatio(stack), remainingRatio(lowest.val())) == 0,
                    41,
                    false,
                    false,
                    false,
                    false);
            return silkAtSameRatio != null ? silkAtSameRatio : lowest;
        }

        public static boolean dropsXp(Block block) {
            return XP_ORES.contains(block);
        }

        public static boolean generatesIn(Block block, ResourceKey<Level> dimension) {
            if (block == null || dimension == null) {
                return false;
            }
            if (Level.OVERWORLD.equals(dimension)) {
                return OVERWORLD_ORES.contains(block);
            }
            if (Level.NETHER.equals(dimension)) {
                return NETHER_ORES.contains(block);
            }
            return false;
        }

        public static boolean isDropOf(ItemStack stack, Collection<Block> blocks) {
            if (stack == null || stack.isEmpty() || blocks == null || blocks.isEmpty()) {
                return false;
            }
            Item item = stack.getItem();
            for (Block block : blocks) {
                // Only ore blocks have expected drops; extra mine targets' item forms are not kept implicitly.
                if (block != null
                        && OreType.forBlock(block)
                                .map(type -> block.asItem() == item
                                        || type.potentialDrops().contains(item))
                                .orElse(false)) {
                    return true;
                }
            }
            return false;
        }

        public static int countInBackpack(Item item) {
            return item == null
                    ? 0
                    : (int) InventoryUtils.computePlayerInventory(
                            stack -> stack.is(item) ? (double) stack.getCount() : null,
                            InventoryUtils.getPlayerBackpackSize(),
                            false);
        }

        public static int occupiedBackpackSlots(Item item) {
            return item == null
                    ? 0
                    : (int) InventoryUtils.computePlayerInventory(
                            stack -> stack.is(item) ? 1.0 : null, InventoryUtils.getPlayerBackpackSize(), false);
        }

        public static boolean isUtilityBlock(ItemStack stack) {
            if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
                return false;
            }
            Block block = blockItem.getBlock();
            return block == Blocks.ENDER_CHEST || block == Blocks.CRAFTING_TABLE || block instanceof BaseEntityBlock;
        }

        public static int emptyBackpackSlots() {
            return (int) InventoryUtils.computePlayerInventory(
                    stack -> stack.isEmpty() ? 1.0 : null, InventoryUtils.getPlayerBackpackSize(), true);
        }
    }
}
