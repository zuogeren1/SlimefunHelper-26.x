package me.matl114.hacks.utils;

import java.util.Iterator;
import java.util.Objects;
import java.util.stream.Stream;
import me.matl114.hacks.utils.move.RaycastRotationSolver;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.utils.MathUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Calculates target-facing rays and constrained rotations for values represented by an effective box. */
public interface RayCastCalculator<T> {
    /** Client instance used to derive the default player eye height. */
    Minecraft client = Minecraft.getInstance();

    /** Returns the box used for range and ray-intersection checks against {@code target}. */
    AABB getEffectiveBox(T target);

    /**
     * Returns a normalized direction toward {@code target}'s effective box. Candidate eye positions
     * are tested in stream order; if none produces a hit, the direction from the player's default
     * eye position is returned even if that ray misses the box.
     */
    default Vec3 getRaycast(Vec3 pos, T target) {
        AABB box = getEffectiveBox(target);
        double range = getReachDistance(target);
        Vec3 fallbackEye = pos.add(0, this.client.player.dimensions.eyeHeight(), 0);
        return getPotentialEyeHeights(pos)
                .filter(eyePos -> box.distanceToSqr(eyePos) <= MathUtils.s2(range))
                .map(eyePos -> {
                    Vec3 ray = raycastDirection(box, eyePos, range);
                    if (box.clip(eyePos, eyePos.add(ray.scale(range))).isPresent()) {
                        return ray;
                    } else {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .findFirst()
                .orElseGet(() -> raycastDirection(box, fallbackEye, range));
    }

    /**
     * Supplies candidate eye positions for an entity position. The default stream contains only
     * {@code pos} raised by the local player's eye height; implementations may provide alternatives.
     */
    default Stream<Vec3> getPotentialEyeHeights(Vec3 pos) {
        return Stream.of(pos.add(0, this.client.player.dimensions.eyeHeight(), 0));
    }

    /**
     * Returns true if any candidate eye is inside the effective target box or the supplied pitch
     * and yaw ray intersects it within the target's reach distance.
     */
    default boolean canRayCast(Vec3 pos, T target, float pitch, float yaw) {
        AABB box = getEffectiveBox(target);
        double range = getReachDistance(target);
        return getPotentialEyeHeights(pos)
                .anyMatch(eyePos ->
                        box.contains(eyePos) || RaycastRotationSolver.canRayCast(box, eyePos, range, pitch, yaw));
    }

    /**
     * Finds a rotation that hits the effective target box while respecting locked pitch/yaw
     * components. If both pitch and yaw are locked, returns {@code locked} immediately without a
     * hit check. Otherwise candidate eye positions are processed in order; an eye inside the box returns
     * {@code locked} unchanged. With neither component locked, the first eye producing a ray hit
     * yields a rotation, then the default eye direction is returned as a fallback even if it misses.
     * With one component locked, the existing rotation is tried before solving the other component.
     * Returns {@code null} when locked constraints cannot produce a hit.
     */
    default @Nullable Rotation findRotation(Vec3 pos, T target, Rotation locked, float pitch, float yaw) {
        if (locked.hasPitch() && locked.hasYaw()) return locked;
        float lockedPitch = locked.getPitch(pitch);
        float lockedYaw = locked.getYaw(yaw);
        AABB box = getEffectiveBox(target);
        double range = getReachDistance(target);
        Iterator<Vec3> eyes = getPotentialEyeHeights(pos).iterator();
        while (eyes.hasNext()) {
            Vec3 eye = eyes.next();
            // 眼睛位于碰撞箱内部：任意角度均视为命中，在进入求解器之前直接通过，不修改角度
            if (box.contains(eye)) return locked;
            if (!locked.hasRotate()) {
                if (box.distanceToSqr(eye) > MathUtils.s2(range)) continue;
                Vec3 ray = raycastDirection(box, eye, range);
                if (box.clip(eye, eye.add(ray.scale(range))).isPresent()) return Rotation.from(ray);
                continue;
            }
            if (RaycastRotationSolver.canRayCast(box, eye, range, lockedPitch, lockedYaw))
                return Rotation.from(lockedPitch, lockedYaw);
            if (locked.hasPitch()) {
                Float solvedYaw = RaycastRotationSolver.solveYaw(box, eye, range, lockedPitch, lockedYaw);
                if (solvedYaw != null) return Rotation.from(lockedPitch, solvedYaw);
            } else {
                Float solvedPitch = RaycastRotationSolver.solvePitch(box, eye, range, lockedYaw, lockedPitch);
                if (solvedPitch != null) return Rotation.from(solvedPitch, lockedYaw);
            }
        }
        if (!locked.hasRotate()) {
            // 与 getRaycast 一致：所有眼睛高度均无法命中时退回当前眼睛高度的方向
            Vec3 fallbackEye = pos.add(0, this.client.player.dimensions.eyeHeight(), 0);
            return Rotation.from(raycastDirection(box, fallbackEye, range));
        }
        return null;
    }

    /** Returns a normalized direction toward the box center or, if needed, its nearest inner point. */
    default Vec3 raycastDirection(AABB box, Vec3 eyePos, double range) {
        Vec3 centerDirection = box.getCenter().subtract(eyePos).normalize();
        double raycastDistance = Math.max(0.0D, range - 0.09178D);
        if (box.clip(eyePos, eyePos.add(centerDirection.scale(raycastDistance)))
                .isPresent()) {
            return centerDirection;
        }
        Vec3 point = MathUtils.magnitudePoint(box.inflate(-1.0E-7), eyePos);
        return point.subtract(eyePos).normalize();
    }

    /** Returns the interaction/reach distance applicable to the supplied value. */
    double getReachDistance(T val);
}
