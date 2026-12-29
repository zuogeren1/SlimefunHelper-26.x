package me.matl114.hacks.utils.move.travel;

import javax.annotation.Nullable;
import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.FireworkExtra;
import me.matl114.hacks.modules.move.FloatingUtils;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.ElytraOptimizeUtils;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public class TravelElytraFireworkGlide extends AbstractElytraGlideTravel {
    public static final String MAX_FIREWORK_HEIGHT = "max-firework-height";
    public static final String USE_FIREWORKS_BOOST_ANGLE = "use-fireworks-boost-angle";
    /** {@link me.matl114.hacks.modules.move.ElytraExtra.Al}, VANILLA when the config is disabled */
    public static final String FIREWORK_PULLUP_AL = "firework-pullup-al";

    /** {@link GlideMode}: how the climb and glide pitches are chosen */
    public static final String GLIDE_MODE = "glide-mode";

    /** Degrees above the horizon to climb at in {@link GlideMode#CUSTOM}, without the fireworks boost angle. */
    public static final String CLIMB_PITCH = "climb-pitch";

    /** Glide pitch of {@link GlideMode#CUSTOM}. */
    public static final String GLIDE_PITCH = "glide-pitch";

    /** Fixed pitch with the highest steady horizontal speed without fireworks: 3.39 b/t, falling 1.01 b/t. */
    private static final float MAX_GLIDE_SPEED_PITCH = 53.4F;

    public enum GlideMode implements ConfigEnum {
        /** The configured climb and glide pitches. */
        CUSTOM,
        /** Level glide: the longest distance per block of height. */
        MAX_HEIGHT_USAGE,
        /** The highest average speed over a whole climb and glide cycle. */
        MAX_SPEED;

        @Override
        public String getConfigEnumType() {
            return "firework_glide_mode";
        }
    }

    private static final int STATE_NONE = 0;
    private static final int STATE_ASCEND = 1;
    private static final int STATE_DESCEND = 2;
    private static final int STATE_REPLENISH = 3;
    private boolean rocketBoostTurnedOn;
    private int lastFireworkAttemptTick = Integer.MIN_VALUE;
    private boolean forcedSlowFall;
    private boolean started;
    private boolean recovering;
    private BlockPos landing;
    private StateMachine machine;
    private FireworkGlidePlan plan;

    public TravelElytraFireworkGlide() {
        super();
        this.machine = new StateMachine(
                STATE_NONE,
                this::onStateUpdate,
                this::onStateNone,
                this::onStatePullup,
                this::onStateGlide,
                this::onStateReplenish);
    }

    private int onStateNone(StateMachine machine) {
        return STATE_ASCEND;
    }

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        lastFireworkAttemptTick = Integer.MIN_VALUE;
        forcedSlowFall = false;
        started = false;
        recovering = false;
        landing = null;
        rocketBoostTurnedOn = false;
        if (getInfo().getBoolean(USE_FIREWORKS_BOOST_ANGLE, false)) {
            rocketBoostTurnedOn = !FireworkExtra.INSTANCE.rocketBoost.get();
            FireworkExtra.INSTANCE.rocketBoost.set(true);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        restoreFlightSettings();
    }

    @Override
    public void onStop() {
        super.onStop();
        restoreFlightSettings();
    }

    /** Gives back the elytra slow fall and the rocket boost this task turned on; onStart turns them on again. */
    private void restoreFlightSettings() {
        clearForcedSlowFall();
        if (rocketBoostTurnedOn) {
            FireworkExtra.INSTANCE.rocketBoost.set(false);
            rocketBoostTurnedOn = false;
        }
    }

    /** Also replenishes when out of fireworks. */
    @Override
    public void onPostTick(Event<Void> event) {
        checkReplenish(true);
    }

    @Override
    protected boolean isLanding() {
        return machine.getState() == STATE_REPLENISH;
    }

    @Override
    protected boolean shouldCheckLowHeightExit() {
        return started && machine.getState() != STATE_REPLENISH;
    }

    @Override
    protected void maintainFlight() {
        if (machine.getState() != STATE_REPLENISH) {
            super.maintainFlight();
        }
    }

    private void launchFireworks(float pitch, float yaw) {
        submitFireworkPullupMotion(getPullupAl(), pitch, yaw);
        int tick = Tasks.getTick();
        if (tick - lastFireworkAttemptTick < 10) return;
        lastFireworkAttemptTick = tick;
        ElytraExtra.INSTANCE.launchFirework(pitch, yaw);
    }

    private int onStateReplenish(StateMachine machine) {
        if (landing == null) {
            landing = findLandingColumn();
        }
        if (landing == null) {
            enableForcedSlowFall();
            Vec3 velocity = mc.player.getDeltaMovement();
            Vec3 horizontal = new Vec3(velocity.x, 0, velocity.z);
            if (horizontal.lengthSqr() > 1.0E-6) {
                PlayerStateManager.setPlayerYawSafe(mc.player, EntityUtils.rotationToPitchYaw(horizontal).y);
            }
            EntityUtils.setEntityPitchSafe(mc.player, 0);
            machine.markForEndState();
            return STATE_REPLENISH;
        }
        clearForcedSlowFall();
        Vec3 velocity = mc.player.getDeltaMovement();
        Vec3 horizontal = new Vec3(velocity.x, 0, velocity.z);
        if (horizontal.lengthSqr() > 1.0E-6) {
            PlayerStateManager.setPlayerYawSafe(mc.player, EntityUtils.rotationToPitchYaw(horizontal).y);
        }
        double distance = mc.player.getY() - landing.getY();
        EntityUtils.setEntityPitchSafe(mc.player, distance > 32.0 ? 89 : 0);
        if (mc.player.getY() <= landing.getY() + 2.0 || mc.player.onGround()) {
            EntityUtils.setEntityPitchSafe(mc.player, -90);
            recovering = true;
            machine.markForEndState();
            return STATE_ASCEND;
        }
        machine.markForEndState();
        return STATE_REPLENISH;
    }

    private BlockPos findLandingColumn() {
        Vec3 predicted = mc.player.position().add(mc.player.getDeltaMovement());
        BlockPos origin = BlockPos.containing(predicted);
        if (!mc.level.getChunkSource().hasChunk(origin.getX() >> 4, origin.getZ() >> 4)) {
            return null;
        }
        for (int y = origin.getY() - 1; y >= mc.level.getMinY(); y--) {
            BlockPos ground = new BlockPos(origin.getX(), y, origin.getZ());
            var state = mc.level.getBlockState(ground);
            if (state.isAir() || state.liquid() || state.canBeReplaced()) continue;
            if (mc.level.getBlockState(ground.above()).isAir()
                    && mc.level.getBlockState(ground.above(2)).isAir()) {
                return ground;
            }
            break;
        }
        return null;
    }

    private void enableForcedSlowFall() {
        if (!FloatingUtils.INSTANCE.enableElytraSlowFall.get()) {
            FloatingUtils.INSTANCE.enableElytraSlowFall.set(true);
            forcedSlowFall = true;
        }
    }

    private void clearForcedSlowFall() {
        if (forcedSlowFall) {
            FloatingUtils.INSTANCE.enableElytraSlowFall.set(false);
            forcedSlowFall = false;
        }
    }

    @Override
    protected void handleFinishCheck() {
        checkFinish();
    }

    public int onStateUpdate(StateMachine machine, int state) {
        if (getInfo() == null || mc.player == null) return state;
        if (state == STATE_REPLENISH) return state;
        if (recovering && mc.player.getY() >= getInfo().getInt(MAX_HEIGHT, 400)) {
            recovering = false;
            return STATE_DESCEND;
        }
        if (state == STATE_ASCEND && mc.player.getY() > getInfo().getInt(MAX_FIREWORK_HEIGHT, 400)) {
            return STATE_DESCEND;
        }
        if (state == STATE_DESCEND && mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256)) {
            return ElytraExtra.INSTANCE.findRocket() == null ? STATE_REPLENISH : STATE_ASCEND;
        }
        return state == STATE_NONE ? STATE_ASCEND : state;
    }

    private void checkNotStart() {
        if (!started && mc.player.isFallFlying()) {
            if (getHeightState() == HEIGHT_TOO_HIGH && PlayerStateManager.INSTANCE.lastKnownRealMovementSpeed.y < 0) {
                started = true;
            } else {
                handlePullUp();
            }
        } else if (!started) {
            maintainFlight();
        }
    }

    private ElytraExtra.Al getPullupAl() {
        return getInfo().getOr(FIREWORK_PULLUP_AL, ElytraExtra.Al.VANILLA);
    }

    private GlideMode getGlideMode() {
        return getInfo().getOr(GLIDE_MODE, GlideMode.CUSTOM);
    }

    /** V3 and later climb so fast that the climb hardly costs time: only the glide speed matters. */
    private static boolean isFastPullup(ElytraExtra.Al al) {
        return al.isIn(
                ElytraExtra.Al.V3,
                ElytraExtra.Al.V3_PULLUP_ONLY,
                ElytraExtra.Al.V4,
                ElytraExtra.Al.V5,
                ElytraExtra.Al.V5_PULLUP_ONLY);
    }

    /** The planned cycle of {@link GlideMode#MAX_SPEED} with a slow pullup algorithm; null when not used. */
    @Nullable
    private FireworkGlidePlan getPlan() {
        if (getGlideMode() != GlideMode.MAX_SPEED || isFastPullup(getPullupAl())) return null;
        int height = FireworkGlidePlan.clampHeight(
                getInfo().getInt(MAX_FIREWORK_HEIGHT, 400) - getInfo().getInt(MIN_HEIGHT, 256));
        if (plan == null || plan.height() != height) {
            plan = FireworkGlidePlan.calculate(height);
        }
        return plan;
    }

    /** The climb pitch towards the target; null to climb with {@link #getBoostPitch()}. */
    @Nullable
    private Float getClimbPitch() {
        // recovering starts next to the ground: climb steeply there
        if (recovering) return null;
        if (getGlideMode() == GlideMode.CUSTOM) {
            return getInfo().getBoolean(USE_FIREWORKS_BOOST_ANGLE, false)
                    ? null
                    : Float.valueOf(-getInfo().getInt(CLIMB_PITCH, 90));
        }
        FireworkGlidePlan cycle = getPlan();
        return cycle == null ? null : Float.valueOf(cycle.climbPitch());
    }

    private float getGlidePitch() {
        return switch (getGlideMode()) {
            case CUSTOM -> getInfo().getInt(GLIDE_PITCH, 15);
            case MAX_HEIGHT_USAGE -> 0.0F;
            case MAX_SPEED -> {
                FireworkGlidePlan cycle = getPlan();
                yield cycle == null ? MAX_GLIDE_SPEED_PITCH : cycle.glidePitch();
            }
        };
    }

    private void faceTarget() {
        Vec3 towards = getInfo().getCurrentFlyingTarget().subtract(mc.player.position());
        PlayerStateManager.setPlayerYawSafe(mc.player, EntityUtils.rotationToPitchYaw(towards).y);
    }

    private float getBoostPitch() {
        if (!getInfo().getBoolean(USE_FIREWORKS_BOOST_ANGLE, false)) {
            EntityUtils.setEntityPitchSafe(mc.player, -90);
            return -90;
        }
        double diagonalYaw = Math.floor((mc.player.getYRot() + 45.0) / 90.0) * 90.0 + 45.0;
        PlayerStateManager.setPlayerYawSafe(mc.player, (float) diagonalYaw);
        Vec2 boostRotation = ElytraOptimizeUtils.calculateBestPullUpRotation(
                (float) diagonalYaw, FireworkExtra.INSTANCE.fireworkBoostAl.get());
        PlayerStateManager.setPlayerYawSafe(mc.player, boostRotation.y);
        float pitch = boostRotation.x;
        EntityUtils.setEntityPitchSafe(mc.player, pitch);
        return pitch;
    }

    public int onStatePullup(StateMachine machine) {
        if (ElytraExtra.INSTANCE.findRocket() == null) {
            machine.markForEndState();
            return STATE_REPLENISH;
        }
        Float climbPitch = getClimbPitch();
        float pitch;
        if (climbPitch != null) {
            faceTarget();
            pitch = climbPitch;
            EntityUtils.setEntityPitchSafe(mc.player, pitch);
        } else {
            pitch = getBoostPitch();
        }
        launchFireworks(pitch, mc.player.getYRot());
        machine.markForEndState();
        return STATE_ASCEND;
    }

    public int onStateGlide(StateMachine machine) {
        faceTarget();
        EntityUtils.setEntityPitchSafe(mc.player, getGlidePitch());
        machine.markForEndState();
        return STATE_DESCEND;
    }

    protected void handlePullUp() {
        float pitch = getBoostPitch();
        if (PlayerStateManager.INSTANCE.lastKnownRealMovementSpeed.y < 0) {
            launchFireworks(pitch, mc.player.getYRot());
        }
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (getInfo() == null || getInfo().shouldNotRun()) return;
        updateHeightState(movementManagerEvent.context.playerStatus.entity.getY());
        checkNotStart();
        if (!started) {
            machine.setState(STATE_NONE);
            return;
        }
        if (machine.getState() == STATE_REPLENISH) {
            if (!mc.player.isFallFlying()) return;
            movementManagerEvent.context.pushImportantRotation(true, true);
            machine.step();
            return;
        }
        if (!mc.player.isFallFlying()) {
            maintainFlight();
            return;
        }
        movementManagerEvent.context.pushImportantRotation(true, true);
        machine.step();
    }
}
