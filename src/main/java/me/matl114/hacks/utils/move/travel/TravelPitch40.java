package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.client.player.LocalPlayer;

public class TravelPitch40 extends AbstractPitch40Travel {
    public static final String PITCH_40_PITCH_POSITIVE = "pitch-40-pitch-positive";
    public static final String PITCH_40_PITCH_NEGATIVE = "pitch-40-pitch-negative";
    public static final String PITCH_40_NEGATIVE_DELTA = "pitch-40-negative-delta";

    public TravelPitch40() {
        super();
    }

    @Override
    public int onStateGlide(StateMachine machine) {
        counter2 = 0;
        EntityUtils.setEntityPitchSafe(mc.player, getInfo().getInt(PITCH_40_PITCH_POSITIVE, 15));
        machine.markForEndState();
        return STATE_GLIDE;
    }

    @Override
    public int onStatePullup(StateMachine machine) {
        double y = mc.player.getY();
        OptionalPrimitive<Double> heightLimit = getInfo().getOr(PITCH_40_HEIGHT_LIMIT, OptionalPrimitive.class, null);
        if (heightLimit != null && heightLimit.test(s -> y > s)) {
            return STATE_GLIDE;
        }
        double last3YY = this.last3Y[last3YIndex];
        boolean goingDown = (y < last3YY);
        if (goingDown && counter2 > 10 && mc.player.getY() > getInfo().getInt(MIN_HEIGHT, 256)) {
            return STATE_GLIDE;
        }
        EntityUtils.setEntityPitchSafe(
                mc.player,
                Math.min(
                        -getInfo().getInt(PITCH_40_PITCH_NEGATIVE, 60)
                                + counter2 * (float) getInfo().getDouble(PITCH_40_NEGATIVE_DELTA, 0.0),
                        getInfo().getInt(PITCH_40_PITCH_POSITIVE, 15)));
        machine.markForEndState();
        return STATE_PULL_UP;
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
            } else {
                maintainFlight();
            }
        } else {
            machine.setState(STATE_NONE);
        }
    }
}
