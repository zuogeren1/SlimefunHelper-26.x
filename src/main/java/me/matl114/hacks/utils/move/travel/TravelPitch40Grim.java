package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.AntiChunkLag;
import me.matl114.hacks.modules.move.ElytraGrimAccelerate;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

public class TravelPitch40Grim extends AbstractPitch40Travel {
    public static final String PITCH_40_GRIM_PITCH_POSITIVE = "pitch-40-grim-pitch-positive";
    public static final String PITCH_40_GRIM_PITCH_NEGATIVE = "pitch-40-grim-pitch-negative";
    public static final String PITCH_40_NEGATIVE_DELTA_GRIM = "pitch-40-negative-delta-grim";
    public static final String LIMIT_SPEED_FOR_DANGEROUS_SPEED = "limit-speed-for-dangerous-speed";

    public TravelPitch40Grim() {
        super();
    }

    private boolean useGrimPacketFly = false;
    private boolean currentDangerousVelocity = false;

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        useGrimPacketFly = false;
    }

    @Override
    public int onStateUpdate(StateMachine machine, int state) {
        Vec3 velocity = PlayerStateManager.INSTANCE.lastKnownChangePosMovementSpeed;

        currentDangerousVelocity = ElytraGrimAccelerate.INSTANCE.fixOldVersionVelocityShit.get()
                && (Math.abs(velocity.x) >= 3.8 || Math.abs(velocity.y) >= 3.8 || Math.abs(velocity.z) >= 3.8);
        return super.onStateUpdate(machine, state);
    }

    @Override
    public int onStateGlide(StateMachine machine) {
        counter2 = 0;
        EntityUtils.setEntityPitchSafe(mc.player, getInfo().getInt(PITCH_40_GRIM_PITCH_POSITIVE, 15));
        if (getInfo().getBoolean(LIMIT_SPEED_FOR_DANGEROUS_SPEED, false) && currentDangerousVelocity) {
            useGrimPacketFly = false;
        } else {
            if (mc.player.getY() > getInfo().getInt(MIN_HEIGHT, 256) || currentDangerousVelocity) {
                useGrimPacketFly = true;
            } else {
                useGrimPacketFly = false;
            }
        }
        machine.markForEndState();
        return STATE_GLIDE;
    }

    @Override
    public int onStatePullup(StateMachine machine) {
        if (useGrimPacketFly) {
            if (!currentDangerousVelocity) {
                useGrimPacketFly = false;
            }
        }
        double y = mc.player.getY();
        OptionalPrimitive<Double> heightLimit = getInfo().getOr(PITCH_40_HEIGHT_LIMIT, OptionalPrimitive.class, null);
        if (heightLimit != null && heightLimit.test(s -> y > s)) {
            return STATE_GLIDE;
        }
        double last3YY = this.last3Y[last3YIndex];
        boolean goingDown = (y < last3YY);
        if (!useGrimPacketFly
                && goingDown
                && counter2 > 10
                && mc.player.getY() > getInfo().getInt(MIN_HEIGHT, 256)) {
            return STATE_GLIDE;
        }
        EntityUtils.setEntityPitchSafe(
                mc.player,
                Math.min(
                        -getInfo().getInt(PITCH_40_GRIM_PITCH_NEGATIVE, 60)
                                + counter2 * (float) getInfo().getDouble(PITCH_40_NEGATIVE_DELTA_GRIM, 0.0),
                        getInfo().getInt(PITCH_40_GRIM_PITCH_POSITIVE, 15)));
        machine.markForEndState();
        return STATE_PULL_UP;
    }

    @Override
    public int onStateEmergency(StateMachine machine) {
        useGrimPacketFly = false;
        return super.onStateEmergency(machine);
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (getInfo() == null || getInfo().shouldNotRun()) return;
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        updateHeightState(player.getY());
        checkNotStart();
        if (startWork) {
            if (mc.player.isFallFlying()) {
                movementManagerEvent.context.pushImportantRotation(true, true);
                machine.step();
                if (AntiChunkLag.INSTANCE.currentMayFaceLagChunk && !currentDangerousVelocity) {
                    useGrimPacketFly = false;
                }
            } else {
                useGrimPacketFly = false;
                maintainFlight();
            }
        } else {
            machine.setState(STATE_NONE);
        }
        if (useGrimPacketFly) {
            ElytraGrimAccelerate.INSTANCE.setTryWorkingTick();
        }
    }
}
