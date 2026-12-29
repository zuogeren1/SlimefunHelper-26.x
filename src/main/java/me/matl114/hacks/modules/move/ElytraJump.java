package me.matl114.hacks.modules.move;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.*;
import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.Render3D;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.FakeBlockManager;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.config.Pos3;
import me.matl114.hacks.utils.entity.EntityMovementStatus;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.enums.FakeBlockMode;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.move.elytra.LandingDelayResetHandler;
import me.matl114.hacks.utils.move.goal.GoalNearBlockPos;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hacks.utils.transaction.PacketGateOut;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.FileManager;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.file.FileStorage;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.CollisionUtil;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SlimeBlock;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.EmptyBlockGetter;

public class ElytraJump extends BaseModule implements LegalMovementManager.MovementModifier {
    public ElytraJump() {
        super("ElytraJump");
        bindFlag(enable);
    }

    ModulePath root = makePath(Configs.MOV_CONFIG, "elytra.elytra-flight-legit.elytra-jump");
    public final FlagRef enable = flagBuilder(root.addEnable()).build();
    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final FlagRef routeLock = flagBuilder(root.add("route-lock")).build();
    public final KeyBindRef routeLockHotkey = toggleHotkey(
                    root.add("route-lock-hotkey"), new MultiKeyBind(), root.add("route-lock"))
            .build();

    private static final String DESTINATION_TRANSLATION_KEY = "elytra.elytra-flight-legit.elytra-jump.destination";
    private static final Codec<Goals> GOALS_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    Codec.BOOL.optionalFieldOf("destination-enabled", false).forGetter(Goals::destinationEnabled),
                    Pos3.TYPE
                            .typeCodec()
                            .optionalFieldOf("destination", new Pos3(0, 0, 0))
                            .forGetter(Goals::destination))
            .apply(instance, Goals::new));
    private static final Goals DEFAULT_GOALS = new Goals(false, new Pos3(0, 0, 0));
    private final FileStorage goalsStorage = FileManager.getInstance().getInternalStorage("elytra-jump-goals.nbt");
    private volatile Goals goals = goalsStorage.read(GOALS_CODEC, () -> DEFAULT_GOALS);

    private record Goals(boolean destinationEnabled, Pos3 destination) {
        private OptionalPrimitive<Pos3> optionalDestination() {
            return new OptionalPrimitive<>(destinationEnabled, Pos3.TYPE, destination);
        }

        private static Goals of(OptionalPrimitive<Pos3> destination) {
            return new Goals(destination.isPresent(), destination.getValue());
        }
    }

    private synchronized void setDestination(OptionalPrimitive<Pos3> destination) {
        if (destination == null || destination.getValue() == null) return;
        goals = Goals.of(destination);
        goalsStorage.write(GOALS_CODEC, goals);
    }

    public final DoubleRef pitch = doubleBuilder(root.add("pitch"))
            .defaultValue(80.0D)
            .validator(Configs.doubleRange(-90.0D, 90.0D))
            .build();

    public final FlagRef conditionalSprint =
            flagBuilder(root.add("conditional-sprint"), true).build();

    public final FlagRef sneak = flagBuilder(root.add("sneak")).build();

    public final DoubleRef groundHeight = doubleBuilder(root.add("ground-height"))
            .defaultValue(3.0D)
            .validator(Configs.doubleRange(0.0D, 10.0D))
            .build();

    public final FlagRef axisStrict = flagBuilder(root.add("axis-strict")).build();

    public final FlagRef usePacketQueue = flagBuilder(root.add("queue-packets"))
            .updateListener(s -> {
                if (!s) {
                    flushImmediately();
                }
            })
            .build();

    public final FlagRef keepServerGliding = flagBuilder(root.add("keep-server-gliding"))
            .updateListener(s -> {
                if (!s && !usePacketQueue.get()) {
                    flushImmediately();
                }
            })
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> glideResetMaxDelayTicks = builder(
                    root.add("max-delay-ticks"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 5))
            .validator(value -> value.getValue() >= 0)
            .build();

    public final ModulePath ghostLanding = root.add("ghost-landing");

    public final FlagRef ghostLandingEnable =
            flagBuilder(ghostLanding.addEnable()).build();

    public final KeyBindRef ghostLandingHotkey = toggleHotkey(
                    ghostLanding.addHotkey(), new MultiKeyBind(), ghostLanding.addEnable())
            .build();

    public final FlagRef ghostLandingAllowRise =
            flagBuilder(ghostLanding.add("allow-rise")).build();

    public final NBTRef<OptionalPrimitive<Double>> climbHeight = builder(
                    ghostLanding.add("climb-height"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 320.0D))
            .build();

    public final FlagRef spaceClimb =
            flagBuilder(ghostLanding.add("space-climb")).build();

    public final DoubleRef climbPitch = doubleBuilder(ghostLanding.add("climb-pitch"))
            .defaultValue(45.0D)
            .validator(Configs.doubleRange(-90.0D, 90.0D))
            .build();

    public final EnumRef<FakeBlockMode> ghostLandingMode = builder(ghostLanding.add("fake-mode"), FakeBlockMode.class)
            .defaultValue(FakeBlockMode.OFFHAND_SWAP)
            .build();

    public final EnumRef<GhostHandMode> ghostLandingHandMode = builder(
                    ghostLanding.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.MIXED)
            .build();

    public final FlagRef ghostLandingOffHand =
            flagBuilder(ghostLanding.add("offhand")).build();

    // 当前落地高度（落地时脚所在的 blockY），MAX_VALUE 表示还没有记录，见 updateLandingHeight
    private int landingHeight = Integer.MAX_VALUE;
    // 最近每一刻的落地高度，取众数
    private static final int LANDING_HISTORY_TICKS = 100;
    private final Deque<Integer> landingHistory = new ArrayDeque<>(LANDING_HISTORY_TICKS);
    private BlockPos pendingPlace;
    // 下面两个字段在主线程写，给 event loop 判断玩家是否着地，见 isOnGroundOrPredicted。写的时候先写 tick 再写预测值：event loop
    // 看到新的预测值时，一定也能看到新的 tick
    // 最近一次 postModify 的 tick：还是当前 tick 时，直接读玩家真实的 onGround
    private volatile int onGroundUpdateTick;
    // postModify 算出的下一 tick 的 onGround，从下一 tick 开始用到它的 postModify
    private volatile boolean nextWillOnGround;
    private final LandingDelayResetHandler landingDelayReset = new LandingDelayResetHandler(this);

    private boolean workThisTick;
    private static final int AVOID_OBSTACLE_YAW_RANGE = 50;
    private static final int OBSTACLE_SEARCH_TICKS = 50;
    private static final double ROUTE_SEARCH_DISTANCE = 128.0D;
    private static final double ROUTE_SEARCH_STEP = 0.5D;
    private Route route;
    private BlockPos routeSafeTarget;
    private boolean ownsRoadPath;
    private static final int ROAD_PATH_SUBMIT_COOLDOWN_TICKS = 20;
    private final TimerExecutor roadPathSubmitTimer = new TimerExecutor();
    private boolean climbingStep;
    private final RenderCollector<List<Vec3>> lineCollector = RenderCollectors.createLinesCollector();

    private record Route(Vec3 origin, Vec3 direction) {
        private Route {
            origin = origin.with(Direction.Axis.Y, Math.floor(origin.y));
            direction = direction.with(Direction.Axis.Y, 0.0D).normalize();
        }

        private Vec3 project(Vec3 position) {
            double alongRoute = position.subtract(origin).dot(direction);
            return origin.add(direction.scale(Math.max(0.0D, alongRoute)));
        }
    }

    private void flushImmediately() {
        if (checkNull()) return;
        packetGate.stopQueue();
    }

    private void startQueue() {
        if (checkNull()) return;
        packetGate.startQueue();
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-block.use-argument", 0, dblank, dx, dy));
        // 用标题隔开，避免目的地看起来属于上面的子分组
        acceptor.accept(factory.createTitle("widget.elytra-jump.destination-settings", 0, dblank, dx, dy));
        NBTRef<OptionalPrimitive<Pos3>> destinationRef = new NBTRef<>(goals.optionalDestination());
        destinationRef.addUpdateListener(this::setDestination);
        acceptor.accept(createCustomKeyValueInput(
                destinationRef.createKeyValue(DESTINATION_TRANSLATION_KEY), 0, dblank, dx, dy, factory));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        packetGate.registerAll();
        ElytraExtra.INSTANCE.delayResetManager.registerHandler(landingDelayReset);
        registerListener(Listener.getTeleportationConfirm(), this::onTeleportConfirm);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvents);
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        packetGate.unregisterAll();
        ElytraExtra.INSTANCE.delayResetManager.unregisterHandler(landingDelayReset);
    }

    private void onRender3D(Event<Render3D> event) {
        if (checkNull() || !routeLock.get()) return;
        lineCollector.render3D(event.context.stack(), event.context.partialTicks());
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        nextWillOnGround = false;
        pendingPlace = null;
        climbingStep = false;
        glideQueuePending = false;
        clearRoadPath();
        flushImmediately();
    }

    // 只在没有开启 usePacketQueue 时生效
    private boolean useGlideQueue() {
        return keepServerGliding.get() && !usePacketQueue.get();
    }

    // 已经离地，等开始滑翔后就开始扣包，见 updateGlideQueue
    private boolean glideQueuePending;

    /**
     * 离地并且开始滑翔后开始扣包，空中和着地的包都扣住，到下一次起跳离地的移动包发出后一起放行，并重新开始扣包。服务端在同一
     * tick 内处理完，停留的状态一直是刚离地、正在滑翔，看不到玩家着地。着地后没有跳起来时直接放行。
     *
     * <p>在这一 tick 的移动包和起飞包发出之后调用，所以它们不会被这次开始的扣包扣住。
     */
    private void updateGlideQueue(LegalMovementManager movement) {
        if (!workThisTick) {
            glideQueuePending = false;
            flushImmediately();
            return;
        }
        boolean onGround = mc.player.onGround();
        if (movement.playerStatus != null && movement.playerStatus.onGround) {
            flushImmediately();
            glideQueuePending = !onGround;
        }
        if (glideQueuePending && !onGround && mc.player.isFallFlying() && !isMovementPaused(movement)) {
            glideQueuePending = false;
            startQueue();
        }
    }

    // 被拉回、发出回应的移动包之前（TPACCEPT 已经发出）：立刻放行扣下的包并关闭扣包，下次起跳调用 startQueue 时再重新扣包。
    // flush 和随后发出的移动包按调用顺序在 event loop 上执行，所以扣下的包（包括 TPACCEPT）按原顺序排在回应的移动包前面，
    // 之前请求、还没生效的 startQueue 也随之作废。没在扣包时 stopQueue 什么都不做
    private void onTeleportConfirm() {
        flushImmediately();
    }

    // 这个模块的出站层优先级：模块级分段里按模块名取的固定值
    private static final int PACKET_QUEUE_PRIORITY = PacketManager.pseudoRandom(
            "ElytraJump", PacketManager.MODULE_LEVEL_QUEUE, PacketManager.GLOBAL_LEVEL_QUEUE);

    // 自己出站层上的扣包开关。被外力关闭（层被别人 flush 或离开世界）时扣下的包已放行或清空，扣包随之停止；下次跳起时
    // startQueue 重新开始，不需要额外处理
    final PacketGateOut packetGate = new PacketGateOut(
            PacketManager.getPacketQueue(PACKET_QUEUE_PRIORITY),
            send -> (usePacketQueue.get() || keepServerGliding.get())
                    && PacketGateOut.DEFAULT_QUEUE_PREDICATE.test(send));

    private List<BlockPos> checkForObstacles(Vec3 horizontalDirection, double min, double max, int baseY, int height) {
        Vec3 center = mc.player.position().with(Direction.Axis.Y, baseY);
        Vec3 velocity = horizontalDirection.with(Direction.Axis.Y, 0);
        center = center.add(velocity.scale(min));
        Vec3 checkCenter = center.add(velocity.scale(max - min)).add(0, 1, 0);
        Vec3 center1 = center.add(-0.4, 0.1, -0.4);
        Vec3 center2 = center.add(0.4, 0.1, 0.4);
        Vec3 checkCenter1 = checkCenter.add(-0.4, -0.1, -0.4);
        Vec3 checkCenter2 = checkCenter.add(0.4, -0.1, 0.4);
        Set<BlockPos> basePoses = new HashSet<>();
        List<BlockPos> checkPoses = new ArrayList<>();
        for (var re : RaycastUtils.createRaycastBlockPoses(center1, checkCenter1)) {
            basePoses.add(re);
        }
        for (var re : RaycastUtils.createRaycastBlockPoses(center2, checkCenter2)) {
            basePoses.add(re);
        }
        for (var re : basePoses) {
            for (var i = 0; i < height; ++i) {
                BlockPos testPos = re.offset(0, i, 0);
                if (!mc.level
                        .getBlockState(testPos)
                        .getCollisionShape(mc.level, testPos)
                        .isEmpty()) {
                    checkPoses.add(re.offset(0, i, 0));
                }
            }
        }
        return checkPoses;
    }

    private int searchRayLength(float newYaw, int groundY) {
        double currentSpeed = mc.player.getDeltaMovement().horizontalDistance();
        Vec3 direction = EntityUtils.pitchYawToRotation(0, newYaw).normalize().scale(currentSpeed);
        for (var i = 0; i < OBSTACLE_SEARCH_TICKS; ++i) {
            List<BlockPos> obs = checkForObstacles(direction, i, i + 1, groundY + 1, 3);
            if (!obs.isEmpty()) {
                return i;
            }
        }
        return OBSTACLE_SEARCH_TICKS;
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        lineCollector.clear();
        if (!routeLock.get()) {
            if (route != null) clearRoute();
        } else if (route == null) {
            enable.set(true);
        }

        BlockPos currentLandingBlock = updateWorkThisTick();
        boolean baritonePathing = routeLock.get() && isBaritoneWorking();
        if (baritonePathing) {
            climbingStep = false;
            workThisTick = false;
        }

        // set the pitch first to avoid conflict with other mode
        pushGlideRotation();

        if (routeLock.get()) {
            if (route == null) {
                initializeRoute(currentLandingBlock, !baritonePathing);
            }
            if (!tickRoute(movementManagerEvent.context, currentLandingBlock, baritonePathing)) return;
        } else {
            climbingStep = false;
            clearRoadPath();
        }

        if (workThisTick && !mc.player.isFallFlying() && !mc.player.onGround()) {
            // take off again; the elytra swapped in for it stays on the chest (the switch transaction is not kept)
            ElytraExtra.INSTANCE.checkStartFallFlying(false);
        }
        flushQueueBeforeMove();
        lastFallFly = mc.player.isFallFlying();
    }

    /** 判断这一 tick 是否工作，写入 {@link #workThisTick}。返回脚下 groundHeight 范围内最高的方块，没有时为 null。 */
    private BlockPos updateWorkThisTick() {
        workThisTick = false;
        if (!enable.get()) return null;
        List<BlockPos> groundings = CollisionUtil.getIntersectingBlockPositions(
                mc.level, mc.player.getBoundingBox().expandTowards(0, -groundHeight.get(), 0), false);
        if (!groundings.isEmpty()) {
            workThisTick = true;
            return groundings.stream()
                    .max(Comparator.comparingDouble(BlockPos::getY))
                    .orElseThrow();
        }
        // 空中没有真实地面，但离幽灵落地的高度足够近，仍然要继续起跳和滑翔
        workThisTick = ghostLandingEnable.get()
                && landingHeight != Integer.MAX_VALUE
                && mc.player.getY() - landingHeight <= groundHeight.get();
        return null;
    }

    private static boolean isBaritoneWorking() {
        BaritoneHooks baritone = BaritoneHooks.getInstance();
        return baritone.isBaritoneGoalPathingActive() || baritone.isBaritoneElytraProcessing();
    }

    private void pushGlideRotation() {
        if (!workThisTick || !(mc.player.isFallFlying() || lastFallFly)) return;
        // compat RotationManager utils
        Float yaw = null;
        if (axisStrict.get()) {
            yaw = PlayerStateManager.getPlayerYawSafe(mc.player, axis(mc.player.getYRot()));
        }
        RotationManager.INSTANCE.push(RotationManager.ofDirection(new Rotation(getGlidePitch(), yaw)));
    }

    /** 移动前的扣包处理：usePacketQueue 着地后放行；useGlideQueue 由 postModify 放行；其他情况不应该扣包。 */
    private void flushQueueBeforeMove() {
        boolean keepQueue = workThisTick && (usePacketQueue.get() ? !mc.player.onGround() : useGlideQueue());
        if (!keepQueue) {
            flushImmediately();
        }
    }

    /**
     * 路线锁定时沿路线前进：到达目的地、上台阶、避障和回到路线。离路线太远时不处理。
     *
     * @return false 表示这一 tick 不再继续后面的起飞和扣包处理（已到达目的地，或者正在上台阶）
     */
    private boolean tickRoute(LegalMovementManager movement, BlockPos currentLandingBlock, boolean baritonePathing) {
        Vec3 routeProjection = route.project(mc.player.position());
        double distanceSquared = mc.player.position().subtract(routeProjection).horizontalDistanceSqr();
        if (distanceSquared <= 256.0D * 256.0D) {
            lineCollector.submit(
                    List.of(
                            routeProjection,
                            routeProjection.add(route.direction().scale(256.0D))),
                    0xFF00FF00);
        }
        if (distanceSquared >= 100.0D) {
            climbingStep = false;
            clearRoadPath();
            return true;
        }

        if (hasReachedDestination(mc.player.position())) {
            if (enable.get()) enable.set(false);
            routeLock.set(false);
            workThisTick = false;
            clearRoute();
            return false;
        }
        float routeYaw = EntityUtils.rotationToYaw(route.direction());
        if (!baritonePathing) mc.player.setYRot(routeYaw);

        if (climbingStep && mc.player.getY() > route.origin().y) {
            climbingStep = false;
        }
        boolean forwardBlocked = !baritonePathing && enable.get() && mc.player.onGround() && hasForwardObstacle();
        boolean blockedStep = false;
        if (!climbingStep && forwardBlocked && currentLandingBlock != null) {
            int currentPlaneY = currentLandingBlock.getY() + 1;
            if (currentPlaneY == route.origin().y || currentPlaneY == route.origin().y - 1.0D) {
                climbingStep = canStepForward(currentPlaneY);
                blockedStep = !climbingStep;
            }
        }
        if (climbingStep) {
            workThisTick = false;
            routeSafeTarget = null;
            clearRoadPath();
            if (!baritonePathing) movement.markForResetRot();
            return false;
        }

        if (!baritonePathing) {
            if (!blockedStep && currentLandingBlock != null) {
                mc.player.setYRot(findClearestYaw(routeYaw, currentLandingBlock.getY()));
            }
            movement.markForResetRot();
        }
        updateRouteRecovery(routeProjection, currentLandingBlock, forwardBlocked, blockedStep);
        return true;
    }

    /** 从路线方向开始向两侧搜索，返回第一个没有障碍的方向；都有障碍时返回障碍最远的方向。 */
    private float findClearestYaw(float routeYaw, int groundY) {
        float bestYaw = routeYaw;
        int bestLength = 0;
        for (int offset = 0; offset < AVOID_OBSTACLE_YAW_RANGE; offset += 2) {
            for (float yaw :
                    offset == 0 ? new float[] {routeYaw} : new float[] {routeYaw + offset, routeYaw - offset}) {
                int length = searchRayLength(yaw, groundY);
                if (length >= OBSTACLE_SEARCH_TICKS) return yaw;
                if (length > bestLength) {
                    bestLength = length;
                    bestYaw = yaw;
                }
            }
        }
        return bestYaw;
    }

    private float getGlidePitch() {
        return (float) (shouldClimb() ? climbPitch.get() : pitch.get());
    }

    /**
     * 幽灵落地在空中是否要使用爬坡角度。默认的 pitch 太陡，一次起跳升不到 1 格，落地高度就无法升高。
     *
     * <ul>
     *   <li>路线锁定时：低于锁定高度。
     *   <li>允许升高时：低于爬坡高度，或者按住空格且低于世界限高。
     * </ul>
     */
    private boolean shouldClimb() {
        if (!ghostLandingEnable.get() || mc.player.onGround()) return false;
        double currentY = mc.player.getY();
        if (routeLock.get() && route != null && blockYOf(currentY) < blockYOf(route.origin().y)) return true;
        if (!ghostLandingAllowRise.get()) return false;
        OptionalPrimitive<Double> height = climbHeight.get();
        return (height.isPresent() && currentY < height.getValue())
                || (spaceClimb.get() && mc.options.keyJump.isDown() && currentY < mc.level.getMaxY() + 1);
    }

    private boolean hasForwardObstacle() {
        Vec3 expected =
                EntityUtils.pitchYawToRotation(0.0F, mc.player.getYRot()).scale(0.2D);
        Vec3 actual = MovTasks.simulateMovement(mc.player, mc.player.position(), expected, false);
        return !Mth.equal(actual.x, expected.x)
                || !Mth.equal(actual.y, expected.y)
                || !Mth.equal(actual.z, expected.z);
    }

    private boolean canStepForward(int currentPlaneY) {
        Vec3 forward = EntityUtils.pitchYawToRotation(0.0F, mc.player.getYRot()).scale(0.2D);
        var playerBox = mc.player.getBoundingBox();
        var raisedBox = playerBox.move(0.0D, currentPlaneY + 1.0D - playerBox.minY, 0.0D);
        return mc.level.noCollision(mc.player, raisedBox.move(forward));
    }

    private void initializeRoute(BlockPos currentLandingBlock, boolean adjustYaw) {
        int groundY = currentLandingBlock != null
                ? currentLandingBlock.getY()
                : BlockPos.containing(mc.player.position().add(0.0D, -0.1D, 0.0D)).getY();
        float yaw = mc.player.getYRot();
        if (axisStrict.get() && adjustYaw) {
            yaw = axis(yaw);
            PlayerStateManager.setPlayerYawSafe(mc.player, yaw);
        }
        route = new Route(
                mc.player.position().with(Direction.Axis.Y, groundY + 1.0D),
                EntityUtils.pitchYawToRotation(0.0F, yaw));
        routeSafeTarget = null;
    }

    private boolean hasReachedDestination(Vec3 playerPosition) {
        Goals currentGoals = goals;
        if (!currentGoals.destinationEnabled()) return false;
        Pos3 position = currentGoals.destination();
        Vec3 targetProjection = route.project(new Vec3(position.x(), position.y(), position.z()));
        return playerPosition.subtract(targetProjection).dot(route.direction()) >= 0.0D;
    }

    private void updateRouteRecovery(
            Vec3 routeProjection, BlockPos currentLandingBlock, boolean forwardBlocked, boolean blockedStep) {
        if (blockedStep) workThisTick = false;
        if (!enable.get() || currentLandingBlock == null) {
            clearRoadPath();
            return;
        }
        int routeGroundY = BlockPos.containing(route.origin()).getY() - 1;
        if (currentLandingBlock.getY() == routeGroundY && !blockedStep) {
            routeSafeTarget = null;
            clearRoadPath();
            return;
        }

        if (mc.player.onGround()) {
            if (!forwardBlocked) {
                routeSafeTarget = null;
                clearRoadPath();
                return;
            }
            routeSafeTarget = findSafeRouteTarget(routeProjection, blockedStep ? 2.0D : 0.0D);
        }
        if (routeSafeTarget == null) {
            clearRoadPath();
            return;
        }
        GoalNearBlockPos goal = new GoalNearBlockPos(
                BlockPos.containing(Vec3.atBottomCenterOf(routeSafeTarget).add(route.direction())));
        if (goal.isInGoal(mc.player.position())) {
            routeSafeTarget = null;
            clearRoadPath();
            return;
        }
        if (!BaritoneHooks.getInstance().isBaritoneAPISupported()) {
            clearRoadPath();
            return;
        }

        workThisTick = false;
        if (!BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && roadPathSubmitTimer.run(ROAD_PATH_SUBMIT_COOLDOWN_TICKS)) {
            BaritoneHooks.getInstance().setBaritoneCurrentGoal(goal);
            ownsRoadPath = true;
        }
    }

    private BlockPos findSafeRouteTarget(Vec3 routeProjection, double minimumDistance) {
        if (routeSafeTarget != null
                && Vec3.atBottomCenterOf(routeSafeTarget).subtract(routeProjection).dot(route.direction())
                        >= minimumDistance
                && hasSafeRouteFloor(Vec3.atBottomCenterOf(routeSafeTarget))) {
            return routeSafeTarget;
        }
        for (double distance = minimumDistance; distance <= ROUTE_SEARCH_DISTANCE; distance += ROUTE_SEARCH_STEP) {
            Vec3 candidate = routeProjection.add(route.direction().scale(distance));
            BlockPos candidateTarget = BlockPos.containing(candidate);
            if (hasSafeRouteFloor(Vec3.atBottomCenterOf(candidateTarget))) {
                return candidateTarget;
            }
        }
        return null;
    }

    private boolean hasSafeRouteFloor(Vec3 feetPosition) {
        var playerBox = mc.player.dimensions.makeBoundingBox(feetPosition);
        if (CollisionUtil.isBoxCollided(mc.level, mc.player, playerBox)) return false;

        int supportY = BlockPos.containing(feetPosition).getY() - 1;
        int minBlockX = BlockPos.containing(playerBox.minX, feetPosition.y, feetPosition.z)
                .getX();
        int maxBlockX = BlockPos.containing(playerBox.maxX, feetPosition.y, feetPosition.z)
                .getX();
        int minBlockZ = BlockPos.containing(feetPosition.x, feetPosition.y, playerBox.minZ)
                .getZ();
        int maxBlockZ = BlockPos.containing(feetPosition.x, feetPosition.y, playerBox.maxZ)
                .getZ();
        for (int x = minBlockX; x <= maxBlockX; ++x) {
            for (int z = minBlockZ; z <= maxBlockZ; ++z) {
                BlockPos supportPos = new BlockPos(x, supportY, z);
                var shape = mc.level.getBlockState(supportPos).getCollisionShape(mc.level, supportPos);
                for (var collisionBox : shape.toAabbs()) {
                    var worldBox = collisionBox.move(supportPos);
                    if (Math.abs(worldBox.maxY - feetPosition.y) < 0.05D
                            && worldBox.maxX > playerBox.minX
                            && worldBox.minX < playerBox.maxX
                            && worldBox.maxZ > playerBox.minZ
                            && worldBox.minZ < playerBox.maxZ) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void clearRoute() {
        climbingStep = false;
        lineCollector.clear();
        clearRoadPath();
        route = null;
        routeSafeTarget = null;
    }

    private void clearRoadPath() {
        if (ownsRoadPath && BaritoneHooks.getInstance().isBaritoneGoalPathingActive()) {
            BaritoneHooks.getInstance().cancelBaritone();
        }
        ownsRoadPath = false;
    }

    private float axis(float currentYaw) {
        float yaw = EntityUtils.normalizeYaw(currentYaw);
        float nearest = Math.round(yaw / 45.0f) * 45.0f;

        // 处理 -180 / 180 附近
        if (nearest > 180) nearest -= 360;
        if (nearest < -180) nearest += 360;

        // 判断与最近轴线的角度差
        float diff = Math.abs(yaw - nearest);
        if (diff > 180) diff = 360 - diff;

        return diff <= 10 ? nearest : yaw;
    }

    /** 给 {@link LandingDelayResetHandler} 读取：延迟落地重飞是否生效，并且 {@link #isOnGroundOrPredicted}。 */
    public boolean shouldDelayGlideReset() {
        return !checkNull()
                && enable.get()
                && workThisTick
                && glideResetMaxDelayTicks.get().isPresent()
                && isOnGroundOrPredicted();
    }

    // 任意线程可读：当前 tick 已经 postModify 就用真实的 onGround，已经进入新的 tick 但还没 postModify 就用上一 tick 对它的预测
    private boolean isOnGroundOrPredicted() {
        if (Tasks.getTick() != onGroundUpdateTick) return nextWillOnGround;
        var player = mc.player;
        return player != null && player.onGround();
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        if (!enable.get() || checkNull()) {
            nextWillOnGround = false;
            pendingPlace = null;
            landingHeight = Integer.MAX_VALUE;
            landingHistory.clear();
            return;
        }

        updateQueueAfterMove(movementManagerEvent.context);

        var player = mc.player;
        updateLandingHeight(player);
        // next tick's gliding movement, shared by the glide reset delay and ghost landing predictions
        Vec3 nextMove = predictGlidingMove(player);
        updateGhostLanding(player, nextMove);
        updateGroundPrediction(player, nextMove);
    }

    private void updateQueueAfterMove(LegalMovementManager movement) {
        // 这一 tick 的移动没有推进：放行扣下的包并停止扣包，本 tick 之前请求的 startQueue 也随之作废。扣包要到落地才放行，移动
        // 被暂停时可能永远到不了地面；而暂停移动的操作往往在等服务端的回应，扣着包只会一直等到超时
        if (isMovementPaused(movement)) {
            flushImmediately();
        }
        if (useGlideQueue()) {
            updateGlideQueue(movement);
        }
    }

    // 没有在滑翔时返回 null
    private static Vec3 predictGlidingMove(LocalPlayer player) {
        if (!player.isFallFlying()) return null;
        var state = PlayerStateManager.INSTANCE;
        return EntityUtils.calculateGlidingVelocity(state.lastPitch, state.lastYaw);
    }

    // 预测下一 tick 是否着地，见 isOnGroundOrPredicted
    private void updateGroundPrediction(LocalPlayer player, Vec3 nextMove) {
        // the ghost block placed next tick makes us land on it
        boolean willOnGround = pendingPlace != null
                || (workThisTick
                        && nextMove != null
                        && glideResetMaxDelayTicks.get().isPresent()
                        && new EntityMovementStatus<>(player).absMove(nextMove).onGround);
        onGroundUpdateTick = Tasks.getTick();
        nextWillOnGround = willOnGround;
    }

    // postModify 时判断这一 tick 的移动是否被暂停：位置和 tick 开始时相同，即移动被取消（FloatingUtils 等取消了 travel），
    // 或者被 resetPos 等复原回 tick 开始的位置
    private static boolean isMovementPaused(LegalMovementManager movement) {
        var start = movement.playerStatus;
        return start != null && start.pos != null && mc.player.position().distanceToSqr(start.pos) < 1.0E-10D;
    }

    private void updateGhostLanding(LocalPlayer player, Vec3 nextMove) {
        pendingPlace = null;
        if (!ghostLandingEnable.get() || player.onGround() || nextMove == null) return;

        double currentY = player.getY();
        // vanilla resolves the y axis first, so next tick's landing happens at the current x/z column
        // 落地高度会跟着玩家下降，玩家可能正好在落地面上，所以要包含相等的情况
        // 下一 tick 向下移动的范围内已有碰撞时，会落在真实方块上，不需要补偿方块
        if (currentY >= landingHeight - LANDING_EPSILON
                && currentY + nextMove.y <= landingHeight
                && !CollisionUtil.isBoxCollided(
                        mc.level, player, player.getBoundingBox().expandTowards(0, nextMove.y, 0))) {
            pendingPlace = player.blockPosition().atY(landingHeight - 1);
        }
    }

    private static final double LANDING_EPSILON = 1.0E-5D;

    /**
     * 更新当前落地高度，不会高于玩家的 blockY。
     *
     * <ul>
     *   <li>路线锁定或允许升高时：等于玩家的 blockY，最高到锁定高度（路线锁定时）或世界顶层。
     *   <li>否则取最近 {@link #LANDING_HISTORY_TICKS} 刻的众数，所以经过小坑时高度不变，经过大坑时会降下去。每刻记录附近的地面高度；
     *       附近没有地面时只降不升，记录当前的落地高度。玩家比它高出 groundHeight 格以上时，说明已经离开原来的高度，重新记录。
     * </ul>
     */
    private void updateLandingHeight(LocalPlayer player) {
        // 补偿方块在落地高度下面一格，最高只能放在世界顶层
        int blockY = Math.min(blockYOf(player.getY()), mc.level.getMaxY() + 1);
        if (routeLock.get() && route != null) {
            landingHistory.clear();
            landingHeight = Math.min(blockY, blockYOf(route.origin().y));
            return;
        }
        if (ghostLandingAllowRise.get()) {
            landingHistory.clear();
            landingHeight = blockY;
            return;
        }
        if (blockY > landingHeight + groundHeight.get()) {
            landingHistory.clear();
            landingHeight = Integer.MAX_VALUE;
        }
        if (landingHistory.size() == LANDING_HISTORY_TICKS) {
            landingHistory.removeFirst();
        }
        landingHistory.addLast(Math.min(blockY, findNearbyGroundHeight(player).orElse(landingHeight)));
        landingHeight = Math.min(blockY, mostFrequentLandingHeight());
    }

    // 次数相同时取较新的
    private int mostFrequentLandingHeight() {
        Map<Integer, Integer> counts = new HashMap<>();
        int best = Integer.MAX_VALUE;
        int bestCount = 0;
        for (Iterator<Integer> it = landingHistory.descendingIterator(); it.hasNext(); ) {
            int height = it.next();
            int count = counts.merge(height, 1, Integer::sum);
            if (count > bestCount) {
                best = height;
                bestCount = count;
            }
        }
        return best;
    }

    // 脚下 groundHeight 范围内最高的碰撞箱顶面
    private OptionalInt findNearbyGroundHeight(LocalPlayer player) {
        return CollisionUtil.getIntersectingBlockPositions(
                        mc.level, player.getBoundingBox().expandTowards(0, -groundHeight.get(), 0), false)
                .stream()
                .mapToInt(pos -> blockYOf(pos.getY()
                        + mc.level
                                .getBlockState(pos)
                                .getCollisionShape(mc.level, pos)
                                .max(Direction.Axis.Y)))
                .max();
    }

    private static int blockYOf(double y) {
        return Mth.floor(y + LANDING_EPSILON);
    }

    private void onPreInputEvents() {
        BlockPos pos = pendingPlace;
        if (pos == null) return;
        pendingPlace = null;
        if (!checkInteract() || !enable.get() || !ghostLandingEnable.get()) return;
        // 没有碰撞但不可替换的方块（例如火把）占着位置时，也放不了
        if (!mc.level.getBlockState(pos).canBeReplaced()) return;
        var result = InteractionTasks.getPlaceSupportingResult(pos, Interact.INSTANCE.blockPlaceOption.get());
        if (!InteractUtils.canInteractAndPlace(mc.player, result)) return;
        if (!InteractUtils.canCubePlace(mc.player, pos)) return;
        boolean offhand = ghostLandingOffHand.get();
        var entry = InventoryUtils.findPlayerItem(
                ElytraJump::isGhostLandingBlock, ghostLandingHandMode.get().getSearchSize(offhand), false, false);
        if (entry == null) return;
        LegalInteractMode interactMode = Interact.INSTANCE.blockMode.get();
        FakeBlockMode fakeMode = ghostLandingMode.get();
        // INV_SWAP 固定使用 INV_CLICK 切换
        GhostHandMode swapMode =
                fakeMode == FakeBlockMode.INV_SWAP ? GhostHandMode.INV_CLICK : ghostLandingHandMode.get();
        // 切换失败时交互会使用手上原来的物品，所以要提前检查能否切换和转头
        if (!InteractionTasks.canHandleInteract(interactMode, result.val())
                || !InvExtra.INSTANCE.canSwapItemToHand(entry.index(), offhand, swapMode)) return;
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        FakeBlockManager.INSTANCE
                .createCompensateStatePlacement(hand, entry, swapMode, fakeMode)
                .useOn(interactMode, hand, result.val(), false);
    }

    // 不会真实放置，所以会下落的方块也可以；排除潜影盒和会影响移动的方块（粘液块、冰等）
    private static boolean isGhostLandingBlock(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        Block block = blockItem.getBlock();
        return !(block instanceof ShulkerBoxBlock)
                && !(block instanceof SlimeBlock)
                && block.defaultBlockState().isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    boolean lastFallFly = false;

    @Override
    public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
        var re = PlayerInputUtils.of(mc.player);
        if (climbingStep && !mc.player.isFallFlying()) {
            // do not sprint when climbing, may trigger simulation
            re.jump(true).forward(true).sneak(false).applyInput(mc.player);
        } else if (workThisTick) {
            if (mc.player.onGround()) {
                re.jump(true).sprint(true).forward(true).sneak(sneak.get()).applyInput(mc.player);
                mc.player.setSprinting(true);
                if (usePacketQueue.get()) {
                    startQueue();
                }
            } else {
                re.sprint(!conditionalSprint.get())
                        .jump(false)
                        .forward(!conditionalSprint.get())
                        .sneak(sneak.get())
                        .applyInput(mc.player);
            }
        }
        // leaving ground tick

    }
}
