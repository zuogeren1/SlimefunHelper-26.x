package me.matl114.hacks.modules.survival;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import me.matl114.accessors.interfaces.MetadataHolder;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.combat.CombatExtra;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.utils.config.EntityTypeEntrySet;
import me.matl114.hacks.utils.config.EntityTypeRegex;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.interact.EntityInteractionTracker;
import me.matl114.hacks.utils.move.AdjustmentSchedular;
import me.matl114.hacks.utils.move.PathingSchedular;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.FarmingUtils;
import me.matl114.utils.InventoryUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.utils.MathUtils;
import me.matl114.utils.algorithms.StateMachine;
import me.matl114.utils.algorithms.TspApprox;
import me.matl114.utils.annotations.NeedTest;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

@NeedTest
public class AutoBreed extends BaseModule {
    private static final double FAR_FROM_ANCHOR = 256.0D;
    private static final int ROUND_REFRESH_TICKS = 20;
    private static final int SUPPLY_RETRY_TICKS = 600;
    private static final int OUT_OF_REACH_WAIT_TICKS = 200;
    /** Time between two feedings of an adult that showed no hearts, as its breeding cooldown may be about to end. */
    private static final int FEED_RETRY_TICKS = 200;
    /** Feedings without hearts after which automation leaves an adult alone until the next cycle. */
    private static final int MAX_FEED_ATTEMPTS = 4;
    /** A target is given up for this cycle when the player gets no further towards it for this long. */
    private static final int STALL_TICKS = 200;

    private static final double STALL_DISTANCE = 1.0D;
    private static final double MAX_WALL_APPROACH = 0.49D;
    private static final double WALL_APPROACH_MARGIN = 0.01D;
    /** Wall-clock time of the last adult feeding the server confirmed with hearts, stored on the client entity. */
    private static final String FEED_TIME_KEY = "slimefunhelper:auto-breed/last-feed-time";
    /** Wall-clock time of the last feeding sent to an adult; unconfirmed while the feed time is older. */
    private static final String FEED_ATTEMPT_KEY = "slimefunhelper:auto-breed/last-feed-attempt";
    /** Feedings sent to an adult in the current cycle. */
    private static final String FEED_ATTEMPT_COUNT_KEY = "slimefunhelper:auto-breed/feed-attempt-count";

    private static final String BABY_BREED_COUNT_KEY = "slimefunhelper:auto_breed/baby_breed_count";

    public AutoBreed() {
        super("AutoBreed");
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "survival-interact-utils.auto-breed");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final NBTRef<EntityTypeEntrySet> entityWhitelist = builder(
                    root.add("entity-whitelist"), EntityTypeEntrySet.class)
            .defaultValue(new EntityTypeEntrySet(new Regex("^(turtle)$")))
            .build();

    /** Manual mode only: automation always feeds adults. */
    public final FlagRef enableBreed = flagBuilder(root.add("enable-breed")).build();

    public final FlagRef enableFeedBaby =
            flagBuilder(root.add("enable-feed-baby")).build();

    public final IntRef babyFeedLimit = intBuilder(root.add("baby-feed-limit"))
            .defaultValue(3)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    /** Minimum time between adult feedings, in ticks of 50 ms. */
    public final IntRef feedInterval = intBuilder(root.add("feed-interval"))
            .defaultValue(6000)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef render = flagBuilder(root.add("render")).build();

    public final NBTRef<WrapColor> renderColor = builder(root.add("render-color"), WrapColor.class)
            .defaultValue(new WrapColor(ChatFormatting.GREEN))
            .build();

    public final NBTRef<WrapColor> renderPenColor = builder(root.add("render-pen-color"), WrapColor.class)
            .defaultValue(new WrapColor(ChatFormatting.YELLOW))
            .build();

    public final ModulePath automation = root.add("automation");

    public final FlagRef automationEnable =
            flagBuilder(automation.addEnable()).defaultValue(false).build();

    public final KeyBindRef autoHotkey = toggleHotkey(
                    automation.addHotkey(), new MultiKeyBind(), automation.addEnable())
            .build();

    public final FlagRef automationFeedBaby =
            flagBuilder(automation.add("feed-baby")).defaultValue(false).build();

    public final IntRef searchRadius = intBuilder(automation.add("search-radius"))
            .defaultValue(32)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef penOnly =
            flagBuilder(automation.add("pen-only")).defaultValue(true).build();

    public final FlagRef feedFromWall =
            flagBuilder(automation.add("feed-from-wall")).defaultValue(true).build();

    public final IntRef penMaxSize = intBuilder(automation.add("pen-max-size"))
            .defaultValue(1024)
            .validator(Configs.INT_POSITIVE)
            .build();

    private final EntityInteractionTracker tracker = new EntityInteractionTracker();
    private final PathingSchedular pathingSchedular = new PathingSchedular();
    private final AdjustmentSchedular adjustmentSchedular = new AdjustmentSchedular();
    private final RenderCollector<Entity> entityRenderCollector =
            RenderCollectors.createEntityBoxCollector(true, false, false);
    private final RenderCollector<AABB> penRenderCollector = RenderCollectors.createBoxCollector(true, false, false);

    /** Center of both the animal search and the storage scan, retained across disconnects. */
    private BlockPos anchor;

    private List<RoundTarget> roundTargets;
    /** Food for all eligible candidates from the last scan, retained while waiting for supply. */
    private Set<Item> neededFood = Set.of();
    // What the animals of the last planned round eat, one entry per different set of foods.
    private List<FoodDemand> demands = List.of();
    // The demands the inventory did not cover when the round was planned; only these are restocked.
    private List<FoodDemand> restock = List.of();
    // The last STORE could not cover restock: feed what is possible before asking for supply again.
    private boolean supplyExhausted;
    private boolean noFoodWarned;
    // Due animals were left out of the last planned round because no wall was close enough to them.
    private boolean outOfReach;
    private boolean awaitingReach;
    // Start of the current cycle: automation feeds each adult once per cycle, then the whole group rests together.
    private long cycleStart;
    // The foods the remembered containers were classified for; other foods need a new scan.
    private Set<Item> scannedFood = Set.of();
    // Whether the current STORE scans the containers instead of using the remembered ones.
    private boolean freshScan;

    private boolean missingFood;
    private boolean waitingSupply;
    private boolean farWarned;
    private BlockPos lastGoalPoint;

    @Nullable
    private Vec3 lastApproach;

    private IPathGoal lastRoundGoal;
    // The animal lastRoundGoal was planned for.
    private Animal lastGoalAnimal;
    // Footholds Baritone could not reach and animals given up on, both until the next cycle.
    private final Set<Long> unreachableStands = new HashSet<>();
    private final Set<UUID> unreachableAnimals = new HashSet<>();
    private Animal stallAnimal;
    private Vec3 stallPos;

    private final TimerExecutor stallTimer = new TimerExecutor();
    private final TimerExecutor pauseTimer = new TimerExecutor();
    private final TimerExecutor supplyRetryTimer = new TimerExecutor();
    private final TimerExecutor refreshTimer = new TimerExecutor();
    private final TimerExecutor reachTimer = new TimerExecutor();
    private final StateMachine machine = createStateMachine();

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-all.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(Listener.getServerLeavePoint(), this::clearRunState);
        registerListener(Listener.getPostTick(), this::updateRenderCollector);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundEntityEventPacket.class), this::onEntityStatus);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        automationEnable.addUpdateListener(on -> {
            if (!on) {
                if (enable.get()) {
                    clearState();
                } else {
                    resetAll();
                }
            }
        });
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        if (!automationEnable.get()) {
            resetAll();
        }
    }

    private void resetAll() {
        clearState();
        if (mc.level != null) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof Animal && entity instanceof MetadataHolder holder) {
                    holder.getMetadata().put(this, FEED_TIME_KEY, null);
                    holder.getMetadata().put(this, FEED_ATTEMPT_KEY, null);
                    holder.getMetadata().put(this, FEED_ATTEMPT_COUNT_KEY, null);
                }
            }
        }
    }

    private void clearState() {
        anchor = null;
        clearRunState();
    }

    private void clearRunState() {
        pathingSchedular.disable();
        waitingSupply = false;
        farWarned = false;
        neededFood = Set.of();
        demands = List.of();
        restock = List.of();
        supplyExhausted = false;
        noFoodWarned = false;
        awaitingReach = false;
        startCycle();
        scannedFood = Set.of();
        freshScan = false;
        resetRound();
        machine.setState(Stage.PAUSE.ordinal());
        pauseTimer.mark();
        entityRenderCollector.clear();
        penRenderCollector.clear();
    }

    /** Every adult is due once more, and what could not be reached is tried again. */
    private void startCycle() {
        cycleStart = System.currentTimeMillis();
        unreachableStands.clear();
        unreachableAnimals.clear();
    }

    private void onPreInputEvent(Event<Void> event) {
        if (checkNull()) {
            return;
        }
        if (!automationEnable.get()) {
            if (anchor != null) {
                clearState();
            }
            if (enable.get()) {
                tickManualFeeding();
            }
            return;
        }
        if (anchor != null || startAutomation()) {
            machine.step();
        }
    }

    private boolean startAutomation() {
        if (!BaritoneHooks.getInstance().isBaritoneAPISupported()) {
            logI18N("message.module.auto-breed.no-baritone");
            automationEnable.set(false);
            return false;
        }
        anchor = mc.player.blockPosition();
        startCycle();
        pauseTimer.mark();
        return true;
    }

    private void tickManualFeeding() {
        if (tracker.isWaitingResponse()) {
            return;
        }
        double range = CombatExtra.INSTANCE.getMaxedServerAttackRange();
        mc.level
                .getEntitiesOfClass(
                        Animal.class, mc.player.getBoundingBox().inflate(range), this::isFeedTarget)
                .stream()
                .filter(animal -> isInRange(animal) && findBreedItem(animal) != null)
                .min(Comparator.comparingDouble(animal -> animal.distanceToSqr(mc.player)))
                .ifPresent(this::tryFeed);
    }

    private boolean isFeedTarget(Animal animal) {
        if (!EntityUtils.isEntityValid(animal)
                || !entityWhitelist.get().test(animal.getType())
                || !FarmingUtils.isBreedable(animal)) {
            return false;
        }
        if (animal.isBaby()) {
            FlagRef feedBaby = automationEnable.get() ? automationFeedBaby : enableFeedBaby;
            return feedBaby.get() && getBabyBreedCount(animal) < babyFeedLimit.get();
        }
        if (isAwaitingRetry(animal) || automationEnable.get() && isGivenUp(animal)) {
            return false;
        }
        Long lastFeed = getFeedTime(animal);
        if (automationEnable.get() && lastFeed != null && lastFeed >= cycleStart) {
            // fed in this cycle: due again only after the rest, even if its own interval ends earlier
            return false;
        }
        return (automationEnable.get() || enableBreed.get())
                && !animal.isInLove()
                && (lastFeed == null || System.currentTimeMillis() - lastFeed >= feedInterval.get() * 50L);
    }

    private boolean isInRange(Animal animal) {
        return TargetSelector.INSTANCE.isWithinAttackRange(mc.player.position(), animal);
    }

    /** Both modes share the interaction gate and the same ghost-hand feeding sequence. */
    private boolean tryFeed(Animal animal) {
        if (Interact.INSTANCE == null || tracker.isWaitingResponse() || !isInRange(animal)) {
            return false;
        }
        IndexEntry<ItemStack> breedItem = findBreedItem(animal);
        if (breedItem == null) {
            return false;
        }
        Runnable restore = InvExtra.INSTANCE.swapItemToHotbarCache(breedItem.index());
        if (restore == null) {
            return false;
        }
        boolean completed = Interact.INSTANCE.interactEntity(animal);
        tracker.postInteract(animal);
        Interact.INSTANCE.finishEntityGhostHand(completed, restore);
        if (animal.isBaby()) {
            incrementBabyBreedCount(animal);
        } else {
            // the feed time is set once the server answers with hearts
            recordFeedAttempt(animal);
        }
        stallTimer.mark();
        return true;
    }

    private void recordFeedAttempt(Animal animal) {
        if (animal instanceof MetadataHolder holder) {
            Long lastAttempt = holder.getMetadata().get(this, FEED_ATTEMPT_KEY);
            Integer count = holder.getMetadata().get(this, FEED_ATTEMPT_COUNT_KEY);
            boolean sameCycle = lastAttempt != null && lastAttempt >= cycleStart;
            holder.getMetadata().put(this, FEED_ATTEMPT_KEY, System.currentTimeMillis());
            holder.getMetadata().put(this, FEED_ATTEMPT_COUNT_KEY, sameCycle && count != null ? count + 1 : 1);
        }
    }

    /** Hearts confirm a feeding. The same status follows when animals mate, but then nothing is unconfirmed. */
    private void onEntityStatus(Event<ClientboundEntityEventPacket> event) {
        if (checkNull()
                || event.context().getEventId() != EntityEvent.IN_LOVE_HEARTS
                || !(event.context().getEntity(mc.level) instanceof Animal animal)) {
            return;
        }
        if (unconfirmedAttempt(animal) != null && animal instanceof MetadataHolder holder) {
            holder.getMetadata().put(this, FEED_TIME_KEY, System.currentTimeMillis());
        }
    }

    /** The time of the last feeding if it brought no hearts yet, else null. */
    @Nullable
    private Long unconfirmedAttempt(Animal animal) {
        if (!(animal instanceof MetadataHolder holder)) {
            return null;
        }
        Long lastAttempt = holder.getMetadata().get(this, FEED_ATTEMPT_KEY);
        Long lastFeed = getFeedTime(animal);
        return lastAttempt != null && (lastFeed == null || lastFeed < lastAttempt) ? lastAttempt : null;
    }

    private boolean isAwaitingRetry(Animal animal) {
        Long attempt = unconfirmedAttempt(animal);
        return attempt != null && System.currentTimeMillis() - attempt < FEED_RETRY_TICKS * 50L;
    }

    /** Fed as often as allowed in this cycle without any hearts. */
    private boolean isGivenUp(Animal animal) {
        Long attempt = unconfirmedAttempt(animal);
        if (attempt == null || attempt < cycleStart || !(animal instanceof MetadataHolder holder)) {
            return false;
        }
        Integer count = holder.getMetadata().get(this, FEED_ATTEMPT_COUNT_KEY);
        return count != null && count >= MAX_FEED_ATTEMPTS;
    }

    private int getBabyBreedCount(Animal animal) {
        if (!(animal instanceof MetadataHolder holder)) {
            return 0;
        }
        Integer count = holder.getMetadata().get(this, BABY_BREED_COUNT_KEY);
        return count == null ? 0 : count;
    }

    private void incrementBabyBreedCount(Animal animal) {
        if (animal instanceof MetadataHolder holder) {
            holder.getMetadata().put(this, BABY_BREED_COUNT_KEY, getBabyBreedCount(animal) + 1);
        }
    }

    private IndexEntry<ItemStack> findBreedItem(Animal animal) {
        Set<ItemStack> breedItems = FarmingUtils.getBreedItems(animal);
        return InventoryUtils.findPlayerItem(
                stack -> breedItems.stream().anyMatch(item -> stack.is(item.getItem())), false, false);
    }

    public String getStageName() {
        return automationEnable.get() && anchor != null && !checkNull()
                ? currentStage().name()
                : "OFF";
    }

    @Nullable
    public Long getFeedTime(Entity entity) {
        return entity instanceof MetadataHolder holder ? holder.getMetadata().get(this, FEED_TIME_KEY) : null;
    }

    public int getRoundSize() {
        return roundTargets == null ? 0 : roundTargets.size();
    }

    @Nullable
    public BlockPos getAnchor() {
        return anchor;
    }

    private StateMachine createStateMachine() {
        StateMachine machine = new StateMachine(
                Stage.PAUSE.ordinal(),
                this::onTickStateUpdate,
                state -> pauseAction(state).ordinal(),
                state -> pathAction(state).ordinal(),
                state -> goStoreAction(state).ordinal(),
                state -> storeAction(state).ordinal(),
                state -> waitRefreshAction(state).ordinal());
        machine.registerListener(Stage.PAUSE.ordinal(), entering -> {
            if (entering) {
                stopPathing();
                resetRound();
                pauseTimer.mark();
                if (waitingSupply) {
                    supplyRetryTimer.mark();
                }
            }
        });
        machine.registerListener(Stage.WAIT_REFRESH.ordinal(), entering -> {
            if (entering) {
                stopPathing();
                resetRound();
                refreshTimer.mark();
            }
        });
        return machine;
    }

    private int onTickStateUpdate(StateMachine machine, int state) {
        if (state != Stage.PAUSE.ordinal() && isAwayFromAnchor()) {
            // far away the containers are forgotten and scanned again on return
            pathingSchedular.disable();
            scannedFood = Set.of();
            return Stage.PAUSE.ordinal();
        }
        return state;
    }

    /** Stops Baritone but keeps the known containers, so the next STORE needs no rescan. */
    private void stopPathing() {
        pathingSchedular.engine().sumitGoal(null);
        PathingSchedular.ensureEnd(pathingSchedular);
    }

    /** Forgets the known containers: the next storage tick scans and opens every container again. */
    private void rescanStorage() {
        pathingSchedular.reset();
        scannedFood = neededFood;
        freshScan = true;
    }

    private Stage currentStage() {
        return Stage.values()[machine.getState()];
    }

    private boolean isAwayFromAnchor() {
        double dx = mc.player.getX() - (anchor.getX() + 0.5D);
        double dz = mc.player.getZ() - (anchor.getZ() + 0.5D);
        return dx * dx + dz * dz > FAR_FROM_ANCHOR * FAR_FROM_ANCHOR;
    }

    private void resetRound() {
        roundTargets = null;
        missingFood = false;
        lastGoalPoint = null;
        lastApproach = null;
        lastRoundGoal = null;
        lastGoalAnimal = null;
        stallAnimal = null;
        stallPos = null;
    }

    private Stage pauseAction(StateMachine machine) {
        machine.markForEndState();
        if (isAwayFromAnchor()) {
            if (!farWarned) {
                logI18N("message.module.auto-breed.far-from-anchor");
                farWarned = true;
            }
            return Stage.PAUSE;
        }
        farWarned = false;
        if (tracker.isWaitingResponse()) {
            return Stage.PAUSE;
        }
        if (waitingSupply) {
            if (supplyRetryTimer.run(SUPPLY_RETRY_TICKS)) {
                if (refreshTimer.run(feedInterval.get())) {
                    // the animals whose food is there are not held up by the missing one
                    startCycle();
                }
                rescanStorage();
                return Stage.STORE;
            }
            return Stage.PAUSE;
        }
        return pauseTimer.run(ROUND_REFRESH_TICKS) ? Stage.PATH : Stage.PAUSE;
    }

    private Stage pathAction(StateMachine machine) {
        machine.markForEndState();
        if (roundTargets == null) {
            buildRound();
            if (!restock.isEmpty() && !supplyExhausted) {
                return Stage.GO_STORE;
            }
            if (roundTargets.isEmpty()) {
                if (missingFood) {
                    return waitForSupply();
                }
                return shouldAwaitReach() || shouldAwaitRetry() ? Stage.PAUSE : Stage.WAIT_REFRESH;
            }
            awaitingReach = false;
        }
        tickPathing();
        if (tracker.isWaitingResponse()) {
            return Stage.PATH;
        }
        RoundTarget next = nextTarget();
        if (next == null) {
            // planned again after PAUSE: rests when every animal is fed, otherwise asks for supply
            return Stage.PAUSE;
        }
        if (findBreedItem(next.animal()) == null) {
            resetRound();
            return Stage.PATH;
        }
        if (giveUpUnreachable(next)) {
            return Stage.PATH;
        }
        for (RoundTarget target : roundTargets) {
            Animal animal = target.animal();
            if (isFeedTarget(animal)
                    && isInRange(animal)
                    && (target.pen() == null || !feedFromWall.get() || wallStandPoint(animal, target.pen()) != null)
                    && tryFeed(animal)) {
                break;
            }
        }
        return Stage.PATH;
    }

    /**
     * Animals wander, so one in the middle of a pen may come within reach: check again for a while before the group
     * rests. Limited, as animals that stay far from every wall are ignored.
     */
    private boolean shouldAwaitReach() {
        if (!outOfReach) {
            return false;
        }
        if (!awaitingReach) {
            awaitingReach = true;
            reachTimer.mark();
        }
        return !reachTimer.canRun(OUT_OF_REACH_WAIT_TICKS);
    }

    /** An adult that showed no hearts is fed again shortly: the group rests only after that. */
    private boolean shouldAwaitRetry() {
        return !mc.level
                .getEntitiesOfClass(
                        Animal.class,
                        searchBox(),
                        animal -> !animal.isBaby() && isAwaitingRetry(animal) && !isGivenUp(animal))
                .isEmpty();
    }

    /**
     * Keeps a target the player cannot get to from holding up the round. An unreachable foothold is ruled out so that
     * another wall is tried; an animal without a wall, or one the player gets no closer to, is ruled out itself.
     */
    private boolean giveUpUnreachable(RoundTarget target) {
        Animal animal = target.animal();
        Vec3 playerPos = mc.player.position();
        if (isInRange(animal)
                || stallAnimal != animal
                || stallPos == null
                || playerPos.distanceToSqr(stallPos) > STALL_DISTANCE * STALL_DISTANCE) {
            stallAnimal = animal;
            stallPos = playerPos;
            stallTimer.mark();
        }
        if (isInRange(animal)) {
            return false;
        }
        if (lastGoalAnimal == animal && lastRoundGoal != null && pathingSchedular.isGoalUnreachable(lastRoundGoal)) {
            if (target.pen() != null && feedFromWall.get()) {
                ruleOutStand(lastGoalPoint);
                stallTimer.mark();
            } else {
                unreachableAnimals.add(animal.getUUID());
            }
            return true;
        }
        if (stallTimer.canRun(STALL_TICKS)) {
            unreachableAnimals.add(animal.getUUID());
            return true;
        }
        return false;
    }

    /** A foothold inside another pen rules out that whole pen, unless the player walks there anyway. */
    private void ruleOutStand(BlockPos stand) {
        unreachableStands.add(stand.asLong());
        AnimalPen area = floodPen(stand);
        if (area != null && !area.contains(anchor) && !area.contains(mc.player.blockPosition())) {
            unreachableStands.addAll(area.cells());
        }
    }

    /** Every animal left lacks its food: fetch what is still known at the anchor, else wait and retry. */
    private Stage waitForSupply() {
        if (!pathingSchedular.replenishSource().isEmpty() && canTakeFood()) {
            return Stage.GO_STORE;
        }
        if (!noFoodWarned) {
            noFoodWarned = true;
            refreshTimer.mark();
            logI18N("message.module.auto-breed.no-food");
        }
        waitingSupply = true;
        return Stage.PAUSE;
    }

    private Stage goStoreAction(StateMachine machine) {
        machine.markForEndState();
        tickPathing();
        if (isAtAnchor() || pathingSchedular.isGoalUnreachable(anchorGoal())) {
            freshScan = false;
            if (!neededFood.equals(scannedFood)) {
                rescanStorage();
            }
            return Stage.STORE;
        }
        return Stage.GO_STORE;
    }

    private Stage storeAction(StateMachine machine) {
        machine.markForEndState();
        if (neededFood.isEmpty()) {
            waitingSupply = false;
            return Stage.PAUSE;
        }
        tickPathing();
        if (!pathingSchedular.isProcessing() || shouldReplenishAtStore()) {
            return Stage.STORE;
        }
        boolean shortage = !stillShort(false).isEmpty();
        if (shortage && !freshScan && canTakeFood()) {
            // the remembered containers ran out, but others may have been refilled since the scan
            rescanStorage();
            return Stage.STORE;
        }
        supplyExhausted = shortage;
        waitingSupply = false;
        return Stage.PAUSE;
    }

    private Stage waitRefreshAction(StateMachine machine) {
        machine.markForEndState();
        if (!refreshTimer.run(feedInterval.get())) {
            return Stage.WAIT_REFRESH;
        }
        startCycle();
        supplyExhausted = false;
        noFoodWarned = false;
        awaitingReach = false;
        return Stage.PATH;
    }

    /**
     * Collects what every due animal needs, then plans a closed tour of only as many animals as the carried food
     * lasts for; the others wait for the next restock.
     */
    private void buildRound() {
        Map<Long, AnimalPen> penCache = new HashMap<>();
        List<RoundTarget> candidates = new ArrayList<>();
        Map<Set<Item>, Integer> feedings = new HashMap<>();
        outOfReach = false;
        for (Animal animal : mc.level.getEntitiesOfClass(Animal.class, searchBox(), this::isFeedTarget)) {
            if (unreachableAnimals.contains(animal.getUUID())) {
                continue;
            }
            AnimalPen pen = penCache.get(animal.blockPosition().asLong());
            if (pen == null) {
                pen = findPen(animal);
                if (pen != null) {
                    for (long cell : pen.cells()) {
                        penCache.put(cell, pen);
                    }
                }
            }
            if (penOnly.get() && pen == null) {
                continue;
            }
            BlockPos point;
            if (pen != null && feedFromWall.get()) {
                WallStand stand = wallStandPoint(animal, pen);
                if (stand == null) {
                    outOfReach = true;
                    continue;
                }
                point = stand.stand();
            } else {
                point = PathingSchedular.findNearbyStandableStop(
                        animal.blockPosition(), PathingSchedular::isStandablePos);
                if (point == null) {
                    point = animal.blockPosition();
                }
            }
            feedings.merge(foodsOf(animal), remainingFeedings(animal), Integer::sum);
            candidates.add(new RoundTarget(animal, pen, point));
        }
        demands = feedings.entrySet().stream()
                .map(entry -> new FoodDemand(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingInt(demand -> demand.foods().size()))
                .toList();
        restock = uncovered(demands, false);
        neededFood =
                restock.stream().flatMap(demand -> demand.foods().stream()).collect(Collectors.toUnmodifiableSet());
        List<RoundTarget> feedable = withinCarriedFood(candidates);
        missingFood = feedable.size() < candidates.size();
        List<BlockPos> points = feedable.stream().map(RoundTarget::point).toList();
        roundTargets = new ArrayList<>(feedable.size());
        for (int index : tspOrder(anchor, points)) {
            roundTargets.add(feedable.get(index));
        }
    }

    /** Hands the carried food out, pickiest eaters and then nearest animals first; the rest gets no place. */
    private List<RoundTarget> withinCarriedFood(List<RoundTarget> candidates) {
        Map<Item, Integer> held = new HashMap<>();
        List<RoundTarget> result = new ArrayList<>();
        List<RoundTarget> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.<RoundTarget>comparingInt(
                        target -> foodsOf(target.animal()).size())
                .thenComparingDouble(target -> target.animal().distanceToSqr(mc.player)));
        for (RoundTarget target : ordered) {
            int wanted = remainingFeedings(target.animal());
            int missing = wanted;
            for (Item item : foodsOf(target.animal())) {
                int available = held.computeIfAbsent(item, this::countMainItem);
                int used = Math.min(available, missing);
                held.put(item, available - used);
                missing -= used;
            }
            if (missing < wanted) {
                result.add(target);
            }
        }
        return result;
    }

    private static Set<Item> foodsOf(Animal animal) {
        return FarmingUtils.getBreedItems(animal).stream()
                .map(ItemStack::getItem)
                .collect(Collectors.toSet());
    }

    private AABB searchBox() {
        return new AABB(anchor).inflate(searchRadius.get());
    }

    private int remainingFeedings(Animal animal) {
        return animal.isBaby() ? Math.max(1, babyFeedLimit.get() - getBabyBreedCount(animal)) : 1;
    }

    @Nullable
    private RoundTarget nextTarget() {
        if (roundTargets != null) {
            AABB searchBox = searchBox();
            for (RoundTarget target : roundTargets) {
                // an animal that left the search range since the round was planned is not followed
                if (isFeedTarget(target.animal())
                        && !unreachableAnimals.contains(target.animal().getUUID())
                        && searchBox.intersects(target.animal().getBoundingBox())) {
                    return target;
                }
            }
        }
        return null;
    }

    @Nullable
    private IPathGoal processGoal() {
        if (currentStage() == Stage.GO_STORE) {
            return isAtAnchor() ? null : anchorGoal();
        }
        if (currentStage() != Stage.PATH) {
            return null;
        }
        IPathGoal currentGoal = pathingSchedular.engine().getCurrentGoal();
        if (tracker.isWaitingResponse()) {
            return currentGoal;
        }
        RoundTarget next = nextTarget();
        if (next == null) {
            lastApproach = null;
            return null;
        }
        Animal animal = next.animal();
        boolean fromWall = next.pen() != null && feedFromWall.get();
        WallStand stand = fromWall ? wallStandPoint(animal, next.pen()) : null;
        if (fromWall && stand == null) {
            roundTargets.remove(next);
            lastApproach = null;
            return currentGoal;
        }
        BlockPos point = fromWall ? stand.stand() : animal.blockPosition();
        lastGoalAnimal = animal;
        lastApproach = fromWall ? stand.approach() : null;
        if (isInRange(animal)) {
            return currentGoal != null ? currentGoal : lastRoundGoal;
        }
        if (fromWall && lastRoundGoal instanceof GoalBlockPos && point.equals(lastGoalPoint)) {
            return lastRoundGoal;
        }
        IPathGoal goal = fromWall ? new GoalBlockPos(point) : PathingSchedular.pathToOrNearStopGoal(point, 1.5D);
        if (Objects.equals(goal, lastRoundGoal)) {
            return lastRoundGoal;
        }
        lastGoalPoint = point;
        lastRoundGoal = goal;
        return goal;
    }

    private GoalNear anchorGoal() {
        return new GoalNear(anchor, 1.0D);
    }

    private boolean isAtAnchor() {
        Vec3 center = Vec3.atBottomCenterOf(anchor);
        Vec3 playerPos = mc.player.position();
        double dx = center.x - playerPos.x;
        double dz = center.z - playerPos.z;
        return anchorGoal().isInGoal(playerPos)
                || Math.abs(center.y - playerPos.y) < 2.5D && dx * dx + dz * dz <= 1.5D * 1.5D;
    }

    private boolean isNeededFood(ItemStack stack) {
        return !stack.isEmpty() && neededFood.contains(stack.getItem());
    }

    private boolean hasNeededFood(Container inventory) {
        for (ItemStack stack : InventoryUtils.iterable(inventory)) {
            if (isNeededFood(stack)) {
                return true;
            }
        }
        return false;
    }

    private int countMainItem(Item item) {
        return (int) InventoryUtils.computePlayerInventory(
                stack -> stack.is(item) ? (double) stack.getCount() : null,
                InventoryUtils.getPlayerBackpackSize(),
                false);
    }

    /**
     * The demands the inventory does not cover. Every carried item is counted for one demand only; the pickiest
     * eaters come first. With wholeStacks a demand is rounded up to full stacks, which is the most taken for it.
     */
    private List<FoodDemand> uncovered(List<FoodDemand> all, boolean wholeStacks) {
        Map<Item, Integer> held = new HashMap<>();
        List<FoodDemand> result = new ArrayList<>();
        for (FoodDemand demand : all) {
            int missing = wholeStacks ? demand.stackedCount() : demand.count();
            for (Item item : demand.foods()) {
                int available = held.computeIfAbsent(item, this::countMainItem);
                int used = Math.min(available, missing);
                held.put(item, available - used);
                missing -= used;
            }
            if (missing > 0) {
                result.add(demand);
            }
        }
        return result;
    }

    /** The demands of this restock that are not covered yet; demands covered when it was planned stay out. */
    private List<FoodDemand> stillShort(boolean wholeStacks) {
        return uncovered(demands, wholeStacks).stream()
                .filter(restock::contains)
                .toList();
    }

    private boolean isBelowLimit(Item item) {
        return stillShort(true).stream().anyMatch(demand -> demand.foods().contains(item));
    }

    private boolean canTakeFood() {
        return !stillShort(true).isEmpty()
                && InventoryUtils.findPlayerItem(
                                ItemStack::isEmpty, InventoryUtils.getPlayerBackpackSize(), false, true)
                        != null;
    }

    private boolean shouldReplenishAtStore() {
        return currentStage() == Stage.STORE
                && !pathingSchedular.replenishSource().isEmpty()
                && canTakeFood();
    }

    /** Takes whole stacks until their food covers the animals found or the inventory runs out of room. */
    private boolean replenishFood(AbstractContainerScreen<?> screen) {
        Container inventory = InventoryUtils.getTopInventory(screen);
        int actionLimit = SchedularSettings.INSTANCE.defaultInventoryActionPerTick.get();
        for (int slot = 0; slot < inventory.getContainerSize() && canTakeFood(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (isNeededFood(stack) && isBelowLimit(stack.getItem())) {
                if (actionLimit == 0) {
                    return true;
                }
                mc.gameMode.handleContainerInput(
                        screen.getMenu().containerId, slot, 0, ContainerInput.QUICK_MOVE, mc.player);
                actionLimit--;
            }
        }
        if (!canTakeFood()) {
            if (!hasNeededFood(inventory)) {
                // emptied by the last take: no longer a source (PathingSchedular closes the screen)
                return false;
            }
            screen.onClose();
            return true;
        }
        // An item already at its target count cannot help satisfy another food's quota.
        for (ItemStack stack : InventoryUtils.iterable(inventory)) {
            if (isNeededFood(stack) && isBelowLimit(stack.getItem())) {
                return true;
            }
        }
        return false;
    }

    /** Horizontal flood fill at the animal's feet, bounded by loaded chunks and the configured cell count. */
    @Nullable
    private AnimalPen findPen(Animal animal) {
        return floodPen(animal.blockPosition());
    }

    @Nullable
    private AnimalPen floodPen(BlockPos origin) {
        if (!mc.level.isLoaded(origin) || isWallBlock(origin)) {
            return null;
        }
        Set<Long> cells = new HashSet<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        cells.add(origin.asLong());
        pending.add(origin);
        int minX = origin.getX();
        int maxX = minX;
        int minZ = origin.getZ();
        int maxZ = minZ;
        while (!pending.isEmpty()) {
            BlockPos cell = pending.removeFirst();
            minX = Math.min(minX, cell.getX());
            maxX = Math.max(maxX, cell.getX());
            minZ = Math.min(minZ, cell.getZ());
            maxZ = Math.max(maxZ, cell.getZ());
            for (Direction direction : MathUtils.HORIZONTALS) {
                BlockPos neighbor = cell.relative(direction);
                if (!mc.level.isLoaded(neighbor)) {
                    return null;
                }
                if (!cells.contains(neighbor.asLong()) && !isWallBlock(neighbor)) {
                    cells.add(neighbor.asLong());
                    if (cells.size() > penMaxSize.get()) {
                        return null;
                    }
                    pending.add(neighbor);
                }
            }
        }
        return new AnimalPen(origin.getY(), cells, minX, maxX, minZ, maxZ);
    }

    private boolean isWallBlock(BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        if (state.isAir() || state.liquid()) {
            return false;
        }
        VoxelShape shape = state.getCollisionShape(mc.level, pos, CollisionContext.of(mc.player));
        return !shape.isEmpty() && shape.bounds().maxY >= 1.0D;
    }

    /**
     * Projects the animal toward each wall and picks the nearest projection with an outside foothold in reach. Reach
     * is measured from the foothold pressed against the wall, since a thin wall such as a fence lets the player stand
     * closer than the block center.
     */
    @Nullable
    private WallStand wallStandPoint(Animal animal, AnimalPen pen) {
        BlockPos origin = animal.blockPosition();
        if (!pen.contains(origin)) {
            return null;
        }
        WallStand best = null;
        int bestSteps = Integer.MAX_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Direction direction : MathUtils.HORIZONTALS) {
            BlockPos wall = origin;
            int steps = 0;
            do {
                wall = wall.relative(direction);
                steps++;
            } while (pen.contains(wall));
            if (steps > bestSteps || !mc.level.isLoaded(wall) || !isWallBlock(wall)) {
                continue;
            }
            BlockPos outside = wall.relative(direction);
            for (int skipped = 0; skipped < 2 && mc.level.isLoaded(outside) && isWallBlock(outside); skipped++) {
                outside = outside.relative(direction);
            }
            if (!mc.level.isLoaded(outside) || isWallBlock(outside) || pen.contains(outside)) {
                continue;
            }
            BlockPos stand = null;
            for (int dy = 1; dy >= -2; dy--) {
                BlockPos candidate = outside.above(dy);
                if (!pen.contains(candidate)
                        && !unreachableStands.contains(candidate.asLong())
                        && PathingSchedular.isStandablePos(candidate)) {
                    stand = candidate;
                    break;
                }
            }
            if (stand == null) {
                continue;
            }
            Vec3 approach = wallApproachPoint(stand, direction);
            if (!TargetSelector.INSTANCE.isWithinAttackRange(approach, animal)) {
                continue;
            }
            double distance = approach.distanceToSqr(mc.player.position());
            if (steps < bestSteps || distance < bestDistance) {
                best = new WallStand(stand, approach);
                bestSteps = steps;
                bestDistance = distance;
            }
        }
        return best;
    }

    /**
     * The point inside the foothold cell closest to the wall at which the player still fits beside the wall's
     * collision: up to half a block toward a fence, less toward a full block.
     */
    private Vec3 wallApproachPoint(BlockPos stand, Direction outward) {
        Direction toWall = outward.getOpposite();
        double halfWidth = mc.player.getBbWidth() / 2.0D;
        double offset = MAX_WALL_APPROACH;
        for (int dy = -1; dy <= 1; dy++) {
            BlockPos pos = stand.above(dy).relative(toWall);
            VoxelShape shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos, CollisionContext.of(mc.player));
            if (shape.isEmpty() || dy < 0 && shape.max(Direction.Axis.Y) <= 1.0D) {
                continue;
            }
            double gap = toWall.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? shape.min(toWall.getAxis())
                    : 1.0D - shape.max(toWall.getAxis());
            offset = Math.min(offset, 0.5D - halfWidth + gap - WALL_APPROACH_MARGIN);
        }
        return Vec3.atBottomCenterOf(stand).relative(toWall, Math.max(0.0D, offset));
    }

    private void tickPathing() {
        pathingSchedular.tickPathing(mc.player);
        adjustmentSchedular.tickAdjustment(mc.player);
    }

    @Nullable
    private Vec3 adjustmentCenter() {
        IPathGoal goal = pathingSchedular.engine().getCurrentGoal();
        if (currentStage() == Stage.PATH
                && lastApproach != null
                && mc.player != null
                && mc.player.position().distanceToSqr(lastApproach) <= 4.0D) {
            return lastApproach;
        }
        Vec3 point = goal == null ? null : goal.sample();
        if (mc.player == null || point == null || mc.player.position().distanceToSqr(point) > 4.0D) {
            return null;
        }
        return Vec3.atBottomCenterOf(BlockPos.containing(point));
    }

    private void updateRenderCollector() {
        entityRenderCollector.clear();
        penRenderCollector.clear();
        if (checkNull() || !automationEnable.get() || !render.get() || roundTargets == null) {
            return;
        }
        RoundTarget next = nextTarget();
        if (next != null) {
            entityRenderCollector.submit(next.animal(), renderColor.get().withAlpha(255));
        }
        Set<AnimalPen> pens = new HashSet<>();
        for (RoundTarget target : roundTargets) {
            if (target.pen() != null && pens.add(target.pen())) {
                penRenderCollector.submit(
                        target.pen().outerBox(), renderPenColor.get().withAlpha(255));
            }
        }
    }

    private void onRender(Event<Render3D> event) {
        if (!automationEnable.get()) {
            return;
        }
        pathingSchedular.renderPathing(event);
        adjustmentSchedular.renderAdjustment(event);
        if (render.get() && roundTargets != null) {
            RenderUtils.startDrawVirtual(event.context.stack());
            try {
                entityRenderCollector.render3D(event.context.stack(), event.context.partialTicks());
                penRenderCollector.render3D(event.context.stack(), event.context.partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(event.context.stack());
            }
        }
    }

    /** Orders target points as an approximate shortest closed tour that starts and ends at the anchor. */
    private static List<Integer> tspOrder(BlockPos anchor, List<BlockPos> points) {
        if (points.isEmpty()) {
            return List.of();
        }
        if (points.size() == 1) {
            return List.of(0);
        }
        List<IndexedPoint> nodes = new ArrayList<>(points.size() + 1);
        nodes.add(new IndexedPoint(-1, Vec3.atCenterOf(anchor)));
        for (int index = 0; index < points.size(); index++) {
            nodes.add(new IndexedPoint(index, Vec3.atCenterOf(points.get(index))));
        }
        List<IndexedPoint> tour = new TspApprox<>(IndexedPoint::pos).solveCycle(nodes, 0);
        List<Integer> ordered = new ArrayList<>(points.size());
        for (IndexedPoint node : tour) {
            if (node.index() >= 0) {
                ordered.add(node.index());
            }
        }
        return ordered;
    }

    {
        pathingSchedular
                .active(() -> automationEnable.get()
                        && anchor != null
                        && currentStage() != Stage.PAUSE
                        && currentStage() != Stage.WAIT_REFRESH)
                .storageOrigin(() -> anchor)
                .storageActive(() -> currentStage() == Stage.STORE)
                .processGoal(this::processGoal)
                .discharge(() -> false)
                .replenish(this::shouldReplenishAtStore)
                .replenishmentSourcePredicate((pos, inventory) -> hasNeededFood(inventory))
                .replenishAction(this::replenishFood);
        adjustmentSchedular.adjustRange(1.0D).center(this::adjustmentCenter);
    }

    /** The number of feedings needed by all animals that eat the same foods. */
    private record FoodDemand(Set<Item> foods, int count) {
        int stackedCount() {
            int stack = foods.stream().mapToInt(Item::getDefaultMaxStackSize).max().orElse(1);
            return Mth.positiveCeilDiv(count, stack) * stack;
        }
    }

    private record WallStand(BlockPos stand, Vec3 approach) {}

    private record RoundTarget(Animal animal, @Nullable AnimalPen pen, BlockPos point) {}

    private record IndexedPoint(int index, Vec3 pos) {}

    private record AnimalPen(int y, Set<Long> cells, int minX, int maxX, int minZ, int maxZ) {
        boolean contains(BlockPos pos) {
            return pos.getY() == y && cells.contains(pos.asLong());
        }

        AABB outerBox() {
            return new AABB(minX - 1.0D, y, minZ - 1.0D, maxX + 2.0D, y + 2.0D, maxZ + 2.0D);
        }
    }

    private enum Stage {
        // Stops pathing and waits for the next round or supply retry.
        PAUSE,
        // Builds a round and walks the feeding tour.
        PATH,
        // Walks back to the anchor before searching the store.
        GO_STORE,
        // Finds containers near the anchor and takes food.
        STORE,
        // Waits a feed interval after finding no eligible animals.
        WAIT_REFRESH
    }
}
