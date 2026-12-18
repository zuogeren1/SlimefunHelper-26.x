package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;
import me.matl114.hacks.MovTasks;
import net.minecraft.world.phys.Vec3;

public class TravelMoveVoid extends AbstractMotionTravel {
    private int delay = 0;
    private int tickCNT;

    @Override
    public boolean onPreTick(Event<Void> event) {
        MovTasks.doingTp = false;
        TravelInfo ti = getInfo();
        mc.player.setOnGround(false);
        if (++delay < 2) {
            return false;
        }
        delay = 0;
        tickCNT += 1;

        double currentY = mc.player.getY();
        updateHeightState(currentY);

        double horizontalSpeed = ti.getDouble(SPEED, 9.9D);

        if (getHeightState() == HEIGHT_STABLE) {
            Vec3 towards = ti.getCurrentFlyingTarget().subtract(mc.player.position());
            Vec3 towardsHorizontal = new Vec3(towards.x, 0, towards.z).normalize();

            if (moveAndCheckFinish(towardsHorizontal.scale(horizontalSpeed).add(0, -0.05, 0))) {
                return true;
            }
            if (moveAndCheckFinish(towardsHorizontal.scale(horizontalSpeed).add(0, -0.05, 0))) {
                return true;
            }
            if (tickCNT % 3 == 0) {
                if (moveAndCheckFinish(
                        towardsHorizontal.scale(horizontalSpeed).add(0, -0.05, 0))) {
                    return true;
                }
            }
        } else {
            double targetY =
                    getHeightState() == HEIGHT_TOO_LOW ? ti.getInt(MAX_HEIGHT, 400) : ti.getInt(MIN_HEIGHT, 256);
            double deltaY;
            if ((tickCNT % 20) < 18) {
                double direction = Math.signum(targetY - currentY);
                deltaY = direction * ti.getDouble(SPEED, 9.9D);
            } else {
                deltaY = -0.3;
            }

            Vec3 delta = new Vec3(0, deltaY, 0);
            if (moveAndCheckFinish(delta)) {
                return true;
            }
        }

        MovTasks.doingTp = true;
        return false;
    }

    @Override
    public void onPause() {
        super.onPause();
        MovTasks.doingTp = false;
    }

    @Override
    public void onStop() {
        MovTasks.doingTp = false;
    }
}
