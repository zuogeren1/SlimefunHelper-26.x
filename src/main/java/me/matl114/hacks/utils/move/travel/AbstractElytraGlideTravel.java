package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.MainTasks;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.FireworkExtra;
import me.matl114.hacks.modules.move.MovExtra;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.modules.move.TravelManager;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.hacks.utils.move.ElytraMotion;

public abstract class AbstractElytraGlideTravel extends AbstractTravelTask {
    public static final String LOW_HEIGHT_EXIT = "low-height-exit";

    protected static void submitFireworkPullupMotion(ElytraExtra.Al algorithm, float pitch, float yaw) {
        if (!ElytraExtra.INSTANCE.canFireworkControlMotion()) return;
        double speed = FireworkExtra.INSTANCE.rocketBoostSpeed.get();
        ElytraExtra.INSTANCE.submitFireworkMotion(new ElytraMotion(algorithm, pitch, yaw, speed, speed));
    }

    private int dangerousNoFallFlyingTick;

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        dangerousNoFallFlyingTick = 0;
    }

    /** Starts the flight over, like a new start of the same travel, as the player may have landed meanwhile. */
    @Override
    public void onResume() {
        super.onResume();
        onStart(getInfo());
    }

    protected void maintainFlight() {
        if (mc.player.isFallFlying()) {
            dangerousNoFallFlyingTick = 0;
        } else {
            // Cannot start gliding in a fluid: swim up and keep requesting takeoff until airborne.
            if (mc.player.isInWater() || mc.player.isInLava()) {
                PlayerInputManager.INSTANCE.addJumpModifier(0, true, 1);
            }
            ElytraExtra.INSTANCE.autoTakeoff();
            handleReFly();
        }
    }

    protected void handleReFly() {
        if (dangerousNoFallFlyingTick > 20) {
            dangerousNoFallFlyingTick = 0;
        }
        if (dangerousNoFallFlyingTick == 0) {
            MovExtra.INSTANCE.sendPacketsForInventoryAction();
            ElytraExtra.INSTANCE.checkStartFallFlying(true);
            dangerousNoFallFlyingTick = 1;
        }
    }

    protected boolean handleLowHeightExit() {
        if (getInfo().getBoolean(LOW_HEIGHT_EXIT, true)
                && shouldCheckLowHeightExit()
                && !isLanding()
                && mc.player.getY() < getInfo().getInt(MIN_HEIGHT, 256) - 32) {
            TravelManager.INSTANCE.logI18NSub("Pitch40", "message.module.travelling-control.out-of-control");
            MainTasks.scheduleDisconnect();
            TravelManager.INSTANCE.stop(getInfo());
            return false;
        }
        if (!mc.player.isFallFlying()) {
            if (dangerousNoFallFlyingTick > 0) {
                dangerousNoFallFlyingTick++;
            }
        } else {
            dangerousNoFallFlyingTick = 0;
        }
        return true;
    }

    protected boolean isLanding() {
        return false;
    }

    protected boolean shouldCheckLowHeightExit() {
        return false;
    }

    @Override
    public int priority() {
        return PRIORITY_LOW;
    }

    @Override
    public boolean onPreTick(Event<Void> event) {
        TravelInfo info = TravelManager.INSTANCE.getCurrentInfo();
        return mc.player != null && info == null;
    }

    /** Runs the replenish action when the elytras run low. */
    @Override
    public void onPostTick(Event<Void> event) {
        checkReplenish(false);
    }

    /** Runs the replenish action when the elytras, or the fireworks if {@code checkFireworks}, run low. */
    protected final void checkReplenish(boolean checkFireworks) {
        TravelInfo info = getInfo();
        if (info != null && TravelManager.INSTANCE.needsReplenish(info, checkFireworks)) {
            TravelManager.INSTANCE.onReplenishTriggered(info);
        }
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        if (getInfo() == null || getInfo().shouldNotRun()) return;
        if (!handleLowHeightExit()) return;
        handleFinishCheck();
    }

    protected abstract void handleFinishCheck();
}
