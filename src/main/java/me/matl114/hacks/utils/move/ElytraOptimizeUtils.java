package me.matl114.hacks.utils.move;

import java.util.function.Function;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.FireworkExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.utils.MathUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Experimental
public class ElytraOptimizeUtils {
    public static final Minecraft mc = Minecraft.getInstance();

    public int test_method() {
        return 1;
    }

    public int test_method3(int val) {
        return 3 * val;
    }

    public int test_method4(int val) {
        return 4 * val;
    }

    private static final float V5_PITCH = -89.9F;
    private static final int V5_YAW_CANDIDATE_COUNT = 360;
    private static final double[] V5_EXTRA_YAWS = {0.0D, 90.0D, 180.0D, 270.0D};
    private static final double V5_FALLBACK_REQUEST_SPEED = 1.7D;
    private static final double V5_EPSILON = 1E-9D;
    private static final double V3_GREEDY_REQUEST_SPEED = 1.7D;
    private static final float[] V3_GREEDY_YAWS = {45.0F, 135.0F, 225.0F, 315.0F};
    private static final int NEW_GRIM_MAX_FIREWORK_CANDIDATES = 16;

    public static ElytraExtra.Al getPullupOnlyAl(ElytraExtra.Al al) {
        return switch (al) {
            case V3, V3_PULLUP_ONLY -> ElytraExtra.Al.V3_PULLUP_ONLY;
            case V4, V5, V5_PULLUP_ONLY -> ElytraExtra.Al.V5_PULLUP_ONLY;
            default -> al;
        };
    }

    public static Vec2 calculateBestPullupSpeed(float pitch, float yaw, ElytraExtra.Al al) {
        if (!al.hasBestPullupAngle()) return new Vec2(pitch, yaw);
        Vec3 vec3d = EntityUtils.pitchYawToRotation(pitch, yaw);
        switch (al) {
            case VANILLA, MOTION, NEW_GRIM_V1 -> {
                return new Vec2(pitch, yaw);
            }
            case V3 -> {
                return calculateBestV3ClimbingSpeed(pitch, yaw);
            }
            case V3_PULLUP_ONLY -> {
                return calculateBestV3GreedyClimbingSpeed();
            }
            case V4 -> {
                if (!ViaFabricPlusHooks.isSupportDupRot()) {
                    return calculateBestV3ClimbingSpeed(pitch, yaw);
                }
                return calculateBestV4ClimbingSpeed(pitch, yaw);
            }
            case V5 -> {
                if (!ViaFabricPlusHooks.isSupportDupRot()) {
                    return calculateBestV3ClimbingSpeed(pitch, yaw);
                }
                if (pitch < V5_PITCH) {
                    return new Vec2(pitch, yaw);
                }
                double pitchDeg = -5;
                if (pitch > pitchDeg) {
                    return new Vec2(pitch, yaw);
                }
                return new Vec2(V5_PITCH, yaw);
            }
            case V5_PULLUP_ONLY -> {
                if (!ViaFabricPlusHooks.isSupportDupRot()) {
                    return calculateBestV3GreedyClimbingSpeed();
                }
                return calculateBestV5ClimbingSpeed(pitch, yaw);
            }
            case V1 -> {
                double horizontal = vec3d.horizontalDistance();
                if (horizontal < 1E-6) {
                    vec3d = vec3d.with(Direction.Axis.X, 5);
                    horizontal = vec3d.horizontalDistance();
                }
                double pitchDeg = -36;
                double pitchRad = Math.toRadians(pitchDeg);
                // 使用 -tan(pitch) 来抵消符号，或者直接用 tan(54.5)
                double newY = -horizontal * Math.tan(pitchRad);
                // 等价写法：double newY = horizontal * Math.tan(Math.toRadians(54.5));

                // 4. 返回新的向量（保持 x 和 z 不变，仅替换 y）
                return new Vec2(-36.0F, yaw);
            }
            case V2 -> {
                double horizontal = vec3d.horizontalDistance();
                if (horizontal < 1E-6) {
                    vec3d = vec3d.with(Direction.Axis.X, 5);
                    horizontal = vec3d.horizontalDistance();
                }
                double pitchDeg = -54.5;
                double pitchRad = Math.toRadians(pitchDeg);
                // 使用 -tan(pitch) 来抵消符号，或者直接用 tan(54.5)
                double newY = -horizontal * Math.tan(pitchRad);
                // 等价写法：double newY = horizontal * Math.tan(Math.toRadians(54.5));

                // 4. 返回新的向量（保持 x 和 z 不变，仅替换 y）
                return new Vec2(-54.5F, yaw);
            }
        }
        return new Vec2(pitch, yaw);
    }

    public static float calculateBestPullUpAngle(float yaw, ElytraExtra.Al al) {
        return calculateBestPullUpRotation(yaw, al).x;
    }

    public static Vec2 calculateBestPullUpRotation(float yaw, ElytraExtra.Al al) {
        return calculateBestPullupSpeed(-45.0F, yaw, al);
    }

    public static Vec2 calculateBestV3ClimbingSpeed(float pitch, float yaw) {
        float yawDeg = yaw;

        // 2. 计算水平方向的最大分量 M = max(|sin(yaw)|, |cos(yaw)|)
        double yawRad = Math.toRadians(yawDeg);
        double sinY = Math.abs(Math.sin(yawRad));
        double cosY = Math.abs(Math.cos(yawRad));
        double M = Math.max(sinY, cosY);

        // 3. 计算临界俯仰角（向上，负值）
        // 令 max(|look.x|, |look.z|) = M * |cos(pitch)| = 0.5
        // 因为 M >= sqrt(2)/2 ≈ 0.707，所以 0.5/M <= 0.707 < 1，恒有解
        double cosPitchCrit = 0.5 / M;
        // 向上飞，pitch 为负，取 -arccos
        double newPitchRad = -Math.acos(cosPitchCrit);
        float newPitchDeg = (float) Math.toDegrees(newPitchRad);

        // 4. 用新的俯仰角和原始偏航角重新组合视线方向向量
        return new Vec2(newPitchDeg, yawDeg);
    }

    public static Vec2 calculateBestV3GreedyClimbingSpeed() {
        // Match new18: pair-plan score is horizontal speed over the next two ticks (lambda = 0).
        Vec3 velocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 previousLook = EntityUtils.pitchYawToRotation(
                        PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw)
                .normalize();
        float previousYaw = EntityUtils.rotationToPitchYaw(previousLook).y;
        double autoRescaleAmount = FireworkExtra.INSTANCE.getAutoRescaleAmount();
        double bestScore = Double.NEGATIVE_INFINITY;
        float bestYaw = previousYaw;
        float bestPitch = 45;
        float bestSecondYaw = previousYaw;
        for (float firstYaw : V3_GREEDY_YAWS) {
            Vec2 firstAngles = calculateBestV3ClimbingSpeed(-45.0F, firstYaw);
            Vec3 firstLook =
                    EntityUtils.pitchYawToRotation(firstAngles.x, firstAngles.y).normalize();
            Vec3 firstRequest = firstLook.scale(V3_GREEDY_REQUEST_SPEED);
            Vec3 firstVelocity = simulateV3GreedyCandidate(
                    velocity, previousLook, firstRequest, firstAngles.x, firstAngles.y, autoRescaleAmount);
            for (float secondYaw : V3_GREEDY_YAWS) {
                Vec2 secondAngles = calculateBestV3ClimbingSpeed(-45.0F, secondYaw);
                Vec3 secondRequest = EntityUtils.pitchYawToRotation(secondAngles.x, secondAngles.y)
                        .normalize()
                        .scale(V3_GREEDY_REQUEST_SPEED);
                Vec3 secondVelocity = simulateV3GreedyCandidate(
                        firstVelocity, firstLook, secondRequest, secondAngles.x, secondAngles.y, autoRescaleAmount);
                double score = firstVelocity.horizontalDistance() + secondVelocity.horizontalDistance();
                double currentDelta = absoluteYawDelta(firstYaw, previousYaw);
                double bestDelta = absoluteYawDelta(bestYaw, previousYaw);
                boolean currentSwitches = firstYaw != secondYaw;
                boolean bestSwitches = bestYaw != bestSecondYaw;
                if (score > bestScore
                        || (Double.compare(score, bestScore) == 0
                                && (currentSwitches != bestSwitches ? !currentSwitches : currentDelta < bestDelta))) {
                    bestScore = score;
                    bestYaw = firstYaw;
                    bestPitch = firstAngles.x;
                    bestSecondYaw = secondYaw;
                }
            }
        }
        return new Vec2(bestPitch, bestYaw);
    }

    private static Vec3 simulateV3GreedyCandidate(
            Vec3 velocity, Vec3 previousLook, Vec3 request, float pitch, float yaw, double autoRescaleAmount) {
        Vec3 savedVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        float savedPitch = PlayerStateManager.INSTANCE.lastPitch;
        float savedYaw = PlayerStateManager.INSTANCE.lastYaw;
        Vec2 previousAngles = EntityUtils.rotationToPitchYaw(previousLook);
        PlayerStateManager.INSTANCE.lastKnownClientVelocity = velocity;
        PlayerStateManager.INSTANCE.lastPitch = previousAngles.x;
        PlayerStateManager.INSTANCE.lastYaw = previousAngles.y;
        try {
            return applyAxisLimit30_Greedy(request, pitch, yaw, autoRescaleAmount, false);
        } finally {
            PlayerStateManager.INSTANCE.lastKnownClientVelocity = savedVelocity;
            PlayerStateManager.INSTANCE.lastPitch = savedPitch;
            PlayerStateManager.INSTANCE.lastYaw = savedYaw;
        }
    }

    public static Vec2 calculateBestV4ClimbingSpeed(float pitch, float yaw) {
        float yawDeg = yaw;
        double yawRad = Math.toRadians(yawDeg);
        double sinY = Math.abs(Math.sin(yawRad));
        double cosY = Math.abs(Math.cos(yawRad));
        double m = Math.max(sinY, cosY);

        double cosPitchCrit =
                ViaFabricPlusHooks.isSupportDupRot() ? Math.max(-1.0, Math.min(1.0, 1.0 / m - 1.0)) : 0.5 / m;
        float newPitchDeg = (float) -Math.toDegrees(Math.acos(cosPitchCrit));
        return new Vec2(Math.clamp(newPitchDeg, -88, 88), yawDeg);
    }

    public static Vec2 calculateBestV5ClimbingSpeed(float pitch, float yaw) {
        if (!ViaFabricPlusHooks.isSupportDupRot()) {
            return calculateBestV3ClimbingSpeed(pitch, yaw);
        }
        double requestSpeed = 1.7D;
        double autoRescaleAmount = FireworkExtra.INSTANCE.getAutoRescaleAmount();
        Vec3 lastVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        float previousYaw = yaw;
        double anchorYaw = lastVelocity.horizontalDistance() > V5_EPSILON
                ? Math.toDegrees(Math.atan2(-lastVelocity.x, lastVelocity.z))
                : previousYaw;

        float bestInputYaw = wrapV5Yaw(yaw);
        double bestScore = Double.NEGATIVE_INFINITY;
        float bestExtraYaw = 0.0F;
        for (int index = 0; index < V5_YAW_CANDIDATE_COUNT; index++) {
            float inputYaw = wrapV5Yaw(anchorYaw + index);
            for (double extraYaw : V5_EXTRA_YAWS) {
                double score = scoreV5Candidate(
                        lastVelocity, inputYaw, (float) extraYaw, V5_PITCH, yaw, requestSpeed, autoRescaleAmount);
                double yawDelta = absoluteYawDelta(inputYaw, previousYaw);
                double bestYawDelta = absoluteYawDelta(bestInputYaw, previousYaw);
                if (score > bestScore + V5_EPSILON
                        || (Math.abs(score - bestScore) <= V5_EPSILON
                                && (yawDelta < bestYawDelta - V5_EPSILON
                                        || (Math.abs(yawDelta - bestYawDelta) <= V5_EPSILON
                                                && extraYaw < bestExtraYaw)))) {
                    bestInputYaw = inputYaw;
                    bestExtraYaw = (float) extraYaw;
                    bestScore = score;
                }
            }
        }
        return new Vec2(V5_PITCH, bestInputYaw);
    }

    private record V5Bounds(double uMinX, double uMaxX, double uMinY, double uMaxY, double uMinZ, double uMaxZ) {}

    private static float wrapV5Yaw(double yaw) {
        double wrapped = yaw % 360.0D;
        if (wrapped < 0.0D) wrapped += 360.0D;
        return (float) wrapped;
    }

    private static double absoluteYawDelta(double left, double right) {
        double delta = (left - right + 180.0D) % 360.0D - 180.0D;
        return Math.abs(delta);
    }

    private static Vec3 simulateV5Velocity(Vec3 velocity, Vec3 rotation) {
        return PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                ? EntityUtils.simulateTravelInFluidVelocity(
                        velocity, PlayerStateManager.INSTANCE.lastInWater, PlayerStateManager.INSTANCE.lastInLava, true)
                : EntityUtils.calculateGlidingVelocity(mc.player, velocity, rotation, true);
    }

    private static V5Bounds calculateV5Bounds(
            Vec3 lastVelocity,
            Vec3 simulated,
            Vec3 currentLook,
            Vec3 extraLook,
            Vec3 currentMotion,
            double autoRescaleAmount) {
        double antiTickSkipping = 0.05D;
        currentLook = currentLook.normalize();
        extraLook = extraLook.normalize();

        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, extraLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, extraLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, extraLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, extraLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, extraLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, extraLook.z);

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);

        double eMinX = Math.min(0.0D, minX - lastVelocity.x);
        double eMaxX = Math.max(0.0D, maxX - lastVelocity.x);
        double eMinY = Math.min(0.0D, minY - lastVelocity.y);
        double eMaxY = Math.max(0.0D, maxY - lastVelocity.y);
        double eMinZ = Math.min(0.0D, minZ - lastVelocity.z);
        double eMaxZ = Math.max(0.0D, maxZ - lastVelocity.z);
        double thresholdLeft = FireworkExtra.INSTANCE.getAutoRescaleThreshold();

        return new V5Bounds(
                simulated.x + eMinX + thresholdLeft,
                simulated.x + eMaxX - thresholdLeft,
                simulated.y + eMinY + thresholdLeft,
                simulated.y + eMaxY - thresholdLeft,
                simulated.z + eMinZ + thresholdLeft,
                simulated.z + eMaxZ - thresholdLeft);
    }

    private static double scoreV5Candidate(
            Vec3 lastVelocity,
            float inputYaw,
            float extraYaw,
            float pitch,
            float currentInputYaw,
            double requestSpeed,
            double autoRescaleAmount) {
        Vec3 currentLook = EntityUtils.pitchYawToRotation(pitch, inputYaw).normalize();
        Vec3 extraLook = EntityUtils.pitchYawToRotation(0.0F, extraYaw).normalize();
        Vec3 request = currentLook.scale(requestSpeed);
        Vec3 simulated = simulateV5Velocity(lastVelocity, currentLook);
        V5Bounds bounds =
                calculateV5Bounds(lastVelocity, simulated, currentLook, extraLook, request, autoRescaleAmount);
        return Math.max(bounds.uMinX() * bounds.uMinX(), bounds.uMaxX() * bounds.uMaxX())
                + Math.max(bounds.uMinZ() * bounds.uMinZ(), bounds.uMaxZ() * bounds.uMaxZ());
    }

    private static float getV5ExtraYaw(Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount) {
        Vec3 lastVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        float inputYaw = yaw;
        float bestExtraYaw = 0.0F;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (double extraYaw : V5_EXTRA_YAWS) {
            double score = scoreV5Candidate(
                    lastVelocity, inputYaw, (float) extraYaw, pitch, yaw, currentMotion.length(), autoRescaleAmount);
            if (score > bestScore + V5_EPSILON
                    || (Math.abs(score - bestScore) <= V5_EPSILON && extraYaw < bestExtraYaw)) {
                bestExtraYaw = (float) extraYaw;
                bestScore = score;
            }
        }
        return bestExtraYaw;
    }

    public static Vec2 calculateBestDownForwardSpeed(
            float pitch, float yaw, ElytraExtra.Al al, boolean natural, boolean downward) {
        if (!al.hasBestPullupAngle()) return new Vec2(pitch, yaw);
        if (al.isIn(ElytraExtra.Al.V3, ElytraExtra.Al.V3_PULLUP_ONLY)) {
            return downwardLimitor(pitch, yaw, 30.5F, natural, downward);
        }
        if (al.isIn(ElytraExtra.Al.V4, ElytraExtra.Al.V5, ElytraExtra.Al.V5_PULLUP_ONLY)) {
            if (!ViaFabricPlusHooks.isSupportDupRot()) {
                return downwardLimitor(pitch, yaw, 30.5F, natural, downward);
            }
            return downwardLimitor(pitch, yaw, 5.0F, natural, downward);
        }
        if (al.isIn(ElytraExtra.Al.V1)) {
            return downwardLimitor(pitch, yaw, 36.0F, natural, downward);
        }
        return new Vec2(pitch, yaw);
    }

    private static Vec2 downwardLimitor(float pitch, float yaw, float bestPitch, boolean natural, boolean downward) {
        if (downward && pitch > 75) {
            return new Vec2(pitch, yaw);
        }
        float pitchDeg = bestPitch;
        if (natural && pitch < pitchDeg) {
            return new Vec2(pitch, yaw);
        }
        return new Vec2(pitchDeg, yaw);
    }

    private static void setOverridingFireworkVelocity(Vec3 vec3d) {
        ElytraExtra.INSTANCE.setOverridingFireworkVelocity(vec3d);
    }

    public static Vec3 applyAxisLimit(
            ElytraExtra.Al al, Vec3 currentMotion, float pitch, float yaw, boolean applyGravity) {
        return applyAxisLimit(al, currentMotion, pitch, yaw, true, applyGravity);
    }

    private static Vec3 applyAxisLimit(
            ElytraExtra.Al al, Vec3 currentMotion, float pitch, float yaw, boolean apply, boolean applyGravity) {
        clearApplyOverrides(apply);
        double autoRescaleAmount = FireworkExtra.INSTANCE.getAutoRescaleAmount();
        Vec3 result =
                switch (al) {
                        // VANILLA never changes the velocity: hand back the player's own
                    case VANILLA -> mc.player.getDeltaMovement();
                    case MOTION -> applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, applyGravity);
                    case V1 -> applyAxisLimit1(currentMotion, pitch, yaw, apply);
                    case V2 -> applyAxisLimit2(currentMotion, pitch, yaw, apply);
                    case V3 -> applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                    case V3_PULLUP_ONLY -> applyAxisLimit3_1(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                    case V4 -> applyAxisLimit4(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                    case V5, V5_PULLUP_ONLY -> applyAxisLimit5_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                    case NEW_GRIM_V1 -> applyAxisLimitNewGrim(currentMotion, pitch, yaw, apply, applyGravity);
                };
        return result;
    }

    private static Vec3 boostNewGrimFirework(Vec3 velocity, Vec3 look, int times) {
        for (int i = 0; i < times; i++) {
            velocity = newGrimFireworkBoost(velocity, look);
        }
        return velocity;
    }

    /** Vanilla elytra firework boost, identical to Grim CompensatedFireworks.boost. */
    public static Vec3 newGrimFireworkBoost(Vec3 velocity, Vec3 look) {
        return velocity.add(look.scale(0.1D).add(look.scale(1.5D).subtract(velocity).scale(0.5D)));
    }

    /**
     * Level-flight pitch for a firework-driven glide. From {@code velocity}, this tick glides along look(pitch, yaw) and
     * then takes {@code fireworkCount} firework boosts along the same look; the next tick glides again along the same
     * look with the {@link ElytraExtra#jitterPitch 0.01 pitch offset} of {@code nextTick}. The solved pitch leaves that
     * next glide with no vertical velocity. Only the pitch is solved, the yaw is kept. The look drives every step, so
     * the pitch is bisected (to 0.01 degree) on the whole chain. Returns {@code fallback} when no pitch in [-90, 90]
     * gets there.
     */
    public static float calculateNoGravityFireworkPitch(
            LocalPlayer player,
            Vec3 velocity,
            float fallback,
            float yaw,
            int fireworkCount,
            boolean applyGravity,
            int nextTick) {
        if (fireworkCount <= 0) return fallback;
        // looking up gives the most lift, looking down the least
        float up = -90.0F;
        float down = 90.0F;
        if (verticalVelocityAfterNextGlide(player, velocity, up, yaw, fireworkCount, applyGravity, nextTick) < 0.0D
                || verticalVelocityAfterNextGlide(player, velocity, down, yaw, fireworkCount, applyGravity, nextTick)
                        > 0.0D) {
            return fallback;
        }
        // 0.01 degree precision
        while (down - up > 0.01F) {
            float mid = (up + down) * 0.5F;
            if (verticalVelocityAfterNextGlide(player, velocity, mid, yaw, fireworkCount, applyGravity, nextTick)
                    > 0.0D) {
                up = mid;
            } else {
                down = mid;
            }
        }
        return (up + down) * 0.5F;
    }

    /**
     * velocity -> glide -> firework boosts along look(pitch, yaw), then the next tick's glide along the same look with
     * the next tick's 0.01 pitch offset; the vertical velocity that next glide leaves.
     */
    private static double verticalVelocityAfterNextGlide(
            LocalPlayer player,
            Vec3 velocity,
            float pitch,
            float yaw,
            int fireworkCount,
            boolean applyGravity,
            int nextTick) {
        Vec3 look = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 glided = EntityUtils.calculateGlidingVelocity(player, velocity, look, applyGravity);
        Vec3 boosted = boostNewGrimFirework(glided, look, fireworkCount);
        Vec3 nextLook = EntityUtils.pitchYawToRotation(ElytraExtra.jitterPitch(pitch, nextTick), yaw);
        return EntityUtils.calculateGlidingVelocity(player, boosted, nextLook, applyGravity).y;
    }

    /**
     * The start velocity Grim builds for the next tick after a tick movement packet (CompensatedFireworks
     * onPredictionComplete): that tick's client velocity boosted once per attached firework along that packet's look.
     * Computed once per tick movement packet by {@link PlayerStateManager}, never again before the next one.
     */
    public static Vec3 newGrimStartVelocity(Vec3 clientVelocity, float pitch, float yaw, int fireworkCount) {
        int times = Math.clamp(fireworkCount, 0, NEW_GRIM_MAX_FIREWORK_CANDIDATES);
        return boostNewGrimFirework(clientVelocity, EntityUtils.pitchYawToRotation(pitch, yaw), times);
    }

    /**
     * New Grim firework rule: the server accepts one of a discrete set of start velocities, never a range. The start
     * velocity is the one {@link PlayerStateManager} stored at the last tick movement packet
     * ({@link #newGrimStartVelocity}); a rotation or freeze in between does not change it. Grim boosts in liquids too,
     * so the boost is always applied. Its real movement is the glide with this tick's already-applied rotation, or the
     * fluid travel when the player is in water or lava. That movement is what moves the player, through
     * {@link #setOverridingFireworkVelocity}; the return value is formal.
     */
    private static Vec3 applyAxisLimitNewGrim(
            Vec3 currentMotion, float pitch, float yaw, boolean apply, boolean applyGravity) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, applyGravity);
        }
        PlayerStateManager state = PlayerStateManager.INSTANCE;
        Vec3 boosted = state.newGrimStartVelocity;
        Vec3 result = state.lastInWater || state.lastInLava
                ? EntityUtils.simulateTravelInFluidVelocity(boosted, state.lastInWater, state.lastInLava, true)
                : EntityUtils.calculateGlidingVelocity(
                        mc.player, boosted, EntityUtils.pitchYawToRotation(pitch, yaw), applyGravity);
        if (apply) setOverridingFireworkVelocity(result);
        return result;
    }

    private static void clearApplyOverrides(boolean apply) {
        if (apply) {
            packetToSend = null;
            setOverridingFireworkVelocity(null);
        }
    }

    private static Vec3 applyAxisLimitWithoutAlgorithm(
            Vec3 currentMotion, float pitch, float yaw, boolean apply, boolean applyGravity) {
        if (currentMotion.lengthSqr() < 1E-6) {
            if (apply) setOverridingFireworkVelocity(currentMotion);
            return currentMotion;
        }
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 cuttingMotion =
                EntityUtils.calculateGlidingVelocity(mc.player, currentMotion, currentRotation, applyGravity);
        Vec3 lastTickVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 simulatedMotion = PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                ? EntityUtils.simulateTravelInFluidVelocity(
                        lastTickVelocity,
                        PlayerStateManager.INSTANCE.lastInWater,
                        PlayerStateManager.INSTANCE.lastInLava,
                        true)
                : EntityUtils.calculateGlidingVelocity(mc.player, lastTickVelocity, currentRotation, true);

        FireworkExtra extra = FireworkExtra.INSTANCE;
        Vec3 previousRotation = EntityUtils.pitchYawToRotation(
                PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
        Vec3 currentLook = currentRotation.normalize();
        Vec3 previousLook = previousRotation.normalize();
        double antiTickSkipping = 0.05;

        double threshold = currentMotion.length();
        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, previousLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, previousLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, previousLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, previousLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, previousLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, previousLook.z);

        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);

        double minDeltaX = Math.min(0, minX - lastTickVelocity.x);
        double maxDeltaX = Math.max(0, maxX - lastTickVelocity.x);
        double minDeltaY = Math.min(0, minY - lastTickVelocity.y);
        double maxDeltaY = Math.max(0, maxY - lastTickVelocity.y);
        double minDeltaZ = Math.min(0, minZ - lastTickVelocity.z);
        double maxDeltaZ = Math.max(0, maxZ - lastTickVelocity.z);
        double thresholdLeft = extra.getAutoRescaleThreshold();
        double uMinX = simulatedMotion.x + minDeltaX + thresholdLeft;
        double uMaxX = simulatedMotion.x + maxDeltaX - thresholdLeft;
        double uMinY = simulatedMotion.y + minDeltaY + thresholdLeft;
        double uMaxY = simulatedMotion.y + maxDeltaY - thresholdLeft;
        double uMinZ = simulatedMotion.z + minDeltaZ + thresholdLeft;
        double uMaxZ = simulatedMotion.z + maxDeltaZ - thresholdLeft;

        Vec3 result = cuttingMotion;
        boolean outsideFireworkBox = cuttingMotion.x < uMinX
                || cuttingMotion.x > uMaxX
                || cuttingMotion.y < uMinY
                || cuttingMotion.y > uMaxY
                || cuttingMotion.z < uMinZ
                || cuttingMotion.z > uMaxZ;
        if (outsideFireworkBox) {
            double shrinkFactor = 1.0;
            if (cuttingMotion.x > uMaxX) {
                shrinkFactor = Math.min(shrinkFactor, uMaxX > 0 ? uMaxX / cuttingMotion.x : 0.0);
            } else if (cuttingMotion.x < uMinX) {
                shrinkFactor = Math.min(shrinkFactor, uMinX < 0 ? uMinX / cuttingMotion.x : 0.0);
            }
            if (cuttingMotion.y > uMaxY) {
                shrinkFactor = Math.min(shrinkFactor, uMaxY > 0 ? uMaxY / cuttingMotion.y : 0.0);
            } else if (cuttingMotion.y < uMinY) {
                shrinkFactor = Math.min(shrinkFactor, uMinY < 0 ? uMinY / cuttingMotion.y : 0.0);
            }
            if (cuttingMotion.z > uMaxZ) {
                shrinkFactor = Math.min(shrinkFactor, uMaxZ > 0 ? uMaxZ / cuttingMotion.z : 0.0);
            } else if (cuttingMotion.z < uMinZ) {
                shrinkFactor = Math.min(shrinkFactor, uMinZ < 0 ? uMinZ / cuttingMotion.z : 0.0);
            }
            result = cuttingMotion.scale(Math.max(0.0, Math.min(1.0, shrinkFactor)));
        }
        if (apply) {
            setOverridingFireworkVelocity(result);
        }
        return result;
    }

    private static Vec3 applySpeedLimit(Vec3 vec3d) {
        FireworkExtra extra = FireworkExtra.INSTANCE;
        if (!extra.hasFireworkSpeedLimit(vec3d.y > 0)) return vec3d;
        OptionalPrimitive<Double> speedLimit =
                vec3d.y > 0 ? extra.fireworkSpeedLimitUp.get() : extra.fireworkSpeedLimitDown.get();
        if (speedLimit.isPresent() && vec3d.length() > speedLimit.getValue()) {
            if (vec3d.y > 0) {
                double horizontal = vec3d.horizontalDistanceSqr();
                double newY = Math.sqrt(Math.max(0, MathUtils.s2(speedLimit.getValue()) - horizontal));
                return vec3d.with(Direction.Axis.Y, newY);
            }
            double vertical = Math.abs(vec3d.y);
            double newXZ = Math.sqrt(Math.max(0, MathUtils.s2(speedLimit.getValue()) - MathUtils.s2(vertical)));
            double horizontal = vec3d.horizontalDistance();
            double percentage = newXZ / horizontal;
            return vec3d.multiply(percentage, 1, percentage);
        }
        return vec3d;
    }

    private static Vec3 applyAxisLimit1(Vec3 currentMotion, float pitch, float yaw, boolean realApply) {
        FireworkExtra extra = FireworkExtra.INSTANCE;
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, realApply, false);
        }
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 thisTickSimulationVelocity =
                PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                        ? EntityUtils.simulateTravelInFluidVelocity(
                                lastTickVelocity,
                                PlayerStateManager.INSTANCE.lastInWater,
                                PlayerStateManager.INSTANCE.lastInLava,
                                true)
                        : EntityUtils.calculateGlidingVelocity(mc.player, lastTickVelocity, currentRotation, true);

        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x());
        double minY = Math.min(-antiTickSkipping, currentLook.y());
        double minZ = Math.min(-antiTickSkipping, currentLook.z());
        double maxX = Math.max(antiTickSkipping, currentLook.x());
        double maxY = Math.max(antiTickSkipping, currentLook.y());
        double maxZ = Math.max(antiTickSkipping, currentLook.z());

        double threshold = Math.min(extra.getAutoRescaleAmount(), currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double thresholdLeft = extra.getAutoRescaleThreshold();
        double uMinX = v3.x + eMinX + thresholdLeft;
        double uMaxX = v3.x + eMaxX - thresholdLeft;
        double uMinY = v3.y + eMinY + thresholdLeft;
        double uMaxY = v3.y + eMaxY - thresholdLeft;
        double uMinZ = v3.z + eMinZ + thresholdLeft;
        double uMaxZ = v3.z + eMaxZ - thresholdLeft;

        double dx = currentMotion.x;
        double dz = currentMotion.z;
        double exceedX = 0.0;
        double exceedZ = 0.0;
        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX;
        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        double maxScale = Math.max(exceedX, exceedZ);
        if (maxScale < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, realApply, false);
        }
        Vec3 clampedMotion = currentMotion.scale(1 / maxScale);
        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        clampedMotion = applySpeedLimit(clampedMotion);
        if (realApply) setOverridingFireworkVelocity(clampedMotion);
        return clampedMotion;
    }

    private static Vec3 applyAxisLimit2(Vec3 currentMotion, float pitch, float yaw, boolean apply) {
        FireworkExtra extra = FireworkExtra.INSTANCE;
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 thisTickSimulationVelocity =
                PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                        ? EntityUtils.simulateTravelInFluidVelocity(
                                lastTickVelocity,
                                PlayerStateManager.INSTANCE.lastInWater,
                                PlayerStateManager.INSTANCE.lastInLava,
                                true)
                        : EntityUtils.calculateGlidingVelocity(mc.player, lastTickVelocity, currentRotation, true);

        Vec3 lastPitchYaw = EntityUtils.pitchYawToRotation(
                PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x());
        minX += Math.min(-antiTickSkipping, lastLook.x());
        double minY = Math.min(-antiTickSkipping, currentLook.y());
        minY += Math.min(-antiTickSkipping, lastLook.y());
        double minZ = Math.min(-antiTickSkipping, currentLook.z());
        minZ += Math.min(-antiTickSkipping, lastLook.z());
        double maxX = Math.max(antiTickSkipping, currentLook.x());
        maxX += Math.max(antiTickSkipping, lastLook.x());
        double maxY = Math.max(antiTickSkipping, currentLook.y());
        maxY += Math.max(antiTickSkipping, lastLook.y());
        double maxZ = Math.max(antiTickSkipping, currentLook.z());
        maxZ += Math.max(antiTickSkipping, lastLook.z());

        double threshold = Math.min(extra.getAutoRescaleAmount(), currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double thresholdLeft = extra.getAutoRescaleThreshold();
        double uMinX = v3.x + eMinX + thresholdLeft;
        double uMaxX = v3.x + eMaxX - thresholdLeft;
        double uMinY = v3.y + eMinY + thresholdLeft;
        double uMaxY = v3.y + eMaxY - thresholdLeft;
        double uMinZ = v3.z + eMinZ + thresholdLeft;
        double uMaxZ = v3.z + eMaxZ - thresholdLeft;

        double dx = currentMotion.x;
        double dy = currentMotion.y;
        double dz = currentMotion.z;
        double exceedX = 0.0;
        double exceedY = 0.0;
        double exceedZ = 0.0;
        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX;
        if (dy > 0) exceedY = dy / uMaxY;
        else if (dy < 0) exceedY = dy / uMinY;
        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        double maxScale = Math.max(exceedX, Math.max(exceedY, exceedZ));
        Vec3 clampedMotion;
        if (maxScale < 1E-6) {
            clampedMotion = currentMotion;
        } else {
            clampedMotion = currentMotion.scale(1 / maxScale);
        }
        clampedMotion = applySpeedLimit(clampedMotion);
        if (apply) setOverridingFireworkVelocity(clampedMotion);
        return clampedMotion;
    }

    private static Vec3 applyAxisLimit30(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean realApply) {
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 thisTickSimulationVelocity =
                PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                        ? EntityUtils.simulateTravelInFluidVelocity(
                                lastTickVelocity,
                                PlayerStateManager.INSTANCE.lastInWater,
                                PlayerStateManager.INSTANCE.lastInLava,
                                true)
                        : EntityUtils.calculateGlidingVelocity(mc.player, lastTickVelocity, currentRotation, true);

        // --- fireworksBox 构造 (保持不变) ---
        Vec3 lastPitchYaw = EntityUtils.pitchYawToRotation(
                PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x()) + Math.min(-antiTickSkipping, lastLook.x());
        double minY = Math.min(-antiTickSkipping, currentLook.y()) + Math.min(-antiTickSkipping, lastLook.y());
        double minZ = Math.min(-antiTickSkipping, currentLook.z()) + Math.min(-antiTickSkipping, lastLook.z());
        double maxX = Math.max(antiTickSkipping, currentLook.x()) + Math.max(antiTickSkipping, lastLook.x());
        double maxY = Math.max(antiTickSkipping, currentLook.y()) + Math.max(antiTickSkipping, lastLook.y());
        double maxZ = Math.max(antiTickSkipping, currentLook.z()) + Math.max(antiTickSkipping, lastLook.z());

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX *= threshold;
        maxX *= threshold;
        minY *= threshold;
        maxY *= threshold;
        minZ *= threshold;
        maxZ *= threshold;
        minX = Math.max(-threshold, minX);
        maxX = Math.min(threshold, maxX);
        minY = Math.max(-threshold, minY);
        maxY = Math.min(threshold, maxY);
        minZ = Math.max(-threshold, minZ);
        maxZ = Math.min(threshold, maxZ);
        // Box box = new Box(minX, minY, minZ, maxX, maxY, maxZ);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double zeroPointThreeTest = 0.0;
        double thresoldLeft = FireworkExtra.INSTANCE.getAutoRescaleThreshold();
        double uMinX = v3.x + eMinX - zeroPointThreeTest + thresoldLeft;
        double uMaxX = v3.x + eMaxX + zeroPointThreeTest - thresoldLeft;
        double uMinY = v3.y + eMinY + thresoldLeft;
        double uMaxY = v3.y + eMaxY - thresoldLeft;
        double uMinZ = v3.z + eMinZ - zeroPointThreeTest + thresoldLeft;
        double uMaxZ = v3.z + eMaxZ + zeroPointThreeTest - thresoldLeft;
        // I dont understand.
        double dx = currentMotion.x, dz = currentMotion.z;
        double exceedX = 0.0, exceedZ = 0.0;

        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX; // 注意 dx 为负，uMinX 也为负，比值 >1 若 dx < uMinX

        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        // ??????????????????????????????????????????????????????????????????????????
        // dy

        double maxScale = Math.max(exceedX, exceedZ);

        // 特殊情况: dx = dz = 0
        Vec3 clampedMotion = maxScale > 1E-6 ? currentMotion.scale(1 / maxScale) : currentMotion;
        // todo : add more angle restrict
        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        clampedMotion = applySpeedLimit(clampedMotion);

        // 需要缩小至盒子边界
        if (realApply) setOverridingFireworkVelocity(clampedMotion); // <-- 保存边界值
        return clampedMotion;
    }

    private static Vec3 applyAxisLimit3_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        ;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else if (pitch < 1) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            }
        } else {
            if (pitch < -70) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else if (pitch > -1) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            }
        }
        return applyAxisLimit30(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    private static Vec3 applyAxisLimit3_1(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        return applyAxisLimit30_Greedy(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    public static Vec3 calculateTowardsTargetV3Direction(ElytraExtra.Al al, Vec3 targetPosition, double speed) {
        Vec3 targetDirection = targetPosition.normalize();
        Vec2 pitchYaw = EntityUtils.rotationToPitchYaw(targetDirection);
        float p = pitchYaw.x;
        float y = pitchYaw.y;
        float startPitch;
        float endPitch;
        float minDelta = 1;
        float minDot = 3.0F;
        // todo: add up direction, add down direction
        if (pitchYaw.x > 0) {
            // downwards
            startPitch = 1.14F;
            endPitch = 85.8F;
        } else {
            startPitch = -85.6F;
            endPitch = -1.14F;
        }
        if (p < startPitch || p > endPitch) {
            return targetDirection;
        }
        float startDot;
        float endDot;

        Function<Float, Float> dotFunction = (pitch) -> {
            Vec3 simulateVec3d = EntityUtils.pitchYawToRotation(pitch, y).normalize();
            Vec3 tickSpeed = simulateAxisLimitSpeed(al, simulateVec3d.scale(speed), pitch, y);
            float movingPitch = EntityUtils.rotationToPitch(tickSpeed.normalize());
            return movingPitch - p;
        };
        startDot = dotFunction.apply(startPitch);
        endDot = dotFunction.apply(endPitch);
        if (startDot * endDot >= 0) {
            // No Idea
            return targetDirection;
        }
        float midPitch = p;
        float midDot = dotFunction.apply(midPitch);
        while (!(Math.abs(midDot) < minDot || Math.abs(startPitch - endPitch) < minDelta)) {
            if (midDot == 0) break;
            if (midDot * startDot < 0) {
                endPitch = midPitch;
                endDot = midDot;
            } else {
                startPitch = midPitch;
                startDot = midDot;
            }
            midPitch = (startPitch + endPitch) / 2;
            midDot = dotFunction.apply(midPitch);
        }
        return EntityUtils.pitchYawToRotation(midPitch, y);
    }

    public static Vec3 calculateLookTowardsTargetV3Direction(ElytraExtra.Al al, Vec3 targetPosition, double speed) {
        Vec3 targetDirection = targetPosition.normalize();
        Vec2 pitchYaw = EntityUtils.rotationToPitchYaw(targetDirection);
        float p = pitchYaw.x;
        float y = pitchYaw.y;
        float startPitch;
        float endPitch;
        float minDelta = 1;
        float minDot = 3.0F;
        // todo: add up direction, add down direction
        if (pitchYaw.x > 0) {
            // downwards
            startPitch = 1.14F;
            endPitch = 85.8F;
        } else {
            startPitch = -85.6F;
            endPitch = -1.14F;
        }
        if (p < startPitch || p > endPitch) {
            return targetDirection;
        }
        float startDot;
        float endDot;

        Function<Float, Float> dotFunction = (pitch) -> {
            Vec3 simulateVec3d = EntityUtils.pitchYawToRotation(pitch, y).normalize();
            Vec3 tickSpeed = simulateAxisLimitSpeed(al, simulateVec3d.scale(speed), pitch, y);
            Vec3 predictLook = targetPosition.subtract(tickSpeed);
            float realNeedPitch = EntityUtils.rotationToPitch(predictLook.normalize());
            return realNeedPitch - pitch;
        };
        startDot = dotFunction.apply(startPitch);
        endDot = dotFunction.apply(endPitch);
        if (startDot * endDot >= 0) {
            // No Idea
            return targetDirection;
        }
        float midPitch = p;
        float midDot = dotFunction.apply(midPitch);
        while (!(Math.abs(midDot) < minDot || Math.abs(startPitch - endPitch) < minDelta)) {
            if (midDot == 0) break;
            if (midDot * startDot < 0) {
                endPitch = midPitch;
                endDot = midDot;
            } else {
                startPitch = midPitch;
                startDot = midDot;
            }
            midPitch = (startPitch + endPitch) / 2;
            midDot = dotFunction.apply(midPitch);
        }
        return EntityUtils.pitchYawToRotation(midPitch, y);
    }

    public static Vec3 simulateAxisLimitSpeed(ElytraExtra.Al al, Vec3 currentMotion, float pitch, float yaw) {
        return applyAxisLimit(al, currentMotion, pitch, yaw, false, true);
    }

    private static Vec3 simulateAxisLimitSpeed(
            ElytraExtra.Al al,
            Vec3 currentMotion,
            float pitch,
            float yaw,
            Vec3 lastVelocity,
            float lastPitch,
            float lastYaw) {
        PlayerStateManager playerState = PlayerStateManager.INSTANCE;
        Vec3 savedVelocity = playerState.lastKnownClientVelocity;
        float savedPitch = playerState.lastPitch;
        float savedYaw = playerState.lastYaw;
        playerState.lastKnownClientVelocity = lastVelocity;
        playerState.lastPitch = lastPitch;
        playerState.lastYaw = lastYaw;
        try {
            return simulateAxisLimitSpeed(al, currentMotion, pitch, yaw);
        } finally {
            playerState.lastKnownClientVelocity = savedVelocity;

            playerState.lastPitch = savedPitch;
            playerState.lastYaw = savedYaw;
        }
    }

    public void onPreTravel() {}

    public static void onPreElytraMovement(Event<Vec3> currentMotion) {
        if (packetToSend != null) {
            mc.getConnection().send(packetToSend);
            packetToSend = null;
        }
    }

    private static ServerboundMovePlayerPacket packetToSend;

    private static Vec3 applyAxisLimit4(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        return applyAxisLimit4_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    private static Vec3 applyAxisLimit4_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        if (!ViaFabricPlusHooks.isSupportDupRot()) {
            return applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        }
        Vec3 extraTargeting = null;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                double len = 1.01 - Math.abs(currentRotation.y);
                Vec3 targetTo = new Vec3(0, -len, 0);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    Vec3 horizontal =
                            EntityUtils.pitchYawToRotation(0, yaw).normalize().scale(Math.sqrt(1 - lenSqr));
                    targetTo = targetTo.add(horizontal);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        } else {
            if (pitch > -7) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                //
                Vec3 horizontal = new Vec3(currentRotation.x, 0, currentRotation.z);
                Vec3 targetHorizontal = EntityUtils.pitchYawToRotation(0, yaw);
                double scale = Math.min(1.01 / Math.abs(targetHorizontal.x), 1.01 / Math.abs(targetHorizontal.z));
                targetHorizontal = targetHorizontal.scale(scale);
                Vec3 targetTo = targetHorizontal.subtract(horizontal);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    targetTo = targetTo.add(0, Math.sqrt(1 - lenSqr), 0);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        }
        float lastPitch = PlayerStateManager.INSTANCE.lastPitch;
        float lastYaw = PlayerStateManager.INSTANCE.lastYaw;
        if (extraTargeting != null) {
            float extraPitch = EntityUtils.rotationToPitch(extraTargeting);
            float extraYaw = EntityUtils.rotationToYaw(extraTargeting);
            if (apply) packetToSend = LegacySnapRotManager.INSTANCE.createSnapAt(extraPitch, extraYaw);
            PlayerStateManager.INSTANCE.lastPitch = extraPitch;
            PlayerStateManager.INSTANCE.lastYaw = extraYaw;
        }
        Vec3 result = applyAxisLimit30(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        PlayerStateManager.INSTANCE.lastPitch = lastPitch;
        PlayerStateManager.INSTANCE.lastYaw = lastYaw;
        return result;
    }

    private static Vec3 applyAxisLimit30_Greedy(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean realApply) {
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = PlayerStateManager.INSTANCE.lastKnownClientVelocity;
        Vec3 thisTickSimulationVelocity =
                PlayerStateManager.INSTANCE.lastInWater || PlayerStateManager.INSTANCE.lastInLava
                        ? EntityUtils.simulateTravelInFluidVelocity(
                                lastTickVelocity,
                                PlayerStateManager.INSTANCE.lastInWater,
                                PlayerStateManager.INSTANCE.lastInLava,
                                true)
                        : EntityUtils.calculateGlidingVelocity(mc.player, lastTickVelocity, currentRotation, true);

        // --- fireworksBox 构造 (保持不变) ---
        Vec3 lastPitchYaw = EntityUtils.pitchYawToRotation(
                PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x()) + Math.min(-antiTickSkipping, lastLook.x());
        double minY = Math.min(-antiTickSkipping, currentLook.y()) + Math.min(-antiTickSkipping, lastLook.y());
        double minZ = Math.min(-antiTickSkipping, currentLook.z()) + Math.min(-antiTickSkipping, lastLook.z());
        double maxX = Math.max(antiTickSkipping, currentLook.x()) + Math.max(antiTickSkipping, lastLook.x());
        double maxY = Math.max(antiTickSkipping, currentLook.y()) + Math.max(antiTickSkipping, lastLook.y());
        double maxZ = Math.max(antiTickSkipping, currentLook.z()) + Math.max(antiTickSkipping, lastLook.z());

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX *= threshold;
        maxX *= threshold;
        minY *= threshold;
        maxY *= threshold;
        minZ *= threshold;
        maxZ *= threshold;
        minX = Math.max(-threshold, minX);
        maxX = Math.min(threshold, maxX);
        minY = Math.max(-threshold, minY);
        maxY = Math.min(threshold, maxY);
        minZ = Math.max(-threshold, minZ);
        maxZ = Math.min(threshold, maxZ);
        // AABB box = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double zeroPointThreeTest = 0.0;
        double thresoldLeft = FireworkExtra.INSTANCE.getAutoRescaleThreshold();
        double uMinX = v3.x + eMinX - zeroPointThreeTest + thresoldLeft;
        double uMaxX = v3.x + eMaxX + zeroPointThreeTest - thresoldLeft;
        double uMinY = v3.y + eMinY + thresoldLeft;
        double uMaxY = v3.y + eMaxY - thresoldLeft;
        double uMinZ = v3.z + eMinZ - zeroPointThreeTest + thresoldLeft;
        double uMaxZ = v3.z + eMaxZ + zeroPointThreeTest - thresoldLeft;
        double dx = currentMotion.x, dz = currentMotion.z;

        // ??????????????????????????????????????????????????????????????????????????
        // dy

        Vec3 clampedMotion = currentMotion;
        // todo : add more angle restrict
        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        if (Math.abs(uMaxX) > Math.abs(uMinX)) {
            clampedMotion = clampedMotion.with(Direction.Axis.X, uMaxX);
        } else {
            clampedMotion = clampedMotion.with(Direction.Axis.X, uMinX);
        }
        if (Math.abs(uMaxZ) > Math.abs(uMinZ)) {
            clampedMotion = clampedMotion.with(Direction.Axis.Z, uMaxZ);
        } else {
            clampedMotion = clampedMotion.with(Direction.Axis.Z, uMinZ);
        }
        clampedMotion = applySpeedLimit(clampedMotion);
        // 已在盒内，无需缩放

        //        Debug.info(
        //            "check"
        //                + " current=" + currentMotion
        //
        //                + " exceedX=" + exceedX
        //                + " exceedZ=" + exceedZ
        //                + " uX=[" + uMinX + ", " + uMaxX + "]"
        //                + " uZ=[" + uMinZ + ", " + uMaxZ + "]"
        //                + " candidate=" + clampedMotion+ " current horizontal=" +clampedMotion.horizontalDistance()
        //        );
        // 需要缩小至盒子边界
        if (realApply) setOverridingFireworkVelocity(clampedMotion); // <-- 保存边界值
        return clampedMotion;
    }

    private static Vec3 applyAxisLimit5_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = EntityUtils.pitchYawToRotation(pitch, yaw);
        if (!ViaFabricPlusHooks.isSupportDupRot()) {
            return applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        }
        Vec3 extraTargeting = null;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                double len = 1.01 - Math.abs(currentRotation.y);
                Vec3 targetTo = new Vec3(0, -len, 0);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    Vec3 horizontal =
                            EntityUtils.pitchYawToRotation(0, yaw).normalize().scale(Math.sqrt(1 - lenSqr));
                    targetTo = targetTo.add(horizontal);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        } else {
            if (pitch > -7 || pitch < -89.9999) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                float extraYaw = getV5ExtraYaw(currentMotion, pitch, yaw, autoRescaleAmount);
                extraTargeting = EntityUtils.pitchYawToRotation(0.0F, extraYaw);
            }
        }
        float lastPitch = PlayerStateManager.INSTANCE.lastPitch;
        float lastYaw = PlayerStateManager.INSTANCE.lastYaw;
        if (extraTargeting != null) {
            float extraPitch = EntityUtils.rotationToPitch(extraTargeting);
            float extraYaw = EntityUtils.rotationToYaw(extraTargeting);
            if (apply) packetToSend = LegacySnapRotManager.INSTANCE.createSnapAt(extraPitch, extraYaw);
            PlayerStateManager.INSTANCE.lastPitch = extraPitch;
            PlayerStateManager.INSTANCE.lastYaw = extraYaw;
        }
        Vec3 result = applyAxisLimit30_Greedy(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        PlayerStateManager.INSTANCE.lastPitch = lastPitch;
        PlayerStateManager.INSTANCE.lastYaw = lastYaw;
        return result;
    }

    static {
        Listener.getPlayerTravelingTick().registerHandler(ElytraOptimizeUtils::onPreElytraMovement);
    }
}
