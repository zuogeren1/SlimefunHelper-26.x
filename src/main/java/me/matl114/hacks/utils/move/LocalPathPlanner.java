package me.matl114.hacks.utils.move;

import me.matl114.utils.algorithms.AStarCalculator;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Bounded, reusable block-level path planner for short local adjustments. */
public final class LocalPathPlanner {
    public enum Result {
        FOUND,
        UNREACHABLE,
        PARTIAL,
        /** The start node is already the closest reachable node (e.g. the target lies inside a block). */
        AT_CLOSEST
    }

    public enum MoveType {
        START,
        WALK,
        JUMP,
        DROP,
        SWIM
    }

    private static final int MAX_H = 5;
    private static final int V = 4;
    private static final int MAX_CELLS = 11 * 9 * 11;
    private static final MoveType[] MOVES = MoveType.values();
    private static final byte PASSABLE = 1;
    private static final byte WATER = 2;
    // Outside the box or in an unloaded chunk: neither passable nor a floor.
    private static final byte BLOCKED = 4;
    private static final byte STANDABLE = 8;
    private static final byte CHECKED = 16;
    private final int[] stamp = new int[MAX_CELLS];
    private final int[] stateStamp = new int[MAX_CELLS];
    private final Cell[] cells = new Cell[MAX_CELLS];
    private final AStarCalculator<Cell> search = new AStarCalculator<Cell>(1 << 12)
            .stateGetter(this::stateFor)
            .neighbors(this::generateNeighbors)
            .heuristic(this::estimate)
            .goal((key, cell) -> this.goalAvailable && key == this.goalKey)
            .targetDistance(this::distance);
    private final byte[] cellInfo = new byte[MAX_CELLS];
    private final float[] shapeTop = new float[MAX_CELLS];
    private final float[] surface = new float[MAX_CELLS];
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private int gen;
    private int h, w, originX, originY, originZ, goalX, goalY, goalZ;
    private boolean goalAvailable;
    private long goalKey;
    private ClientLevel world;
    private double stepHeight;
    private double startSurface;
    private Vec3 target;

    private static final class Cell {
        int x;
        int y;
        int z;
        double surface;
        boolean water;
    }

    public LocalPathPlanner() {
        for (int i = 0; i < cells.length; i++) {
            cells[i] = new Cell();
        }
    }

    public int pathLength() {
        return search.pathLength();
    }

    public int pathX(int i) {
        return search.pathState(i).x;
    }

    public int pathY(int i) {
        return search.pathState(i).y;
    }

    public int pathZ(int i) {
        return search.pathState(i).z;
    }

    public double pathSurface(int i) {
        return search.pathState(i).surface;
    }

    public MoveType pathMove(int i) {
        return i == 0 ? MoveType.START : MOVES[search.pathMove(i)];
    }

    public int goalX() {
        return goalX;
    }

    public int goalY() {
        return goalY;
    }

    public int goalZ() {
        return goalZ;
    }

    public long lastPlanNanos() {
        return search.lastNanos();
    }

    public int lastExpansions() {
        return search.lastExpansions();
    }

    /** Resolve the best standing surface in the target column. */
    public boolean resolveGoal(ClientLevel world, Vec3 target) {
        int x = (int) Math.floor(target.x), z = (int) Math.floor(target.z);
        int top = (int) Math.floor(target.y + 0.5) + 1;
        int bottom = (int) Math.floor(target.y) - 3;
        double best = Double.POSITIVE_INFINITY;
        boolean found = false;
        for (int y = top; y >= bottom; y--) {
            double s = surfaceY(world, x, y, z);
            double d = Math.abs(s - target.y);
            if (!Double.isNaN(s) && d < best) {
                best = d;
                goalX = x;
                goalY = y;
                goalZ = z;
                found = true;
            }
        }
        return found;
    }

    /** Search the nearby block box and retain the closest reachable boundary node. */
    public Result plan(
            ClientLevel world,
            BlockPos startFeet,
            double startY,
            Vec3 target,
            double searchRadius,
            double stepHeight) {
        this.world = world;
        this.target = target;
        this.stepHeight = stepHeight;
        this.startSurface = startY;
        this.h = Math.max(
                2,
                Math.min(
                        MAX_H,
                        (int) Math.ceil(Math.hypot(
                                        target.x - startFeet.getX() - 0.5, target.z - startFeet.getZ() - 0.5))
                                + 1));
        this.w = h * 2 + 1;
        this.originX = startFeet.getX();
        this.originY = startFeet.getY();
        this.originZ = startFeet.getZ();
        if (++gen == 0) {
            java.util.Arrays.fill(stamp, 0);
            java.util.Arrays.fill(stateStamp, 0);
            gen = 1;
        }
        goalAvailable = resolveGoal(world, target) && index(goalX, goalY, goalZ) >= 0;
        goalKey = goalAvailable ? BlockPos.asLong(goalX, goalY, goalZ) : 0;
        int sy = originY;
        if (Double.isNaN(standSurface(originX, sy, originZ))) {
            if (!Double.isNaN(standSurface(originX, sy - 1, originZ))) {
                sy--;
            } else if (!Double.isNaN(standSurface(originX, sy + 1, originZ))) {
                sy++;
            }
        }
        AStarCalculator.Result result = search.search(BlockPos.asLong(originX, sy, originZ));
        if (result == AStarCalculator.Result.FOUND) {
            return Result.FOUND;
        }
        if (!goalAvailable) {
            // No goal node in the box (target outside it, or inside a block): head to the closest reachable node.
            return search.pathLength() > 1 ? Result.PARTIAL : Result.AT_CLOSEST;
        }
        if (result == AStarCalculator.Result.PARTIAL && goalAvailable && !search.limited()) {
            // The goal cell is inside the box and every reachable cell was explored: no path without breaking or
            // placing blocks (a detour beyond the local box is deliberately not considered).
            return Result.UNREACHABLE;
        }
        if (result == AStarCalculator.Result.PARTIAL) {
            return search.pathLength() > 1 ? Result.PARTIAL : Result.AT_CLOSEST;
        }
        return Result.UNREACHABLE;
    }

    private Cell stateFor(long key) {
        int x = BlockPos.getX(key);
        int y = BlockPos.getY(key);
        int z = BlockPos.getZ(key);
        int i = index(x, y, z);
        if (i < 0) {
            return null;
        }
        if (stateStamp[i] != gen) {
            Cell cell = cells[i];
            cell.x = x;
            cell.y = y;
            cell.z = z;
            cell.surface = standSurface(x, y, z);
            if (Double.isNaN(cell.surface) && x == originX && y == originY && z == originZ) {
                cell.surface = startSurface;
            }
            cell.water = (info(x, y, z) & WATER) != 0;
            stateStamp[i] = gen;
        }
        return cells[i];
    }

    private double estimate(long key, Cell cell) {
        int dx = Math.abs((goalAvailable ? goalX : (int) Math.floor(target.x)) - cell.x);
        int dz = Math.abs((goalAvailable ? goalZ : (int) Math.floor(target.z)) - cell.z);
        int dy = Math.abs((goalAvailable ? goalY : (int) Math.floor(target.y)) - cell.y);
        return Math.max(dx, dz) + 0.41421356237 * Math.min(dx, dz) + 0.5 * dy;
    }

    private double distance(long key, Cell cell) {
        double dx = cell.x + 0.5 - target.x;
        double dy = cell.surface - target.y;
        double dz = cell.z + 0.5 - target.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private void emit(AStarCalculator.NeighborSink sink, int x, int y, int z, double cost, MoveType type) {
        if (index(x, y, z) >= 0 && !Double.isNaN(standSurface(x, y, z))) {
            sink.accept(BlockPos.asLong(x, y, z), cost, type.ordinal());
        } else if (index(x, y, z) < 0) {
            sink.accept(BlockPos.asLong(x, y, z), cost, type.ordinal());
        }
    }

    private void generateNeighbors(long key, Cell cell, AStarCalculator.NeighborSink sink) {
        int ax = cell.x;
        int ay = cell.y;
        int az = cell.z;
        double sa = cell.surface;
        boolean water = cell.water;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int bx = ax + dx;
                int bz = az + dz;
                double horizontal = dx != 0 && dz != 0 ? 1.41421356237 : 1;
                if (index(bx, ay, bz) < 0) {
                    sink.accept(BlockPos.asLong(bx, ay, bz), horizontal, MoveType.WALK.ordinal());
                    continue;
                }
                for (int k = 0; k < 3; k++) {
                    int offset = k == 0 ? 0 : k == 1 ? 1 : -1;
                    int by = ay + offset;
                    double sb = standSurface(bx, by, bz);
                    double delta = sb - sa;
                    if (!Double.isNaN(sb)
                            && delta >= -0.6
                            && delta <= stepHeight
                            && delta <= 0.6
                            && (offset != 1 || sb + 1.8 <= ay + 2 || pass(ax, ay + 2, az))
                            && sidesClear(ax, ay, az, bx, by, bz, dx, dz)) {
                        emit(
                                sink,
                                bx,
                                by,
                                bz,
                                horizontal + (((info(bx, by, bz) & WATER) != 0) ? 1.5 : 0),
                                MoveType.WALK);
                    }
                }
                if (dx == 0 || dz == 0) {
                    double sb = standSurface(bx, ay + 1, bz);
                    if (!water && !Double.isNaN(sb) && sb - sa > 0.6 && sb - sa <= 1.2 && pass(ax, ay + 2, az)) {
                        emit(sink, bx, ay + 1, bz, 3, MoveType.JUMP);
                    }
                }
                if (pass(bx, ay, bz)
                        && pass(bx, ay + 1, bz)
                        && (sa - ay <= 0.2 || pass(bx, ay + 2, bz))
                        && sidesClear(ax, ay, az, bx, ay, bz, dx, dz)) {
                    for (int by = ay - 1; by >= ay - 6; by--) {
                        double sb = standSurface(bx, by, bz);
                        if (!Double.isNaN(sb)) {
                            boolean bw = (info(bx, by, bz) & WATER) != 0;
                            double fall = sa - sb;
                            if (fall > 0.6 && fall <= (bw ? 6.5 : 3.5) && (bw || by >= ay - 3)) {
                                emit(sink, bx, by, bz, horizontal + 0.5 * fall, MoveType.DROP);
                            }
                            break;
                        }
                        if (!pass(bx, by, bz)) {
                            break;
                        }
                    }
                }
            }
        }
        if (Double.isNaN(standSurface(ax, ay, az)) && !water) {
            // Virtual start (player hanging over an edge): fall straight down in the same column.
            for (int by = ay - 1; by >= ay - 4; by--) {
                double sb = standSurface(ax, by, az);
                if (!Double.isNaN(sb)) {
                    emit(sink, ax, by, az, 0.5 * (sa - sb), MoveType.DROP);
                    break;
                }
                if (!pass(ax, by, az)) {
                    break;
                }
            }
        }
        if (water) {
            for (int offset = -1; offset <= 1; offset += 2) {
                if (!Double.isNaN(standSurface(ax, ay + offset, az))) {
                    emit(sink, ax, ay + offset, az, 2, MoveType.SWIM);
                }
            }
        }
    }

    private boolean sidesClear(int ax, int ay, int az, int bx, int by, int bz, int dx, int dz) {
        if (dx == 0 || dz == 0) return true;
        for (int yy = Math.min(ay, by); yy <= Math.max(ay, by); yy++) {
            if (!pass(ax + dx, yy, az)
                    || !pass(ax + dx, yy + 1, az)
                    || !pass(ax, yy, az + dz)
                    || !pass(ax, yy + 1, az + dz)) return false;
        }
        return true;
    }

    private int index(int x, int y, int z) {
        int dx = x - originX, dy = y - originY, dz = z - originZ;
        return Math.abs(dx) > h || Math.abs(dy) > V || Math.abs(dz) > h ? -1 : ((dy + V) * w + dx + h) * w + dz + h;
    }

    private byte info(int x, int y, int z) {
        int i = index(x, y, z);
        if (i < 0) return BLOCKED;
        if (stamp[i] == gen) return cellInfo[i];
        stamp[i] = gen;
        if (!world.hasChunkAt(x >> 4, z >> 4)) {
            cellInfo[i] = BLOCKED;
            shapeTop[i] = 1;
            return BLOCKED;
        }
        mutable.set(x, y, z);
        BlockState st = world.getBlockState(mutable);
        VoxelShape shape = st.getCollisionShape(world, mutable);
        // Only walkability matters: blocks are classified by their collision shape alone (no damage checks).
        shapeTop[i] = shape.isEmpty() ? 0 : (float) shape.max(Direction.Axis.Y);
        byte value = 0;
        if (shape.isEmpty()) value |= PASSABLE;
        if (shape.isEmpty() && st.getFluidState().is(FluidTags.WATER)) value |= WATER;
        cellInfo[i] = value;
        return value;
    }

    private boolean pass(int x, int y, int z) {
        return (info(x, y, z) & PASSABLE) != 0;
    }

    private double standSurface(int x, int y, int z) {
        int i = index(x, y, z);
        if (i < 0) return Double.NaN;
        byte flags = info(x, y, z);
        if ((flags & CHECKED) != 0) return (flags & STANDABLE) != 0 ? surface[i] : Double.NaN;
        double s = Double.NaN;
        if ((flags & BLOCKED) == 0) {
            if ((flags & PASSABLE) == 0 && shapeTop[i] <= 0.5) s = y + shapeTop[i];
            else if ((flags & WATER) != 0) s = y;
            else if ((flags & PASSABLE) != 0) {
                int below = index(x, y - 1, z);
                if (below >= 0
                        && (info(x, y - 1, z) & BLOCKED) == 0
                        && (cellInfo[below] & PASSABLE) == 0
                        && shapeTop[below] > 0.5
                        && shapeTop[below] <= 1) s = y - 1 + shapeTop[below];
            }
        }
        boolean valid = !Double.isNaN(s) && pass(x, y + 1, z) && (s - y <= 0.2 || pass(x, y + 2, z));
        cellInfo[i] |= CHECKED;
        if (valid) {
            cellInfo[i] |= STANDABLE;
            surface[i] = (float) s;
            return s;
        }
        return Double.NaN;
    }

    /** Check a node against current world state without the search cache. */
    public boolean isStandable(ClientLevel world, int x, int y, int z) {
        return !Double.isNaN(surfaceY(world, x, y, z));
    }

    /** Return current standing surface, or NaN when the node cannot hold the player. */
    public double surfaceY(ClientLevel world, int x, int y, int z) {
        if (!world.hasChunkAt(x >> 4, z >> 4)) return Double.NaN;
        mutable.set(x, y, z);
        BlockState feet = world.getBlockState(mutable);
        VoxelShape shape = feet.getCollisionShape(world, mutable);
        double s;
        if (!shape.isEmpty() && shape.max(Direction.Axis.Y) <= 0.5) s = y + shape.max(Direction.Axis.Y);
        else if (shape.isEmpty() && feet.getFluidState().is(FluidTags.WATER)) s = y;
        else if (shape.isEmpty()) {
            mutable.set(x, y - 1, z);
            BlockState below = world.getBlockState(mutable);
            VoxelShape floor = below.getCollisionShape(world, mutable);
            if (floor.isEmpty() || floor.max(Direction.Axis.Y) <= 0.5 || floor.max(Direction.Axis.Y) > 1)
                return Double.NaN;
            s = y - 1 + floor.max(Direction.Axis.Y);
        } else return Double.NaN;
        mutable.set(x, y + 1, z);
        BlockState head = world.getBlockState(mutable);
        if (!head.getCollisionShape(world, mutable).isEmpty()) return Double.NaN;
        if (s - y > 0.2) {
            mutable.set(x, y + 2, z);
            BlockState upper = world.getBlockState(mutable);
            if (!upper.getCollisionShape(world, mutable).isEmpty()) return Double.NaN;
        }
        return s;
    }
}
