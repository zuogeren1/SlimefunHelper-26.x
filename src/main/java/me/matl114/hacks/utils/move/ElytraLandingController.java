package me.matl114.hacks.utils.move;

import java.util.Optional;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Searches outward and forward for a safe floor, then approaches its center and dives when it can still pass over the
 * spot with speed and height. It brakes at the simulated height, reverses yaw to slow a likely overshoot, and
 * re-deploys the elytra while falling. The owner calls {@link #start()} then {@link #tick()} every tick until
 * {@link Status#LANDED} or {@link Status#FAILED}.
 */
public final class ElytraLandingController {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final int[] SEARCH_RADII = {8, 24, 48, 96};
    private static final int MAX_FORWARD_SEARCHES = 4;
    private static final int FORWARD_SEARCH_STEP = 96;
    // Extra height for the decision tick and rounding.
    private static final double BRAKE_MARGIN = 4.0D;
    // Reverse horizontal steering when moving toward the spot fast enough to overshoot in about ten ticks.
    private static final int BRAKE_OVERSHOOT_TICKS = 10;
    private static final int BRAKE_SIM_MAX_TICKS = 200;
    private static final double BRAKE_STEADY_FALL_SPEED = 0.149491550081D;
    private static final float APPROACH_PITCH = 0.0F;
    private static final float DIVE_PITCH = 89.9F;
    private static final float BRAKE_PITCH = 0.0F;
    private static final int DIVE_SIM_MAX_TICKS = 600;
    private static final double PASS_MIN_HEIGHT = 50.0D;
    // The yaw does not affect the vertical result at pitch 0.
    private static final int BRAKE_SIM_FLIP_TICKS = 2;
    private static final int APPROACH_TIMEOUT_TICKS = 1200;

    private final StateMachine machine = new StateMachine(
            Status.IDLE.ordinal(),
            this::gate,
            this::idle,
            this::approach,
            this::dive,
            this::brake,
            this::idle,
            this::idle);
    private BlockPos floor;
    private int landingTicks;

    public enum Status {
        IDLE,
        APPROACHING,
        DIVING,
        BRAKING,
        LANDED,
        FAILED
    }

    public void start() {
        if (mc.player == null || mc.level == null) {
            machine.setState(Status.FAILED.ordinal());
            return;
        }
        floor = findLanding(mc.level, mc.player);
        landingTicks = 0;
        machine.setState((floor == null ? Status.FAILED : Status.APPROACHING).ordinal());
    }

    public void start(BlockPos position) {
        if (mc.player == null || mc.level == null || position == null) {
            floor = null;
            machine.setState(Status.FAILED.ordinal());
            return;
        }
        floor = findFloorBelow(mc.level, position);
        landingTicks = 0;
        machine.setState((floor == null ? Status.FAILED : Status.APPROACHING).ordinal());
    }

    public void cancel() {
        machine.setState(Status.IDLE.ordinal());
        floor = null;
    }

    public Status getStatus() {
        return Status.values()[machine.getState()];
    }

    @Nullable
    public BlockPos getLandingFloor() {
        return floor;
    }

    public boolean isActive() {
        Status status = getStatus();
        return status == Status.APPROACHING || status == Status.DIVING || status == Status.BRAKING;
    }

    public Status tick() {
        if (isActive()) machine.step();
        return getStatus();
    }

    private int gate(StateMachine machine, int state) {
        if (mc.player == null || mc.level == null) return endStep(machine, Status.FAILED);
        if (mc.player.onGround() && !mc.player.isFallFlying()) return endStep(machine, Status.LANDED);
        if (!mc.player.isFallFlying()) {
            ElytraExtra.INSTANCE.autoTakeoff();
            return endStep(machine, getStatus());
        }
        if (hasLanded(mc.player, floor)) return endStep(machine, Status.LANDED);
        if (++landingTicks > APPROACH_TIMEOUT_TICKS) return endStep(machine, Status.FAILED);
        return state;
    }

    private int idle(StateMachine machine) {
        return endStep(machine, getStatus());
    }

    private int approach(StateMachine machine) {
        Vec3 position = mc.player.position();
        Vec3 target = landingTarget();
        Vec3 velocity = mc.player.getDeltaMovement();
        if (divePassesTarget(
                position, velocity, target, yawToward(target.subtract(position)), PASS_MIN_HEIGHT, DIVE_SIM_MAX_TICKS))
            return Status.DIVING.ordinal();
        if (shouldBrake(position, velocity, target)) return Status.BRAKING.ordinal();
        requestRotation(APPROACH_PITCH, yawToward(target.subtract(position)));
        return endStep(machine, Status.APPROACHING);
    }

    private int dive(StateMachine machine) {
        Vec3 position = mc.player.position();
        Vec3 target = landingTarget();
        if (shouldBrake(position, mc.player.getDeltaMovement(), target)) return Status.BRAKING.ordinal();
        requestRotation(DIVE_PITCH, yawToward(target.subtract(position)));
        return endStep(machine, Status.DIVING);
    }

    private int brake(StateMachine machine) {
        Vec3 toTarget = landingTarget().subtract(mc.player.position());
        Vec3 velocity = mc.player.getDeltaMovement();
        float yaw = yawToward(toTarget);
        double horizontalDot = velocity.x * toTarget.x + velocity.z * toTarget.z;
        if (horizontalDot > 0.0D && velocity.horizontalDistance() * BRAKE_OVERSHOOT_TICKS > toTarget.horizontalDistance()) {
            yaw += 180.0F;
        }
        requestRotation(BRAKE_PITCH, yaw);
        return endStep(machine, Status.BRAKING);
    }

    private static int endStep(StateMachine machine, Status status) {
        machine.markForEndState();
        return status.ordinal();
    }

    private Vec3 landingTarget() {
        return new Vec3(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 0.5D);
    }

    private boolean shouldBrake(Vec3 position, Vec3 velocity, Vec3 target) {
        double height = position.y - target.y;
        double requiredHeight =
                brakeHeight(velocity, mc.player.getYRot(), BRAKE_SIM_FLIP_TICKS, BRAKE_SIM_MAX_TICKS) + BRAKE_MARGIN;
        return height <= requiredHeight;
    }

    private BlockPos forwardSearchOrigin(BlockPos origin) {
        Vec3 velocity = mc.player.getDeltaMovement();
        double horizontalSpeed = velocity.horizontalDistance();
        Vec3 forward;
        if (horizontalSpeed < 1.0E-3D) {
            double yaw = Math.toRadians(mc.player.getYRot());
            forward = new Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
        } else {
            forward = new Vec3(velocity.x / horizontalSpeed, 0.0D, velocity.z / horizontalSpeed);
        }
        return origin.offset((int) Math.round(forward.x * FORWARD_SEARCH_STEP), 0, (int)
                Math.round(forward.z * FORWARD_SEARCH_STEP));
    }

    @Nullable
    private BlockPos findLanding(Level world, LocalPlayer player) {
        BlockPos origin = player.blockPosition();
        for (int forwardSearch = 0; forwardSearch <= MAX_FORWARD_SEARCHES; forwardSearch++) {
            int maxDrop = Math.max(1, origin.getY() - world.getMinY());
            for (int radius : SEARCH_RADII) {
                BlockPos candidate = findLandingInRadius(world, player, origin, radius, maxDrop);
                if (candidate != null) return candidate;
            }
            origin = forwardSearchOrigin(origin);
        }
        return null;
    }

    @Nullable
    private static BlockPos findLandingInRadius(
            Level world, LocalPlayer player, BlockPos origin, int radius, int maxDrop) {
        BlockPos best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        int startY = Math.min(origin.getY(), world.getMinY() + world.getHeight() - 3);
        int minY = Math.max(world.getMinY(), startY - maxDrop);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                double horizontalDistanceSquared = (double) dx * dx + (double) dz * dz;
                if (horizontalDistanceSquared > (double) radius * radius) continue;
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!world.hasChunkAt(x >> 4, z >> 4)) continue;
                for (int y = startY; y >= minY; y--) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    BlockState state = world.getBlockState(candidate);
                    if (state.getCollisionShape(world, candidate).isEmpty() && !state.liquid()) continue;
                    if (isSafeLanding(world, player, candidate, state)) {
                        double drop = origin.getY() - y;
                        double cost = horizontalDistanceSquared + drop * drop * 0.02D;
                        if (cost < bestCost) {
                            bestCost = cost;
                            best = candidate;
                        }
                    }
                    break;
                }
            }
        }
        return best;
    }

    @Nullable
    private static BlockPos findFloorBelow(Level world, BlockPos position) {
        int x = position.getX();
        int z = position.getZ();
        if (!world.hasChunkAt(x >> 4, z >> 4)) return null;
        for (int y = Math.min(position.getY(), world.getMinY() + world.getHeight() - 1);
                y >= world.getMinY();
                y--) {
            BlockPos floor = new BlockPos(x, y, z);
            BlockState state = world.getBlockState(floor);
            if (!state.isAir() && !state.liquid()) return floor;
        }
        return null;
    }

    private static boolean isSafeLanding(Level world, LocalPlayer player, BlockPos floor, BlockState state) {
        if (state.isAir() || state.liquid() || state.canBeReplaced()) return false;
        var shape = state.getCollisionShape(world, floor);
        if (shape.isEmpty()
                || Math.abs(shape.max(Direction.Axis.Y) - 1.0D) > 1.0E-6D
                || !state.isFaceSturdy(world, floor, Direction.UP)) return false;
        if (world.getFluidState(floor).is(FluidTags.LAVA)
                || world.getFluidState(floor.above()).is(FluidTags.LAVA)
                || world.getFluidState(floor.above(2)).is(FluidTags.LAVA)) return false;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (world.getFluidState(floor.above().relative(direction)).is(FluidTags.LAVA)
                    || world.getFluidState(floor.above(2).relative(direction)).is(FluidTags.LAVA)) return false;
        }
        return world.getBlockState(floor.above()).isAir()
                && world.getBlockState(floor.above(2)).isAir()
                && world.noCollision(
                        player,
                        new AABB(
                                floor.getX() + 0.2D,
                                floor.getY() + 1.0D,
                                floor.getZ() + 0.2D,
                                floor.getX() + 0.8D,
                                floor.getY() + 2.8D,
                                floor.getZ() + 0.8D));
    }

    private static boolean hasLanded(LocalPlayer player, BlockPos floor) {
        if (player == null || floor == null || !player.onGround()) return false;
        Vec3 velocity = player.getDeltaMovement();
        return Math.abs(velocity.y) <= 0.5D / 20.0D
                && Math.abs(player.getY() - (floor.getY() + 1.0D)) <= 0.15D
                && Math.abs(player.getX() - (floor.getX() + 0.5D)) <= 0.35D
                && Math.abs(player.getZ() - (floor.getZ() + 0.5D)) <= 0.35D;
    }

    private static float yawToward(Vec3 delta) {
        return (float) (Math.atan2(-delta.x, delta.z) * (180.0D / Math.PI));
    }

    private static Vec3 glideStep(Vec3 velocity, float pitch, float yaw) {
        return EntityUtils.calculateGlidingVelocity(mc.player, velocity, Vec3.directionFromRotation(pitch, yaw), true);
    }

    private static boolean divePassesTarget(
            Vec3 position, Vec3 velocity, Vec3 target, float yaw, double minHeightAboveTarget, int maxTicks) {
        Vec3 simulatedPosition = position;
        Vec3 simulatedVelocity = velocity;
        double previousDistance = target.subtract(position).horizontalDistance();
        double minDistance = previousDistance;
        double horizontalSpeedAtClosest = velocity.horizontalDistance();
        double yAtClosest = position.y;
        double minimumHeight = target.y + minHeightAboveTarget;
        for (int tick = 0; tick < maxTicks; tick++) {
            simulatedVelocity = glideStep(simulatedVelocity, 90.0F, yaw);
            simulatedPosition = simulatedPosition.add(simulatedVelocity);
            double horizontalDistance = target.subtract(simulatedPosition).horizontalDistance();
            if (horizontalDistance <= minDistance) {
                minDistance = horizontalDistance;
                horizontalSpeedAtClosest = simulatedVelocity.horizontalDistance();
                yAtClosest = simulatedPosition.y;
            }
            if (horizontalDistance > previousDistance) {
                return horizontalSpeedAtClosest > 0.1D && yAtClosest > minimumHeight;
            }
            if (simulatedPosition.y <= minimumHeight) return false;
            previousDistance = horizontalDistance;
        }
        return false;
    }

    private static double brakeHeight(Vec3 velocity, float brakeYaw, int flipTicks, int maxTicks) {
        if (-Math.min(0.0D, velocity.y) <= BRAKE_STEADY_FALL_SPEED * 1.01D) return 0.0D;

        double height = 0.0D;
        for (int tick = 0; tick < maxTicks; tick++) {
            float yaw = brakeYaw + (((tick / flipTicks) % 2 == 1) ? 180.0F : 0.0F);
            velocity = glideStep(velocity, 0.0F, yaw);
            double verticalStep = Math.min(0.0D, velocity.y);
            height -= verticalStep;
            if (-verticalStep <= BRAKE_STEADY_FALL_SPEED * 1.01D) break;
        }
        return height;
    }

    private static void requestRotation(float pitch, float yaw) {
        RotationManager.INSTANCE.request(RotationManager.ofDirection(Optional.of(pitch), Optional.of(yaw))
                .applyMoveFix(false)
                .priority(Integer.MIN_VALUE));
    }
}
