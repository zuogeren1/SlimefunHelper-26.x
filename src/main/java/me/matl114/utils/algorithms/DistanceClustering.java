package me.matl114.utils.algorithms;

import com.google.common.base.Preconditions;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.world.phys.Vec3;

/**
 * Groups positions into distance-based clusters using greedy leaders. Every returned center is within the radius of
 * each member: it is the centroid when that covers all members, otherwise it is the leader's position.
 */
public final class DistanceClustering<T> {
    private static final double MIN_CELL_SIZE = 1.0e-6;

    private final Function<T, Vec3> posGetter;
    private final double radius;
    private final double cellSize;

    /** A cluster center and its members in input order. */
    public record Cluster<T>(Vec3 center, List<T> members) {}

    /** Creates a clustering algorithm with the given position getter and leader radius. */
    public DistanceClustering(Function<T, Vec3> posGetter, double radius) {
        Preconditions.checkNotNull(posGetter);
        Preconditions.checkArgument(radius >= 0.0);
        this.posGetter = posGetter;
        this.radius = radius;
        this.cellSize = Math.max(radius, MIN_CELL_SIZE);
    }

    /**
     * Returns greedy leader clusters in the order their leaders appear in {@code items}. Each center is the centroid
     * when it covers all members within the radius, otherwise it is that cluster's leader position.
     */
    public List<Cluster<T>> cluster(Collection<T> items) {
        List<Cluster<T>> clusters = new ArrayList<>();
        if (items == null || items.isEmpty()) {
            return clusters;
        }

        List<T> values = new ArrayList<>(items);
        int size = values.size();
        List<Vec3> positions = new ArrayList<>(size);
        long[] cellX = new long[size];
        long[] cellY = new long[size];
        long[] cellZ = new long[size];
        Map<Long, List<Integer>> spatialHash = new HashMap<>();

        for (int i = 0; i < size; i++) {
            Vec3 position = posGetter.apply(values.get(i));
            positions.add(position);
            if (position == null) {
                continue;
            }

            cellX[i] = floorCell(position.x);
            cellY[i] = floorCell(position.y);
            cellZ[i] = floorCell(position.z);
            long key = cellKey(cellX[i], cellY[i], cellZ[i]);
            spatialHash.computeIfAbsent(key, ignored -> new ArrayList<>()).add(i);
        }

        boolean[] assigned = new boolean[size];
        for (int leaderIndex = 0; leaderIndex < size; leaderIndex++) {
            Vec3 leaderPosition = positions.get(leaderIndex);
            if (assigned[leaderIndex] || leaderPosition == null) {
                continue;
            }

            List<Integer> candidates = new ArrayList<>();
            for (int dx = -1; dx <= 1; dx++) {
                if (!canOffset(cellX[leaderIndex], dx)) {
                    continue;
                }
                long x = cellX[leaderIndex] + dx;
                for (int dy = -1; dy <= 1; dy++) {
                    if (!canOffset(cellY[leaderIndex], dy)) {
                        continue;
                    }
                    long y = cellY[leaderIndex] + dy;
                    for (int dz = -1; dz <= 1; dz++) {
                        if (!canOffset(cellZ[leaderIndex], dz)) {
                            continue;
                        }
                        long z = cellZ[leaderIndex] + dz;
                        List<Integer> bucket = spatialHash.get(cellKey(x, y, z));
                        if (bucket == null) {
                            continue;
                        }
                        for (int candidateIndex : bucket) {
                            if (!assigned[candidateIndex]
                                    && cellX[candidateIndex] == x
                                    && cellY[candidateIndex] == y
                                    && cellZ[candidateIndex] == z) {
                                candidates.add(candidateIndex);
                            }
                        }
                    }
                }
            }

            candidates.sort(Integer::compareTo);
            List<T> members = new ArrayList<>();
            List<Vec3> memberPositions = new ArrayList<>();
            for (int candidateIndex : candidates) {
                if (distance(leaderPosition, positions.get(candidateIndex)) <= radius) {
                    assigned[candidateIndex] = true;
                    members.add(values.get(candidateIndex));
                    memberPositions.add(positions.get(candidateIndex));
                }
            }

            Vec3 center = centroid(memberPositions);
            for (Vec3 memberPosition : memberPositions) {
                if (distance(center, memberPosition) > radius) {
                    center = leaderPosition;
                    break;
                }
            }
            clusters.add(new Cluster<>(center, members));
        }
        return clusters;
    }

    /** Returns the average position, or {@code null} when there are no positioned items. */
    public static <T> Vec3 centroid(Collection<T> items, Function<T, Vec3> posGetter) {
        Preconditions.checkNotNull(posGetter);
        if (items == null || items.isEmpty()) {
            return null;
        }

        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        int count = 0;
        for (T item : items) {
            Vec3 position = posGetter.apply(item);
            if (position == null) {
                continue;
            }
            x += position.x;
            y += position.y;
            z += position.z;
            count++;
        }
        return count == 0 ? null : new Vec3(x / count, y / count, z / count);
    }

    private long floorCell(double coordinate) {
        return (long) Math.floor(coordinate / cellSize);
    }

    private static boolean canOffset(long cell, int offset) {
        return !(offset < 0 && cell == Long.MIN_VALUE) && !(offset > 0 && cell == Long.MAX_VALUE);
    }

    private static long cellKey(long x, long y, long z) {
        long hash = mix64(x + 0x9e3779b97f4a7c15L);
        hash ^= Long.rotateLeft(mix64(y + 0x632be59bd9b4e019L), 21);
        hash ^= Long.rotateLeft(mix64(z + 0x94d049bb133111ebL), 42);
        return mix64(hash);
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double distance(Vec3 first, Vec3 second) {
        double dx = first.x - second.x;
        double dy = first.y - second.y;
        double dz = first.z - second.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static Vec3 centroid(List<Vec3> positions) {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (Vec3 position : positions) {
            x += position.x;
            y += position.y;
            z += position.z;
        }
        return new Vec3(x / positions.size(), y / positions.size(), z / positions.size());
    }
}
