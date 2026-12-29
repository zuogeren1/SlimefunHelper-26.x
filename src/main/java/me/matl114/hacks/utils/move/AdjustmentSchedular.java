package me.matl114.hacks.utils.move;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.modules.survival.SchedularSettings;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.CollisionUtil;
import me.matl114.utils.MathUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

@Accessors(fluent = true, chain = true)
public class AdjustmentSchedular {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final double EDGE_STEP = 1E-2;
    private static final double LINE_LENGTH = 0.8;
    private static final double FINE_TURN_THRESHOLD = 0.11;
    private static final double VERTICAL_TOLERANCE = 0.3D;
    private static final int UNREACHABLE_RETRY_TICKS = 20;
    // Entity.getBlockPosBelowThatAffectsMyMovement()
    private static final double FLOOR_OFFSET = 0.500001D;

    public enum Status {
        IDLE,
        MOVING,
        ARRIVED,
        UNREACHABLE
    }

    private final LocalPathPlanner planner = new LocalPathPlanner();
    private final BlockPos.MutableBlockPos floorPos = new BlockPos.MutableBlockPos();

    @Getter
    private Status status = Status.IDLE;

    @Nullable
    @Getter
    private Vec3 unreachableTarget;

    @Nullable
    @Setter
    private Consumer<Vec3> onUnreachable;

    private int unavailableX, unavailableY, unavailableZ, unavailableFeetX, unavailableFeetY, unavailableFeetZ;
    private int unavailableTicks;
    private int planTicks;
    private int stuckTicks;
    private double stuckX, stuckZ;
    private boolean fineTurnActive;
    private boolean fineTurnPending;
    private double fineTurnX, fineTurnZ;
    private Vec3 fineTurnTarget;
    private boolean hasPath;
    private int goalX;
    private int goalY;
    private int goalZ;
    private int planFeetX;
    private int planFeetY;
    private int planFeetZ;
    private ClimbAction climb;
    private final BlockPos.MutableBlockPos scanPos = new BlockPos.MutableBlockPos();

    private static final class ClimbAction {
        LocalPathPlanner.MoveType type;
        int x;
        int y;
        int z;
        double surface;
        int ticks;
        int startX;
        int startZ;
    }

    @Setter
    @Getter
    double extraRange = 0;

    @Setter
    @Getter
    Supplier<Vec3> center;

    @Setter
    @Getter
    boolean opposite = false;

    @Setter
    @Getter
    double adjustRange = 1.5F;

    @Setter
    @Getter
    double availableRange = 0.05;

    // true: steer even while a PathingSchedular has a Baritone goal (the caller decides when Baritone is not moving)
    @Setter
    @Getter
    boolean ignorePathing = false;

    LocalPlayer player;
    RenderCollector<List<Vec3>> renderCollector = RenderCollectors.createLinesCollector();

    public AdjustmentSchedular() {}

    /** Reset path and status. */
    public void reset() {
        status = Status.IDLE;
        unreachableTarget = null;
        hasPath = false;
        climb = null;
        unavailableTicks = 0;
        stuckTicks = 0;
        fineTurnActive = false;
        fineTurnPending = false;
        fineTurnTarget = null;
    }

    public boolean isUnreachable() {
        return status == Status.UNREACHABLE;
    }

    public void tickAdjustment(LocalPlayer player) {
        renderCollector.clear();
        this.player = player;
        if (player == null || center == null || (!ignorePathing && PathingSchedular.isCurrentPathing())) {
            status = Status.IDLE;
            return;
        }
        Vec3 target = center.get();
        if (target == null) {
            status = Status.IDLE;
            return;
        }
        Vec3 pos = player.position();
        renderCollector.submit(
                List.of(pos, target),
                SchedularSettings.INSTANCE.colorLines.get().withAlpha(255));
        double range = adjustRange + extraRange;
        if (!MathUtils.isInBox(pos.subtract(target), range)) {
            status = Status.IDLE;
            return;
        }
        if (opposite) {
            tickOpposite(player, target);
            return;
        }
        ClientLevel world = (ClientLevel) player.level();
        BlockPos feet = standingPos(player, world);
        boolean goalExists = planner.resolveGoal(world, target);
        int gx = goalExists ? planner.goalX() : (int) Math.floor(target.x);
        int gy = goalExists ? planner.goalY() : (int) Math.floor(target.y);
        int gz = goalExists ? planner.goalZ() : (int) Math.floor(target.z);
        double glide = glideFactor(player);
        if (availableRange < FINE_TURN_THRESHOLD) glide += 1;
        double restX = pos.x + player.getDeltaMovement().x * glide;
        double restZ = pos.z + player.getDeltaMovement().z * glide;
        if (!fineTurnPending
                && Math.abs(pos.x - target.x) < availableRange
                && Math.abs(pos.z - target.z) < availableRange
                && Math.abs(restX - target.x) < availableRange
                && Math.abs(restZ - target.z) < availableRange
                && ((goalExists && feet.getX() == gx && feet.getY() == gy && feet.getZ() == gz)
                        || (player.isInWater() && Math.abs(pos.y - target.y) <= VERTICAL_TOLERANCE))) {
            status = Status.ARRIVED;
            hasPath = false;
            unreachableTarget = null;
            fineTurnActive = false;
            fineTurnPending = false;
            submitVerticalModifier(verticalInput(player, target));
            return;
        }
        if (status == Status.UNREACHABLE
                && gx == unavailableX
                && gy == unavailableY
                && gz == unavailableZ
                && feet.getX() == unavailableFeetX
                && feet.getY() == unavailableFeetY
                && feet.getZ() == unavailableFeetZ
                && ++unavailableTicks < UNREACHABLE_RETRY_TICKS) return;
        if (climb != null) {
            if (climb.x == feet.getX()
                    && climb.y == feet.getY()
                    && climb.z == feet.getZ()
                    && (player.onGround() || player.isInWater())
                    && Math.abs(player.getY() - climb.surface) < 0.1) {
                climb = null;
                hasPath = false;
            } else if (climb.ticks > 30
                    || gx != goalX
                    || gy != goalY
                    || gz != goalZ
                    || (climb.type != LocalPathPlanner.MoveType.DROP
                            && player.onGround()
                            && player.getY() < climb.surface - 0.6
                            && (feet.getX() != climb.startX || feet.getZ() != climb.startZ))) {
                climb = null;
                hasPath = false;
                return;
            } else {
                executeClimb(player, target, gx, gy, gz);
                return;
            }
        }
        if (feet.equals(BlockPos.containing(target))
                || (goalExists && feet.getX() == gx && feet.getY() == gy && feet.getZ() == gz)) {
            // Already inside the target block (or the cell the target's surface belongs to): plain direct steering, no
            // sweep and no A*.
            status = Status.MOVING;
            unreachableTarget = null;
            hasPath = false;
            steer(player, target.x, target.z, target, true, false);
            return;
        }
        boolean directTarget = directClear(player, target.x, target.z);
        if (directTarget
                && ((goalExists && feet.getY() == gy) || (!goalExists && Math.abs(target.y - player.getY()) < 0.6))) {
            status = Status.MOVING;
            unreachableTarget = null;
            hasPath = false;
            steer(player, target.x, target.z, target, true, false);
            return;
        }
        boolean replan = !hasPath
                || gx != goalX
                || gy != goalY
                || gz != goalZ
                || feet.getX() != planFeetX
                || feet.getY() != planFeetY
                || feet.getZ() != planFeetZ
                || stuckTicks >= 10
                || ++planTicks >= 10;
        int current = -1;
        if (!replan) {
            for (int i = 0; i < planner.pathLength(); i++) {
                if (sameFeet(feet, i)) {
                    current = i;
                    break;
                }
            }
            if (current < 0) {
                replan = true;
            }
        }
        if (replan) {
            LocalPathPlanner.Result result =
                    planner.plan(world, feet, player.getY(), target, range, player.maxUpStep());
            planTicks = 0;
            goalX = gx;
            goalY = gy;
            goalZ = gz;
            planFeetX = feet.getX();
            planFeetY = feet.getY();
            planFeetZ = feet.getZ();
            hasPath = result != LocalPathPlanner.Result.UNREACHABLE && planner.pathLength() > 1;
            current = 0;
            if (!hasPath && result != LocalPathPlanner.Result.UNREACHABLE) {
                // Already on the closest reachable block (the target may be inside a wall, e.g. a "press into the
                // corner" goal): steer straight at the target and let the collision hold the body against it.
                status = Status.MOVING;
                unreachableTarget = null;
                steer(player, target.x, target.z, target, true, false);
                return;
            }
            if (!hasPath) {
                boolean transition =
                        status != Status.UNREACHABLE || gx != unavailableX || gy != unavailableY || gz != unavailableZ;
                status = Status.UNREACHABLE;
                unreachableTarget = target;
                unavailableX = gx;
                unavailableY = gy;
                unavailableZ = gz;
                unavailableFeetX = feet.getX();
                unavailableFeetY = feet.getY();
                unavailableFeetZ = feet.getZ();
                unavailableTicks = 0;
                if (transition && onUnreachable != null) {
                    onUnreachable.accept(target);
                }
                return;
            }
            unreachableTarget = null;
        }
        status = Status.MOVING;
        int next = Math.min(current + 1, planner.pathLength() - 1);
        LocalPathPlanner.MoveType move = planner.pathMove(next);
        boolean vertical = move != LocalPathPlanner.MoveType.WALK
                || Math.abs(planner.pathSurface(next) - planner.pathSurface(current)) > 0.01;
        if (vertical) {
            climb = new ClimbAction();
            climb.type = move;
            climb.x = planner.pathX(next);
            climb.y = planner.pathY(next);
            climb.z = planner.pathZ(next);
            climb.surface = planner.pathSurface(next);
            climb.startX = feet.getX();
            climb.startZ = feet.getZ();
            executeClimb(player, target, gx, gy, gz);
        } else {
            double wx = planner.pathX(next) + 0.5;
            double wz = planner.pathZ(next) + 0.5;
            if (directTarget) {
                wx = target.x;
                wz = target.z;
            } else if (Math.hypot(
                                    player.getX() - planner.pathX(current) - 0.5,
                                    player.getZ() - planner.pathZ(current) - 0.5)
                            > 0.1
                    && !directClear(player, wx, wz)) {
                // Off-centre in the current cell, the body overhangs a neighbouring column and would catch on a wall
                // corner (8-direction keys cannot steer the small sideways part). Re-centre first: moving from the
                // cell centre to the next node centre is collision free by the planner's no-corner-cutting rule.
                wx = planner.pathX(current) + 0.5;
                wz = planner.pathZ(current) + 0.5;
            } else {
                for (int i = next + 1; i < planner.pathLength(); i++) {
                    if (planner.pathMove(i) != LocalPathPlanner.MoveType.WALK
                            || Math.abs(planner.pathSurface(i) - planner.pathSurface(i - 1)) > 0.01) {
                        break;
                    }
                    double candidateX = planner.pathX(i) + 0.5;
                    double candidateZ = planner.pathZ(i) + 0.5;
                    if (directClear(player, candidateX, candidateZ)) {
                        wx = candidateX;
                        wz = candidateZ;
                    }
                }
            }
            steer(player, wx, wz, target, wx == target.x && wz == target.z, false);
        }
        renderPlan(target);
    }

    private void renderPlan(Vec3 target) {
        if (!hasPath) {
            return;
        }
        List<Vec3> points = new ArrayList<>(planner.pathLength() + 1);
        for (int i = 0; i < planner.pathLength(); i++) {
            points.add(new Vec3(planner.pathX(i) + 0.5, planner.pathSurface(i) + 0.05, planner.pathZ(i) + 0.5));
        }
        points.add(target);
        renderCollector.submit(
                points, SchedularSettings.INSTANCE.colorLines.get().withAlpha(255));
    }

    private void executeClimb(LocalPlayer player, Vec3 target, int gx, int gy, int gz) {
        climb.ticks++;
        boolean landingGoal = climb.x == gx && climb.y == gy && climb.z == gz;
        // Steer to the landing cell centre even when it is the goal cell: a drop must carry the whole body past
        // the edge, and the fine alignment to the target runs after the action completes.
        double wx = climb.x + 0.5;
        double wz = climb.z + 0.5;
        boolean jump = player.onGround()
                && (climb.type == LocalPathPlanner.MoveType.JUMP
                        || (player.horizontalCollision && climb.surface - player.getY() > player.maxUpStep()))
                && Math.hypot(player.getX() - climb.x - 0.5, player.getZ() - climb.z - 0.5) < 1.3;
        steer(player, wx, wz, new Vec3(wx, climb.surface, wz), false, jump);
        status = Status.MOVING;
        renderPlan(target);
    }

    /** Whether the first block toward (tx, tz) is clear on the current level. */
    private boolean directClear(LocalPlayer player, double tx, double tz) {
        ClientLevel world = (ClientLevel) player.level();
        double dx = tx - player.getX();
        double dz = tz - player.getZ();
        double distance = Math.hypot(dx, dz);
        if (distance > 1.0) {
            dx /= distance;
            dz /= distance;
        }
        if (boxSweepBlocked(world, player, dx, dz)) {
            return false;
        }
        AABB original = player.getBoundingBox();
        if (player.isInWater()) {
            return true;
        }
        int samples = Math.max(1, (int) Math.ceil(Math.min(distance, 1.0) / 0.25));
        double half = original.getXsize() * 0.5;
        for (int i = 1; i <= samples; i++) {
            double x = player.getX() + dx * i / samples;
            double z = player.getZ() + dz * i / samples;
            double top = Double.NEGATIVE_INFINITY;
            int feetY = (int) Math.floor(player.getY());
            for (int bx = (int) Math.floor(x - half); bx <= (int) Math.floor(x + half); bx++) {
                for (int bz = (int) Math.floor(z - half); bz <= (int) Math.floor(z + half); bz++) {
                    for (int by = feetY - 1; by <= feetY; by++) {
                        scanPos.set(bx, by, bz);
                        BlockState state = world.getBlockState(scanPos);
                        for (AABB collision :
                                state.getCollisionShape(world, scanPos).toAabbs()) {
                            AABB box = collision.move(scanPos);
                            if (box.maxX > x - half
                                    && box.minX < x + half
                                    && box.maxZ > z - half
                                    && box.minZ < z + half
                                    && box.maxY <= player.getY() + 0.01) {
                                top = Math.max(top, box.maxY);
                            }
                        }
                    }
                }
            }
            if (Math.abs(top - player.getY()) > 0.01) {
                return false;
            }
        }
        return true;
    }

    /**
     * The block cell the player stands in: blocks colliding with the player's box (horizontal extent only) over
     * y = (minY - 0.5, minY) hold the body up. If one of them is in the getBlockPos() column, that is the cell;
     * otherwise the cell above the supporting column closest to getBlockPos() (the centre may hang over air while
     * the box still rests on a ledge). The column of getBlockPos() when nothing supports the box.
     *
     * <p>On the ground the cell's y follows {@link LocalPathPlanner}: above any floor higher than half a block. A
     * player on an ender chest sunk into the floor (0.875 high) is therefore in the cell above the chest, although
     * getBlockPos() is the chest itself. The offset is the one of vanilla's getVelocityAffectingPos(); exactly 0.5
     * would put a player on a bottom slab one cell too low or too high depending on rounding. In the air and in water
     * the plain block y is kept, a jump must not count as landed halfway up.
     */
    private static BlockPos standingPos(LocalPlayer player, ClientLevel world) {
        BlockPos feet = player.blockPosition();
        if (player.onGround()) {
            feet = feet.atY((int) Math.floor(player.getY() - FLOOR_OFFSET) + 1);
        }
        AABB box = player.getBoundingBox();
        AABB below = new AABB(box.minX, box.minY - 0.5, box.minZ, box.maxX, box.minY, box.maxZ);
        BlockPos best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (BlockPos support : CollisionUtil.getBoxCollision(world, player, below)) {
            int dx = support.getX() - feet.getX();
            int dz = support.getZ() - feet.getZ();
            if (dx == 0 && dz == 0) {
                return feet;
            }
            int distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                best = support;
                bestDistance = distance;
            }
        }
        return best == null ? feet : new BlockPos(best.getX(), feet.getY(), best.getZ());
    }

    private boolean sameFeet(BlockPos feet, int i) {
        return feet.getX() == planner.pathX(i) && feet.getY() == planner.pathY(i) && feet.getZ() == planner.pathZ(i);
    }

    private boolean boxSweepBlocked(ClientLevel world, LocalPlayer player, double dx, double dz) {
        Vec3 movement = new Vec3(dx, 0, dz);
        AABB original = player.getBoundingBox();
        AABB raised = new AABB(
                original.minX, original.minY + 0.01, original.minZ, original.maxX, original.maxY, original.maxZ);
        AABB swept = raised.expandTowards(movement);
        Iterator<BlockPos> iterator = RaycastUtils.createRaycastBlockPosIterator(raised, movement, true);
        while (iterator.hasNext()) {
            BlockPos pos = iterator.next();
            BlockState state = world.getBlockState(pos);
            for (AABB collision : state.getCollisionShape(world, pos).toAabbs()) {
                if (swept.intersects(collision.move(pos))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Distance factor the player still slides after releasing all keys: v * f / (1 - f). */
    private double glideFactor(LocalPlayer player) {
        Vec3 pos = player.position();
        floorPos.set((int) Math.floor(pos.x), (int) Math.floor(pos.y - 0.5000001), (int) Math.floor(pos.z));
        double friction = player.onGround()
                ? 0.91
                        * player.level()
                                .getBlockState(floorPos)
                                .getBlock()
                                .getFriction()
                : 0.91;
        friction = Math.min(friction, 0.98);
        return friction / (1 - friction);
    }

    private void steer(LocalPlayer player, double wx, double wz, Vec3 target, boolean fine, boolean jumpNode) {
        Vec3 pos = player.position();
        double dx = wx - pos.x;
        double dz = wz - pos.z;
        boolean precision = fine && availableRange < FINE_TURN_THRESHOLD;
        if (!precision || !player.onGround() || !target.equals(fineTurnTarget)) {
            fineTurnActive = false;
            fineTurnPending = false;
        }
        if (precision
                && Math.abs(dx) < availableRange
                && Math.abs(dz) < availableRange
                && Math.hypot(player.getDeltaMovement().x, player.getDeltaMovement().z) < 0.002) {
            fineTurnActive = false;
            fineTurnPending = false;
            submitTurnInput(player, 0, 0, target);
            return;
        }
        if (precision
                && player.onGround()
                && (fineTurnActive || (Math.abs(dx) < FINE_TURN_THRESHOLD && Math.abs(dz) < FINE_TURN_THRESHOLD))) {
            fineTurnActive = true;
            fineTurnTarget = target;
            steerByTurning(player, dx, dz, target);
            return;
        }
        boolean braking = false;
        if (precision && player.onGround()) {
            Vec3 velocity = player.getDeltaMovement();
            double speed = Math.hypot(velocity.x, velocity.z);
            double toward = speed > 1.0E-4 ? (dx * velocity.x + dz * velocity.z) / speed : 0;
            if (toward > 0 && player.getSpeed() > 0) {
                double friction = glideFactor(player);
                friction /= 1 + friction;
                double slipperiness = friction / 0.91;
                double acceleration =
                        player.getSpeed() * 0.21600002 / (slipperiness * slipperiness * slipperiness) * 0.98;
                double brakingDistance = 0;
                double remainingSpeed = speed;
                while (remainingSpeed > acceleration) {
                    remainingSpeed -= acceleration;
                    brakingDistance += remainingSpeed;
                    remainingSpeed *= friction;
                }
                if (toward <= brakingDistance + availableRange * 0.5) {
                    dx = -velocity.x;
                    dz = -velocity.z;
                    braking = true;
                }
            }
        }
        if (fine && !braking) {
            double glide = glideFactor(player);
            dx -= player.getDeltaMovement().x * glide;
            dz -= player.getDeltaMovement().z * glide;
            if (Math.hypot(dx, dz) < Math.max(FINE_TURN_THRESHOLD, availableRange) * 0.5) {
                dx = 0;
                dz = 0;
            }
        }
        // Slide along a wall: when one axis is already blocked by a collision but the other still has an error, drop
        // the blocked component. Otherwise the 8-direction key mapping keeps pushing straight into the wall and the
        // small sideways error (e.g. pressing into a corner) is never corrected.
        AABB box = player.getBoundingBox();
        double slideThreshold = availableRange * 0.5;
        boolean blockedX = Math.abs(dx) > 1.0E-3
                && !player.level().noCollision(player, box.move(Math.signum(dx) * 0.02, 0, 0));
        boolean blockedZ = Math.abs(dz) > 1.0E-3
                && !player.level().noCollision(player, box.move(0, 0, Math.signum(dz) * 0.02));
        if (blockedX && !blockedZ && Math.abs(dz) > slideThreshold) {
            dx = 0;
        } else if (blockedZ && !blockedX && Math.abs(dx) > slideThreshold) {
            dz = 0;
        }
        double yaw = Math.toRadians(player.getYRot());
        double forward = -dx * Math.sin(yaw) + dz * Math.cos(yaw);
        double left = dx * Math.cos(yaw) + dz * Math.sin(yaw);
        int sector =
                dx == 0 && dz == 0 ? -1 : Math.floorMod((int) Math.round(Math.atan2(left, forward) * 4 / Math.PI), 8);
        boolean forwardKey = sector == 0 || sector == 1 || sector == 7;
        PlayerInputManager.Modifier modifier = PlayerInputManager.Modifier.empty(0)
                .forward(forwardKey)
                .backward(sector == 3 || sector == 4 || sector == 5)
                .left(sector == 1 || sector == 2 || sector == 3)
                .right(sector == 5 || sector == 6 || sector == 7);
        Boolean vertical = verticalInput(player, new Vec3(wx, target.y, wz));
        modifier = modifier.jump(jumpNode || Boolean.TRUE.equals(vertical))
                .sprint(!fine && forwardKey && !Boolean.FALSE.equals(vertical));
        PlayerInputManager.INSTANCE.addInputModifier(modifier, 0);
        if (sector >= 0) {
            if (stuckTicks == 0) {
                stuckX = pos.x;
                stuckZ = pos.z;
            }
            if (Math.hypot(pos.x - stuckX, pos.z - stuckZ) >= 0.03) {
                stuckTicks = 0;
                stuckX = pos.x;
                stuckZ = pos.z;
            } else {
                stuckTicks++;
            }
        } else {
            stuckTicks = 0;
        }
    }

    private void steerByTurning(LocalPlayer player, double dx, double dz, Vec3 target) {
        double glide = glideFactor(player);
        double friction = glide / (1 + glide);
        double slipperiness = friction / 0.91;
        double acceleration =
                player.getSpeed() * 0.21600002 / (slipperiness * slipperiness * slipperiness) * 0.98;
        if (fineTurnPending && target.equals(fineTurnTarget)) {
            fineTurnPending = false;
            submitTurnInput(player, fineTurnX, fineTurnZ, target);
            return;
        }
        fineTurnPending = false;
        Vec3 velocity = player.getDeltaMovement();
        double restX = dx - velocity.x / (1 - friction);
        double restZ = dz - velocity.z / (1 - friction);
        if (acceleration <= 0 || (Math.abs(restX) < availableRange && Math.abs(restZ) < availableRange)) {
            submitTurnInput(player, 0, 0, target);
            return;
        }
        double distance = Math.hypot(restX, restZ);
        double step = acceleration / (1 - friction);
        double unitX = restX / distance;
        double unitZ = restZ / distance;
        if (distance > 2 * step) {
            submitTurnInput(player, unitX, unitZ, target);
            return;
        }
        // Two full-strength inputs can place the eventual no-input resting point at the target.
        double along = distance / (2 * step);
        double across = Math.sqrt(1 - along * along);
        double firstX = unitX * along - unitZ * across;
        double firstZ = unitZ * along + unitX * across;
        double secondX = unitX * along + unitZ * across;
        double secondZ = unitZ * along - unitX * across;
        if (firstX * velocity.x + firstZ * velocity.z > secondX * velocity.x + secondZ * velocity.z) {
            double swapX = firstX;
            double swapZ = firstZ;
            firstX = secondX;
            firstZ = secondZ;
            secondX = swapX;
            secondZ = swapZ;
        }
        if (submitTurnInput(player, firstX, firstZ, target)) {
            fineTurnPending = true;
            fineTurnX = secondX;
            fineTurnZ = secondZ;
            fineTurnTarget = target;
        }
    }

    private boolean submitTurnInput(LocalPlayer player, double x, double z, Vec3 target) {
        boolean move = x != 0 || z != 0;
        if (move) {
            float yaw = (float) Math.toDegrees(Math.atan2(-x, z));
            move = RotationManager.INSTANCE.request(RotationManager.ofDirection(Optional.empty(), Optional.of(yaw))
                    .priority(Integer.MIN_VALUE + 1));
        }
        Boolean vertical = verticalInput(player, target);
        PlayerInputManager.INSTANCE.addInputModifier(
                PlayerInputManager.Modifier.empty(0)
                        .forward(move)
                        .backward(false)
                        .left(false)
                        .right(false)
                        .jump(Boolean.TRUE.equals(vertical))
                        .sprint(false),
                0);
        return move;
    }

    /** Preserve flat-ground escape steering for opposite mode. */
    private void tickOpposite(LocalPlayer player, Vec3 target) {
        Vec3 pos = player.position();
        Boolean vertical = verticalInput(player, target);
        if (MathUtils.isInBox(pos, target, availableRange)) {
            status = Status.ARRIVED;
            return;
        }
        if (Math.abs(pos.x - target.x) < availableRange && Math.abs(pos.z - target.z) < availableRange) {
            submitVerticalModifier(vertical);
            status = Status.ARRIVED;
            return;
        }
        Vec3 flat = new Vec3(pos.x - target.x, 0, pos.z - target.z);
        if (flat.lengthSqr() < 1.0E-8) {
            submitVerticalModifier(vertical);
            return;
        }
        int collisions = countAdjacentXZCollisions(player, flat);
        PlayerInputManager.Modifier modifier;
        if (collisions >= 2) modifier = null;
        else if (collisions == 1) {
            Vec2 pitchYaw = EntityUtils.rotationToPitchYaw(target.subtract(pos));
            RotationManager.INSTANCE.push(
                    RotationManager.ofDirection(pitchYaw.x, pitchYaw.y).priority(Integer.MIN_VALUE + 1));
            modifier = PlayerInputManager.Modifier.empty(0)
                    .forward(true)
                    .backward(false)
                    .left(false)
                    .right(false);
        } else modifier = buildWasdModifier(player, flat.normalize());
        if (modifier != null) {
            if (vertical != null) modifier = vertical ? modifier.jump(true) : modifier.sprint(false);
            PlayerInputManager.INSTANCE.addInputModifier(modifier, 0);
            status = Status.MOVING;
        } else submitVerticalModifier(vertical);
    }
    /** In water or lava, hold jump to rise and disable sprint to sink so the player meets the target Y. */
    @Nullable
    private Boolean verticalInput(LocalPlayer player, Vec3 target) {
        if (opposite || (!player.isInWater() && !player.isInLava())) {
            return null;
        }
        double dy = target.y - player.getY();
        if (dy > VERTICAL_TOLERANCE) {
            return true;
        }
        if (dy < -VERTICAL_TOLERANCE) {
            return false;
        }
        return null;
    }

    private void submitVerticalModifier(@Nullable Boolean verticalInput) {
        if (verticalInput == null) {
            return;
        }
        PlayerInputManager.Modifier modifier = PlayerInputManager.Modifier.empty(0);
        modifier = verticalInput ? modifier.jump(true) : modifier.sprint(false);
        PlayerInputManager.INSTANCE.addInputModifier(modifier, 0);
    }

    private int countAdjacentXZCollisions(LocalPlayer player, Vec3 direction) {
        Vec3 step = direction.normalize().scale(EDGE_STEP);
        AABB movedBox = player.getBoundingBox().move(step);
        BlockPos basePos = player.blockPosition();
        int minY = (int) Math.floor(movedBox.minY);
        int maxY = (int) Math.ceil(movedBox.maxY) - 1;
        int collisions = 0;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }

                boolean collided = false;
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(basePos.getX() + dx, y, basePos.getZ() + dz);
                    VoxelShape shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
                    if (shape.isEmpty()) {
                        continue;
                    }

                    for (AABB box : shape.toAabbs()) {
                        if (movedBox.intersects(box.move(pos))) {
                            collided = true;
                            break;
                        }
                    }
                    if (collided) {
                        break;
                    }
                }

                if (collided) {
                    collisions++;
                    if (collisions >= 2) {
                        return collisions;
                    }
                }
            }
        }
        return collisions;
    }

    private PlayerInputManager.Modifier buildWasdModifier(LocalPlayer player, Vec3 direction) {
        double yawRad = Math.toRadians(player.getYRot());
        double forwardAmount = -direction.x * Math.sin(yawRad) + direction.z * Math.cos(yawRad);
        double sidewaysAmount = direction.x * Math.cos(yawRad) + direction.z * Math.sin(yawRad);

        PlayerInputManager.Modifier modifier = PlayerInputManager.Modifier.empty(0)
                .forward(forwardAmount > 1.0E-3)
                .backward(forwardAmount < -1.0E-3)
                .left(sidewaysAmount > 1.0E-3)
                .right(sidewaysAmount < -1.0E-3);

        if (!modifier.forward() && !modifier.backward() && !modifier.left() && !modifier.right()) {
            modifier = modifier.forward(true);
        }
        return modifier;
    }

    public void renderAdjustment(Event<Render3D> event) {
        if (!SchedularSettings.INSTANCE.enableRender.get()) {
            return;
        }
        RenderUtils.startDrawVirtual(event.context.stack());
        try {
            renderCollector.render3D(event.context.stack(), event.context.partialTicks());
        } finally {
            RenderUtils.stopDrawVirtual(event.context.stack());
        }
    }
}
