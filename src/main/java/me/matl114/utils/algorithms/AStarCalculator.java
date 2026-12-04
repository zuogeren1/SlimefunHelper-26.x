package me.matl114.utils.algorithms;

import java.util.Arrays;
import java.util.function.LongFunction;

/** Reusable bounded A* search over primitive long keys. */
public final class AStarCalculator<S> {
    /** Receives an edge without allocating an edge object. */
    @FunctionalInterface
    public interface NeighborSink {
        void accept(long key, double cost, int moveTag);
    }
    /** Generates edges from a node. */
    @FunctionalInterface
    public interface NeighborGenerator<S> {
        void neighbors(long key, S state, NeighborSink sink);
    }
    /** Estimates remaining cost. */
    @FunctionalInterface
    public interface Heuristic<S> {
        double estimate(long key, S state);
    }
    /** Identifies the goal. */
    @FunctionalInterface
    public interface GoalTest<S> {
        boolean isGoal(long key, S state);
    }
    /** Measures closeness to the requested target. */
    @FunctionalInterface
    public interface TargetDistance<S> {
        double distance(long key, S state);
    }
    /** Search outcome. */
    public enum Result {
        FOUND,
        PARTIAL,
        UNREACHABLE
    }

    private final int capacity;
    private final int hashShift;
    private final long[] keys;
    private final Object[] states;
    private final double[] g;
    private final double[] f;
    private final int[] parent;
    private final int[] move;
    private final int[] heapPos;
    private final int[] closedStamp;
    private final int[] heap;
    private final int[] slots;
    private final int[] slotStamp;
    private final int[] path = new int[256];
    private final NeighborSink sink = new RelaxationSink();
    private LongFunction<S> stateGetter;
    private NeighborGenerator<S> neighbors;
    private Heuristic<S> heuristic;
    private GoalTest<S> goal;
    private TargetDistance<S> targetDistance;
    private int maxExpansions = 4000;
    private long budgetNanos = 800_000;
    private int generation;
    private int size;
    private int heapSize;
    private int current;
    private int best;
    private double bestDistance;
    private int pathLength;
    private boolean touchedBoundary;
    private boolean limited;
    private boolean full;
    private long lastNanos;
    private int lastExpansions;

    /** Allocate all search storage once. */
    public AStarCalculator(int capacity) {
        if (capacity < 2 || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("capacity must be a power of two");
        }
        this.capacity = capacity;
        this.hashShift = 64 - Integer.numberOfTrailingZeros(capacity);
        keys = new long[capacity];
        states = new Object[capacity];
        g = new double[capacity];
        f = new double[capacity];
        parent = new int[capacity];
        move = new int[capacity];
        heapPos = new int[capacity];
        closedStamp = new int[capacity];
        heap = new int[capacity + 1];
        slots = new int[capacity];
        slotStamp = new int[capacity];
    }

    /** Set the state lookup. */
    public AStarCalculator<S> stateGetter(LongFunction<S> value) {
        stateGetter = value;
        return this;
    }
    /** Set edge generation. */
    public AStarCalculator<S> neighbors(NeighborGenerator<S> value) {
        neighbors = value;
        return this;
    }
    /** Set the heuristic. */
    public AStarCalculator<S> heuristic(Heuristic<S> value) {
        heuristic = value;
        return this;
    }
    /** Set the goal predicate. */
    public AStarCalculator<S> goal(GoalTest<S> value) {
        goal = value;
        return this;
    }
    /** Set the target distance. */
    public AStarCalculator<S> targetDistance(TargetDistance<S> value) {
        targetDistance = value;
        return this;
    }
    /** Set the expansion limit. */
    public AStarCalculator<S> maxExpansions(int value) {
        maxExpansions = value;
        return this;
    }
    /** Set the time budget. */
    public AStarCalculator<S> budgetNanos(long value) {
        budgetNanos = value;
        return this;
    }

    /** Search from a packed key. */
    public Result search(long startKey) {
        long began = System.nanoTime();
        if (++generation == 0) {
            Arrays.fill(slotStamp, 0);
            Arrays.fill(closedStamp, 0);
            generation = 1;
        }
        size = 0;
        heapSize = 0;
        pathLength = 0;
        touchedBoundary = false;
        limited = false;
        full = false;
        lastExpansions = 0;
        S start = stateGetter.apply(startKey);
        if (start == null) {
            lastNanos = System.nanoTime() - began;
            return Result.UNREACHABLE;
        }
        int startIndex = insert(startKey, start);
        g[startIndex] = 0;
        f[startIndex] = heuristic.estimate(startKey, start);
        parent[startIndex] = -1;
        move[startIndex] = -1;
        push(startIndex);
        best = startIndex;
        bestDistance = Double.POSITIVE_INFINITY;
        while (heapSize > 0) {
            if (lastExpansions >= maxExpansions
                    || full
                    || (lastExpansions > 0 && (lastExpansions & 31) == 0 && System.nanoTime() - began >= budgetNanos)) {
                limited = true;
                break;
            }
            current = pop();
            closedStamp[current] = generation;
            @SuppressWarnings("unchecked")
            S state = (S) states[current];
            double distance = targetDistance.distance(keys[current], state);
            if (distance < bestDistance || (distance == bestDistance && g[current] < g[best])) {
                best = current;
                bestDistance = distance;
            }
            if (goal.isGoal(keys[current], state)) {
                buildPath(current);
                lastNanos = System.nanoTime() - began;
                return Result.FOUND;
            }
            lastExpansions++;
            neighbors.neighbors(keys[current], state, sink);
        }
        Result result = limited || touchedBoundary ? Result.PARTIAL : Result.UNREACHABLE;
        // The path to the closest node is kept for UNREACHABLE too, so callers can still head as close as possible.
        buildPath(best);
        lastNanos = System.nanoTime() - began;
        return result;
    }

    private int slot(long key) {
        // Fibonacci hashing on the high bits: every key bit (e.g. all BlockPos.asLong fields) affects the slot.
        int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> hashShift);
        int first = slot;
        while (slotStamp[slot] == generation && keys[slots[slot]] != key) {
            slot = (slot + 1) & (capacity - 1);
            if (slot == first) {
                return -1;
            }
        }
        return slot;
    }

    private int insert(long key, S state) {
        int index = size++;
        int slot = slot(key);
        slotStamp[slot] = generation;
        slots[slot] = index;
        keys[index] = key;
        states[index] = state;
        heapPos[index] = 0;
        closedStamp[index] = 0;
        return index;
    }

    private final class RelaxationSink implements NeighborSink {
        @Override
        public void accept(long key, double cost, int tag) {
            int slot = slot(key);
            if (slot < 0) {
                full = true;
                return;
            }
            int index;
            if (slotStamp[slot] != generation) {
                S state = stateGetter.apply(key);
                if (state == null) {
                    touchedBoundary = true;
                    return;
                }
                if (size == capacity) {
                    full = true;
                    return;
                }
                index = insert(key, state);
                g[index] = Double.POSITIVE_INFINITY;
            } else {
                index = slots[slot];
            }
            if (closedStamp[index] == generation || g[current] + cost >= g[index]) {
                return;
            }
            g[index] = g[current] + cost;
            @SuppressWarnings("unchecked")
            S state = (S) states[index];
            f[index] = g[index] + heuristic.estimate(key, state);
            parent[index] = current;
            move[index] = tag;
            if (heapPos[index] == 0) {
                push(index);
            } else {
                siftUp(heapPos[index]);
            }
        }
    }

    private void push(int index) {
        heap[++heapSize] = index;
        heapPos[index] = heapSize;
        siftUp(heapSize);
    }

    private int pop() {
        int result = heap[1];
        int tail = heap[heapSize--];
        heapPos[result] = 0;
        if (heapSize > 0) {
            heap[1] = tail;
            heapPos[tail] = 1;
            siftDown(1);
        }
        return result;
    }

    private void siftUp(int position) {
        while (position > 1 && f[heap[position]] < f[heap[position / 2]]) {
            swap(position, position / 2);
            position /= 2;
        }
    }

    private void siftDown(int position) {
        while (position * 2 <= heapSize) {
            int child = position * 2;
            if (child < heapSize && f[heap[child + 1]] < f[heap[child]]) {
                child++;
            }
            if (f[heap[position]] <= f[heap[child]]) {
                break;
            }
            swap(position, child);
            position = child;
        }
    }

    private void swap(int a, int b) {
        int value = heap[a];
        heap[a] = heap[b];
        heap[b] = value;
        heapPos[heap[a]] = a;
        heapPos[heap[b]] = b;
    }

    private void buildPath(int end) {
        // Callers rely on path[0] being the start node and only execute the first moves, so a path longer than the
        // buffer keeps its start-side prefix: skip the surplus nodes nearest the end, then fill back to front.
        int total = 0;
        for (int index = end; index >= 0; index = parent[index]) {
            total++;
        }
        int index = end;
        for (int skip = total - path.length; skip > 0; skip--) {
            index = parent[index];
        }
        int count = Math.min(total, path.length);
        for (int i = count - 1; i >= 0; i--) {
            path[i] = index;
            index = parent[index];
        }
        pathLength = count;
    }
    /** Return the number of path nodes. */
    public int pathLength() {
        return pathLength;
    }
    /** Return a path key. */
    public long pathKey(int i) {
        return keys[path[i]];
    }
    /** Return the move used to enter a path node. */
    public int pathMove(int i) {
        return move[path[i]];
    }
    /** Return a path state. */
    @SuppressWarnings("unchecked")
    public S pathState(int i) {
        return (S) states[path[i]];
    }
    /** Return whether the last search stopped on a budget, expansion or capacity limit. */
    public boolean limited() {
        return limited;
    }

    /** Return whether an edge left the search range. */
    public boolean touchedBoundary() {
        return touchedBoundary;
    }
    /** Return elapsed search time. */
    public long lastNanos() {
        return lastNanos;
    }
    /** Return expanded node count. */
    public int lastExpansions() {
        return lastExpansions;
    }
}
