package me.matl114.hacks.utils.move.travel;

import javax.annotation.Nullable;
import me.matl114.hacks.modules.move.TravelManager;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.MustBeInvokedByOverriders;

/**
 * Base of the travel tasks: holds the {@link TravelInfo} of the run, the pause state and the height state machine of
 * the task, and checks the arrival.
 *
 * <p>The info is set by {@link #onStart} and cleared by {@link #unregisterAll()}, when the task ends; it is kept while
 * the task is paused.
 */
public abstract class AbstractTravelTask implements TravelTask {
    protected static final Minecraft mc = Minecraft.getInstance();

    // keys of the parameters in TravelInfo#getParams(): a value may be a Supplier, which TravelInfo#getOr resolves
    // on every read so a config change applies to a running travel. Each task declares the keys it reads.
    public static final String MIN_HEIGHT = "min-height";
    public static final String MAX_HEIGHT = "max-height";

    // horizontal distance to the target, squared, under which the travel has arrived
    private static final double ARRIVAL_DISTANCE_SQ = 900;

    @Nullable
    private TravelInfo info;

    private boolean paused = false;

    // height states, against the band [MIN_HEIGHT, MAX_HEIGHT]: too low climbs to above the max height, too high
    // descends to below it, and stable leaves the band either way
    protected static final int HEIGHT_TOO_LOW = 0;
    protected static final int HEIGHT_TOO_HIGH = 1;
    protected static final int HEIGHT_STABLE = 2;

    // the height the next step of the height machine reads
    private double heightY;

    /** The height state machine of this task, stepped by {@link #updateHeightState(double)}. */
    protected final StateMachine heightMachine = new StateMachine(
            HEIGHT_STABLE,
            this::onHeightUpdate,
            AbstractTravelTask::holdHeightState,
            AbstractTravelTask::holdHeightState,
            AbstractTravelTask::holdHeightState);

    /** The info of the run; null before {@link #onStart} and after {@link #unregisterAll()}. */
    @Nullable
    protected final TravelInfo getInfo() {
        return info;
    }

    private void setInfo(@Nullable TravelInfo info) {
        this.info = info;
    }

    /** Where the player is against the height band, as this task tracks it: one of the {@code HEIGHT_} states. */
    protected final int getHeightState() {
        return heightMachine.getState();
    }

    /** Moves the height state on to height {@code y}. */
    protected final void updateHeightState(double y) {
        if (info == null) return;
        heightY = y;
        heightMachine.step();
    }

    private int onHeightUpdate(StateMachine machine, int state) {
        int maxHeight = info.getInt(MAX_HEIGHT, 400);
        int minHeight = info.getInt(MIN_HEIGHT, 256);
        return switch (state) {
            case HEIGHT_TOO_LOW -> heightY > maxHeight ? HEIGHT_TOO_HIGH : state;
            case HEIGHT_TOO_HIGH -> heightY < maxHeight ? HEIGHT_STABLE : state;
            default -> heightY < minHeight ? HEIGHT_TOO_LOW : heightY > maxHeight ? HEIGHT_TOO_HIGH : state;
        };
    }

    // the height states have no action: the task reads the state
    private static int holdHeightState(StateMachine machine) {
        machine.markForEndState();
        return machine.getState();
    }

    /** The height state at height {@code y}, from the band alone. */
    private int heightStateOf(TravelInfo info, double y) {
        if (y < info.getInt(MIN_HEIGHT, 256)) return HEIGHT_TOO_LOW;
        if (y > info.getInt(MAX_HEIGHT, 400)) return HEIGHT_TOO_HIGH;
        return HEIGHT_STABLE;
    }

    /** Sets the info, and the height state from the player's height. */
    @Override
    @MustBeInvokedByOverriders
    public void onStart(TravelInfo info) {
        setInfo(info);
        heightMachine.setState(mc.player != null ? heightStateOf(info, mc.player.getY()) : HEIGHT_STABLE);
    }

    @Override
    @MustBeInvokedByOverriders
    public void unregisterAll() {
        setInfo(null);
    }

    @Override
    public final boolean isPause() {
        return paused;
    }

    @Override
    @MustBeInvokedByOverriders
    public void onPause() {
        paused = true;
    }

    @Override
    @MustBeInvokedByOverriders
    public void onResume() {
        paused = false;
    }

    /**
     * Finishes the travel through {@link TravelManager#finish} if the player arrived.
     *
     * @return true when the travel has ended: arrived now, or already ended before
     */
    protected final boolean checkFinish() {
        TravelInfo current = getInfo();
        if (current == null) return true;
        if (mc.player.position().subtract(current.getCurrentFlyingTarget()).horizontalDistanceSqr()
                < ARRIVAL_DISTANCE_SQ) {
            TravelManager.INSTANCE.finish(current);
            return true;
        }
        return false;
    }
}
