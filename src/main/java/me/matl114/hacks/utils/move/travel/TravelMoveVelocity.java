package me.matl114.hacks.utils.move.travel;

import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.hacks.api.EventSubscriberImpl;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.ElytraFlight;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.move.ElytraMotion;
import me.matl114.hacks.utils.move.ElytraOptimizeUtils;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public class TravelMoveVelocity extends AbstractMotionTravel {
    private final EventSubscriberImpl events = new EventSubscriberImpl();
    private Vec3 elytraRotation = null;
    private boolean pullingUp;
    private int tickCNT = 0;

    @Override
    public void onStart(TravelInfo state) {
        super.onStart(state);
        elytraRotation = null;
        pullingUp = false;
        tickCNT = 0;
    }

    @Override
    public void onPause() {
        super.onPause();
        elytraRotation = null;
    }

    /** Starts over, like a new start of the same travel. */
    @Override
    public void onResume() {
        super.onResume();
        onStart(getInfo());
    }

    @Override
    public void onStop() {
        elytraRotation = null;
    }

    @Override
    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {
        events.registerListener(listener, handler, p);
    }

    @Override
    public void registerAll() {
        registerListener(ElytraFlight.getFlightMotion(), this::onElytraMotion);
    }

    @Override
    public void unregisterAll() {
        events.unregisterAll();
        super.unregisterAll();
    }

    @Override
    public boolean onPreTick(Event<Void> event) {
        TravelInfo ti = getInfo();
        mc.player.setOnGround(false);
        tickCNT += 1;

        double currentY = mc.player.getY();
        // 状态更新逻辑（与 MOV_VOID 相同）
        updateHeightState(currentY);

        if (getHeightState() == HEIGHT_STABLE && checkFinish()) {
            return true;
        }

        Vec3 towards = ti.getCurrentFlyingTarget().subtract(mc.player.position());
        Vec3 horizontalTowards = new Vec3(towards.x, 0, towards.z);
        float yaw = horizontalTowards.lengthSqr() > 1E-6
                ? EntityUtils.rotationToYaw(horizontalTowards)
                : mc.player.getYRot();
        pullingUp = getHeightState() == HEIGHT_TOO_LOW;
        float pitch = pullingUp ? -45 : getHeightState() == HEIGHT_TOO_HIGH ? 10 : 0;
        elytraRotation = EntityUtils.pitchYawToRotation(pitch, yaw);

        return false;
    }

    private void onElytraMotion(Event<ElytraMotion> event) {
        if (isPause() || elytraRotation == null) {
            return;
        }
        ElytraMotion motion = event.context();
        if (motion.algorithm().isIn(ElytraExtra.Al.VANILLA, ElytraExtra.Al.MOTION)) return;
        Vec2 rotation = EntityUtils.rotationToPitchYaw(elytraRotation);
        if (pullingUp) {
            rotation = ElytraOptimizeUtils.calculateBestPullupSpeed(rotation.x, rotation.y, motion.algorithm());
        } else if (rotation.x > 0) {
            rotation = ElytraOptimizeUtils.calculateBestDownForwardSpeed(
                    rotation.x, rotation.y, motion.algorithm(), false, true);
        }
        motion.rotation(rotation);
    }
}
