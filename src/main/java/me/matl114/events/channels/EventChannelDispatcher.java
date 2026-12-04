package me.matl114.events.channels;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import me.matl114.events.Event;

public class EventChannelDispatcher<T> extends EventChannel<T> {
    private static class MutableEntry<E> {
        final Iterator<E> iterator;
        E handler;

        MutableEntry(Iterator<E> iterator) {
            this.iterator = iterator;
            this.handler = iterator.next();
        }
    }

    public Function<Event<T>, ?> dispatcher;

    public Map<?, EventChannel<? extends T>> channels;

    public EventChannelDispatcher(Function<T, ?> dispatcher) {
        this.dispatcher = (event) -> dispatcher.apply(event.context());
        // avoid async events error
        this.channels = new ConcurrentHashMap<>();
    }

    public EventChannelDispatcher(Function<Event<T>, ?> dispatcher, boolean second) {
        this.dispatcher = dispatcher;
        // avoid async events error
        this.channels = new ConcurrentHashMap<>();
    }

    private final List<List<EntryPoint.H<Event<T>>>> THIS = List.of(this.handlers);

    protected List<List<EntryPoint.H<Event<T>>>> getEffectiveChannels(Event<T> event) {
        Object typeDispatch = dispatcher.apply(event);
        var channel = channels.get(typeDispatch);
        if (channel != null && !channel.isEmpty()) {
            if (super.isEmpty()) {
                return List.of((List) channel.handlers);
            } else {
                return List.of(this.handlers, (List) channel.handlers);
            }

        } else {
            return THIS;
        }
    }

    @Override
    public final boolean handleValue(Event<T> express) {
        var effective = getEffectiveChannels(express);
        if (effective.size() == 1) {
            var iter = effective.get(0).iterator();
            while (iter.hasNext()) {
                var entry = iter.next();
                if (!entry.test(express)) {
                    iter.remove();
                }
            }
            return true;
        } else if (effective.size() == 2) {
            var first = effective.get(0).iterator();
            var second = effective.get(1).iterator();
            EntryPoint.H<Event<T>> a = first.hasNext() ? first.next() : null;
            EntryPoint.H<Event<T>> b = second.hasNext() ? second.next() : null;
            int prioA = a != null ? a.priority : Integer.MAX_VALUE;
            int prioB = b != null ? b.priority : Integer.MAX_VALUE;
            while (a != null || b != null) {
                if (a != null && (b == null || prioA <= prioB)) {
                    if (!a.test(express)) first.remove();
                    a = first.hasNext() ? first.next() : null;
                    prioA = a != null ? a.priority : Integer.MAX_VALUE;
                } else {
                    if (!b.test(express)) second.remove();
                    b = second.hasNext() ? second.next() : null;
                    prioB = b != null ? b.priority : Integer.MAX_VALUE;
                }
            }
        } else if (effective.size() == 3) {
            var first = effective.get(0).iterator();
            var second = effective.get(1).iterator();
            var third = effective.get(2).iterator();
            EntryPoint.H<Event<T>> a = first.hasNext() ? first.next() : null;
            EntryPoint.H<Event<T>> b = second.hasNext() ? second.next() : null;
            EntryPoint.H<Event<T>> c = third.hasNext() ? third.next() : null;
            int prioA = a != null ? a.priority : Integer.MAX_VALUE;
            int prioB = b != null ? b.priority : Integer.MAX_VALUE;
            int prioC = c != null ? c.priority : Integer.MAX_VALUE;
            while (a != null || b != null || c != null) {
                if (a != null && (b == null || prioA <= prioB) && (c == null || prioA <= prioC)) {
                    if (!a.test(express)) first.remove();
                    a = first.hasNext() ? first.next() : null;
                    prioA = a != null ? a.priority : Integer.MAX_VALUE;
                } else if (b != null && (c == null || prioB <= prioC)) {
                    if (!b.test(express)) second.remove();
                    b = second.hasNext() ? second.next() : null;
                    prioB = b != null ? b.priority : Integer.MAX_VALUE;
                } else {
                    if (!c.test(express)) third.remove();
                    c = third.hasNext() ? third.next() : null;
                    prioC = c != null ? c.priority : Integer.MAX_VALUE;
                }
            }
        } else {
            PriorityQueue<MutableEntry<EntryPoint.H<Event<T>>>> queue =
                    new PriorityQueue<>((a, b) -> Integer.compare(a.handler.priority, b.handler.priority));
            for (var handlers : effective) {
                var iterator = handlers.iterator();
                if (iterator.hasNext()) queue.add(new MutableEntry<>(iterator));
            }
            while (!queue.isEmpty()) {
                var entry = queue.poll();
                if (!entry.handler.test(express)) entry.iterator.remove();
                if (entry.iterator.hasNext()) {
                    entry.handler = entry.iterator.next();
                    queue.add(entry);
                }
            }
        }
        return true;
    }

    public <W extends T> EventChannel<W> getChannel(Object val) {
        return (EventChannel<W>) ((Map) this.channels).computeIfAbsent(val, (v) -> new EventChannel<>());
    }

    public boolean isEmpty() {
        return super.isEmpty() && channels.isEmpty();
    }
}
