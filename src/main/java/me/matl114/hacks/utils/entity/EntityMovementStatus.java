package me.matl114.hacks.utils.entity;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import it.unimi.dsi.fastutil.floats.FloatArraySet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import me.matl114.hacks.modules.combat.CombatExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hooks.ViaFabricPlusHooks;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

public class EntityMovementStatus<T extends Entity> implements Cloneable {
    public EntityMovementStatus(T entity) {
        this.entity = entity;
        onGround = entity.onGround();
        horizontalCollision = entity.horizontalCollision;
        verticalCollision = entity.verticalCollision;
        groundCollision = entity.verticalCollisionBelow;
        pos = entity.position();
        pitch = entity.getXRot();
        yaw = entity.getYRot();
        vec = entity.getDeltaMovement();
        speed = entity.flyDist;
        distanceTraveled = entity.moveDist;
        sprinting = entity.isSprinting();
        touchingWater = entity.isInWater();
        collidedSoftly = entity.minorHorizontalCollision;
        submergedInWater = entity.isUnderWater();
        inPowderSnow = entity.isInPowderSnow;
        noClip = entity.noPhysics;
        riding = entity.isPassenger();
        swimming = entity.isSwimming();
        flying = entity instanceof LocalPlayer player && player.getAbilities().flying;
        flySpeed = entity instanceof LocalPlayer player
                ? player.getAbilities().getFlyingSpeed()
                : 0.0F;
        gliding = entity instanceof LivingEntity living && living.isFallFlying();
        inLava = entity.isInLava();
        lavaHeight = entity.getFluidHeight(FluidTags.LAVA);
        wasInPowderSnow = entity.wasInPowderSnow;
        upwardInput = entity instanceof LivingEntity living ? living.yya : 0.0F;
        movementMultiplier = entity.stuckSpeedMultiplier;
        snapshotBox = entity.getBoundingBox().move(pos.reverse());
        supportingBlock = entity.mainSupportingBlockPos;
        sneakAtLedge = entity.isShiftKeyDown();
        bypassLanding = entity.isSuppressingBounce();
        fallDistance = entity.fallDistance;
    }

    public T entity;
    public boolean onGround;
    public boolean horizontalCollision;
    public boolean verticalCollision;
    public boolean groundCollision;
    public boolean collidedSoftly;
    public Vec3 pos;
    public float pitch;
    public float yaw;
    public Vec3 vec;
    public float speed;
    public float distanceTraveled;
    public boolean sprinting;
    public boolean touchingWater;
    public boolean submergedInWater;
    public boolean inPowderSnow;

    private final boolean noClip;
    private final boolean riding;
    private final boolean swimming;
    private final boolean flying;
    private final boolean gliding;
    private final boolean inLava;
    private final boolean wasInPowderSnow;
    private final float flySpeed;
    private final float upwardInput;
    private final double lavaHeight;
    private final AABB snapshotBox;
    private final boolean sneakAtLedge;
    private final boolean bypassLanding;
    private Optional<BlockPos> supportingBlock;
    private double fallDistance;
    private Vec3 movementMultiplier;

    @Override
    @SuppressWarnings("unchecked")
    public EntityMovementStatus<T> clone() {
        try {
            return (EntityMovementStatus<T>) super.clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }

    /** Resolves key input to the travel vector, then advances a snapshot taken at the travel boundary. */
    public EntityMovementStatus<T> simulateTravel(PlayerInputUtils.Input input) {
        boolean immobile = entity instanceof LivingEntity living && (living.isDeadOrDying() || living.isSleeping());
        Vec2 direction = immobile ? Vec2.ZERO : movementInputVector(input.sidewaysSpeed(), input.forwardSpeed());
        direction = EntityUtils.applyMovementFactors(entity, direction);
        return simulateTravel(new Vec3(direction.x, upwardInput, direction.y), !immobile && input.jump());
    }

    /** Advances one travel call using the supplied, already scaled movement input. */
    public EntityMovementStatus<T> simulateTravel(Vec3 movementInput, boolean jumping) {
        if (entity instanceof LocalPlayer player) {
            simulatePlayerTravel(player, movementInput, jumping);
        } else if (entity instanceof Player && entity.isPassenger()) {
            return this;
        } else if (entity instanceof LivingEntity) {
            pos = CombatExtra.INSTANCE
                    .getTracker(entity)
                    .getNextInterpolatedPosition(entity, 1, CombatExtra.INSTANCE.maySkipInterpolationTick());
        } else {
            Vec3 tracked = entity.trackingPosition();
            pos = tracked.equals(Vec3.ZERO) ? entity.position() : tracked;
        }
        return this;
    }

    private void simulatePlayerTravel(LocalPlayer player, Vec3 input, boolean jumping) {
        Level world = player.level();
        if (swimming && !riding) {
            double lookY = Vec3.directionFromRotation(pitch, yaw).y;
            if (lookY <= 0.0
                    || jumping
                    || !world.getFluidState(BlockPos.containing(pos.x, pos.y + 0.9, pos.z))
                            .isEmpty()) {
                vec = vec.add(0.0, (lookY - vec.y) * (lookY < -0.2 ? 0.085 : 0.06), 0.0);
            }
        }

        double initialY = vec.y;
        if ((touchingWater || inLava)
                && !flying
                && !player.canStandOnFluid(world.getFluidState(BlockPos.containing(pos)))) {
            simulateFluidTravel(player, input);
        } else if (gliding && !isClimbing()) {
            moveSnapshot(EntityUtils.calculateGlidingVelocity(vec, pitch, yaw, effectiveGravity(player)), input);
        } else {
            simulateAirTravel(player, input, jumping);
        }
        if (flying && !riding) {
            vec = vec.with(Direction.Axis.Y, initialY * 0.6);
        }
    }

    private void simulateAirTravel(LocalPlayer player, Vec3 input, boolean jumping) {
        Level world = player.level();
        BlockPos speedPos = blockBelow(0.500001F);
        float slipperiness = onGround ? world.getBlockState(speedPos).getBlock().getFriction() : 1.0F;
        float movementSpeed = player.getSpeed();
        if (sprinting != player.isSprinting()) movementSpeed *= sprinting ? 1.3F : 1.0F / 1.3F;
        float acceleration;
        if (onGround) {
            acceleration = movementSpeed * (0.21600002F / (slipperiness * slipperiness * slipperiness));
        } else if (flying && !riding) {
            acceleration = flySpeed * (sprinting ? 2.0F : 1.0F);
        } else {
            acceleration = sprinting ? 0.025999999F : 0.02F;
        }

        Vec3 movement = vec.add(EntityUtils.movementInputToVelocity(input, acceleration, yaw));
        boolean scaffolding = world.getBlockState(BlockPos.containing(pos)).is(Blocks.SCAFFOLDING);
        moveSnapshot(applyClimbingSpeed0(movement, isClimbing(), sneakAtLedge, scaffolding), input);

        double y = vec.y;
        if ((horizontalCollision || jumping)
                && (isClimbing() || wasInPowderSnow && PowderSnowBlock.canEntityWalkOnPowderSnow(player))) {
            y = 0.2;
        }

        var levitation = player.getEffect(MobEffects.LEVITATION);
        if (levitation != null) {
            y += (0.05 * (levitation.getAmplifier() + 1) - y) * 0.2;
        } else if (!world.hasChunkAt(speedPos)) {
            y = pos.y > world.getMinY() ? -0.1 : 0.0;
        } else {
            y -= effectiveGravity(player);
        }
        vec = player.shouldDiscardFriction()
                ? vec.with(Direction.Axis.Y, y)
                : new Vec3(vec.x * (slipperiness * 0.91F), y * 0.98F, vec.z * (slipperiness * 0.91F));
    }

    private void simulateFluidTravel(LocalPlayer player, Vec3 input) {
        double startY = pos.y;
        double gravity = effectiveGravity(player);
        boolean falling = vec.y <= 0.0;
        float acceleration = 0.02F;
        float drag = sprinting ? 0.9F : 0.8F;
        if (touchingWater) {
            float efficiency = (float) player.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY);
            if (!onGround) efficiency *= 0.5F;
            if (efficiency > 0.0F) {
                drag += (0.54600006F - drag) * efficiency;
                acceleration += (player.getSpeed() - acceleration) * efficiency;
            }
            if (player.hasEffect(MobEffects.DOLPHINS_GRACE)) drag = 0.96F;
        }

        moveSnapshot(vec.add(EntityUtils.movementInputToVelocity(input, acceleration, yaw)), input);
        if (touchingWater) {
            if (horizontalCollision && isClimbing()) vec = vec.with(Direction.Axis.Y, 0.2);
            vec = fluidGravity(vec.multiply(drag, 0.800000011920929, drag), gravity, falling);
        } else {
            vec = lavaHeight <= player.getFluidJumpThreshold()
                    ? fluidGravity(vec.multiply(0.5, 0.800000011920929, 0.5), gravity, falling)
                    : vec.scale(0.5);
            vec = vec.add(0.0, -gravity / 4.0, 0.0);
        }

        Level world = player.level();
        AABB exitBox = boundingBox().move(vec.x, vec.y + 0.6000000238418579 - pos.y + startY, vec.z);
        if (horizontalCollision && world.noCollision(player, exitBox) && !feetInFluid(world, exitBox)) {
            vec = vec.with(Direction.Axis.Y, 0.30000001192092896);
        }
    }

    private static boolean feetInFluid(Level world, AABB box) {
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(box.minX); x < Mth.ceil(box.maxX); ++x) {
            for (int y = Mth.floor(box.minY); y < Mth.ceil(box.maxY); ++y) {
                for (int z = Mth.floor(box.minZ); z < Mth.ceil(box.maxZ); ++z) {
                    if (!world.getFluidState(mutable.set(x, y, z)).isEmpty()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private Vec3 fluidGravity(Vec3 velocity, double gravity, boolean falling) {
        if (gravity == 0.0 || sprinting) return velocity;
        double y = velocity.y - gravity / 16.0;
        if (falling && Math.abs(velocity.y - 0.005) >= 0.003 && Math.abs(y) < 0.003) y = -0.003;
        return velocity.with(Direction.Axis.Y, y);
    }

    private double effectiveGravity(LivingEntity living) {
        double gravity = living.getGravity();
        return vec.y <= 0.0 && living.hasEffect(MobEffects.SLOW_FALLING) ? Math.min(gravity, 0.01) : gravity;
    }

    private boolean isClimbing() {
        if (entity.isSpectator()) return false;
        Level world = entity.level();
        BlockPos blockPos = BlockPos.containing(pos);
        var state = world.getBlockState(blockPos);
        if (gliding && state.is(BlockTags.CAN_GLIDE_THROUGH)) return false;
        if (state.is(BlockTags.CLIMBABLE)) return true;
        if (!(state.getBlock() instanceof TrapDoorBlock) || !state.getValue(TrapDoorBlock.OPEN)) return false;
        var below = world.getBlockState(blockPos.below());
        return below.is(Blocks.LADDER) && below.getValue(LadderBlock.FACING) == state.getValue(TrapDoorBlock.FACING);
    }

    private BlockPos blockBelow(float offset) {
        if (supportingBlock.isEmpty()) return BlockPos.containing(pos.x, pos.y - offset, pos.z);
        BlockPos support = supportingBlock.get();
        if (offset <= 1.0E-5F) return support;
        var state = entity.level().getBlockState(support);
        if (state.is(BlockTags.WALLS)
                || state.getBlock() instanceof FenceGateBlock
                || offset > 0.5F && state.is(BlockTags.FENCES)) {
            return support;
        }
        return support.atY(Mth.floor(pos.y - offset));
    }

    private AABB boundingBox() {
        return snapshotBox.move(pos);
    }

    /** Resolves an already calculated displacement against the snapshot's surroundings. */
    public EntityMovementStatus<T> absMove(Vec3 movement) {
        moveSnapshot(movement, Vec3.ZERO);
        return this;
    }

    private void moveSnapshot(Vec3 movement, Vec3 input) {
        vec = movement;
        if (noClip) {
            pos = pos.add(movement);
            horizontalCollision = verticalCollision = groundCollision = collidedSoftly = false;
            return;
        }
        if (movementMultiplier.lengthSqr() > 1.0E-7) {
            movement = movement.multiply(movementMultiplier);
            movementMultiplier = Vec3.ZERO;
            vec = Vec3.ZERO;
        }
        movement = clipAtLedge(movement);

        Vec3 adjusted = resolveCollisions(movement);
        double distanceSquared = adjusted.lengthSqr();
        if (distanceSquared > 1.0E-7 || movement.lengthSqr() - distanceSquared < 1.0E-7) {
            pos = pos.add(adjusted);
        }

        boolean blockedX = !Mth.equal(movement.x, adjusted.x);
        boolean blockedZ = !Mth.equal(movement.z, adjusted.z);
        horizontalCollision = blockedX || blockedZ;
        verticalCollision = movement.y != adjusted.y;
        groundCollision = verticalCollision && movement.y < 0.0;
        onGround = groundCollision;
        collidedSoftly = horizontalCollision && hasSoftCollision(input, adjusted);

        Level world = entity.level();
        if (onGround) {
            AABB box = boundingBox();
            AABB surface = new AABB(box.minX, box.minY - 1.0E-6, box.minZ, box.maxX, box.minY, box.maxZ);
            supportingBlock = world.findSupportingBlock(entity, surface);
            if (supportingBlock.isEmpty()) {
                supportingBlock = world.findSupportingBlock(entity, surface.move(-adjusted.x, 0.0, -adjusted.z));
            }
            fallDistance = 0.0;
        } else {
            supportingBlock = Optional.empty();
            if (adjusted.y < 0.0) fallDistance -= adjusted.y;
        }
        vec = new Vec3(blockedX ? 0.0 : vec.x, vec.y, blockedZ ? 0.0 : vec.z);
        if (verticalCollision) {
            var landingState = world.getBlockState(blockBelow(0.2F));
            double bounce = landingState.is(Blocks.SLIME_BLOCK)
                    ? 1.0
                    : landingState.is(BlockTags.BEDS) ? 0.6600000262260437 : 0.0;
            vec = vec.with(Direction.Axis.Y, bounce > 0.0 && !bypassLanding ? Math.max(0.0, -vec.y * bounce) : 0.0);
        }
        var state = world.getBlockState(BlockPos.containing(pos));
        float multiplier = state.getBlock().getSpeedFactor();
        if (multiplier == 1.0F && !state.is(Blocks.WATER) && !state.is(Blocks.BUBBLE_COLUMN)) {
            multiplier = world.getBlockState(blockBelow(0.500001F)).getBlock().getSpeedFactor();
        }
        vec = vec.multiply(multiplier, 1.0, multiplier);
    }

    private Vec3 clipAtLedge(Vec3 movement) {
        float stepHeight = entity.maxUpStep();
        if (flying
                || !sneakAtLedge
                || movement.y > 0.0
                || !onGround
                        && (fallDistance >= stepHeight || isSpaceBelowEmpty(0.0, 0.0, stepHeight - fallDistance))) {
            return movement;
        }
        double x = movement.x;
        double z = movement.z;
        while (x != 0.0 && isSpaceBelowEmpty(x, 0.0, stepHeight)) x = reduceLedgeMovement(x);
        while (z != 0.0 && isSpaceBelowEmpty(0.0, z, stepHeight)) z = reduceLedgeMovement(z);
        while (x != 0.0 && z != 0.0 && isSpaceBelowEmpty(x, z, stepHeight)) {
            x = reduceLedgeMovement(x);
            z = reduceLedgeMovement(z);
        }
        return new Vec3(x, movement.y, z);
    }

    private boolean isSpaceBelowEmpty(double x, double z, double depth) {
        AABB box = boundingBox();
        AABB below = new AABB(
                box.minX + 1.0E-7 + x,
                box.minY - depth - 1.0E-7,
                box.minZ + 1.0E-7 + z,
                box.maxX - 1.0E-7 + x,
                box.minY,
                box.maxZ - 1.0E-7 + z);
        return entity.level().noCollision(entity, below);
    }

    private static double reduceLedgeMovement(double value) {
        return Math.abs(value) <= 0.05 ? 0.0 : value - Math.copySign(0.05, value);
    }

    private Vec3 resolveCollisions(Vec3 movement) {
        if (movement.lengthSqr() == 0.0) return movement;
        AABB box = boundingBox();
        Level world = entity.level();
        var entityCollisions = world.getEntityCollisions(entity, box.expandTowards(movement));
        Vec3 adjusted = Entity.collideBoundingBox(entity, movement, box, world, entityCollisions);
        float stepHeight = entity.maxUpStep();
        boolean landed = movement.y < 0.0 && movement.y != adjusted.y;
        if (stepHeight <= 0.0F || !(landed || onGround) || movement.x == adjusted.x && movement.z == adjusted.z) {
            return adjusted;
        }

        AABB stepBase = landed ? box.move(0.0, adjusted.y, 0.0) : box;
        AABB stepSweep = stepBase.expandTowards(movement.x, stepHeight, movement.z);
        if (!landed) stepSweep = stepSweep.expandTowards(0.0, -1.0E-5F, 0.0);
        List<VoxelShape> shapes = findCollisionsForMovement(entity, world, entityCollisions, stepSweep);
        var heights = new FloatArraySet();
        for (var shape : shapes) {
            DoubleList coords = shape.getCoords(Direction.Axis.Y);
            for (int i = 0, size = coords.size(); i < size; i++) {
                double surface = coords.getDouble(i);
                float height = (float) (surface - stepBase.minY);
                if (height > stepHeight) break;
                if (height >= 0.0F && height != (float) adjusted.y) heights.add(height);
            }
        }
        float[] sortedHeights = heights.toFloatArray();
        Arrays.sort(sortedHeights);
        for (float height : sortedHeights) {
            Vec3 step = Entity.collideWithShapes(new Vec3(movement.x, height, movement.z), stepBase, shapes);
            if (step.horizontalDistanceSqr() > adjusted.horizontalDistanceSqr()) {
                return step.add(0.0, stepBase.minY - box.minY, 0.0);
            }
        }
        return adjusted;
    }

    private static List<VoxelShape> findCollisionsForMovement(
            Entity entity, Level world, List<VoxelShape> entityCollisions, AABB box) {
        List<VoxelShape> shapes = new ArrayList<>(entityCollisions.size() + 1);
        if (!entityCollisions.isEmpty()) {
            shapes.addAll(entityCollisions);
        }
        for (VoxelShape shape : world.getBlockCollisions(entity, box)) {
            shapes.add(shape);
        }
        return shapes;
    }

    private boolean hasSoftCollision(Vec3 input, Vec3 adjusted) {
        Vec3 facing = input.yRot(-yaw * Mth.DEG_TO_RAD);
        double inputLength = facing.horizontalDistanceSqr();
        double movementLength = adjusted.horizontalDistanceSqr();
        if (inputLength < 1.0E-5F || movementLength < 1.0E-5F) return false;
        double dot = facing.x * adjusted.x + facing.z * adjusted.z;
        return Math.acos(dot / Math.sqrt(inputLength * movementLength)) < 0.13962633907794952;
    }

    private static Vec2 movementInputVector(int sideward, int forward) {
        Vec2 input = new Vec2(sideward, forward);
        return ViaFabricPlusHooks.getInstance().getCurrentVersion().isLowerOrEqualTo(21, 4) ? input : input.normalized();
    }

    public void restore() {
        this.entity.horizontalCollision = horizontalCollision;
        this.entity.verticalCollision = verticalCollision;
        this.entity.verticalCollisionBelow = groundCollision;
        this.entity.minorHorizontalCollision = collidedSoftly;
        this.restorePosRot();
        this.restoreOnGround();

        this.restoreVelocity();
        this.entity.flyDist = speed;
        this.entity.moveDist = distanceTraveled;
        this.entity.setSprinting(sprinting);
    }

    public void restoreOnGround() {
        this.entity.setOnGround(onGround);
    }

    public void restorePosRot() {
        this.restoreRotation();
        this.restorePos();
    }

    public void restoreRotation() {
        EntityUtils.setEntityPitchSafe(this.entity, pitch);
        if (this.entity instanceof LocalPlayer clientPlayer) {
            PlayerStateManager.setPlayerYawSafe(clientPlayer, yaw);
        } else {
            EntityUtils.setEntityYawSafe(this.entity, yaw);
        }
    }

    public void restorePos() {
        this.entity.setPos(pos);
        //#if MC >= 260400
        //$$ // 26.4.1 的水/眼浸状态保存在 fluidInteraction 的 Tracker 中，只能按复原后的位置重新采样；
        //$$ // ignoreCurrent=true 避免只复原位置时顺带累计水流推力。
        //$$ entity.fluidInteraction.update(entity, true);
        //#else
        entity.wasTouchingWater = touchingWater;
        entity.wasEyeInWater = submergedInWater;
        //#endif
        entity.isInPowderSnow = inPowderSnow;
    }

    public void restoreVelocity() {
        this.entity.setDeltaMovement(vec);
    }

    public Vec3 calculateLastMoveVelocity(int forward, int sideward) {
        return calculateLastMoveVelocity(
                forward, sideward, entity instanceof LivingEntity living ? living.yya : 0, vec);
    }

    private Vec3 calculateLastMoveVelocity(int forward, int sideward, float upward, Vec3 currentVelocity) {
        if (this.entity instanceof LivingEntity livingEntity) {
            Vec2 vec2f = movementInputVector(sideward, forward);
            vec2f = EntityUtils.applyMovementFactors(this.entity, vec2f);
            Vec3 vec3d2 = new Vec3(vec2f.x, upward, vec2f.y);
            float f = onGround
                    ? this.entity
                            .level()
                            .getBlockState(this.entity.getBlockPosBelowThatAffectsMyMovement())
                            .getBlock()
                            .getFriction()
                    : 1.0F;
            float speed = livingEntity.getFrictionInfluencedSpeed(f);
            if (sprinting != livingEntity.isSprinting()) {
                speed *= sprinting ? 1.3F : 1.0F / 1.3F;
            }
            Vec3 more = EntityUtils.movementInputToVelocity(vec3d2, speed, yaw);
            Vec3 velocity = currentVelocity.add(more);
            velocity = applyClimbingSpeed0(
                    velocity,
                    livingEntity.onClimbable(),
                    livingEntity instanceof Player player && player.isSuppressingSlidingDownLadder(),
                    livingEntity.getInBlockState().is(Blocks.SCAFFOLDING));
            return velocity;
        } else {
            return this.entity.getDeltaMovement();
        }
    }

    private static Vec3 applyClimbingSpeed0(
            Vec3 motion, boolean climbing, boolean holdingLadder, boolean scaffolding) {
        if (!climbing) return motion;
        double x = Math.clamp(motion.x, -0.15000000596046448, 0.15000000596046448);
        double y = Math.max(motion.y, -0.15000000596046448);
        double z = Math.clamp(motion.z, -0.15000000596046448, 0.15000000596046448);
        if (y < 0.0 && holdingLadder && !scaffolding) {
            y = 0.0;
        }
        return new Vec3(x, y, z);
    }
}
