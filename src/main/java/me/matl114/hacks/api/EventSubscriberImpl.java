package me.matl114.hacks.api;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.events.channels.ListenerPoint;
import org.jetbrains.annotations.MustBeInvokedByOverriders;

public final class EventSubscriberImpl extends SubScriberImpl implements EventSubscriber {
    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {
        listener.registerHandler(registerReason(handler, REASON_LISTENER), p);
        registeredPoints.add(listener);
    }

    @Override
    public <W> void registerListener(ListenerPoint<W> listener, Predicate<W> handler, int p) {
        listener.registerHandler(registerReason(handler, REASON_LISTENER), p);
        registeredPoints.add(listener);
    }

    private final Set<ListenerPoint<?>> registeredPoints = new LinkedHashSet<>();

    @MustBeInvokedByOverriders
    public void registerAll() {}

    @MustBeInvokedByOverriders
    public void unregisterAll() {
        registeredPoints.forEach(s -> s.unregisterHandler(this::isOwner));
        registeredPoints.clear();
        clearReasons();
    }
}
