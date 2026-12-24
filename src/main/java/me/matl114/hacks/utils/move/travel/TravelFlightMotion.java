package me.matl114.hacks.utils.move.travel;

import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.events.impl.EventContainer;
import me.matl114.hacks.api.EventSubscriberImpl;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.move.FlightVelocity;
import net.minecraft.world.phys.Vec3;

/** Steers the motion flight velocity (Flight, BoatFly) towards the travel target, keeping the height band. */
public class TravelFlightMotion extends AbstractTravelTask {
    private final EventSubscriberImpl events = new EventSubscriberImpl();

    @Override
    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {
        events.registerListener(listener, handler, p);
    }

    @Override
    public void registerAll() {
        registerListener(Listener.getCustomListener().getChannel(FlightVelocity.class), this::onFlightVelocity);
    }

    @Override
    public void unregisterAll() {
        events.unregisterAll();
        super.unregisterAll();
    }

    @Override
    public boolean onPreTick(Event<Void> event) {
        updateHeightState(mc.player.getY());
        return getHeightState() == HEIGHT_STABLE && checkFinish();
    }

    private void onFlightVelocity(Event<EventContainer<FlightVelocity>> event) {
        TravelInfo ti = getInfo();
        if (ti == null || isPause() || mc.player == null) {
            return;
        }

        FlightVelocity flightVelocity = event.context().getValue();
        if (flightVelocity.mode() != FlightVelocity.Mode.MOTION_FLIGHT) {
            return;
        }

        Vec3 target = ti.getCurrentFlyingTarget();
        Vec3 origin = mc.player.isPassenger() ? mc.player.getRootVehicle().position() : mc.player.position();
        Vec3 towards = target.subtract(origin);
        Vec3 horizontalTowards = new Vec3(towards.x, 0, towards.z);
        float yaw = horizontalTowards.lengthSqr() > 1E-6
                ? EntityUtils.rotationToYaw(horizontalTowards)
                : mc.player.getYRot();
        float pitch =
                switch (getHeightState()) {
                    case HEIGHT_TOO_LOW -> -45;
                    case HEIGHT_TOO_HIGH -> 10;
                    default -> 0;
                };
        Vec3 direction = EntityUtils.pitchYawToRotation(pitch, yaw);
        double maxVelocity = flightVelocity.maxVelocity();
        if (maxVelocity > 0 && Double.isFinite(maxVelocity)) {
            flightVelocity.velocity(direction.normalize().scale(maxVelocity));
        }
    }
}
