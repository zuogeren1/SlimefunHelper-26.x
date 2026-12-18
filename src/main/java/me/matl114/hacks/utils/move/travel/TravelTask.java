package me.matl114.hacks.utils.move.travel;

import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.hacks.api.EventSubscriber;
import me.matl114.hacks.utils.entity.LegalMovementManager;

/**
 * One travel run, created by {@link TravelInfo#createTask()} and driven by {@link
 * me.matl114.hacks.modules.move.TravelManager}. The movement modifier stages and the tick hooks are forwarded only
 * while the travel is running and not paused.
 *
 * <p>Lifecycle: {@link #onStart} then {@link #registerAll()}; any number of {@link #onPause()} / {@link #onResume()}
 * (replenishing, reconnecting); then, when it arrives, {@link #onFinish()}; then {@link #unregisterAll()} and {@link
 * #onStop()}. A paused task keeps its listeners
 * and stays held by the manager; it is stopped like a running one when cancelled or replaced.
 *
 * <p>A task that listens to other events holds its own {@link me.matl114.hacks.api.EventSubscriberImpl} and delegates
 * {@link #registerListener(ListenerPoint, Consumer, int)} and {@link #unregisterAll()} to it, then registers its
 * listeners in {@link #registerAll()}. Its listeners stay registered while paused, so they check {@link #isPause()}
 * themselves.
 */
public interface TravelTask extends LegalMovementManager.MovementModifier, EventSubscriber {
    /** Called once when the task starts. */
    default void onStart(TravelInfo info) {}

    /**
     * Called on every client pre tick while the travel is running.
     *
     * @return true when the travel should end; an arrival is finished through {@link
     *     me.matl114.hacks.modules.move.TravelManager#finish} instead
     */
    boolean onPreTick(Event<Void> event);

    /** Called on every client post tick while the travel is running. */
    default void onPostTick(Event<Void> event) {}

    /** Called when the task is suspended (replenishing, disconnected); its listeners stay registered. */
    void onPause();

    /** Called when a paused task continues. */
    void onResume();

    boolean isPause();

    /**
     * Called once when the travel arrives, after the stats are printed and before {@link #unregisterAll()} and {@link
     * #onStop()}; not called when it ends otherwise.
     */
    default void onFinish() {}

    /** Called once when the task ends, arrived or not, after {@link #unregisterAll()}. */
    default void onStop() {}

    /** Registers nothing by default: a task that listens to events delegates this to its own subscriber. */
    @Override
    default <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {}

    /** Registers the task's listeners; called after {@link #onStart}. */
    @Override
    default void registerAll() {}

    /** Removes every listener {@link #registerAll()} registered; called before {@link #onStop}. */
    @Override
    default void unregisterAll() {}
}
