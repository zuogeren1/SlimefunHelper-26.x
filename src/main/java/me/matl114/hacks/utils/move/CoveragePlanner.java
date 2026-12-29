package me.matl114.hacks.utils.move;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;

/**
 * Plans a walk that sweeps every standable cell connected to a start, in three dimensions: standing on a cell sweeps
 * the cube of a given range around it. Pure graph logic without world access: {@link #flood} collects the cells through
 * a caller supplied {@link LinkLookup}, and {@link #cover} reports what is swept.
 *
 * <p>The cells are split into cubic tiles as wide as the sweep cube, so one stop usually sweeps one tile. {@link #plan}
 * picks the next tile by walking distance, preferring tiles with few unswept neighbours: finishing borders and corners
 * first avoids coming back for them later.
 */
public final class CoveragePlanner {
    public static final int NO_CELL = Integer.MIN_VALUE;
    /** Horizontal directions of the links between cells. */
    public static final int DIRECTIONS = 4;

    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DZ = {0, 1, 0, -1};

    private static final int STRAIGHT_COST = 5;
    private static final int DIAGONAL_COST = 7;
    // one block up or down
    private static final int STEP_COST = 7;
    private static final int BUCKETS = 8;
    // extra cost per unswept neighbour tile and cell of tile width: 0.4 straight steps
    private static final int NEIGHBOUR_PENALTY = 2;
    private static final int TILE_NEIGHBOURS = 27;
    private static final int COORDINATE_BITS = 21;
    private static final int COORDINATE_OFFSET = 1 << (COORDINATE_BITS - 1);
    private static final long COORDINATE_MASK = (1L << COORDINATE_BITS) - 1;

    /** Finds where one step from a cell leads. */
    @FunctionalInterface
    public interface LinkLookup {
        /**
         * The Y of the cell in the column (x + {@link #offsetX}, z + {@link #offsetZ}) that can be walked to from the
         * cell (x, y, z) and back, or {@link #NO_CELL}.
         */
        int find(int x, int y, int z, int direction);
    }

    /** Tells which columns have to be swept; cells of the others are only walked through. */
    @FunctionalInterface
    public interface TargetFilter {
        boolean isTarget(int x, int z);
    }

    // a link that exists but was not followed because of the cell limit
    private static final int TRUNCATED = -2;

    private final int range;
    private final int tileSize;

    // cells relative to the start, which is (0, 0, 0)
    private int startX;
    private int startY;
    private int startZ;
    private final Long2IntOpenHashMap cells = new Long2IntOpenHashMap();
    private int cellCount;
    private int[] cellX = new int[256];
    private int[] cellY = new int[256];
    private int[] cellZ = new int[256];
    // cell index per direction, -1 without a link, or TRUNCATED
    private int[] links = new int[256 * DIRECTIONS];
    private boolean[] target;
    private boolean[] pending;
    private int targetCount;
    private int remaining;
    private boolean truncated;

    private final Long2IntOpenHashMap tiles = new Long2IntOpenHashMap();
    private int tileCount;
    private int tileOriginX;
    private int tileOriginY;
    private int tileOriginZ;
    private int[] cellTile;
    // the cells of tile t are tileCells[tileStart[t] .. tileStart[t + 1])
    private int[] tileStart;
    private int[] tileCells;
    // the 3x3x3 tiles around each tile, -1 where there is none
    private int[] tileNeighbours;
    private int[] tilePending;
    // unswept bounds of each tile, rebuilt by every plan: min x, max x, min y, max y, min z, max z
    private int[] tileBounds;
    private boolean[] tileSingleStop;

    private int[] distance;
    private int[] parent;
    private final int[][] buckets = new int[BUCKETS][64];
    private final int[] bucketSizes = new int[BUCKETS];

    private int[] path = new int[0];
    private int pathLength;

    public CoveragePlanner(int range) {
        this.range = range;
        this.tileSize = range * 2 + 1;
        cells.defaultReturnValue(-1);
        tiles.defaultReturnValue(-1);
    }

    public static int offsetX(int direction) {
        return DX[direction];
    }

    public static int offsetZ(int direction) {
        return DZ[direction];
    }

    private static long key(int x, int y, int z) {
        return ((long) (x + COORDINATE_OFFSET) & COORDINATE_MASK) << (COORDINATE_BITS * 2)
                | ((long) (y + COORDINATE_OFFSET) & COORDINATE_MASK) << COORDINATE_BITS
                | ((long) (z + COORDINATE_OFFSET) & COORDINATE_MASK);
    }

    // ---------------------------------------------------------------- cells

    /** Collects at most {@code maxCells} cells connected to the start, all targets unswept. Call once. */
    public void flood(int startX, int startY, int startZ, int maxCells, LinkLookup lookup, TargetFilter filter) {
        this.startX = startX;
        this.startY = startY;
        this.startZ = startZ;
        addCell(0, 0, 0);
        for (int cell = 0; cell < cellCount; cell++) {
            for (int direction = 0; direction < DIRECTIONS; direction++) {
                int x = cellX[cell] + DX[direction];
                int z = cellZ[cell] + DZ[direction];
                int found = lookup.find(startX + cellX[cell], startY + cellY[cell], startZ + cellZ[cell], direction);
                int next = -1;
                if (found != NO_CELL) {
                    int y = found - startY;
                    next = cells.get(key(x, y, z));
                    if (next < 0) {
                        if (cellCount < maxCells) {
                            next = addCell(x, y, z);
                        } else {
                            next = TRUNCATED;
                            truncated = true;
                        }
                    }
                }
                links[cell * DIRECTIONS + direction] = next;
            }
        }
        target = new boolean[cellCount];
        for (int cell = 0; cell < cellCount; cell++) {
            if (filter.isTarget(x(cell), z(cell))) {
                target[cell] = true;
                targetCount++;
            }
        }
        pending = target.clone();
        remaining = targetCount;
        distance = new int[cellCount];
        parent = new int[cellCount];
        createTiles();
    }

    private int addCell(int x, int y, int z) {
        if (cellCount == cellX.length) {
            int length = cellCount * 2;
            cellX = Arrays.copyOf(cellX, length);
            cellY = Arrays.copyOf(cellY, length);
            cellZ = Arrays.copyOf(cellZ, length);
            links = Arrays.copyOf(links, length * DIRECTIONS);
        }
        cellX[cellCount] = x;
        cellY[cellCount] = y;
        cellZ[cellCount] = z;
        cells.put(key(x, y, z), cellCount);
        return cellCount++;
    }

    private int cellAt(int x, int y, int z) {
        return cells.get(key(x - startX, y - startY, z - startZ));
    }

    /** The number of cells; their indices are 0 to size() - 1. */
    public int size() {
        return cellCount;
    }

    /** The number of cells to sweep, swept or not. */
    public int targetCount() {
        return targetCount;
    }

    public boolean isTarget(int cell) {
        return target[cell];
    }

    /** Whether the cell limit left cells out. */
    public boolean isTruncated() {
        return truncated;
    }

    /** Whether the cell limit left out a neighbour of this cell. */
    public boolean isTruncated(int cell) {
        for (int direction = 0; direction < DIRECTIONS; direction++) {
            if (link(cell, direction) == TRUNCATED) {
                return true;
            }
        }
        return false;
    }

    public int remaining() {
        return remaining;
    }

    public boolean contains(int x, int y, int z) {
        return cellAt(x, y, z) >= 0;
    }

    public int x(int cell) {
        return startX + cellX[cell];
    }

    public int y(int cell) {
        return startY + cellY[cell];
    }

    public int z(int cell) {
        return startZ + cellZ[cell];
    }

    public boolean isPending(int cell) {
        return pending[cell];
    }

    /** The cell one step away, negative if there is none. */
    public int link(int cell, int direction) {
        return links[cell * DIRECTIONS + direction];
    }

    /** {@link LinkLookup#find} answered from the cells collected here. */
    public int findLink(int x, int y, int z, int direction) {
        int cell = cellAt(x, y, z);
        int next = cell < 0 ? -1 : link(cell, direction);
        return next < 0 ? NO_CELL : y(next);
    }

    // ---------------------------------------------------------------- tiles

    private void createTiles() {
        // a tile starts on the lowest corner of the targets, so that no tile hangs over their border
        if (targetCount > 0) {
            tileOriginX = tileOriginY = tileOriginZ = Integer.MAX_VALUE;
            for (int cell = 0; cell < cellCount; cell++) {
                if (target[cell]) {
                    tileOriginX = Math.min(tileOriginX, cellX[cell]);
                    tileOriginY = Math.min(tileOriginY, cellY[cell]);
                    tileOriginZ = Math.min(tileOriginZ, cellZ[cell]);
                }
            }
        }
        cellTile = new int[cellCount];
        int[] tilePosition = new int[cellCount * 3];
        for (int cell = 0; cell < cellCount; cell++) {
            int x = Math.floorDiv(cellX[cell] - tileOriginX, tileSize);
            int y = Math.floorDiv(cellY[cell] - tileOriginY, tileSize);
            int z = Math.floorDiv(cellZ[cell] - tileOriginZ, tileSize);
            int tile = tiles.get(key(x, y, z));
            if (tile < 0) {
                tile = tileCount++;
                tiles.put(key(x, y, z), tile);
                tilePosition[tile * 3] = x;
                tilePosition[tile * 3 + 1] = y;
                tilePosition[tile * 3 + 2] = z;
            }
            cellTile[cell] = tile;
        }
        tilePending = new int[tileCount];
        tileStart = new int[tileCount + 1];
        for (int cell = 0; cell < cellCount; cell++) {
            tileStart[cellTile[cell] + 1]++;
            if (target[cell]) {
                tilePending[cellTile[cell]]++;
            }
        }
        for (int tile = 0; tile < tileCount; tile++) {
            tileStart[tile + 1] += tileStart[tile];
        }
        int[] fill = Arrays.copyOf(tileStart, tileCount);
        tileCells = new int[cellCount];
        for (int cell = 0; cell < cellCount; cell++) {
            tileCells[fill[cellTile[cell]]++] = cell;
        }
        tileNeighbours = new int[tileCount * TILE_NEIGHBOURS];
        for (int tile = 0; tile < tileCount; tile++) {
            for (int i = 0; i < TILE_NEIGHBOURS; i++) {
                tileNeighbours[tile * TILE_NEIGHBOURS + i] = tiles.get(key(
                        tilePosition[tile * 3] + i / 9 - 1,
                        tilePosition[tile * 3 + 1] + i / 3 % 3 - 1,
                        tilePosition[tile * 3 + 2] + i % 3 - 1));
            }
        }
        tileBounds = new int[tileCount * 6];
        tileSingleStop = new boolean[tileCount];
    }

    /** Marks the cube around (x, y, z) as swept; returns how many cells were not swept before. */
    public int cover(int x, int y, int z) {
        return scanAround(x, y, z, true);
    }

    /** Whether standing on (x, y, z) would sweep anything new. */
    public boolean hasPendingAround(int x, int y, int z) {
        return scanAround(x, y, z, false) > 0;
    }

    /** Counts the unswept cells of the cube, marking them as swept if {@code mark}; else stops at the first one. */
    private int scanAround(int worldX, int worldY, int worldZ, boolean mark) {
        int x = worldX - startX;
        int y = worldY - startY;
        int z = worldZ - startZ;
        int tileX = Math.floorDiv(x - tileOriginX, tileSize);
        int tileY = Math.floorDiv(y - tileOriginY, tileSize);
        int tileZ = Math.floorDiv(z - tileOriginZ, tileSize);
        int count = 0;
        for (int i = 0; i < TILE_NEIGHBOURS; i++) {
            int tile = tiles.get(key(tileX + i / 9 - 1, tileY + i / 3 % 3 - 1, tileZ + i % 3 - 1));
            if (tile < 0 || tilePending[tile] == 0) {
                continue;
            }
            for (int j = tileStart[tile]; j < tileStart[tile + 1]; j++) {
                int cell = tileCells[j];
                if (pending[cell]
                        && Math.abs(cellX[cell] - x) <= range
                        && Math.abs(cellY[cell] - y) <= range
                        && Math.abs(cellZ[cell] - z) <= range) {
                    count++;
                    if (!mark) {
                        return count;
                    }
                    pending[cell] = false;
                    tilePending[tile]--;
                    remaining--;
                }
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- planning

    /**
     * Finds the next stop from the cell (x, y, z) and the path to it, see {@link #pathLength()}. Returns false if
     * (x, y, z) is no cell or nothing unswept is reachable.
     */
    public boolean plan(int x, int y, int z) {
        pathLength = 0;
        int start = cellAt(x, y, z);
        if (start < 0 || remaining == 0) {
            return false;
        }
        updateTileBounds();
        return search(start, -1);
    }

    /** Finds the path from the cell (x, y, z) to the cell with index {@code goal}. */
    public boolean planTo(int x, int y, int z, int goal) {
        pathLength = 0;
        int start = cellAt(x, y, z);
        return start >= 0 && search(start, goal);
    }

    /** The cell horizontally nearest to the rectangle, preferring the one nearest to (x, z); -1 without cells. */
    public int nearestCell(int minX, int minZ, int maxX, int maxZ, int x, int z) {
        int best = -1;
        long bestDistance = Long.MAX_VALUE;
        long bestDetour = Long.MAX_VALUE;
        for (int cell = 0; cell < cellCount; cell++) {
            long dx = Math.max(Math.max(minX - x(cell), x(cell) - maxX), 0);
            long dz = Math.max(Math.max(minZ - z(cell), z(cell) - maxZ), 0);
            long distance = dx * dx + dz * dz;
            if (distance > bestDistance) {
                continue;
            }
            long fromX = x(cell) - x;
            long fromZ = z(cell) - z;
            long detour = fromX * fromX + fromZ * fromZ;
            if (distance < bestDistance || detour < bestDetour) {
                best = cell;
                bestDistance = distance;
                bestDetour = detour;
            }
        }
        return best;
    }

    /** Searches the cheapest stop, or only {@code goal} if it is not negative, and builds the path to it. */
    private boolean search(int start, int goal) {
        Arrays.fill(distance, Integer.MAX_VALUE);
        Arrays.fill(bucketSizes, 0);
        distance[start] = 0;
        parent[start] = -1;
        push(0, start);
        int queued = 1;
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        // a stop further away than the best score cannot beat it: a score is at least the distance
        for (int cost = 0; queued > 0 && cost < bestScore; cost++) {
            int bucket = cost % BUCKETS;
            while (bucketSizes[bucket] > 0) {
                int current = buckets[bucket][--bucketSizes[bucket]];
                queued--;
                if (distance[current] != cost) {
                    continue;
                }
                int extra = goal < 0 ? stopCost(current) : current == goal ? 0 : Integer.MAX_VALUE;
                if (extra != Integer.MAX_VALUE && cost + extra < bestScore) {
                    bestScore = cost + extra;
                    best = current;
                }
                queued += expand(current, cost);
            }
        }
        if (best < 0) {
            return false;
        }
        buildPath(best);
        return true;
    }

    private void updateTileBounds() {
        for (int tile = 0; tile < tileCount; tile++) {
            if (tilePending[tile] == 0) {
                continue;
            }
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (int j = tileStart[tile]; j < tileStart[tile + 1]; j++) {
                int cell = tileCells[j];
                if (pending[cell]) {
                    minX = Math.min(minX, cellX[cell]);
                    maxX = Math.max(maxX, cellX[cell]);
                    minY = Math.min(minY, cellY[cell]);
                    maxY = Math.max(maxY, cellY[cell]);
                    minZ = Math.min(minZ, cellZ[cell]);
                    maxZ = Math.max(maxZ, cellZ[cell]);
                }
            }
            int i = tile * 6;
            tileBounds[i] = minX;
            tileBounds[i + 1] = maxX;
            tileBounds[i + 2] = minY;
            tileBounds[i + 3] = maxY;
            tileBounds[i + 4] = minZ;
            tileBounds[i + 5] = maxZ;
            tileSingleStop[tile] = hasSingleStop(tile);
        }
    }

    /** Whether one cell sweeps everything unswept in the tile. */
    private boolean hasSingleStop(int tile) {
        for (int i = 0; i < TILE_NEIGHBOURS; i++) {
            // the tile itself first
            int neighbour = tileNeighbours[tile * TILE_NEIGHBOURS + (i + TILE_NEIGHBOURS / 2) % TILE_NEIGHBOURS];
            if (neighbour < 0) {
                continue;
            }
            for (int j = tileStart[neighbour]; j < tileStart[neighbour + 1]; j++) {
                if (sweepsTile(tileCells[j], tile)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean sweepsTile(int cell, int tile) {
        int i = tile * 6;
        return cellX[cell] >= tileBounds[i + 1] - range
                && cellX[cell] <= tileBounds[i] + range
                && cellY[cell] >= tileBounds[i + 3] - range
                && cellY[cell] <= tileBounds[i + 2] + range
                && cellZ[cell] >= tileBounds[i + 5] - range
                && cellZ[cell] <= tileBounds[i + 4] + range;
    }

    /** The lowest extra cost of the tiles a stop on this cell finishes, MAX_VALUE if it is no stop. */
    private int stopCost(int cell) {
        int own = cellTile[cell];
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < TILE_NEIGHBOURS; i++) {
            int tile = tileNeighbours[own * TILE_NEIGHBOURS + i];
            if (tile < 0 || tilePending[tile] == 0) {
                continue;
            }
            // a tile without a single stop is swept from its unswept cells one after the other
            if (tileSingleStop[tile] ? sweepsTile(cell, tile) : tile == own && pending[cell]) {
                best = Math.min(best, pendingSides(tile) * tileSize * NEIGHBOUR_PENALTY);
            }
        }
        return best;
    }

    /** The number of horizontal sides, 0 to 4, where the next tile, or the one above or below it, is unswept. */
    private int pendingSides(int tile) {
        int count = 0;
        for (int direction = 0; direction < DIRECTIONS; direction++) {
            int side = tile * TILE_NEIGHBOURS + (DX[direction] + 1) * 9 + DZ[direction] + 1;
            for (int i = 0; i < 3; i++) {
                int neighbour = tileNeighbours[side + i * 3];
                if (neighbour >= 0 && tilePending[neighbour] > 0) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private int expand(int current, int cost) {
        int pushed = 0;
        for (int direction = 0; direction < DIRECTIONS; direction++) {
            int next = link(current, direction);
            if (next < 0) {
                continue;
            }
            boolean level = cellY[next] == cellY[current];
            pushed += relax(current, next, cost + (level ? STRAIGHT_COST : STEP_COST));
            // diagonally only on one level and without cutting corners: both ways around must exist
            int turn = (direction + 1) % DIRECTIONS;
            int side = link(current, turn);
            if (!level || side < 0 || cellY[side] != cellY[current]) {
                continue;
            }
            int diagonal = link(next, turn);
            if (diagonal >= 0 && cellY[diagonal] == cellY[current] && link(side, direction) == diagonal) {
                pushed += relax(current, diagonal, cost + DIAGONAL_COST);
            }
        }
        return pushed;
    }

    private int relax(int current, int next, int cost) {
        if (cost >= distance[next]) {
            return 0;
        }
        distance[next] = cost;
        parent[next] = current;
        push(cost % BUCKETS, next);
        return 1;
    }

    private void push(int bucket, int cell) {
        if (bucketSizes[bucket] == buckets[bucket].length) {
            buckets[bucket] = Arrays.copyOf(buckets[bucket], bucketSizes[bucket] * 2);
        }
        buckets[bucket][bucketSizes[bucket]++] = cell;
    }

    // ---------------------------------------------------------------- path

    private void buildPath(int target) {
        for (int cell = target; cell >= 0; cell = parent[cell]) {
            pathLength++;
        }
        if (path.length < pathLength) {
            path = new int[pathLength * 2];
        }
        int i = pathLength;
        for (int cell = target; cell >= 0; cell = parent[cell]) {
            path[--i] = cell;
        }
    }

    /** Cells of the planned path: the first is the start, the last the stop. */
    public int pathLength() {
        return pathLength;
    }

    public int pathCell(int i) {
        return path[i];
    }
}
