package me.matl114.hacks.utils.move.travel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.modules.move.TravelManager.ReplenishAction;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.collections.MutableRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * What a travel should do: the factory of the task that runs it, its destination, what it does when it runs low,
 * whether it logs out when it arrives, and the mutable parameters of its mode. Also holds the runtime state {@link
 * me.matl114.hacks.modules.move.TravelManager} keeps for the run.
 */
public class TravelInfo {
    private static final Minecraft mc = Minecraft.getInstance();

    private final Supplier<? extends TravelTask> taskFactory;
    private final Destination destination;
    private ReplenishAction replenishAction;
    private boolean log;
    private boolean outputStats = false;
    private final MutableRecord params;
    private final CompletableFuture<TravelInfo> finishFuture = new CompletableFuture<>();
    private final CompletableFuture<TravelInfo> cancelFuture = new CompletableFuture<>();

    // runtime state, managed by TravelManager
    public long startingTime;
    public Vec3 startPos;
    public boolean stop = false;
    public Object owner;

    /**
     * @param taskFactory creates a new task of the travel's type on every call
     */
    public TravelInfo(
            Supplier<? extends TravelTask> taskFactory,
            Destination destination,
            ReplenishAction replenishAction,
            boolean log,
            MutableRecord params) {
        this.taskFactory = taskFactory;
        this.destination = Objects.requireNonNull(destination, "destination");
        this.replenishAction = Objects.requireNonNull(replenishAction, "replenishAction");
        this.log = log;
        this.params = params;
    }

    public TravelInfo(Supplier<? extends TravelTask> taskFactory, Destination destination) {
        this(
                taskFactory,
                destination,
                ReplenishAction.NONE,
                false,
                new MutableRecord(new ArrayList<>(), new HashMap<>()));
    }

    /** A new task to run this travel. */
    public TravelTask createTask() {
        return taskFactory.get();
    }

    public Destination getDestination() {
        return destination;
    }

    /** What the travel does when its elytras or fireworks run low: nothing, land to replenish, or log out. */
    public ReplenishAction getReplenishAction() {
        return replenishAction;
    }

    public TravelInfo setReplenishAction(ReplenishAction replenishAction) {
        this.replenishAction = Objects.requireNonNull(replenishAction, "replenishAction");
        return this;
    }

    /** Whether the travel logs out (disconnects) when it arrives. */
    public boolean isLog() {
        return log;
    }

    public TravelInfo setLog(boolean log) {
        this.log = log;
        return this;
    }

    /** Whether the travel stats are printed when it finishes or is cancelled; false by default. */
    public boolean isOutputStats() {
        return outputStats;
    }

    public TravelInfo setOutputStats(boolean outputStats) {
        this.outputStats = outputStats;
        return this;
    }

    /** Completed by {@link me.matl114.hacks.modules.move.TravelManager} when the travel arrives. */
    public CompletableFuture<TravelInfo> getFinishFuture() {
        return finishFuture;
    }

    /**
     * Completed by {@link me.matl114.hacks.modules.move.TravelManager} when the travel ends without arriving:
     * cancelled, stopped or replaced.
     */
    public CompletableFuture<TravelInfo> getCancelFuture() {
        return cancelFuture;
    }

    public MutableRecord getParams() {
        return params;
    }

    /** Sets a parameter; a {@link Supplier} value is resolved on every read. */
    public TravelInfo param(String key, Object value) {
        if (!params.fields.contains(key)) {
            params.fields.add(key);
        }
        params.set(key, value);
        return this;
    }

    /** Sets a parameter read from {@code supplier} on every access, so it follows a config change. */
    public TravelInfo liveParam(String key, Supplier<?> supplier) {
        return param(key, supplier);
    }

    /**
     * The parameter {@code key}, resolving a {@link Supplier} value, if it is of the class of {@code defaultValue}
     * (the declaring class for an enum constant); otherwise, or when absent, {@code defaultValue}.
     */
    @SuppressWarnings("unchecked")
    public <T> T getOr(String key, T defaultValue) {
        Objects.requireNonNull(defaultValue, "defaultValue: use getOr(key, type, defaultValue) for a null default");
        Class<?> type =
                defaultValue instanceof Enum<?> constant ? constant.getDeclaringClass() : defaultValue.getClass();
        return getOr(key, (Class<? super T>) type, defaultValue);
    }

    /**
     * The parameter {@code key}, resolving a {@link Supplier} value, if it is an instance of {@code type}; otherwise,
     * or when absent, {@code defaultValue}.
     */
    @SuppressWarnings("unchecked")
    public <T> T getOr(String key, Class<? super T> type, @Nullable T defaultValue) {
        Object value = params.get(key);
        if (value instanceof Supplier<?> supplier) {
            value = supplier.get();
        }
        return type.isInstance(value) ? (T) value : defaultValue;
    }

    public int getInt(String key, int defaultValue) {
        return getOr(key, Integer.class, defaultValue);
    }

    public double getDouble(String key, double defaultValue) {
        return getOr(key, Double.class, defaultValue);
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        return getOr(key, Boolean.class, defaultValue);
    }

    public void onStart(Object owner, Vec3 startPos) {
        startingTime = System.currentTimeMillis();
        stop = false;
        this.owner = owner;
        this.startPos = startPos;
    }

    /** The point the travel flies towards now: {@link Destination#samplePos()} of its destination. */
    public Vec3 getCurrentFlyingTarget() {
        return destination.samplePos();
    }

    /** Whether the travel has arrived: {@link Destination#isFinished()} of its destination. */
    public boolean isArrived() {
        return destination.isFinished();
    }

    public boolean shouldNotRun() {
        return mc.player == null || stop;
    }

    /** Where a travel goes. Sampled every tick by the running task; both methods need {@code mc.player}. */
    public interface Destination {
        /** Horizontal distance to a point within which it counts as reached. */
        double ARRIVAL_DISTANCE = 64;

        /** The point to fly towards now. */
        Vec3 samplePos();

        /** Whether the travel has arrived and should finish. */
        boolean isFinished();

        /** No destination: flies ahead along the player's yaw and never finishes. */
        static Destination none() {
            return None.INSTANCE;
        }

        /** No destination: flies ahead along the fixed {@code yaw} and never finishes. */
        static Destination rotation(float yaw) {
            return new Rotation(yaw);
        }

        static Destination single(Vec3 pos) {
            return new Single(pos);
        }

        /** Flies through {@code points} in order; finishes when the last is reached. */
        static Destination queue(List<Vec3> points) {
            return new Queue(points);
        }

        /** Whether the player is within {@link #ARRIVAL_DISTANCE} of {@code pos} horizontally. */
        static boolean isReached(Vec3 pos) {
            return mc.player != null
                    && mc.player.position().subtract(pos).horizontalDistanceSqr() < ARRIVAL_DISTANCE * ARRIVAL_DISTANCE;
        }
    }

    /** {@link Destination#none()}. */
    public static final class None implements Destination {
        private static final None INSTANCE = new None();

        private None() {}

        @Override
        public Vec3 samplePos() {
            Vec3 playerPos = mc.player.position();
            Vec3 horizontal = EntityUtils.pitchYawToRotation(0, mc.player.getYRot());
            return playerPos.add(horizontal.scale(10000)).with(Direction.Axis.Y, playerPos.y());
        }

        @Override
        public boolean isFinished() {
            return false;
        }
    }

    /** {@link Destination#rotation(float)}. */
    public record Rotation(float yaw) implements Destination {
        public Rotation {
            yaw = Mth.wrapDegrees(yaw);
        }

        @Override
        public Vec3 samplePos() {
            Vec3 playerPos = mc.player.position();
            Vec3 horizontal = EntityUtils.pitchYawToRotation(0, yaw);
            return playerPos.add(horizontal.scale(10000)).with(Direction.Axis.Y, playerPos.y());
        }

        @Override
        public boolean isFinished() {
            return false;
        }
    }

    /** {@link Destination#single(Vec3)}. */
    public record Single(Vec3 pos) implements Destination {
        public Single {
            Objects.requireNonNull(pos, "pos");
        }

        @Override
        public Vec3 samplePos() {
            return pos;
        }

        @Override
        public boolean isFinished() {
            return Destination.isReached(pos);
        }
    }

    /** {@link Destination#queue(List)}: moves on to the next point once the current one is reached. */
    public static final class Queue implements Destination {
        private final List<Vec3> points;
        private int index = 0;

        public Queue(List<Vec3> points) {
            if (points.isEmpty()) throw new IllegalArgumentException("points is empty");
            this.points = List.copyOf(points);
        }

        public List<Vec3> getPoints() {
            return points;
        }

        /** The index in {@link #getPoints()} of the point flown towards now. */
        public int getIndex() {
            return index;
        }

        // skips the reached points, never past the last
        private void advance() {
            while (index < points.size() - 1 && Destination.isReached(points.get(index))) {
                index++;
            }
        }

        @Override
        public Vec3 samplePos() {
            advance();
            return points.get(index);
        }

        @Override
        public boolean isFinished() {
            advance();
            return index == points.size() - 1 && Destination.isReached(points.get(index));
        }
    }
}
