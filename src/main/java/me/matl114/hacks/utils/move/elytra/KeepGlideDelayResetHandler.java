package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.transaction.DelayHandler;
import me.matl114.managers.Tasks;

/** 甲飞、主动请求的切甲等会保持滑翔的功能（{@link ElytraHandler#shouldDelayOnFallFlyingReset()}）：从上次起飞开始限时延后。 */
public class KeepGlideDelayResetHandler implements DelayHandler<ElytraDelayResetManager> {
    private final ElytraExtra extra;

    public KeepGlideDelayResetHandler(ElytraExtra extra) {
        this.extra = extra;
    }

    @Override
    public boolean isEnabled(ElytraDelayResetManager manager) {
        return extra.fallFlyingResetDelayEnable.get() && extra.shouldDelayOnFallFlyingReset();
    }

    @Override
    public boolean shouldStartDelay(ElytraDelayResetManager manager, PacketStorage.Recv reset) {
        return isEnabled(manager) && isWithinMaxDelay();
    }

    @Override
    public boolean canStopDelay(ElytraDelayResetManager manager) {
        return !isEnabled(manager) || !isWithinMaxDelay();
    }

    private boolean isWithinMaxDelay() {
        return Tasks.getTick() - PlayerStateManager.INSTANCE.lastStartGlidingTick
                < extra.fallFlyingResetMaxDelayTicks.get();
    }
}
