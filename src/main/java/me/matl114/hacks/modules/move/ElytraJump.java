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
import me.matl114.events.packets.PacketGateOut;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.config.Pos3;
import me.matl114.hacks.utils.entity.EntityMovementStatus;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.goal.GoalNearBlockPos;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.FileManager;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.file.FileStorage;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.CollisionUtil;
import me.matl114.utils.Debug;
import me.matl114.utils.render.RenderCollector;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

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

    public final NBTRef<OptionalPrimitive<Integer>> glideResetMaxDelayTicks = builder(
                    root.add("max-delay-ticks"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 5))
            .validator(value -> value.getValue() >= 0)
            .build();

    public final FlagRef ghostLanding =
            flagBuilder(root.add("ghost-landing")).hideConfig().build();

    private static final int LANDING_HISTORY_SIZE = 32;
    private final Deque<Double> landingHeights = new ArrayDeque<>(LANDING_HISTORY_SIZE);
    private BlockPos pendingPlace;
    // 本 tick 移动之后的 onGround，给 event loop 上的滑翔重置延迟判定读取。主线程写：本 tick 移动之前沿用上一刻 postModify
    // 算出的预测值，移动之后（applyAfterTravelTick）改为真实值，postModify 再换成下一 tick 的预测值
    private volatile boolean nextWillOnGround;
    private boolean delayingGlideReset;
    private int glideResetStartTick;
    private volatile Integer lastTransactionRecv = Integer.MIN_VALUE;
    private volatile Integer delayingLastTransaction;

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
        NBTRef<OptionalPrimitive<Pos3>> destinationRef = new NBTRef<>(goals.optionalDestination());
        destinationRef.addUpdateListener(this::setDestination);
        acceptor.accept(destinationRef
                .createKeyValue(DESTINATION_TRANSLATION_KEY)
                .generateKeyValueInput(factory, 0, dblank, indexWidth, blankWidth, dx - indexWidth - blankWidth, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        packetGate.registerAll();
        // run after ElytraExtra#onArmorGlideDelay so an armor glide delay already in progress takes precedence
        registerListener(PacketManager.getPacketQueueInEvent(), this::onGlideResetDelay, 1);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundPingPacket.class),
                this::onTransactionPing,
                Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPongPacket.class),
                this::onTransactionPong,
                Integer.MIN_VALUE);
        registerListener(Listener.getTeleportationConfirm(), this::onTeleportConfirm);
        registerListener(PacketManager.getWorldShutdownEvent(), this::onPacketFlush);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvents);
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        packetGate.unregisterAll();
    }

    private void onRender3D(Event<Render3D> event) {
        if (checkNull() || !routeLock.get()) return;
        lineCollector.render3D(event.context.stack(), event.context.partialTicks());
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        nextWillOnGround = false;
        landingHeights.clear();
        pendingPlace = null;
        climbingStep = false;
        clearRoadPath();
        if (usePacketQueue.get()) {
            flushImmediately();
        }
    }

    // 被拉回、发出回应的移动包之前（TPACCEPT 已经发出）：立刻放行扣下的包并关闭扣包，下次起跳调用 startQueue 时再重新扣包。
    // flush 和随后发出的移动包按调用顺序在 event loop 上执行，所以扣下的包（包括 TPACCEPT）按原顺序排在回应的移动包前面，
    // 之前请求、还没生效的 startQueue 也随之作废。没在扣包时 stopQueue 什么都不做
    private void onTeleportConfirm() {
        flushImmediately();
    }

    // 扣包状态由 packetGate 自己在离开世界时复位
    public void onPacketFlush() {
        delayingGlideReset = false;
        lastTransactionRecv = Integer.MIN_VALUE;
        delayingLastTransaction = null;
    }

    // 这个模块的出站层优先级：模块级分段里按模块名取的固定值
    private static final int PACKET_QUEUE_PRIORITY = PacketManager.pseudoRandom(
            "ElytraJump", PacketManager.MODULE_LEVEL_QUEUE, PacketManager.GLOBAL_LEVEL_QUEUE);

    // 自己出站层上的扣包开关。被外力关闭（层被别人 flush 或离开世界）时扣下的包已放行或清空，扣包随之停止；下次跳起时
    // startQueue 重新开始，不需要额外处理
    final PacketGateOut packetGate = new PacketGateOut(
            PacketManager.getPacketQueue(PACKET_QUEUE_PRIORITY),
            send -> usePacketQueue.get() && PacketGateOut.DEFAULT_QUEUE_PREDICATE.test(send));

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
        workThisTick = false;
        BlockPos currentLandingBlock = null;
        if (!routeLock.get()) {
            if (route != null) clearRoute();
        } else if (route == null) {
            enable.set(true);
        }

        if (enable.get()) {
            // set the pitch first to avoid conflict with other mode
            List<BlockPos> groundings = CollisionUtil.getIntersectingBlockPositions(
                    mc.level, mc.player.getBoundingBox().expandTowards(0, -groundHeight.get(), 0), false);
            workThisTick = !groundings.isEmpty();
            if (workThisTick) {
                currentLandingBlock = groundings.stream()
                        .max(Comparator.comparingDouble(BlockPos::getY))
                        .orElseThrow();
            }
        }

        BaritoneHooks baritone = BaritoneHooks.getInstance();
        boolean baritonePathing =
                routeLock.get() && (baritone.isBaritoneGoalPathingActive() || baritone.isBaritoneElytraProcessing());
        if (baritonePathing) {
            climbingStep = false;
            workThisTick = false;
        }

        // 2 blocks lower
        if (workThisTick) {
            if (mc.player.isFallFlying() || lastFallFly) {
                if (mc.player.getDeltaMovement().y >= 0) {
                    mc.player.setXRot((float) pitch.get());
                } else {
                    mc.player.setXRot((float) pitch.get());
                }
            }
            if (axisStrict.get()) {
                PlayerStateManager.setPlayerYawSafe(mc.player, axis(mc.player.getYRot()));
            }
            movementManagerEvent.context.markForResetRot();
        }

        if (routeLock.get() && route == null) {
            initializeRoute(currentLandingBlock, !baritonePathing);
        }

        Vec3 routeProjection = null;
        boolean routeInRange = false;
        if (routeLock.get() && route != null) {
            routeProjection = route.project(mc.player.position());
            double horizontalProjectionDistanceSquared =
                    mc.player.position().subtract(routeProjection).horizontalDistanceSqr();
            routeInRange = horizontalProjectionDistanceSquared < 100.0D;
            if (horizontalProjectionDistanceSquared <= 256.0D * 256.0D) {
                lineCollector.submit(
                        List.of(
                                routeProjection,
                                routeProjection.add(route.direction().scale(256.0D))),
                        0xFF00FF00);
            }
        }

        if (routeInRange) {
            if (hasReachedDestination(mc.player.position())) {
                if (enable.get()) enable.set(false);
                routeLock.set(false);
                workThisTick = false;
                clearRoute();
                return;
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
                if (!baritonePathing) movementManagerEvent.context.markForResetRot();
                return;
            }

            if (!blockedStep && currentLandingBlock != null) {
                int groundY = currentLandingBlock.getY();
                float maxYaw = routeYaw;
                int maxLen = 0;
                for (var i = 0; i < AVOID_OBSTACLE_YAW_RANGE; i += 2) {
                    float newYaw = routeYaw + i;
                    int len = searchRayLength(newYaw, groundY);
                    if (len >= OBSTACLE_SEARCH_TICKS) {
                        maxYaw = newYaw;
                        maxLen = len;
                        break;
                    } else if (maxLen < len) {
                        maxLen = len;
                        maxYaw = newYaw;
                    }
                    if (i == 0) continue;
                    newYaw = routeYaw - i;
                    len = searchRayLength(newYaw, groundY);
                    if (len >= OBSTACLE_SEARCH_TICKS) {
                        maxYaw = newYaw;
                        maxLen = len;
                        break;
                    } else if (maxLen < len) {
                        maxLen = len;
                        maxYaw = newYaw;
                    }
                }
                if (!baritonePathing) mc.player.setYRot(maxYaw);
            }
            if (!baritonePathing) movementManagerEvent.context.markForResetRot();
            updateRouteRecovery(routeProjection, currentLandingBlock, forwardBlocked, blockedStep);
        } else {
            climbingStep = false;
            clearRoadPath();
        }

        var re = PlayerInputUtils.of(mc.player);
        if (climbingStep && !mc.player.isFallFlying()) {
            // do not start fallflying
        } else if (workThisTick) {
            if (!mc.player.isFallFlying()) {
                // take off again; the elytra swapped in for it stays on the chest (the switch transaction is
                // not kept)
                if (!mc.player.onGround()) {
                    ElytraExtra.INSTANCE.checkStartFallFlying(false);
                } else {
                    Debug.info("still onGround");
                }
            }
        }
        if (workThisTick && usePacketQueue.get()) {
            if (mc.player.onGround()) {
                flushImmediately();
            }
            if (re.jump()) {
                startQueue();
            }
        } else {
            flushImmediately();
        }
        lastFallFly = mc.player.isFallFlying();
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

    private void onGlideResetDelay(Event<PacketStorage.Recv> event) {
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(event.context.packetType())) return;
        if (event.context instanceof PacketStorageRecvImpl impl
                && impl.packet() instanceof ClientboundPingPacket pingPacket) {
            lastTransactionRecv = pingPacket.getId();
        }

        boolean notWorking = !shouldDelayGlideReset();
        if (delayingGlideReset) {
            event.cancel();
            boolean continueDelay = Tasks.getTick() - glideResetStartTick
                    < glideResetMaxDelayTicks.get().getValue();
            if (notWorking
                    || !continueDelay
                    || PacketManager.isDisconnectOrRespawn(event.context.packetType())
                    || (event.context instanceof PacketStorageRecvImpl impl
                            && impl.packet() instanceof ClientboundEntityEventPacket status
                            && status.getEntity(mc.level) == mc.player
                            && status.getEventId() == EntityEvent.PROTECTED_FROM_DEATH)) {
                delayingGlideReset = false;
                delayingLastTransaction = null;
                PacketManager.scheduleImmediateFlush();
            }
            return;
        }
        // only a true -> false transition is a glide reset; ElytraExtra handles it if it is already delaying
        if (notWorking || !mc.player.isFallFlying() || ElytraExtra.INSTANCE.currentDelayingArmorGlide) return;

        // give enough time to peek the transaction packet before metadata update comes, and 10ms isn't a big deal
        if (event.context.timestampMS() > System.currentTimeMillis() - 10) {
            event.cancel();
        }
        // only capture fresh packets, so a packet released by this module is not captured again
        if (event.context.getStatus() == PacketQueueStatus.FLUSH
                && event.context instanceof PacketStorageRecvImpl impl
                && Boolean.FALSE.equals(readGlideFlag(impl.packet(), mc.player.getId()))) {
            delayingGlideReset = true;
            glideResetStartTick = Tasks.getTick();
            Integer lastTransaction = lastTransactionRecv;
            if (lastTransaction != null) {
                PacketManager.addToQueueIn(new PacketStorageRecvImpl(
                        new ClientboundPingPacket(lastTransaction),
                        event.context.timestampMS(),
                        impl.connection(),
                        impl.callback()));
                delayingLastTransaction = lastTransaction;
            }
            event.cancel();
        }
    }

    private void onTransactionPing(Event<ClientboundPingPacket> event) {
        if (checkNull() || event.isCancelled()) return;
        Integer delayingTransaction = delayingLastTransaction;
        if (delayingTransaction != null && event.context.getId() == delayingTransaction) {
            delayingLastTransaction = null;
            event.cancel();
        }
    }

    private void onTransactionPong(Event<ServerboundPongPacket> event) {
        if (checkNull() || event.isCancelled()) return;
        Integer lastTransaction = lastTransactionRecv;
        if (lastTransaction != null && lastTransaction == event.context.getId()) {
            lastTransactionRecv = null;
        }
    }

    private static Boolean readGlideFlag(Packet<?> packet, int playerId) {
        Boolean flag = null;
        if (packet instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
            for (var entry : update.packedItems()) {
                if (entry.id() == VDataFlag.ID_FLAGS && entry.value() instanceof Byte flags) {
                    flag = (flags & (1 << VDataFlag.FALL_FLYING_FLAG_INDEX)) != 0;
                }
            }
        } else if (packet instanceof ClientboundBundlePacket bundle) {
            for (var child : bundle.subPackets()) {
                Boolean childFlag = readGlideFlag(child, playerId);
                if (childFlag != null) flag = childFlag;
            }
        }
        return flag;
    }

    private boolean shouldDelayGlideReset() {
        return !checkNull()
                && enable.get()
                && workThisTick
                && glideResetMaxDelayTicks.get().isPresent()
                && nextWillOnGround;
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        var player = mc.player;
        if (!enable.get() || checkNull()) {
            nextWillOnGround = false;
            pendingPlace = null;
            landingHeights.clear();
            return;
        }

        // 这一 tick 的移动没有推进：放行扣下的包并停止扣包，本 tick 之前请求的 startQueue 也随之作废。扣包要到落地才放行，移动
        // 被暂停时可能永远到不了地面；而暂停移动的操作往往在等服务端的回应，扣着包只会一直等到超时
        if (isMovementPaused(movementManagerEvent.context)) {
            flushImmediately();
        }

        if (player.onGround()) {
            if (landingHeights.size() == LANDING_HISTORY_SIZE) {
                landingHeights.removeFirst();
            }
            landingHeights.addLast(player.getY());
        }

        // next tick's gliding movement, shared by the glide reset delay and ghost landing predictions
        Vec3 nextMove = null;
        if (player.isFallFlying()) {
            var state = PlayerStateManager.INSTANCE;
            nextMove = EntityUtils.calculateGlidingVelocity(state.lastPitch, state.lastYaw);
        }
        updateGhostLanding(player, nextMove);

        if (workThisTick && nextMove != null && glideResetMaxDelayTicks.get().isPresent()) {
            nextWillOnGround = new EntityMovementStatus<>(player).absMove(nextMove).onGround;
        } else {
            nextWillOnGround = false;
        }
        // the ghost block placed next tick makes us land on it
        if (pendingPlace != null) {
            nextWillOnGround = true;
        }
    }

    // postModify 时判断这一 tick 的移动是否被暂停：位置和 tick 开始时相同，即移动被取消（FloatingUtils 等取消了 travel），
    // 或者被 resetPos 等复原回 tick 开始的位置
    private static boolean isMovementPaused(LegalMovementManager movement) {
        var start = movement.playerStatus;
        return start != null && start.pos != null && mc.player.position().distanceToSqr(start.pos) < 1.0E-10D;
    }

    // 本 tick 的移动已经完成：判定改用真实的 onGround
    @Override
    public void applyAfterTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> moveEvent) {
        if (!enable.get() || checkNull()) return;
        nextWillOnGround = mc.player.onGround();
    }

    private void updateGhostLanding(LocalPlayer player, Vec3 nextMove) {
        pendingPlace = null;
        if (!ghostLanding.get() || player.onGround() || nextMove == null) return;
        Double landingHeight =
                routeLock.get() && route != null ? (Double) route.origin().y : mostFrequentLandingHeight();
        if (landingHeight == null) return;

        double velocityY = nextMove.y;
        double currentY = player.getY();
        // vanilla resolves the y axis first, so next tick's landing happens at the current x/z column
        if (currentY > landingHeight && currentY + velocityY <= landingHeight) {
            pendingPlace = player.blockPosition().atY(Mth.ceil(landingHeight) - 1);
        }
    }

    private Double mostFrequentLandingHeight() {
        Map<Double, Integer> counts = new HashMap<>();
        Double best = null;
        int bestCount = 0;
        // iterate from newest so ties prefer the most recent landing height
        for (Iterator<Double> it = landingHeights.descendingIterator(); it.hasNext(); ) {
            Double height = it.next();
            int count = counts.merge(height, 1, Integer::sum);
            if (count > bestCount) {
                best = height;
                bestCount = count;
            }
        }
        return best;
    }

    private void onPreInputEvents() {
        BlockPos pos = pendingPlace;
        if (pos == null) return;
        pendingPlace = null;
        if (checkNull() || !enable.get() || !ghostLanding.get()) return;
        // FakeBlockManager.INSTANCE.placeCompensateBlock(pos);
    }

    boolean lastFallFly = false;

    @Override
    public void applyAfterInputTick(Event<LegalMovementManager> movementManagerEvent) {
        var re = PlayerInputUtils.of(mc.player);
        if (climbingStep && !mc.player.isFallFlying()) {
            re.jump(true).sprint(true).forward(true).sneak(false).applyInput(mc.player);
            mc.player.setSprinting(true);
        } else if (workThisTick) {
            if (mc.player.onGround()) {
                re.jump(true).sprint(true).forward(true).sneak(sneak.get()).applyInput(mc.player);
                mc.player.setSprinting(true);
            } else {
                re.sprint(true).jump(false).forward(true).sneak(sneak.get()).applyInput(mc.player);
            }
        }
    }
}
