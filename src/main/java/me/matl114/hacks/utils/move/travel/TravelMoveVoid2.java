package me.matl114.hacks.utils.move.travel;

import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.EventSubscriberImpl;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.phys.Vec3;

public class TravelMoveVoid2 extends AbstractMotionTravel {
    public static final String VOID_2_DUP_PACKET = "void-2-dup-packet";

    private final EventSubscriberImpl events = new EventSubscriberImpl();
    private boolean catchResyncPackets = false;
    private int tickCNT = 0;

    @Override
    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {
        events.registerListener(listener, handler, p);
    }

    @Override
    public void registerAll() {
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundPlayerPositionPacket.class), this::onPositionLook);
    }

    @Override
    public void unregisterAll() {
        events.unregisterAll();
        super.unregisterAll();
    }

    private void onPositionLook(Event<ClientboundPlayerPositionPacket> event) {
        if (isPause()) return;
        catchResyncPackets = true;
    }

    private int delay = 0;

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

        double horizontalSpeed = ti.getDouble(SPEED, 9.9D) - 0.05;

        if (getHeightState() == HEIGHT_STABLE) {
            if (checkFinish()) {
                return true;
            }
            Vec3 towards = ti.getCurrentFlyingTarget().subtract(mc.player.position());
            towards = new Vec3(towards.x, 0, towards.z);
            double len = towards.horizontalDistanceSqr();
            Vec3 towardsHorizontal = towards.normalize();
            Vec3 delta = towardsHorizontal
                    .scale(horizontalSpeed)
                    .add(0, -0.05, 0)
                    .scale(ti.getInt(VOID_2_DUP_PACKET, 4));
            if (delta.horizontalDistanceSqr() > len) {
                delta = towards;
            }
            Vec3 targetPos = mc.player.position().add(delta);
            if (catchResyncPackets) {
                catchResyncPackets = false;
            } else {
                MovTasks.executeTp(targetPos, 200, false, false);
                MovTasks.setupAutoResync(targetPos);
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
