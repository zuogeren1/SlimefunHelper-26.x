package me.matl114.events.channels;

import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import me.matl114.events.Event;

public class EventChannelDispatcher<T> extends EventChannel<T> {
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

    private final List<EntryPoint<Event<T>>> THIS = List.of(this);

    /** The entry points whose handlers receive {@code event}, merged by priority. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    protected List<EntryPoint<Event<T>>> getEffectiveChannels(Event<T> event) {
        Object typeDispatch = dispatcher.apply(event);
        var channel = channels.get(typeDispatch);
        if (channel != null && !channel.isEmpty()) {
            if (super.isEmpty()) {
                return List.of((EntryPoint) channel);
            } else {
                return List.of(this, (EntryPoint) channel);
            }

        } else {
            return THIS;
        }
    }

    // Merges the walks of the entry points by priority; on the same priority the earlier entry point goes first.
    // Each walk keeps the handler it peeked, and step checks it again only when it is chosen: a peeked
    // handler removed meanwhile is skipped, and one added before it is chosen again by priority. A walk that found no
    // handler is read again only when all of them found none, so a handler added to it meanwhile is still called, but
    // maybe out of order with the handlers of the other entry points.
    @Override
    public final boolean handleValue(Event<T> express) {
        var effective = getEffectiveChannels(express);
        switch (effective.size()) {
            case 1 -> {
                EntryPoint<Event<T>> sa = effective.get(0);
                try (Iter<Event<T>> a = sa.iter()) {
                    while (a.hasNext()) {
                        sa.dispatch(a.next(), express);
                    }
                }
            }
            case 2 -> {
                EntryPoint<Event<T>> sa = effective.get(0), sb = effective.get(1);
                try (Iter<Event<T>> a = sa.iter();
                        Iter<Event<T>> b = sb.iter()) {
                    while (true) {
                        H<Event<T>> ha = a.peek(), hb = b.peek();
                        if (ha != null && (hb == null || ha.priority <= hb.priority)) {
                            step(sa, a, express);
                        } else if (hb != null) {
                            step(sb, b, express);
                        } else if (!(a.hasNext() | b.hasNext())) {
                            break;
                        }
                    }
                }
            }
            case 3 -> {
                EntryPoint<Event<T>> sa = effective.get(0), sb = effective.get(1), sc = effective.get(2);
                try (Iter<Event<T>> a = sa.iter();
                        Iter<Event<T>> b = sb.iter();
                        Iter<Event<T>> c = sc.iter()) {
                    while (true) {
                        H<Event<T>> ha = a.peek(), hb = b.peek(), hc = c.peek();
                        if (ha != null
                                && (hb == null || ha.priority <= hb.priority)
                                && (hc == null || ha.priority <= hc.priority)) {
                            step(sa, a, express);
                        } else if (hb != null && (hc == null || hb.priority <= hc.priority)) {
                            step(sb, b, express);
                        } else if (hc != null) {
                            step(sc, c, express);
                        } else if (!(a.hasNext() | b.hasNext() | c.hasNext())) {
                            break;
                        }
                    }
                }
            }
            default -> dispatchQueued(effective, express);
        }
        return true;
    }

    // Calls the handler it peeked if it is still its next one, then peeks the next one. If the next one changed
    // meanwhile (removed, or another added before it), calls nothing and only peeks it, so the caller chooses again.
    private static <E> void step(EntryPoint<E> source, Iter<E> it, E value) {
        H<E> expected = it.peek();
        if (it.hasNext() && it.peek() == expected) {
            source.dispatch(it.next(), value);
            it.hasNext();
        }
    }

    @SuppressWarnings("unchecked")
    private static <E> void dispatchQueued(List<EntryPoint<E>> effective, E express) {
        int n = effective.size();
        Iter<E>[] its = new Iter[n];
        int opened = 0;
        try {
            for (; opened < n; ++opened) {
                its[opened] = effective.get(opened).iter();
            }
            // indices of the walks that peeked a handler, by its priority, then by index
            PriorityQueue<Integer> queue = new PriorityQueue<>(n, (x, y) -> {
                int c = Integer.compare(its[x].peek().priority, its[y].peek().priority);
                return c != 0 ? c : Integer.compare(x, y);
            });
            while (true) {
                if (queue.isEmpty()) {
                    // every walk found no handler: read them all again
                    for (int i = 0; i < n; ++i) {
                        if (its[i].hasNext()) queue.add(i);
                    }
                    if (queue.isEmpty()) break;
                }
                // the peeked handler of a walk changes only while it is out of the queue
                int i = queue.poll();
                step(effective.get(i), its[i], express);
                if (its[i].peek() != null) queue.add(i);
            }
        } finally {
            for (int i = 0; i < opened; ++i) {
                its[i].close();
            }
        }
    }

    public <W extends T> EventChannel<W> getChannel(Object val) {
        return (EventChannel<W>) ((Map) this.channels).computeIfAbsent(val, (v) -> new EventChannel<>());
    }

    public boolean isEmpty() {
        return super.isEmpty() && channels.isEmpty();
    }
}
