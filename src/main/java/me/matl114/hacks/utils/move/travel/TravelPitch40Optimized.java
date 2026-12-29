package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.utils.algorithms.StateMachine;
import net.minecraft.world.phys.Vec3;

public class TravelPitch40Optimized extends AbstractPitch40Travel {
    // Fastest-horizontal-speed waveform from elytra-strategy-lab.
    // Values are already converted to Minecraft pitch convention.
    private static final float[] DESCEND_PITCH = {
        90f, 90f, 90f, 90f, 90f, 60.58f, 35.51f, 35.51f, 34.63f, 32.91f, 32.68f, 34.1f,
        34.15f, 33.95f, 35.32f, 32.8f, 34.16f, 34.37f, 34.44f, 33.33f, 33.1f, 33.36f, 33.45f, 34.25f,
        34.02f, 33.52f, 34.7f, 33.45f, 35.28f, 33.51f, 34.43f, 33.6f, 34.43f, 35.32f, 34.9f, 34.85f,
        34.49f, 33.82f, 34.1f, 34.67f, 34.62f, 34.56f, 34.11f, 35.66f, 34.99f, 34.59f, 36.51f, 33.2f,
        34.74f, 35.47f, 36.95f, 34.43f, 34.52f, 34.77f, 35.46f, 35.1f, 35.05f, 35.03f, 35.65f, 34.93f,
        35.3f, 35.5f, 36f, 36.78f, 36.43f, 35.34f, 35.52f, 35.46f, 34.98f, 36.05f, 35.62f, 37.01f,
        36f, 35.43f, 36.01f, 35.68f, 36.29f, 36.33f, 37.04f, 36.04f, 37.39f, 36.89f, 35.47f, 36.55f,
        36.18f, 36.89f, 36.99f, 36.85f, 36.32f, 35.7f, 36.72f, 38.21f, 36.74f, 37.49f, 37.22f, 37.56f,
        36.8f, 37.57f, 36.92f, 37.7f, 38.11f, 37.15f, 37.42f, 37.46f, 38.23f, 36.45f, 38.22f, 37.67f,
        37.92f, 38.04f, 38.4f, 38.06f, 38.03f, 38.15f, 37.95f, 38.59f, 38.92f, 37.45f, 38.56f, 38.85f,
        38.52f, 38.49f, 38.68f, 38.81f, 39.07f, 39.09f, 38.93f, 38.69f, 39.22f, 39.19f, 39.41f, 39.23f,
        38.45f, 40.08f, 39.56f, 39.73f, 38.62f, 39.65f, 39.87f, 39.9f, 40.2f, 39.88f, 39.42f, 39.84f,
        40f, 40.21f, 40.45f, 40.98f, 40.16f, 40.33f, 40.53f, 40.58f, 39.87f, 40.78f, 40.16f, 41.1f,
        40.49f, 41.57f, 41.03f, 41.22f, 41.33f, 41.32f, 40.56f, 41.54f, 41.57f, 41.28f, 41.72f, 41.42f,
        41.98f, 41.25f, 42.18f, 42.2f, 42.27f, 41.48f, 42.35f, 41.53f, 41.68f, 42.5f, 42.68f, 42.49f,
        42.55f, 42.47f, 42.61f, 42.81f, 42.77f, 42.75f, 42.84f, 42.89f, 43.06f, 43.18f, 43.04f, 43.17f,
        43.28f, 43.42f, 43.38f, 43.78f, 43.55f, 43.76f, 43.79f, 43.72f, 43.72f, 44.06f, 44.01f, 44.21f,
        44.02f, 44.54f, 44.42f, 44.51f, 44.57f, 44.54f, 44.72f, 44.82f, 44.82f, 44.84f, 44.94f, 44.89f,
        44.83f, 44.75f, 44.63f, 44.47f, 44.21f, 43.28f, 54.28f, 49.12f, 36.59f, 90f, 0.01f, 41.59f,
        49.55f, 48.29f, 47.38f, 46.89f, 46.49f, 46.23f, 46.11f, 46.01f, 46.09f, 46.16f, 46.29f, 46.76f,
        46.89f, 47.31f, 47.72f, 48.62f, 49.51f, 50.63f, 52.01f, 0.01f, 90f, 45.96f, 42.27f, 39.4f,
        33.53f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
        0f, 0f
    };

    private static final float[] ASCEND_PITCH = {
        -20.21f, -42.72f, -89.95f, -89.74f, -88.58f, -86.5f, -83.26f, -78.78f, -73.57f, -68.2f, -64.59f, -61.57f,
        -58.96f, -56.66f, -54.51f, -52.47f, -50.73f, -49f, -47.36f, -45.91f, -44.42f, -43.2f, -41.95f, -40.75f, -39.65f,
        -38.54f, -37.52f, -36.52f, -35.55f, -34.64f, -33.7f, -32.9f, -32.09f, -31.27f, -30.5f, -29.8f, -29.06f, -28.35f,
        -27.65f, -27.01f, -26.36f, -25.66f, -25.09f, -24.47f, -23.9f, -23.32f, -22.71f, -22.16f, -21.59f, -21.04f,
        -20.51f, -19.95f, -19.48f, -18.81f, -18.38f, -17.84f, -17.34f, -16.74f, -16.11f, -15.67f, -15.13f, -14.52f,
        -13.95f, -13.34f, -12.7f, -12f, -11.36f, -10.64f, -9.73f, -9.02f, -8.11f, -7.03f, -5.97f, -4.76f, -3.41f,
        -1.81f, -0.25f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 90f, 90f, 90f, 90f, 90f
    };

    private static final int STATE_DESCEND = STATE_GLIDE;
    private static final int STATE_ASCEND = STATE_PULL_UP;
    private int descendTick;
    private int ascendTick;

    public TravelPitch40Optimized() {
        super();
        machine.registerListener(STATE_DESCEND, isOn -> {
            if (isOn) descendTick = 0;
        });
        machine.registerListener(STATE_ASCEND, isOn -> {
            if (isOn) ascendTick = 0;
        });
    }

    @Override
    protected boolean shouldCheckLowHeightExit() {
        return false;
    }

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        descendTick = 0;
        ascendTick = 0;
    }

    @Override
    public int onStateGlide(StateMachine machine) {
        EntityUtils.setEntityPitchSafe(mc.player, DESCEND_PITCH[descendTick]);
        descendTick++;
        machine.markForEndState();
        return descendTick >= DESCEND_PITCH.length ? STATE_ASCEND : STATE_DESCEND;
    }

    @Override
    public int onStatePullup(StateMachine machine) {
        EntityUtils.setEntityPitchSafe(mc.player, ASCEND_PITCH[ascendTick]);
        ascendTick++;
        machine.markForEndState();
        return ascendTick >= ASCEND_PITCH.length ? STATE_DESCEND : STATE_ASCEND;
    }

    /** Descends right after the climb: the ascend waveform needs the speed of a full descend, which a climb lacks. */
    @Override
    public int onStateEmergency(StateMachine machine) {
        int next = super.onStateEmergency(machine);
        return next == STATE_ASCEND ? STATE_DESCEND : next;
    }

    @Override
    public int onStateUpdate(StateMachine machine, int state) {
        counter2++;
        Vec3 towards = getInfo().getCurrentFlyingTarget().subtract(mc.player.position());
        PlayerStateManager.setPlayerYawSafe(mc.player, EntityUtils.rotationToPitchYaw(towards.normalize()).y);

        if (shouldKeepEmergencyClimb(state) || mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256) - 64) {
            return STATE_EMERGENCY;
        }
        if (state == STATE_EMERGENCY || mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256) - 16) {
            return STATE_ASCEND;
        }
        return state;
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (getInfo() == null || getInfo().shouldNotRun()) return;
        updateHeightState(movementManagerEvent.context.playerStatus.entity.getY());
        checkNotStart();
        if (!startWork) {
            machine.setState(STATE_NONE);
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
