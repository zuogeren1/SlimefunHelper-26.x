package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.MainTasks;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.FloatingUtils;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.move.TravelManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.world.phys.Vec3;

public abstract class AbstractPitch40Travel extends AbstractElytraGlideTravel {
    public static final String PITCH_40_FIREWORK_PULLUP = "pitch-40-firework-pullup";
    /** {@link me.matl114.hacks.modules.move.ElytraExtra.Al}, VANILLA when the config is disabled */
    public static final String PITCH_40_FIREWORK_PULLUP_AL = "pitch-40-firework-pullup-al";
    /** {@link me.matl114.hacks.utils.config.OptionalPrimitive} of Double */
    public static final String PITCH_40_HEIGHT_LIMIT = "pitch-40-height-limit";

    protected AbstractPitch40Travel() {
        super();
        this.machine = new StateMachine(
                0,
                this::onStateUpdate,
                this::onStateNone,
                this::onStatePullup,
                this::onStateGlide,
                this::onStateEmergency);
    }

    protected boolean startWork = false;
    private int counter = 0;
    protected int counter2 = 0;
    protected double[] last3Y = {-999, -999, -999, -999, -999};
    protected int last3YIndex = 0;
    protected static final int STATE_NONE = 0;
    protected static final int STATE_PULL_UP = 1;
    protected static final int STATE_GLIDE = 2;
    protected static final int STATE_EMERGENCY = 3;
    protected StateMachine machine;

    /** Also replenishes when out of fireworks, if the pull-up uses them. */
    @Override
    public void onPostTick(Event<Void> event) {
        TravelInfo info = getInfo();
        checkReplenish(info != null && info.getBoolean(PITCH_40_FIREWORK_PULLUP, true));
    }

    @Override
    protected boolean shouldCheckLowHeightExit() {
        return startWork;
    }

    public int onStateUpdate(StateMachine machine, int state) {
        counter2 += 1;
        Vec3 currentPos = mc.player.position();
        Vec3 towards = getInfo().getCurrentFlyingTarget().subtract(currentPos);
        // anti afk

        float yaw = EntityUtils.rotationToPitchYaw(towards.normalize()).y;
        PlayerStateManager.setPlayerYawSafe(mc.player, yaw);

        if (shouldKeepEmergencyClimb(state) || mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256) - 16) {
            return STATE_EMERGENCY;
        }
        if (state == STATE_EMERGENCY || mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256)) {
            return STATE_PULL_UP;
        }
        return state;
    }

    /**
     * Whether an emergency climb in progress goes on whatever the height is: once triggered it climbs to the max height,
     * where {@link #onStateEmergency} ends it. Given up when it can no longer climb: the firework pull-up is disabled, or
     * no firework is left and none is boosting.
     */
    protected final boolean shouldKeepEmergencyClimb(int state) {
        return state == STATE_EMERGENCY
                && getInfo().getBoolean(PITCH_40_FIREWORK_PULLUP, true)
                && (ElytraExtra.INSTANCE.canFireworkControlMotion() || ElytraExtra.INSTANCE.findRocket() != null);
    }

    public int onStateNone(StateMachine machine) {
        return STATE_GLIDE;
    }

    public abstract int onStatePullup(StateMachine machine);

    public abstract int onStateGlide(StateMachine machine);

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        heightMachine.setState(HEIGHT_TOO_LOW);
        startWork = false;
        counter = 0;
        counter2 = 0;
        last3Y = new double[] {-999, -999, -999, -999, -999, -999, -999, -999, -999, -999};
        last3YIndex = 0;
    }

    protected void checkNotStart() {
        if (!startWork) {
            if (mc.player.isFallFlying()) {
                if (getHeightState() == HEIGHT_TOO_HIGH
                        && PlayerStateManager.INSTANCE.lastKnownRealMovementSpeed.y < 0) {
                    startWork = true;
                    TravelManager.INSTANCE.logI18NSub(
                            "Pitch40",
                            "message.module.travelling-control.start-working",
                            String.valueOf(getInfo().getInt(MAX_HEIGHT, 400)));
                } else {
                    handlePullUp();
                    if (getHeightState() != HEIGHT_TOO_HIGH && ++counter % 60 == 0) {
                        TravelManager.INSTANCE.logI18NSub(
                                "Pitch40",
                                "message.module.travelling-control.pull-up-to-max-height",
                                String.valueOf(getInfo().getInt(MAX_HEIGHT, 400)));
                    }
                }
            } else {
                maintainFlight();
            }
        }
    }

    public int onStateEmergency(StateMachine machine) {
        handlePullUp();
        if (mc.player.getY() > getInfo().getInt(MAX_HEIGHT, 400) && !ElytraExtra.INSTANCE.canFireworkControlMotion()) {
            machine.markForEndState();
            return STATE_PULL_UP;
        }
        if (ElytraExtra.INSTANCE.canFireworkControlMotion()) {
            EntityUtils.setEntityPitchSafe(mc.player, -45);
        }
        machine.markForEndState();
        return STATE_EMERGENCY;
    }

    protected void handlePullUp() {
        if (!getInfo().getBoolean(PITCH_40_FIREWORK_PULLUP, true)) return;
        EntityUtils.setEntityPitchSafe(mc.player, -45);
        submitFireworkPullupMotion(
                getInfo().getOr(PITCH_40_FIREWORK_PULLUP_AL, ElytraExtra.Al.VANILLA), -45, mc.player.getYRot());
        // fire only when down wards, make full use of travel
        if (PlayerStateManager.INSTANCE.lastKnownRealMovementSpeed.y < 0) {
            // boosting: no floating, it would cancel the movement the rocket gives
            if (!ElytraExtra.INSTANCE.canFireworkControlMotion()) {
                // hold in place until the rocket boosts
                FloatingUtils.INSTANCE.setGrimFloatingTick(true);
                // launchFirework checks the waiting launch and the firework cooldown itself
                ElytraExtra.INSTANCE.launchFirework(mc.player.getXRot(), mc.player.getYRot());
            }
        }
    }

    @Override
    protected void handleFinishCheck() {
        checkFinish();
        if (mc.player != null) {
            last3Y[last3YIndex] = mc.player.getY();
            last3YIndex = (last3YIndex + 1) % last3Y.length;
        }
    }

    /** Logs out on arrival if the travel asks for it. */
    @Override
    public void onFinish() {
        super.onFinish();
        TravelInfo info = getInfo();
        if (info != null && info.isLog()) {
            TravelManager.INSTANCE.logI18NSub("Pitch40", "message.module.travelling-control.auto-log-when-arrive");
            MainTasks.scheduleDisconnect();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        startWork = false;
    }

    @Override
    public void onStop() {
        super.onStop();
        startWork = false;
    }
}
