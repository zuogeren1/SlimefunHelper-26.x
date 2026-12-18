package me.matl114.hacks.api;

import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.events.Event;
import me.matl114.events.channels.ListenerPoint;

public interface EventSubscriber extends Subscriber {

    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p);

    default <W> void registerListener(ListenerPoint<W> listener, Predicate<W> handler, int p) {
        listener.registerHandler(handler, p);
    }

    default <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler) {
        registerListener(listener, handler, 0);
    }

    default <W> void registerListener(ListenerPoint<W> listener, Predicate<W> handler) {
        registerListener(listener, handler, 0);
    }

    default <W extends Event<?>> void registerListener(ListenerPoint<W> listener, Runnable handler) {
        registerListener(listener, handler, 0, false);
    }

    default <W extends Event<?>> void registerListener(ListenerPoint<W> listener, Runnable handler, int p) {
        registerListener(listener, handler, p, false);
    }

    default <W extends Event<?>> void registerListener(
            ListenerPoint<W> listener, Runnable handler, boolean ignoreCancelled) {
        registerListener(listener, handler, 0, ignoreCancelled);
    }

    default <W extends Event<?>> void registerListener(
            ListenerPoint<W> listener, Runnable handler, int p, boolean ignoreCancelled) {
        registerListener(
                listener,
                (eve) -> {
                    if (ignoreCancelled && eve.isCancelled()) {
                        return;
                    }
                    handler.run();
                },
                p);
    }
}
