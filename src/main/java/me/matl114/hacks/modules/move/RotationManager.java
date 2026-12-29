package me.matl114.hacks.modules.move;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.RayCastCalculator;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.BoxRotationConstraint;
import me.matl114.hacks.utils.move.ExactRotationConstraint;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.move.RotationConstraint;
import me.matl114.hacks.utils.move.RotationSolver;
import me.matl114.hacks.utils.transaction.PacketGateOut;
import me.matl114.managers.Tasks;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.MustBeInvokedByOverriders;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RotationManager extends BaseModule implements LegalMovementManager.MovementModifier {
    public static RotationManager INSTANCE;

    private final List<RotationRequest> currentTickRequests = new ArrayList<>();
    private final List<RotationRequest> currentTickActiveRequests = new ArrayList<>();
    private final Set<RotationRequest> currentTickRunningRequests = new HashSet<>();
    private Rotation currentTickRotation = Rotation.EMPTY;
    // 主线程和 event loop 都会写
    private volatile int queueTick = 0;
    // 这个模块的出站层优先级：tick 级分段里按模块名取的固定值
    private static final int PACKET_QUEUE_PRIORITY = PacketManager.pseudoRandom(
            "RotationManager", PacketManager.TICK_LEVEL_QUEUE, PacketManager.MODULE_LEVEL_QUEUE);

    // 自己出站层上的扣包开关：扣下全部包，超过 5 tick 自动停止扣包并放行。被外力关闭（层被别人 flush 或离开世界）时扣下的包
    // 已放行或清空，只需清掉开始的 tick
    private final PacketGateOut queueGate = new PacketGateOut(
                    PacketManager.getPacketQueue(PACKET_QUEUE_PRIORITY), send -> {
                        if (queueTick < Tasks.getTick() - 5) {
                            // 超过 5 tick：停止扣包并放行已扣下的包（已在 event loop 上，同步执行，这些包排在当前包前面）
                            this.queueGate.stopQueue();
                            queueTick = 0;
                            return false;
                        }
                        return true;
                    })
            .onForceClose(() -> queueTick = 0);
    static LegalMovementManager.DelegateMovementModifier instance;

    public RotationManager() {
        super("RotationManager");
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerListener(Listener.getServerLeavePoint(), this::clearRequests);
        queueGate.registerAll();
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        queueGate.unregisterAll();
    }

    @Override
    public int priority() {
        // Resolve queued interaction rotations after movement modifiers. This keeps
        // flight and combat modifiers from taking ownership of a queued request.
        return PRIORITY_HIGHEST;
    }

    /**
     * 提交 INT_MIN（必须满足）的请求。它必须能与已提交的 INT_MIN 请求同时满足：由 {@link #canRequest} 检查与调用方约定保证，
     * 检查不通过时返回 false 且不加入。
     */
    public boolean request(RotationRequest request) {
        Objects.requireNonNull(request, "request");
        if (!canRequest(request)) {
            return false;
        }
        currentTickRequests.add(request);
        currentTickRequests.sort(Comparator.comparingInt(RotationRequest::priority));
        return true;
    }

    /**
     * 提交可选请求（优先级高于 INT_MIN），不做冲突检查。调度时与已接纳的请求一起求解，有解才接纳：角度可能在 INT_MIN 请求允许的
     * 范围内移动，INT_MIN 请求始终命中；无解时放弃该请求。
     */
    public void push(RotationRequest request) {
        currentTickRequests.add(Objects.requireNonNull(request, "request"));
        currentTickRequests.sort(Comparator.comparingInt(RotationRequest::priority));
    }

    public boolean canRequest(RotationRequest request) {
        Objects.requireNonNull(request, "request");
        List<RotationRequest> relevant = new ArrayList<>();
        for (RotationRequest existing : currentTickRequests) {
            if (existing.priority() <= request.priority()) relevant.add(existing);
        }
        if (relevant.isEmpty()) return true;
        if (request == EMPTY || relevant.contains(EMPTY)) return false;
        LocalPlayer player = mc.player;
        if (player == null) return false;
        Vec3 pos = player.position();
        relevant.add(request);
        List<RotationRequest> accepted = new ArrayList<>();
        combineRotations(relevant, pos, player, accepted);
        return !accepted.isEmpty() && accepted.get(accepted.size() - 1) == request;
    }

    /**
     * 按优先级逐个接纳请求，合并结果从 EMPTY 开始：提供约束的请求与已接纳的约束一起求解（上一次的结果作为 old 传入），有解才接纳；
     * 不提供约束的请求只用 canUseRotation 检查当前结果。
     */
    private static Rotation combineRotations(
            List<RotationRequest> requests, Vec3 pos, LocalPlayer player, List<RotationRequest> accepted) {
        List<RotationRequest> prioritized = new ArrayList<>(requests);
        prioritized.sort(Comparator.comparingInt(RotationRequest::priority));
        float pitch = player.getXRot();
        float yaw = player.getYRot();
        List<RotationConstraint> constraints = new ArrayList<>();
        List<RotationRequest> unconstrained = new ArrayList<>();
        Rotation rotation = Rotation.EMPTY;
        for (RotationRequest request : prioritized) {
            if (request == EMPTY) {
                accepted.add(request);
                continue;
            }
            RotationConstraint constraint = request.constraint(pos, player);
            if (constraint == null) {
                if (!request.canUseRotation(pos, player, rotation)) continue;
                unconstrained.add(request);
                accepted.add(request);
                continue;
            }
            constraints.add(constraint);
            // 前 s 个请求的合并结果作为启发传入第 s + 1 个请求的求解
            Rotation result = RotationSolver.solve(constraints, pitch, yaw, rotation);
            Rotation candidate = result == null ? null : toRotation(result, constraints, pitch, yaw);
            if (candidate == null || !acceptsRotation(unconstrained, pos, player, candidate)) {
                constraints.remove(constraints.size() - 1);
                continue;
            }
            accepted.add(request);
            rotation = candidate;
        }
        return rotation;
    }

    private static boolean acceptsRotation(
            List<RotationRequest> requests, Vec3 pos, LocalPlayer player, Rotation rotation) {
        for (RotationRequest request : requests) {
            if (!request.canUseRotation(pos, player, rotation)) return false;
        }
        return true;
    }

    /** 结果中给出的分量：求解改变了它，或任一约束的 recommendRot(EMPTY) 带有它（未改变时补原角度）。 */
    private static Rotation toRotation(Rotation solved, List<RotationConstraint> constraints, float pitch, float yaw) {
        boolean includePitch = solved.hasPitch();
        boolean includeYaw = solved.hasYaw();
        for (RotationConstraint constraint : constraints) {
            // recommendRot(EMPTY) 中不为 null 的分量即本约束需要显式给出的分量（EMPTY 为无约束）
            Rotation own = constraint.recommendRot(Rotation.EMPTY);
            if (own == null) continue;
            includePitch |= own.hasPitch();
            includeYaw |= own.hasYaw();
        }
        if (!includePitch && !includeYaw) return Rotation.EMPTY;
        return new Rotation(includePitch ? solved.getPitch(pitch) : null, includeYaw ? solved.getYaw(yaw) : null);
    }

    public boolean isOccupied() {
        return currentTickRequests.stream().anyMatch(request -> request.priority() == Integer.MIN_VALUE);
    }

    public void startQueuePacket() {
        int tick = Tasks.getTick();
        // 主线程上先写，让同一 tick 里随后的 flushQueuePackets 能看到
        queueTick = tick;
        queueGate.startQueue();
        // 在 event loop 上排在 startQueue 之后再写一次：同一 tick 里先 flushQueuePackets 再 startQueuePacket 时，stop 的回调
        // （queueTick = 0）在 event loop 上晚于主线程的写入执行，会把新一次扣包的 tick 清掉，导致下一个包就被判定超时放行
        PacketManager.schedule(() -> queueTick = tick);
    }

    public void flushQueuePackets() {
        if (queueTick != 0 || queueGate.isQueueingUnsafe()) {
            queueGate.stopQueue(() -> queueTick = 0);
        }
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> event) {
        LegalMovementManager manager = event.context();
        LocalPlayer player = manager.playerStatus.entity;

        Vec3 pos = player.position();
        List<RotationRequest> accepted = new ArrayList<>();
        Rotation expected = combineRotations(currentTickRequests, pos, player, accepted);
        currentTickRotation = expected;
        currentTickActiveRequests.clear();
        currentTickActiveRequests.addAll(currentTickRequests);
        currentTickRequests.clear();
        currentTickRunningRequests.clear();
        for (RotationRequest request : accepted) {
            if (request == EMPTY || request.canUseRotation(pos, player, expected))
                currentTickRunningRequests.add(request);
        }
        float previousPitch = player.getXRot();
        float previousYaw = player.getYRot();
        if (expected.hasPitch()) EntityUtils.setEntityPitchSafe(player, expected.getPitch());
        if (expected.hasYaw()) PlayerStateManager.setPlayerYawSafe(player, expected.getYaw());
        boolean pitchChanged = player.getXRot() != previousPitch;
        boolean yawChanged = player.getYRot() != previousYaw;
        manager.pushImportantRotation(expected.hasPitch() || pitchChanged, expected.hasYaw() || yawChanged);
        if (pitchChanged || yawChanged) {
            manager.markForResetRot();
        }
        if (currentTickRunningRequests.stream().anyMatch(RotationRequest::applyMoveFix)) manager.tryMarkForMoveFix();
        for (RotationRequest request : currentTickActiveRequests) {
            request.preTick(currentTickRotation, player, currentTickRunningRequests.contains(request));
        }
    }

    @Override
    public void postModify(Event<LegalMovementManager> event) {
        LocalPlayer player = event.context().playerStatus.entity;
        for (RotationRequest request : currentTickActiveRequests)
            request.postTick(currentTickRotation, player, currentTickRunningRequests.contains(request));
        currentTickActiveRequests.clear();
        currentTickRotation = Rotation.EMPTY;
        currentTickRunningRequests.clear();
        flushQueuePackets();
    }

    private void clearRequests() {
        currentTickRequests.clear();
        currentTickActiveRequests.clear();
        currentTickRunningRequests.clear();
        currentTickRotation = Rotation.EMPTY;
    }

    public interface RotationRequest {
        default int priority() {
            return Integer.MIN_VALUE;
        }

        /**
         * 在已确定的 currentModification 基础上给出本请求建议的旋转。
         * 必须返回非 null 值；无解或不关心角度时返回 {@link Rotation#EMPTY}。
         */
        default @NotNull Rotation peekRotation(Rotation currentModification, LocalPlayer player) {
            return Rotation.EMPTY;
        }

        default void preTick(Rotation rotation, LocalPlayer player, boolean matchRaycast) {}

        default boolean canUseRotation(Vec3 pos, LocalPlayer player, Rotation rotation) {
            return false;
        }

        /**
         * 本请求在 pos 处对角度的约束，供 {@link RotationSolver} 求交与选点。返回 null 表示不提供约束，
         * 此时只能在求解结果上用 {@link #canUseRotation} 检查。
         */
        default @Nullable RotationConstraint constraint(Vec3 pos, LocalPlayer player) {
            return null;
        }

        default void postTick(Rotation rotation, LocalPlayer player, boolean matchRaycast) {}

        default boolean applyMoveFix() {
            return false;
        }
    }

    public static final RotationRequest EMPTY = new RotationRequest() {};

    @FunctionalInterface
    public interface TickTask {
        void run(Rotation rotation, LocalPlayer player, boolean matchRaycast);
    }

    @Setter
    @Accessors(fluent = true, chain = true)
    public abstract static class RotationRequestImpl<T> implements RotationRequest {
        private TickTask preTick;
        private TickTask postTick;
        private boolean applyMoveFix;
        private int priority = Integer.MIN_VALUE;

        @Override
        public int priority() {
            return priority;
        }

        @Override
        public boolean applyMoveFix() {
            return applyMoveFix;
        }

        @MustBeInvokedByOverriders
        @Override
        public void postTick(Rotation rotation, LocalPlayer player, boolean matchRaycast) {
            if (postTick != null) postTick.run(rotation, player, matchRaycast);
        }

        @MustBeInvokedByOverriders
        @Override
        public void preTick(Rotation rotation, LocalPlayer player, boolean matchRaycast) {
            if (preTick != null) preTick.run(rotation, player, matchRaycast);
        }

        public RotationRequestImpl<T> preTickTask(Runnable task) {
            this.preTick = (rotation, player, matchRaycast) -> task.run();
            return this;
        }

        public RotationRequestImpl<T> postTickTask(Runnable task) {
            this.postTick = (rotation, player, matchRaycast) -> task.run();
            return this;
        }

        /** 子类通过 {@link #calculateRotationPre} 返回 null 表示无解，此处统一转换为 {@link Rotation#EMPTY}。 */
        @Override
        public final @NotNull Rotation peekRotation(Rotation currentModification, LocalPlayer player) {
            return Objects.requireNonNullElse(calculateRotationPre(player, currentModification), Rotation.EMPTY);
        }

        protected abstract @Nullable Rotation calculateRotationPre(
                LocalPlayer player, Rotation currentModification);
    }

    @Setter
    @Accessors(fluent = true, chain = true)
    public static class BoxRaycastRequest<T> extends RotationRequestImpl<T> {
        private final RayCastCalculator<T> calculator;
        private final Supplier<T> targetSupplier;
        private Function<LocalPlayer, Vec3> raycastPosition;
        private int lastPositionUpdate = Integer.MIN_VALUE;
        private Vec3 cachedRaycastPosition;

        public BoxRaycastRequest(RayCastCalculator<T> calculator, Supplier<T> targetSupplier) {
            this.calculator = Objects.requireNonNull(calculator, "calculator");
            this.targetSupplier = Objects.requireNonNull(targetSupplier, "targetSupplier");
        }

        public BoxRaycastRequest<T> raycastPosition(Function<LocalPlayer, Vec3> position) {
            this.raycastPosition = Objects.requireNonNull(position, "position");
            return this;
        }

        private Vec3 getRaycastPosition(LocalPlayer player, Vec3 fallback) {
            if (raycastPosition == null) return fallback;
            int tick = Tasks.getTick();
            if (cachedRaycastPosition == null || lastPositionUpdate != tick) {
                lastPositionUpdate = tick;
                cachedRaycastPosition = raycastPosition.apply(player);
            }
            return cachedRaycastPosition;
        }

        @MustBeInvokedByOverriders
        @Override
        protected @Nullable Rotation calculateRotationPre(LocalPlayer player, Rotation currentModification) {
            T target = targetSupplier.get();
            if (target == null) return null;
            Vec3 pos = getRaycastPosition(player, player.position());
            return calculator.findRotation(pos, target, currentModification, player.getXRot(), player.getYRot());
        }

        @Override
        public RotationConstraint constraint(Vec3 pos, LocalPlayer player) {
            T target = targetSupplier.get();
            if (target == null) return RotationConstraint.IMPOSSIBLE;
            Vec3 origin = getRaycastPosition(player, pos);
            List<Vec3> eyes = calculator.getPotentialEyeHeights(origin).toList();
            return new BoxRotationConstraint(
                    calculator.getEffectiveBox(target), eyes, calculator.getReachDistance(target), () -> {
                        Rotation best = Rotation.from(calculator.getRaycast(origin, target));
                        if (!best.hasPitch()) return null;
                        return Rotation.from(best.getXRot(), best.getYaw(player.getYRot()));
                    });
        }

        @Override
        public boolean canUseRotation(Vec3 pos, LocalPlayer player, Rotation rotation) {
            T target = targetSupplier.get();
            return target != null
                    && calculator.canRayCast(
                            getRaycastPosition(player, pos),
                            target,
                            rotation.getPitch(player.getXRot()),
                            rotation.getYaw(player.getYRot()));
        }
    }

    private static final RayCastCalculator<AABB> BOX_CALCULATOR = new RayCastCalculator<>() {
        @Override
        public AABB getEffectiveBox(AABB target) {
            return target;
        }

        @Override
        public double getReachDistance(AABB val) {
            return 100.0D;
        }
    };

    public static BoxRaycastRequest<AABB> ofBox(Supplier<AABB> boxSupplier) {
        return new BoxRaycastRequest<>(BOX_CALCULATOR, boxSupplier);
    }

    public static LookDirectionRequest ofDirection(Supplier<Rotation> rotationSupplier) {
        return new LookDirectionRequest(rotationSupplier);
    }

    public static LookDirectionRequest ofRotation(Supplier<Rotation> rotationSupplier) {
        return new LookDirectionRequest(player -> rotationSupplier.get());
    }

    public static LookDirectionRequest ofDirection(Rotation rotation) {
        return new LookDirectionRequest(player -> rotation);
    }

    public static LookDirectionRequest ofDirection(Optional<Float> pitch, Optional<Float> yaw) {
        return new LookDirectionRequest(pitch, yaw);
    }

    public static LookDirectionRequest ofDirection(float pitch, float yaw) {
        return new LookDirectionRequest(Optional.of(pitch), Optional.of(yaw));
    }

    public static LookDirectionRequest ofLookDirection(Optional<Float> pitch, Optional<Float> yaw) {
        return new LookDirectionRequest(pitch, yaw);
    }

    public static LookDirectionRequest ofLookDirection(float pitch, float yaw) {
        return new LookDirectionRequest(Optional.of(pitch), Optional.of(yaw));
    }

    public static final class LookDirectionRequest extends RotationRequestImpl<Rotation> {
        private final Function<LocalPlayer, Rotation> rotationSupplier;

        public LookDirectionRequest() {
            this(Optional.empty(), Optional.empty());
        }

        public LookDirectionRequest(Supplier<Rotation> rotationSupplier) {
            this.rotationSupplier = (pl) -> rotationSupplier.get();
        }

        private LookDirectionRequest(Function<LocalPlayer, Rotation> rotationSupplier) {
            this.rotationSupplier = rotationSupplier;
        }

        public LookDirectionRequest(Optional<Float> pitch, Optional<Float> yaw) {
            this.rotationSupplier = (pl) -> {
                if (pitch.isEmpty() && yaw.isEmpty()) return null;
                return new Rotation(pitch.orElse(null), yaw.orElse(null));
            };
        }

        @Override
        protected @Nullable Rotation calculateRotationPre(LocalPlayer player, Rotation currentModification) {
            return rotationSupplier == null ? null : rotationSupplier.apply(player);
        }

        @Override
        public RotationConstraint constraint(Vec3 pos, LocalPlayer player) {
            Rotation desired = calculateRotationPre(player, Rotation.EMPTY);
            // 没有给出任何分量：无约束，视为全部可行
            if (desired == null) return RotationConstraint.FREE;
            return ExactRotationConstraint.of(desired.pitch(), desired.yaw());
        }

        @Override
        public boolean canUseRotation(Vec3 pos, LocalPlayer player, Rotation rotation) {
            Rotation desired = calculateRotationPre(player, Rotation.EMPTY);
            // 没有给出任何分量：无约束，视为全部可行
            if (desired == null) return true;
            return (!desired.hasPitch()
                            || Math.abs(Mth.wrapDegrees(
                                            desired.getPitch() - rotation.getPitch(player.getXRot())))
                                    < 0.001F)
                    && (!desired.hasYaw()
                            || Math.abs(Mth.wrapDegrees(desired.getYaw() - rotation.getYaw(player.getYRot())))
                                    < 0.001F);
        }
    }

    public static BoxRaycastRequest<BlockPos> ofBlock(Supplier<BlockPos> posSupplier) {
        return new BoxRaycastRequest<>(InteractExtra.INSTANCE, posSupplier);
    }

    public static BoxRaycastRequest<Entity> ofEntity(Supplier<Entity> entitySupplier) {
        return new BoxRaycastRequest<>(TargetSelector.INSTANCE, entitySupplier);
    }

    public static BoxRaycastRequest<Entity> ofEntity(Supplier<Entity> entitySupplier, int ticksLater) {
        int initialTick = Tasks.getTick();
        Entity initialTarget = entitySupplier.get();
        AABB initialBox =
                initialTarget == null ? null : TargetSelector.INSTANCE.getEffectiveBox(initialTarget, ticksLater);
        RayCastCalculator<Entity> calculator = new RayCastCalculator<>() {
            private int lastUpdate = initialTick;
            private Entity cachedTarget = initialTarget;
            private AABB cachedBox = initialBox;

            @Override
            public AABB getEffectiveBox(Entity target) {
                int tick = Tasks.getTick();
                if (cachedBox == null || lastUpdate != tick || cachedTarget != target) {
                    lastUpdate = tick;
                    cachedTarget = target;
                    cachedBox = TargetSelector.INSTANCE.getEffectiveBox(target, ticksLater);
                }
                return cachedBox;
            }

            @Override
            public double getReachDistance(Entity target) {
                return TargetSelector.INSTANCE.getReachDistance(target);
            }

            @Override
            public java.util.stream.Stream<Vec3> getPotentialEyeHeights(Vec3 pos) {
                return TargetSelector.INSTANCE.getPotentialEyeHeights(pos);
            }
        };
        return new BoxRaycastRequest<>(calculator, entitySupplier);
    }
}
