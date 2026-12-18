package me.matl114.hacks.utils.move.travel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.collections.MutableRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * What a travel should do: the factory of the task that runs it, its destination, whether it may stop to replenish,
 * whether it logs out when it arrives, and the mutable parameters of its mode. Also holds the runtime state {@link
 * me.matl114.hacks.modules.move.TravelManager} keeps for the run.
 */
public class TravelInfo {
    private static final Minecraft mc = Minecraft.getInstance();

    private final Supplier<? extends TravelTask> taskFactory;
    private final Optional<Vec3> destination;
    private boolean allowReplenish;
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
            Optional<Vec3> destination,
            boolean allowReplenish,
            boolean log,
            MutableRecord params) {
        this.taskFactory = taskFactory;
        this.destination = destination;
        this.allowReplenish = allowReplenish;
        this.log = log;
        this.params = params;
    }

    public TravelInfo(Supplier<? extends TravelTask> taskFactory, Optional<Vec3> destination) {
        this(taskFactory, destination, false, false, new MutableRecord(new ArrayList<>(), new HashMap<>()));
    }

    /** A new task to run this travel. */
    public TravelTask createTask() {
        return taskFactory.get();
    }

    public Optional<Vec3> getDestination() {
        return destination;
    }

    /** Whether the travel may land to replenish elytras, totems and fireworks. */
    public boolean isAllowReplenish() {
        return allowReplenish;
    }

    public TravelInfo setAllowReplenish(boolean allowReplenish) {
        this.allowReplenish = allowReplenish;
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

    public Vec3 getCurrentFlyingTarget() {
        return destination.orElseGet(() -> {
            Vec3 playerPos = mc.player.position();
            Vec3 horizontal = EntityUtils.pitchYawToRotation(0, mc.player.getYRot());
            return playerPos.add(horizontal.scale(10000)).with(Direction.Axis.Y, playerPos.y());
        });
    }

    public boolean shouldNotRun() {
        return mc.player == null || stop;
    }
}
