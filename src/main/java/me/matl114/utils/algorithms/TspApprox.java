package me.matl114.utils.algorithms;

import com.google.common.base.Preconditions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.world.phys.Vec3;

/** Builds approximate short tours and paths through 3D positions. */
public final class TspApprox<T> {
    private static final double IMPROVEMENT_EPSILON = 1.0e-9;

    private final Function<T, Vec3> posGetter;

    /** Creates a solver using the given item position getter. */
    public TspApprox(Function<T, Vec3> posGetter) {
        this.posGetter = Preconditions.checkNotNull(posGetter);
    }

    /** Returns a closed tour beginning at {@code startIndex}; the starting item is not repeated. */
    public List<T> solveCycle(List<T> items, int startIndex) {
        Preconditions.checkNotNull(items);
        List<T> values = new ArrayList<>(items);
        int size = values.size();
        if (size == 0) {
            return new ArrayList<>();
        }
        Preconditions.checkElementIndex(startIndex, size);

        double[][] distances = distanceMatrix(readPositions(values));
        int[] order = nearestNeighbour(distances, startIndex, -1);
        improve(order, distances, true, size <= 300);
        return valuesInOrder(values, order);
    }

    /** Returns an open path with the requested fixed first and last items. */
    public List<T> solvePath(List<T> items, int startIndex, int endIndex) {
        Preconditions.checkNotNull(items);
        List<T> values = new ArrayList<>(items);
        int size = values.size();
        if (size == 0) {
            return new ArrayList<>();
        }
        Preconditions.checkElementIndex(startIndex, size);
        Preconditions.checkElementIndex(endIndex, size);
        Preconditions.checkArgument(size == 1 || startIndex != endIndex);

        double[][] distances = distanceMatrix(readPositions(values));
        int[] order = nearestNeighbour(distances, startIndex, endIndex);
        improve(order, distances, false, size <= 300);
        return valuesInOrder(values, order);
    }

    /** Returns the length of a closed tour, including the edge back to its first item. */
    public static <T> double cycleLength(List<T> order, Function<T, Vec3> posGetter) {
        return length(order, posGetter, true);
    }

    /** Returns the length of an open path without an edge back to its first item. */
    public static <T> double pathLength(List<T> order, Function<T, Vec3> posGetter) {
        return length(order, posGetter, false);
    }

    private static <T> double length(List<T> order, Function<T, Vec3> posGetter, boolean cycle) {
        Preconditions.checkNotNull(order);
        Preconditions.checkNotNull(posGetter);
        if (order.size() < 2) {
            return 0.0;
        }

        Vec3 previous = Preconditions.checkNotNull(posGetter.apply(order.get(0)));
        Vec3 first = previous;
        double result = 0.0;
        for (int i = 1; i < order.size(); i++) {
            Vec3 current = Preconditions.checkNotNull(posGetter.apply(order.get(i)));
            result += distance(previous, current);
            previous = current;
        }
        if (cycle) {
            result += distance(previous, first);
        }
        return result;
    }

    private List<Vec3> readPositions(List<T> items) {
        List<Vec3> positions = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            positions.add(Preconditions.checkNotNull(posGetter.apply(items.get(i))));
        }
        return positions;
    }

    private static double[][] distanceMatrix(List<Vec3> positions) {
        int size = positions.size();
        double[][] distances = new double[size][size];
        for (int i = 0; i < size; i++) {
            for (int j = i + 1; j < size; j++) {
                double distance = distance(positions.get(i), positions.get(j));
                distances[i][j] = distance;
                distances[j][i] = distance;
            }
        }
        return distances;
    }

    private static int[] nearestNeighbour(double[][] distances, int startIndex, int excludedIndex) {
        int size = distances.length;
        int[] order = new int[size];
        boolean[] visited = new boolean[size];
        order[0] = startIndex;
        visited[startIndex] = true;

        int count = 1;
        int current = startIndex;
        while (count < size) {
            if (count == size - 1 && excludedIndex >= 0) {
                order[count] = excludedIndex;
                break;
            }

            int nearest = -1;
            double nearestDistance = Double.POSITIVE_INFINITY;
            for (int candidate = 0; candidate < size; candidate++) {
                if (visited[candidate] || candidate == excludedIndex) {
                    continue;
                }
                if (distances[current][candidate] < nearestDistance) {
                    nearest = candidate;
                    nearestDistance = distances[current][candidate];
                }
            }
            order[count++] = nearest;
            visited[nearest] = true;
            current = nearest;
        }
        return order;
    }

    /**
     * Applies the best 2-opt / Or-opt move repeatedly until none improves the tour. Each scan is O(n^2), so the number
     * of applied moves is capped at a multiple of n; large inputs only use 2-opt.
     */
    private static void improve(int[] order, double[][] distances, boolean cycle, boolean useOrOpt) {
        int maxMoves = useOrOpt ? Math.max(50, 4 * order.length) : Math.max(10, order.length);
        for (int move = 0; move < maxMoves; move++) {
            boolean improved = false;
            TwoOptMove twoOptMove = bestTwoOptMove(order, distances, cycle);
            if (twoOptMove != null) {
                reverse(order, twoOptMove.start(), twoOptMove.end());
                improved = true;
            }

            if (useOrOpt) {
                OrOptMove orOptMove = bestOrOptMove(order, distances, cycle);
                if (orOptMove != null) {
                    applyOrOptMove(order, orOptMove);
                    improved = true;
                }
            }

            if (!improved) {
                return;
            }
        }
    }

    private static TwoOptMove bestTwoOptMove(int[] order, double[][] distances, boolean cycle) {
        int size = order.length;
        int lastMovableIndex = cycle ? size - 1 : size - 2;
        TwoOptMove bestMove = null;
        double bestDelta = -IMPROVEMENT_EPSILON;
        for (int start = 1; start < lastMovableIndex; start++) {
            for (int end = start + 1; end <= lastMovableIndex; end++) {
                int previous = order[start - 1];
                int first = order[start];
                int last = order[end];
                int next = order[(end + 1) % size];
                double delta = distances[previous][last]
                        + distances[first][next]
                        - distances[previous][first]
                        - distances[last][next];
                if (delta < bestDelta) {
                    bestDelta = delta;
                    bestMove = new TwoOptMove(start, end, delta);
                }
            }
        }
        return bestMove;
    }

    private static OrOptMove bestOrOptMove(int[] order, double[][] distances, boolean cycle) {
        int size = order.length;
        int lastMovableIndex = cycle ? size - 1 : size - 2;
        OrOptMove bestMove = null;
        double bestDelta = -IMPROVEMENT_EPSILON;

        for (int segmentLength = 1; segmentLength <= Math.min(3, size - 1); segmentLength++) {
            for (int start = 1; start + segmentLength - 1 <= lastMovableIndex; start++) {
                int end = start + segmentLength - 1;
                int remainingSize = size - segmentLength;
                int previous = order[start - 1];
                int first = order[start];
                int last = order[end];
                int next = order[(end + 1) % size];
                double removalDelta = distances[previous][next] - distances[previous][first] - distances[last][next];
                int insertionLimit = cycle ? remainingSize : remainingSize - 1;

                for (int after = 0; after < insertionLimit; after++) {
                    // order without the segment, indexed without copying it
                    int insertionPrevious = remainingAt(order, start, segmentLength, after);
                    int insertionNext = remainingAt(order, start, segmentLength, (after + 1) % remainingSize);
                    boolean originalPosition = after == start - 1;
                    double forwardDelta = removalDelta
                            + distances[insertionPrevious][first]
                            + distances[last][insertionNext]
                            - distances[insertionPrevious][insertionNext];
                    if (!originalPosition && forwardDelta < bestDelta) {
                        bestDelta = forwardDelta;
                        bestMove = new OrOptMove(start, end, after, false, forwardDelta);
                    }

                    if (segmentLength > 1) {
                        double reverseDelta = removalDelta
                                + distances[insertionPrevious][last]
                                + distances[first][insertionNext]
                                - distances[insertionPrevious][insertionNext];
                        if (reverseDelta < bestDelta) {
                            bestDelta = reverseDelta;
                            bestMove = new OrOptMove(start, end, after, true, reverseDelta);
                        }
                    }
                }
            }
        }
        return bestMove;
    }

    private static int remainingAt(int[] order, int start, int segmentLength, int index) {
        return index < start ? order[index] : order[index + segmentLength];
    }

    private static int[] removeSegment(int[] order, int start, int end) {
        int[] remaining = new int[order.length - (end - start + 1)];
        System.arraycopy(order, 0, remaining, 0, start);
        System.arraycopy(order, end + 1, remaining, start, order.length - end - 1);
        return remaining;
    }

    private static void applyOrOptMove(int[] order, OrOptMove move) {
        int[] remaining = removeSegment(order, move.start(), move.end());
        int[] result = new int[order.length];
        int outputIndex = 0;
        for (int i = 0; i < remaining.length; i++) {
            result[outputIndex++] = remaining[i];
            if (i == move.after()) {
                if (move.reverse()) {
                    for (int j = move.end(); j >= move.start(); j--) {
                        result[outputIndex++] = order[j];
                    }
                } else {
                    for (int j = move.start(); j <= move.end(); j++) {
                        result[outputIndex++] = order[j];
                    }
                }
            }
        }
        System.arraycopy(result, 0, order, 0, order.length);
    }

    private static void reverse(int[] values, int start, int end) {
        while (start < end) {
            int value = values[start];
            values[start] = values[end];
            values[end] = value;
            start++;
            end--;
        }
    }

    private static <T> List<T> valuesInOrder(List<T> values, int[] order) {
        List<T> result = new ArrayList<>(order.length);
        for (int index : order) {
            result.add(values.get(index));
        }
        return result;
    }

    private static double distance(Vec3 first, Vec3 second) {
        double dx = first.x - second.x;
        double dy = first.y - second.y;
        double dz = first.z - second.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private record TwoOptMove(int start, int end, double delta) {}

    private record OrOptMove(int start, int end, int after, boolean reverse, double delta) {}
}
