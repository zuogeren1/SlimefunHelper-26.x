package me.matl114.hacks.utils.move.elytra;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import me.matl114.accessors.hacks.EntityInternalAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.managers.Tasks;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.client.Minecraft;

public class QueueResetHandler implements ElytraHandler {
    private static final Minecraft mc = Minecraft.getInstance();
    private final ElytraExtra extra;
    // expire ticks of the requests; accessed on the main thread and on the network event loop
    private final Queue<Integer> nextPacketResetFallFlying = new ConcurrentLinkedQueue<>();

    public QueueResetHandler(ElytraExtra extra) {
        this.extra = extra;
        extra.queueResetHandler = this;
    }

    @Override
    public int priority() {
        return Integer.MIN_VALUE / 2;
    }

    public boolean requestManualResetFallFlying(int effectiveTicks) {
        nextPacketResetFallFlying.add(Tasks.getTick() + effectiveTicks);
        return true;
    }

    public void clear() {
        nextPacketResetFallFlying.clear();
    }

    public boolean hasResetFallFlyingQueue() {
        int tick = Tasks.getTick();
        nextPacketResetFallFlying.removeIf(expireTick -> expireTick <= tick);
        return !nextPacketResetFallFlying.isEmpty();
    }

    @Override
    public boolean hasPendingFallFlyingReset() {
        return hasResetFallFlyingQueue();
    }

    @Override
    public boolean shouldDelayOnFallFlyingReset() {
        return extra.fallFlyingResetDelayArmorSwap.get() && hasResetFallFlyingQueue();
    }

    @Override
    public void onDataUpdate(Event<MetadataUpdate> event, Event<Boolean> val) {
        if (hasResetFallFlyingQueue()) {
            val.cancel();
        }
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        if (event.isCancelled()) return;
        if (handlePendingFallFlyingReset()) {
            event.cancel();
        }
    }

    private boolean handlePendingFallFlyingReset() {
        Integer resetTick;
        while ((resetTick = nextPacketResetFallFlying.poll()) != null) {
            if (resetTick > Tasks.getTick()) {
                if (ElytraExtra.canContinueGliding()) {
                    if (ElytraExtra.hasGlidingEquipments()) {
                        if (extra.tryStartFallFlying(false, -1, extra::flushRockets)) {
                            return true;
                        }
                    } else {
                        int slot = ElytraExtra.findElytra();
                        if (slot != -1 && extra.tryStartFallFlying(false, slot, extra::flushRockets)) {
                            return true;
                        }
                    }
                } else {
                    nextPacketResetFallFlying.clear();
                }
                EntityInternalAccess.of(mc.player).setDataFlag(VDataFlag.FALL_FLYING_FLAG_INDEX, false);
                extra.clearRockets();
                return true;
            }
        }
        return false;
    }
}