package me.matl114.events.channels;

import java.util.NoSuchElementException;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Holds handlers sorted by priority, in a linked list guarded by the lock of this.
 *
 * <p>A walk ({@link Iter}, opened by {@link #iter()} and closed by try-with-resources) holds the lock only to step from
 * one node to the next, never while a handler runs, so a handler may register or unregister handlers, itself included,
 * while an event is dispatched:
 *
 * <ul>
 *   <li>a handler removed meanwhile is only marked removed and skipped; the nodes are unlinked once no walk is running,
 *       so a walk never stands on an unlinked node;
 *   <li>a handler added meanwhile is called by the running walk if it was inserted after the walk's position, that is
 *       if its priority is not lower than the priority of the handler being dispatched.
 * </ul>
 */
public abstract class EntryPoint<W> {
    protected static final class H<T> implements Predicate<T> {
        final int priority;
        final Object value;
        // guarded by the lock of the entry point; kept when the node is unlinked
        H<T> next;
        // written under the lock of the entry point, read without it by dispatch
        volatile boolean removed = false;

        H(int priority, Object value) {
            this.priority = priority;
            this.value = value;
        }

        @Override
        public boolean test(T t) {
            if (value instanceof Consumer con) {
                con.accept(t);
                return true;
            } else if (value instanceof Predicate pred) {
                return pred.test(t);
            } else return false;
        }
    }

    // sentinel, never dispatched
    private final H<W> head = new H<>(Integer.MIN_VALUE, null);
    // guarded by this: walks running now; nodes are unlinked only when it is 0
    private int walking = 0;
    // guarded by this: some removed node is still linked
    private boolean dirty = false;
    // handlers not removed; written under the lock of this
    private volatile int size = 0;

    public void registerHandler(Predicate<W> val) {
        registerHandlerInternal(val, 0);
    }

    public void registerHandler(Consumer<W> val) {
        registerHandlerInternal(val, 0);
    }

    public void registerHandler(Consumer<W> val, int p) {
        registerHandlerInternal(val, p);
    }

    public void registerHandler(Predicate<W> val, int p) {
        registerHandlerInternal(val, p);
    }

    private synchronized void registerHandlerInternal(Object val, int p) {
        // after every handler of a lower or the same priority, so a walk at a handler of the same priority still meets
        // it
        H<W> pred = head;
        while (pred.next != null && pred.next.priority <= p) {
            pred = pred.next;
        }
        H<W> node = new H<>(p, val);
        node.next = pred.next;
        pred.next = node;
        ++size;
    }

    public void unregisterPredicate(Predicate<Predicate<W>> p) {
        removeMatching(h -> h.value instanceof Predicate pd && p.test(pd));
    }

    public void unregisterConsumer(Predicate<Consumer<W>> p) {
        removeMatching(h -> h.value instanceof Consumer pd && p.test(pd));
    }

    public void unregisterHandler(Predicate p) {
        removeMatching(h -> p.test(h.value));
    }

    private synchronized void removeMatching(Predicate<H<W>> filter) {
        // the filter may register or unregister handlers (the lock is reentrant): walk so that nothing is unlinked
        ++walking;
        try {
            for (H<W> h = head.next; h != null; h = h.next) {
                if (!h.removed && filter.test(h)) {
                    markRemoved(h);
                }
            }
        } finally {
            endWalk();
        }
    }

    private synchronized void removeHandler(H<W> h) {
        if (h.removed) return;
        markRemoved(h);
        if (walking == 0) unlinkRemoved();
    }

    // under the lock of this
    private void markRemoved(H<W> h) {
        h.removed = true;
        --size;
        dirty = true;
    }

    // under the lock of this, with no walk running
    private void unlinkRemoved() {
        H<W> pred = head;
        for (H<W> h = head.next; h != null; h = h.next) {
            if (h.removed) {
                pred.next = h.next;
            } else {
                pred = h;
            }
        }
        dirty = false;
    }

    protected static final class Iter<W> implements AutoCloseable {
        private final EntryPoint<W> owner;
        // the handler last returned by next, or the head
        private H<W> position;
        // what hasNext read last, null when it found none or next has taken it
        private H<W> peeked;
        // peeked holds what hasNext read and next has not taken
        private boolean read = false;
        private boolean closed = false;

        // begin
        private Iter(EntryPoint<W> owner) {
            this.owner = owner;
            this.position = owner.beginWalk();
        }

        public boolean hasNext() {
            if (closed) throw new IllegalStateException("walk closed");
            peeked = owner.nextLive(position);
            read = true;
            return peeked != null;
        }

        public H<W> peek() {
            return peeked;
        }

        public H<W> next() {
            if (!read) hasNext();
            H<W> h = peeked;
            if (h == null) throw new NoSuchElementException();
            position = h;
            peeked = null;
            read = false;
            return h;
        }

        // end
        @Override
        public void close() {
            if (!closed) {
                closed = true;
                owner.endWalk();
            }
        }
    }

    /** Begins a walk over the handlers; close it, by try-with-resources. */
    protected final Iter<W> iter() {
        return new Iter<>(this);
    }

    // returns the position before the first handler; every call must be followed by one call of endWalk
    private synchronized H<W> beginWalk() {
        ++walking;
        return head;
    }

    // the first handler after position that is not removed, or null
    private synchronized H<W> nextLive(H<W> position) {
        H<W> h = position.next;
        while (h != null && h.removed) {
            h = h.next;
        }
        return h;
    }

    private synchronized void endWalk() {
        if (--walking == 0 && dirty) {
            unlinkRemoved();
        }
    }

    // calls h, a handler a walk reached, with value, unless it was removed meanwhile; removes it when it returns false
    protected final void dispatch(H<W> h, W value) {
        if (h.removed) return;
        if (!h.test(value)) {
            removeHandler(h);
        }
    }

    public abstract boolean handleValue(W express);

    public boolean isEmpty() {
        return size == 0;
    }
}
