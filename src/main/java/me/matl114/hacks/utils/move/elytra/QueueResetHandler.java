package me.matl114.hacks.utils.move.elytra;

import java.util.ArrayDeque;
import java.util.Deque;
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
    private final Deque<Integer> nextPacketResetFallFlying = new ArrayDeque<>();

    public QueueResetHandler(ElytraExtra extra) {
        this.extra = extra;
        extra.queueResetHandler = this;
    }

    @Override
    public int priority() {
        return 100;
    }

    public boolean requestManualResetFallFlying(int effectiveTicks) {
        nextPacketResetFallFlying.add(Tasks.getTick() + effectiveTicks);
        return true;
    }

    public void clear() {
        nextPacketResetFallFlying.clear();
    }

    public boolean hasResetFallFlyingQueue() {
        while (!nextPacketResetFallFlying.isEmpty() && nextPacketResetFallFlying.peekFirst() <= Tasks.getTick()) {
            nextPacketResetFallFlying.pollFirst();
        }
        return !nextPacketResetFallFlying.isEmpty()
                && nextPacketResetFallFlying.stream().anyMatch(s -> s > Tasks.getTick());
    }

    @Override
    public boolean hasPendingFallFlyingReset() {
        return hasResetFallFlyingQueue();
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
        while (!nextPacketResetFallFlying.isEmpty()) {
            var resetTick = nextPacketResetFallFlying.poll();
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