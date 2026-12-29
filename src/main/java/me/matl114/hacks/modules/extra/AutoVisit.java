package me.matl114.hacks.modules.extra;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.awt.Color;
import java.util.ArrayList;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.survival.SchedularSettings;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.move.AdjustmentSchedular;
import me.matl114.hacks.utils.move.CoveragePlanner;
import me.matl114.hacks.utils.move.LocalPathPlanner;
import me.matl114.hacks.utils.move.PathingSchedular;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hooks.XaeroHooks;
import me.matl114.hooks.interfaces.xaeroworldmap.MapRegion;
import me.matl114.hooks.interfaces.xaeroworldmap.MapRegionClickContext;
import me.matl114.managers.Configs;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.Level;

/**
 * Records where the player has walked, and on demand walks to the rest of the places to stand on around: the ground as
 * well as the top of every block that can be stepped or jumped onto and left again. Every place within {@link #range}
 * (a cube) of a walked one counts as visited.
 *
 * <p>A region selected on Xaero's Level Map limits what is visited: places outside of it are only walked through.
 */
public class AutoVisit extends BaseModule {
    // the area is scanned again this often, for chunks loaded and blocks changed meanwhile: a base, longer for many
    // cells
    private static final int RESCAN_TICKS = 100;
    private static final int RESCAN_CELLS_PER_TICK = 50;
    // at least this long between two scans because the player stands outside of the known cells
    private static final int RESCAN_COOLDOWN = 20;
    private static final int MAX_CELLS = 100000;
    private static final int MAX_REGION_CHUNKS = 128 * 128;
    // blocks around the map region and the start that may be walked through to get to and around in the region
    private static final int REGION_MARGIN = 16;
    // surface difference that can be jumped
    private static final double JUMP_HEIGHT = 1.2D;
    private static final double PLAYER_HEIGHT = 1.8D;
    private static final int RENDER_DISTANCE = 64;
    private static final int RENDER_TICKS = 10;
    // a move longer than this between two ticks is a teleport: nothing in between was walked
    private static final int MAX_WALK_STEP = 8;
    // cells ahead on the path given to AdjustmentSchedular, whose own search box is 5 cells
    private static final int WAYPOINT_CELLS = 4;
    private static final int STUCK_TICKS = 100;
    private static final double STUCK_DISTANCE = 0.5D;
    // limit of the walk to one stop: a base plus some ticks per cell of the path
    private static final int STOP_BASE_TICKS = 200;
    private static final int STOP_TICKS_PER_CELL = 15;
    private static final int OFF_AREA_TICKS = 200;

    public AutoVisit() {
        super("AutoVisit");
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.EXTRA_CONFIG, "other.auto-visit");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final FlagRef traverse = flagBuilder(root.add("traverse")).build();

    public final KeyBindRef traverseHotkey = toggleHotkey(
                    root.add("traverse-hotkey"), new MultiKeyBind(), root.add("traverse"))
            .build();

    public final EnumRef<MoveMode> moveMode = builder(root.add("move-mode"), MoveMode.class)
            .defaultValue(MoveMode.BARITONE)
            .build();

    public final IntRef range = intBuilder(root.add("range"))
            .defaultValue(3)
            .validator(Configs.intRange(0, 16))
            .build();

    public final IntRef maxRadius = intBuilder(root.add("max-radius"))
            .defaultValue(48)
            .validator(Configs.intRange(1, 128))
            .build();

    public final IntRef maxHeight = intBuilder(root.add("max-height"))
            .defaultValue(16)
            .validator(Configs.intRange(0, 128))
            .build();

    public final FlagRef regionMenu =
            flagBuilder(root.add("region-menu")).defaultValue(true).build();

    public final FlagRef render =
            flagBuilder(root.add("render")).defaultValue(true).build();

    public final NBTRef<WrapColor> visitedColor = builder(root.add("visited-color"), WrapColor.class)
            .defaultValue(new WrapColor(Color.GREEN))
            .build();

    public final NBTRef<WrapColor> pendingColor = builder(root.add("pending-color"), WrapColor.class)
            .defaultValue(new WrapColor(Color.RED))
            .build();

    // feet blocks walked since the module was enabled in this world
    private final LongOpenHashSet walked = new LongOpenHashSet();
    // stops given up in this traversal; the cells around them count as done
    private final LongOpenHashSet skipped = new LongOpenHashSet();
    private ClientLevel lastWorld;
    private BlockPos lastFeet;

    // selected on the world map, null without one
    private MapRegion region;
    private ResourceKey<Level> regionWorld;
    // chunks of the region not known to be done yet: a place in them may only show up once they are loaded
    private final LongOpenHashSet openChunks = new LongOpenHashSet();
    private boolean regionReached;

    // the known places: set while traversing, and while standing by in a region prepared for it
    private CoveragePlanner planner;
    private boolean traversing;
    private BlockPos origin;
    private int scanRadius, scanHeight, plannedRange;
    private int rescanTicks, lastScanTicks, offAreaTicks;
    private BlockPos target;
    // the target is not a stop but the way to approachChunk
    private boolean approaching;
    private long approachChunk;
    private int stopTicks, stopLimit, stuckTicks;
    private Vec3 stuckPos;
    private boolean useBaritone;
    private boolean held;
    private IPathGoal goal;
    private Vec3 waypoint;

    // created on the first traversal: it needs SchedularSettings, which may be registered after this module
    private PathingSchedular pathingSchedular;
    private final AdjustmentSchedular adjustmentSchedular = new AdjustmentSchedular()
            .adjustRange(WAYPOINT_CELLS + 1.5D)
            .availableRange(0.25D)
            .center(() -> waypoint);
    private final LocalPathPlanner standing = new LocalPathPlanner();
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    // standing surface per feet block during a scan, NaN where the player cannot stand
    private final Long2DoubleOpenHashMap surfaces = new Long2DoubleOpenHashMap();

    private final RenderCollector<AABB> cellCollector = RenderCollectors.createBoxCollector(false, true, false);
    private final RenderCollector<AABB> targetCollector = RenderCollectors.createBoxCollector(true, false, false);
    private int renderTicks;

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
        registerListener(XaeroHooks.getWorldMapRightClickRegion(), this::onMapRegionMenu);
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        clearRecord();
        lastWorld = mc.level;
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        stopTraverse();
        clearRecord();
    }

    @Override
    public void onRemove() {
        stopTraverse();
        super.onRemove();
    }

    private void clearRecord() {
        walked.clear();
        skipped.clear();
        planner = null;
        lastFeet = null;
        cellCollector.clear();
        targetCollector.clear();
        renderTicks = 0;
    }

    private void onPreInput(Event<Void> event) {
        if (checkNull() || !enable.get()) return;
        if (mc.level != lastWorld) {
            // joined a server or changed dimension: the record belongs to the old world, and walking off on its own
            // there is not wanted
            lastWorld = mc.level;
            stopTraverse();
            clearRecord();
            traverse.set(false);
        }
        BlockPos feet = feetCell();
        recordWalk(feet);
        if (!traverse.get()) {
            stopTraverse();
        } else if (traversing || startTraverse(feet)) {
            tickTraverse(feet);
        }
        if (!traversing) {
            tickStandby(feet);
        }
        if (render.get() && --renderTicks <= 0) {
            renderTicks = RENDER_TICKS;
            updateRender(feet);
        }
    }

    // ---------------------------------------------------------------- map region

    private void onMapRegionMenu(Event<ArrayList<MapRegionClickContext>> event) {
        if (!regionMenu.get()) return;
        event.context.add(new MapRegionClickContext(
                ChatUtils.textToPlainString(Component.translatable("message.module.auto-visit.region-menu.set")),
                this::prepareRegion));
        if (region != null) {
            event.context.add(new MapRegionClickContext(
                    ChatUtils.textToPlainString(Component.translatable("message.module.auto-visit.region-menu.clear")),
                    (world, selected) -> clearRegion()));
        }
    }

    /** Starts a new record for the region and stands by: the walk begins when the user turns on {@link #traverse}. */
    private void prepareRegion(ResourceKey<Level> world, MapRegion selected) {
        if ((long) selected.chunksX() * selected.chunksZ() > MAX_REGION_CHUNKS) {
            logI18N("message.module.auto-visit.region-too-large", selected.chunksX(), selected.chunksZ());
            return;
        }
        traverse.set(false);
        stopTraverse();
        region = selected;
        regionWorld = world;
        if (!enable.get()) {
            enable.set(true);
        }
        clearRecord();
        logI18N(
                "message.module.auto-visit.region-set",
                selected.minX(),
                selected.minZ(),
                selected.maxX(),
                selected.maxZ());
        // the places are collected by tickStandby, once the player is inside
        if (checkNull() || !isInRegion(mc.player.blockPosition())) {
            logI18N("message.module.auto-visit.region-outside");
        }
    }

    private void clearRegion() {
        // a running traversal starts over without the region on the next tick
        stopTraverse();
        region = null;
        regionWorld = null;
        planner = null;
        logI18N("message.module.auto-visit.region-clear");
    }

    private boolean isInRegion(BlockPos pos) {
        return region != null && regionWorld == mc.level.dimension() && region.contains(pos.getX(), pos.getZ());
    }

    /** Collects the places of the prepared region and keeps them up to date while the user walks around. */
    private void tickStandby(BlockPos feet) {
        if (planner != null) {
            rescanTicks--;
            lastScanTicks++;
            if (rescanTicks > 0 && plannedRange == range.get()) return;
        }
        if (!isInRegion(feet)) return;
        BlockPos cell = standingCell(feet);
        if (cell == null) return;
        boolean first = planner == null;
        scanFrom(cell);
        if (first) {
            logI18N("message.module.auto-visit.region-ready", planner.targetCount(), planner.remaining());
        }
    }

    private void onServerLeave(Event<Void> event) {
        // first arg: true when disconnecting, false when entering reconfiguration
        if (Boolean.TRUE.equals(event.getArgs(0))) {
            region = null;
            regionWorld = null;
        }
    }

    // ---------------------------------------------------------------- record

    /** The feet block in the convention of {@link LocalPathPlanner}: above any floor higher than half a block. */
    private BlockPos feetCell() {
        return BlockPos.containing(mc.player.getX(), mc.player.getY() + 0.49D, mc.player.getZ());
    }

    private void recordWalk(BlockPos feet) {
        if (feet.equals(lastFeet)) return;
        BlockPos from = lastFeet == null ? feet : lastFeet;
        lastFeet = feet;
        int dx = feet.getX() - from.getX();
        int dy = feet.getY() - from.getY();
        int dz = feet.getZ() - from.getZ();
        int steps = Math.max(Math.max(Math.abs(dx), Math.abs(dy)), Math.abs(dz));
        if (steps <= MAX_WALK_STEP) {
            for (int i = 1; i < steps; i++) {
                addWalked(
                        from.getX() + Math.round((float) dx * i / steps),
                        from.getY() + Math.round((float) dy * i / steps),
                        from.getZ() + Math.round((float) dz * i / steps));
            }
        }
        addWalked(feet.getX(), feet.getY(), feet.getZ());
    }

    private void addWalked(int x, int y, int z) {
        if (walked.add(BlockPos.asLong(x, y, z)) && planner != null) {
            planner.cover(x, y, z);
        }
    }

    // ---------------------------------------------------------------- scan

    /** Scans with the current settings, measuring the limits from {@code cell}. */
    private void scanFrom(BlockPos cell) {
        origin = cell;
        scanRadius = maxRadius.get();
        scanHeight = maxHeight.get();
        scanArea(cell);
    }

    /** Scans the area from {@code cell}, where the player stands, and applies what is walked and skipped already. */
    private void scanArea(BlockPos cell) {
        CoveragePlanner previous = planner;
        plannedRange = range.get();
        CoveragePlanner next = new CoveragePlanner(plannedRange);
        surfaces.clear();
        next.flood(
                cell.getX(),
                cell.getY(),
                cell.getZ(),
                MAX_CELLS,
                (x, y, z, direction) -> {
                    int nextX = x + CoveragePlanner.offsetX(direction);
                    int nextZ = z + CoveragePlanner.offsetZ(direction);
                    if (!mc.level.hasChunk(x >> 4, z >> 4) || !mc.level.hasChunk(nextX >> 4, nextZ >> 4)) {
                        // remember cells seen before their chunk was unloaded, so that they are still visited
                        return previous == null ? CoveragePlanner.NO_CELL : previous.findLink(x, y, z, direction);
                    }
                    return findStep(x, y, z, nextX, nextZ);
                },
                (x, z) -> region == null || region.contains(x, z));
        surfaces.clear();
        planner = next;
        applyRecord(next, walked);
        applyRecord(next, skipped);
        rescanTicks = RESCAN_TICKS + next.size() / RESCAN_CELLS_PER_TICK;
        lastScanTicks = 0;
        regionReached |= next.targetCount() > 0;
    }

    /**
     * The feet Y in the next column reached from the cell (x, y, z) by walking, jumping up or stepping down one block,
     * {@link CoveragePlanner#NO_CELL} if there is none. Deeper drops are left out: there may be no way back.
     */
    private int findStep(int x, int y, int z, int nextX, int nextZ) {
        double surface = surfaceAt(x, y, z);
        if (Double.isNaN(surface)) return CoveragePlanner.NO_CELL;
        for (int nextY : new int[] {y, y + 1, y - 1}) {
            if (!isInArea(nextX, nextY, nextZ)) continue;
            double nextSurface = surfaceAt(nextX, nextY, nextZ);
            if (Double.isNaN(nextSurface)) continue;
            double rise = nextSurface - surface;
            if (Math.abs(rise) > JUMP_HEIGHT) continue;
            // the body needs room above the lower column to get to the height of the upper one
            boolean clear = rise > 0
                    ? isClear(x, y + 2, z, nextSurface + PLAYER_HEIGHT)
                    : isClear(nextX, nextY + 2, nextZ, surface + PLAYER_HEIGHT);
            if (clear || Math.abs(rise) < 0.01D) return nextY;
        }
        return CoveragePlanner.NO_CELL;
    }

    private boolean isInArea(int x, int y, int z) {
        if (Math.abs(y - origin.getY()) > scanHeight) return false;
        if (region == null) {
            return Math.abs(x - origin.getX()) <= scanRadius && Math.abs(z - origin.getZ()) <= scanRadius;
        }
        return x >= Math.min(region.minX(), origin.getX()) - REGION_MARGIN
                && x <= Math.max(region.maxX(), origin.getX()) + REGION_MARGIN
                && z >= Math.min(region.minZ(), origin.getZ()) - REGION_MARGIN
                && z <= Math.max(region.maxZ(), origin.getZ()) + REGION_MARGIN;
    }

    private boolean isClear(int x, int fromY, int z, double toY) {
        for (int y = fromY; y < toY; y++) {
            mutable.set(x, y, z);
            if (!mc.level
                    .getBlockState(mutable)
                    .getCollisionShape(mc.level, mutable)
                    .isEmpty()) return false;
        }
        return true;
    }

    private double surfaceAt(int x, int y, int z) {
        return surfaces.computeIfAbsent(
                BlockPos.asLong(x, y, z),
                key -> isWalkable(x, y, z) ? standing.surfaceY(mc.level, x, y, z) : Double.NaN);
    }

    private void applyRecord(CoveragePlanner planner, LongOpenHashSet record) {
        for (LongIterator it = record.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            planner.cover(BlockPos.getX(pos), BlockPos.getY(pos), BlockPos.getZ(pos));
        }
    }

    /** Whether the player can stand there on dry ground without being hurt or teleported. */
    private boolean isWalkable(int x, int y, int z) {
        if (!standing.isStandable(mc.level, x, y, z)) return false;
        return isSafe(mc.level.getBlockState(mutable.set(x, y, z)))
                && isSafe(mc.level.getBlockState(mutable.set(x, y + 1, z)))
                && !mc.level.getBlockState(mutable.set(x, y - 1, z)).is(Blocks.MAGMA_BLOCK);
    }

    private static boolean isSafe(BlockState state) {
        return state.getFluidState().isEmpty()
                && !state.is(BlockTags.FIRE)
                && !state.is(BlockTags.CAMPFIRES)
                && !state.is(BlockTags.PORTALS)
                && !state.is(Blocks.SWEET_BERRY_BUSH)
                && !state.is(Blocks.WITHER_ROSE)
                && !state.is(Blocks.POWDER_SNOW)
                && !state.is(Blocks.COBWEB);
    }

    /** The cell the player stands on: the feet block, or a neighbour when hanging over an edge; null if none. */
    private BlockPos standingCell(BlockPos feet) {
        if (!mc.player.onGround()) return null;
        BlockPos best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos pos = feet.offset(dx, 0, dz);
                double distance = Vec3.atBottomCenterOf(pos).distanceToSqr(mc.player.position());
                if (distance < bestDistance && isWalkable(pos.getX(), pos.getY(), pos.getZ())) {
                    best = pos;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- traverse

    private boolean startTraverse(BlockPos feet) {
        if (region != null && regionWorld != mc.level.dimension()) {
            logI18N("message.module.auto-visit.region-other-world");
            traverse.set(false);
            return false;
        }
        BlockPos cell = standingCell(feet);
        if (cell == null) {
            // in the air: wait for the landing
            if (mc.player.onGround()) {
                logI18N("message.module.auto-visit.no-ground");
                traverse.set(false);
            }
            return false;
        }
        // give the places that could not be reached another try
        skipped.clear();
        offAreaTicks = 0;
        held = false;
        target = null;
        useBaritone = moveMode.get() == MoveMode.BARITONE;
        if (useBaritone) {
            if (pathingSchedular == null) {
                pathingSchedular = new PathingSchedular()
                        .active(() -> traversing)
                        .storageActive(() -> false)
                        .processGoal(() -> goal);
            }
            pathingSchedular.engine(SchedularSettings.INSTANCE.createEngine());
            if (pathingSchedular.engine() instanceof PathingSchedular.NonePathingEngine) {
                useBaritone = false;
                logI18N("message.module.auto-visit.no-baritone");
            }
        }
        openChunks.clear();
        regionReached = false;
        if (region != null) {
            for (int x = region.minChunkX(); x <= region.maxChunkX(); x++) {
                for (int z = region.minChunkZ(); z <= region.maxChunkZ(); z++) {
                    openChunks.add(ChunkPos.pack(x, z));
                }
            }
        }
        traversing = true;
        scanFrom(cell);
        logI18N("message.module.auto-visit.start", planner.targetCount(), planner.remaining());
        return true;
    }

    private void stopTraverse() {
        if (!traversing) return;
        traversing = false;
        if (region == null) {
            planner = null;
        }
        clearTarget();
        if (useBaritone) {
            pathingSchedular.disable();
        }
        adjustmentSchedular.reset();
        renderTicks = 0;
    }

    private void clearTarget() {
        target = null;
        approaching = false;
        goal = null;
        waypoint = null;
    }

    private void endTraverse(String message, Object... args) {
        logI18N(message, args);
        stopTraverse();
        traverse.set(false);
    }

    private void tickTraverse(BlockPos feet) {
        if (isHeld()) {
            // paused, or another module is walking: the time does not count for this stop
            if (!held) {
                held = true;
                adjustmentSchedular.reset();
                // withdraws the goal once; doing so every tick would cancel the path of the other module
                if (useBaritone) pathingSchedular.disable();
            }
            stuckTicks = 0;
            return;
        }
        held = false;
        BlockPos cell = standingCell(feet);
        if (cell != null && isInArea(cell.getX(), cell.getY(), cell.getZ())) {
            offAreaTicks = 0;
            if (!updateTarget(cell)) return;
        } else if (++offAreaTicks > OFF_AREA_TICKS) {
            endTraverse("message.module.auto-visit.off-area");
            return;
        }
        if (target != null && isStopFailed()) {
            logI18N("message.module.auto-visit.skip", target.getX(), target.getY(), target.getZ());
            if (approaching) {
                openChunks.remove(approachChunk);
            } else {
                skipped.add(target.asLong());
                planner.cover(target.getX(), target.getY(), target.getZ());
            }
            clearTarget();
        }
        if (useBaritone) {
            pathingSchedular.tickPathing(mc.player);
        } else {
            adjustmentSchedular.tickAdjustment(mc.player);
        }
    }

    private boolean isHeld() {
        if (SchedularSettings.INSTANCE.pause.get()) return true;
        return useBaritone ? !pathingSchedular.canRun() : PathingSchedular.isCurrentPathing();
    }

    /** Keeps the current stop while it has cells left to visit, else picks the next one. False if the walk is over. */
    private boolean updateTarget(BlockPos cell) {
        boolean known = planner.contains(cell.getX(), cell.getY(), cell.getZ());
        boolean rescan =
                --rescanTicks <= 0 || plannedRange != range.get() || (!known && lastScanTicks >= RESCAN_COOLDOWN);
        lastScanTicks++;
        if (rescan) {
            scanArea(cell);
        } else if (!known) {
            return true;
        }
        boolean arrived = target != null
                && (approaching
                        ? target.equals(cell)
                        : !planner.hasPendingAround(target.getX(), target.getY(), target.getZ()));
        boolean replan = rescan || target == null || arrived;
        if (!replan && !useBaritone) {
            replan = !updateWaypoint(cell);
        }
        if (!replan) return true;
        boolean planned = planner.plan(cell.getX(), cell.getY(), cell.getZ());
        if (!planned && !rescan) {
            // chunks may have been loaded since the last scan
            if (lastScanTicks < RESCAN_COOLDOWN) {
                clearTarget();
                return true;
            }
            scanArea(cell);
            planned = planner.plan(cell.getX(), cell.getY(), cell.getZ());
        }
        approaching = !planned;
        if (!planned && !planApproach(cell)) {
            if (region != null && !regionReached) {
                endTraverse("message.module.auto-visit.region-unreachable");
            } else {
                endTraverse("message.module.auto-visit.finish", planner.targetCount(), skipped.size());
            }
            return false;
        }
        setTarget();
        if (!useBaritone) {
            updateWaypoint(cell);
        }
        return true;
    }

    /**
     * With nothing left to visit in the scanned part of the region: plans the way towards its nearest chunk that is not
     * done yet, which loads more of it. False if there is none.
     */
    private boolean planApproach(BlockPos cell) {
        closeKnownChunks();
        while (!openChunks.isEmpty()) {
            long nearest = 0;
            double nearestDistance = Double.POSITIVE_INFINITY;
            for (LongIterator it = openChunks.iterator(); it.hasNext(); ) {
                long chunk = it.nextLong();
                double dx = (ChunkPos.getX(chunk) << 4) + 8 - cell.getX();
                double dz = (ChunkPos.getZ(chunk) << 4) + 8 - cell.getZ();
                if (dx * dx + dz * dz < nearestDistance) {
                    nearest = chunk;
                    nearestDistance = dx * dx + dz * dz;
                }
            }
            int minX = ChunkPos.getX(nearest) << 4;
            int minZ = ChunkPos.getZ(nearest) << 4;
            int goalCell = planner.nearestCell(minX, minZ, minX + 15, minZ + 15, cell.getX(), cell.getZ());
            boolean closest = planner.x(goalCell) == cell.getX() && planner.z(goalCell) == cell.getZ();
            if (!closest && planner.planTo(cell.getX(), cell.getY(), cell.getZ(), goalCell)) {
                approachChunk = nearest;
                return true;
            }
            // no known way gets any closer
            openChunks.remove(nearest);
        }
        return false;
    }

    /** Drops the chunks whose places are all known, once everything known is visited. */
    private void closeKnownChunks() {
        if (openChunks.isEmpty()) return;
        LongOpenHashSet known = new LongOpenHashSet();
        LongOpenHashSet incomplete = new LongOpenHashSet();
        for (int cell = 0; cell < planner.size(); cell++) {
            long chunk = ChunkPos.pack(planner.x(cell) >> 4, planner.z(cell) >> 4);
            known.add(chunk);
            if (planner.isTruncated() && planner.isTruncated(cell)) {
                incomplete.add(chunk);
            }
        }
        openChunks.removeIf((long chunk) -> known.contains(chunk)
                ? !incomplete.contains(chunk)
                // nothing to stand on is connected to it, if the scan got to see its surroundings
                : !planner.isTruncated()
                        && isSurroundingLoaded(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)));
    }

    private boolean isSurroundingLoaded(int chunkX, int chunkZ) {
        for (int x = chunkX - 1; x <= chunkX + 1; x++) {
            for (int z = chunkZ - 1; z <= chunkZ + 1; z++) {
                if (!mc.level.hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private void setTarget() {
        BlockPos stop = pathPos(planner.pathLength() - 1);
        if (stop.equals(target)) return;
        target = stop;
        stopTicks = 0;
        stopLimit = STOP_BASE_TICKS + STOP_TICKS_PER_CELL * planner.pathLength();
        stuckTicks = 0;
        stuckPos = mc.player.position();
        // Baritone counts the block above a bottom slab as the feet block
        boolean slab = mc.level.getBlockState(stop).getBlock() instanceof SlabBlock;
        goal = new GoalBlockPos(slab ? stop.above() : stop);
    }

    private BlockPos pathPos(int i) {
        int cell = planner.pathCell(i);
        return new BlockPos(planner.x(cell), planner.y(cell), planner.z(cell));
    }

    private boolean isStopFailed() {
        Vec3 pos = mc.player.position();
        if (pos.distanceTo(stuckPos) >= STUCK_DISTANCE) {
            stuckPos = pos;
            stuckTicks = 0;
        } else {
            stuckTicks++;
        }
        return ++stopTicks > stopLimit
                || stuckTicks > STUCK_TICKS
                || (useBaritone && pathingSchedular.isGoalUnreachable(goal));
    }

    /**
     * Points AdjustmentSchedular at the end of the straight, level part of the path ahead of {@code cell}, at most
     * {@link #WAYPOINT_CELLS} away, or at the next cell if that is a step up or down. False if the player has left the
     * path.
     */
    private boolean updateWaypoint(BlockPos cell) {
        int length = planner.pathLength();
        int current = 0;
        while (current < length && !pathPos(current).equals(cell)) {
            current++;
        }
        if (current == length) return false;
        int next = Math.min(current + 1, length - 1);
        BlockPos pos = pathPos(next);
        BlockPos step = pos.subtract(cell);
        while (step.getY() == 0 && next + 1 < length && next - current < WAYPOINT_CELLS) {
            BlockPos ahead = pathPos(next + 1);
            if (!ahead.subtract(pos).equals(step)) break;
            pos = ahead;
            next++;
        }
        double surface = standing.surfaceY(mc.level, pos.getX(), pos.getY(), pos.getZ());
        waypoint = new Vec3(pos.getX() + 0.5D, Double.isNaN(surface) ? pos.getY() : surface, pos.getZ() + 0.5D);
        return true;
    }

    // ---------------------------------------------------------------- render

    private void updateRender(BlockPos feet) {
        cellCollector.clear();
        targetCollector.clear();
        int visited = visitedColor.get().withAlpha(60);
        int pending = pendingColor.get().withAlpha(60);
        if (planner == null) {
            for (LongIterator it = walked.iterator(); it.hasNext(); ) {
                long pos = it.nextLong();
                int x = BlockPos.getX(pos);
                int z = BlockPos.getZ(pos);
                if (isInRenderDistance(feet, x, z)) {
                    submitCells(x, BlockPos.getY(pos), z, z + 1, visited);
                }
            }
            return;
        }
        for (int cell = 0; cell < planner.size(); cell++) {
            // one box for each run of equal cells along +z (direction 1), drawn from its first cell
            if (!planner.isTarget(cell)
                    || !isInRenderDistance(feet, planner.x(cell), planner.z(cell))
                    || continuesRun(planner.link(cell, 3), cell)) {
                continue;
            }
            int last = cell;
            for (int next = planner.link(cell, 1); continuesRun(next, cell); next = planner.link(next, 1)) {
                last = next;
            }
            submitCells(
                    planner.x(cell),
                    planner.y(cell),
                    planner.z(cell),
                    planner.z(last) + 1,
                    planner.isPending(cell) ? pending : visited);
        }
        if (target != null) {
            targetCollector.submit(new AABB(target), pendingColor.get().withAlpha(255));
        }
    }

    private boolean continuesRun(int next, int cell) {
        return next >= 0
                && planner.isTarget(next)
                && planner.y(next) == planner.y(cell)
                && planner.isPending(next) == planner.isPending(cell);
    }

    private static boolean isInRenderDistance(BlockPos feet, int x, int z) {
        return Math.abs(x - feet.getX()) <= RENDER_DISTANCE && Math.abs(z - feet.getZ()) <= RENDER_DISTANCE;
    }

    private void submitCells(int x, int y, int fromZ, int toZ, int color) {
        cellCollector.submit(new AABB(x, y + 0.02D, fromZ, x + 1, y + 0.04D, toZ), color);
    }

    private void onRender3D(Event<Render3D> event) {
        if (checkNull() || !enable.get() || !render.get()) return;
        RenderUtils.startDrawVirtual(event.context.stack());
        try {
            cellCollector.render3D(event.context.stack(), event.context.partialTicks());
            targetCollector.render3D(event.context.stack(), event.context.partialTicks());
        } finally {
            RenderUtils.stopDrawVirtual(event.context.stack());
        }
        if (traversing) {
            if (useBaritone) {
                pathingSchedular.renderPathing(event);
            } else {
                adjustmentSchedular.renderAdjustment(event);
            }
        }
    }

    public enum MoveMode implements ConfigEnum {
        /** PathingSchedular with the engine of SchedularSettings (Baritone). */
        BARITONE,
        /** AdjustmentSchedular along the path planned here, without Baritone. */
        ADJUSTMENT;

        @Override
        public String getConfigEnumType() {
            return "auto_visit_move_mode";
        }
    }
}
