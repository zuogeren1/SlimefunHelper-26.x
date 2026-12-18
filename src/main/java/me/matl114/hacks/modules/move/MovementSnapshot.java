package me.matl114.hacks.modules.move;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import me.matl114.hacks.utils.PlayerInputUtils;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The player's state at one tick movement packet carrying a position (not a setback, not a legacy snap duplicate, not
 * a simulation trigger, not a look-only or onGround-only packet), modelled on the per-tick fields of Grim's GrimPlayer.
 * A new snapshot is created for every such packet.
 *
 * <p>Position, rotation, onGround and sprinting are what the server saw (the packet and the sprint commands);
 * the movement velocity, swimming, gliding and horizontal collision come from the client player at that moment. All
 * of these are fixed.
 *
 * <p>The snapshot stays the latest one until the next tick movement packet. Meanwhile the knockbacks and explosions
 * the client receives are recorded here ({@link #getPossibleVectors()}, {@link #getPossibleOffsets()}) and applied to
 * {@link #getLastVelocity()}, the velocity the next movement starts from; a setback discards them, as Grim's
 * teleport handling does. Only PlayerStateManager writes these, on the client thread.
 */
public final class MovementSnapshot {
    /** The client player the snapshot was taken from; null only in an empty snapshot. Its state is the live one. */
    @Nullable
    private final LocalPlayer player;
    /** {@code player.getDeltaMovement()} when the packet was sent: the velocity this movement ended with. */
    private final Vec3 lastMovementVelocity;
    /** packet x/y/z */
    private final double x;

    private final double y;
    private final double z;
    /** server-side pitch and yaw after the packet */
    private final float pitch;

    private final float yaw;
    /** {@code player.isSwimming()} */
    private final boolean isSwimming;
    /** sprint state known to the server (sprint command packets) */
    private final boolean isSprinting;
    /** {@code player.isFallFlying()} */
    private final boolean isGliding;
    /** packet onGround */
    private final boolean onGround;
    /** {@code player.horizontalCollision} */
    private final boolean horizontalCollision;
    /** the last input known to the server */
    private final PlayerInputUtils.Input input;
    /**
     * attached fireworks that will boost the next tick (lived more than 0 ticks; fireworks have not ticked yet in this
     * tick)
     */
    private final int fireworkCount;
    /** {@code Tasks.getTick()} when the snapshot was created (the tick its movement packet was sent) */
    private final int createdTick;

    /**
     * the velocity the next movement starts from: {@link #lastMovementVelocity}, then every velocity packet and
     * explosion the client received since, in order; reset by a setback
     */
    private Vec3 lastVelocity;
    /**
     * knockback velocities the client applied since this movement: each replaces the start velocity of the next
     * movement (Grim: firstBreadKB / likelyKB in getPossibleVelocities)
     */
    private final List<Vec3> possibleVectors = new ArrayList<>();
    /**
     * explosion knockbacks the client applied since this movement: each is added on top of every start velocity
     * candidate of the next movement (Grim: PredictionEngine.addExplosionToPossibilities)
     */
    private final List<Vec3> possibleOffsets = new ArrayList<>();

    public MovementSnapshot(
            @Nullable LocalPlayer player,
            Vec3 lastMovementVelocity,
            double x,
            double y,
            double z,
            float pitch,
            float yaw,
            boolean isSwimming,
            boolean isSprinting,
            boolean isGliding,
            boolean onGround,
            boolean horizontalCollision,
            PlayerInputUtils.Input input,
            int fireworkCount,
            int createdTick) {
        this.player = player;
        this.lastMovementVelocity = lastMovementVelocity;
        this.x = x;
        this.y = y;
        this.z = z;
        this.pitch = pitch;
        this.yaw = yaw;
        this.isSwimming = isSwimming;
        this.isSprinting = isSprinting;
        this.isGliding = isGliding;
        this.onGround = onGround;
        this.horizontalCollision = horizontalCollision;
        this.input = input;
        this.fireworkCount = fireworkCount;
        this.createdTick = createdTick;
        this.lastVelocity = lastMovementVelocity;
    }

    /** A fresh snapshot standing for "no tick movement packet yet"; a new instance each call, as it is mutable. */
    public static MovementSnapshot empty() {
        return new MovementSnapshot(
                null,
                Vec3.ZERO,
                0.0D,
                0.0D,
                0.0D,
                0.0F,
                0.0F,
                false,
                false,
                false,
                false,
                false,
                PlayerInputUtils.EMPTY.clone(),
                0,
                Integer.MIN_VALUE);
    }

    // ---- velocity changes after this movement, written by PlayerStateManager ----

    /** A velocity packet (knockback): the client's velocity is replaced by it. */
    void onKnockback(Vec3 velocity) {
        possibleVectors.add(velocity);
        lastVelocity = velocity;
    }

    /** A velocity packet Grim sent to resync after a setback: not a knockback, it only sets the velocity. */
    void onVelocityResync(Vec3 velocity) {
        lastVelocity = velocity;
    }

    /** An explosion: its knockback is added to the client's velocity. */
    void onExplosion(Vec3 knockback) {
        possibleOffsets.add(knockback);
        lastVelocity = lastVelocity.add(knockback);
    }

    /** A setback overrides knockbacks and explosions; the velocity is the one the teleport left the client with. */
    void onSetback(Vec3 velocity) {
        possibleVectors.clear();
        possibleOffsets.clear();
        lastVelocity = velocity;
    }

    // ---- getters ----

    @Nullable
    public LocalPlayer getPlayer() {
        return player;
    }

    public Vec3 getLastMovementVelocity() {
        return lastMovementVelocity;
    }

    public Vec3 getLastVelocity() {
        return lastVelocity;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getZ() {
        return z;
    }

    public Vec3 getPosition() {
        return new Vec3(x, y, z);
    }

    public float getPitch() {
        return pitch;
    }

    public float getYaw() {
        return yaw;
    }

    public boolean isSwimming() {
        return isSwimming;
    }

    public boolean isSprinting() {
        return isSprinting;
    }

    public boolean isGliding() {
        return isGliding;
    }

    public boolean isOnGround() {
        return onGround;
    }

    public boolean isHorizontalCollision() {
        return horizontalCollision;
    }

    /** The recorded input; do not modify it. */
    public PlayerInputUtils.Input getInput() {
        return input;
    }

    public int getFireworkCount() {
        return fireworkCount;
    }

    public boolean hasFireworkBoost() {
        return fireworkCount > 0;
    }

    public int getCreatedTick() {
        return createdTick;
    }

    public List<Vec3> getPossibleVectors() {
        return Collections.unmodifiableList(possibleVectors);
    }

    public List<Vec3> getPossibleOffsets() {
        return Collections.unmodifiableList(possibleOffsets);
    }

    /** Whether a knockback or an explosion reached the client after this movement. */
    public boolean hasVelocityChange() {
        return !possibleVectors.isEmpty() || !possibleOffsets.isEmpty();
    }
}
