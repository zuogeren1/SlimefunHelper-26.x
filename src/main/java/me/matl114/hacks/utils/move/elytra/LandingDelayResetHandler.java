package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.modules.move.ElytraJump;
import me.matl114.hacks.utils.transaction.DelayHandler;
import me.matl114.managers.Tasks;

/** 鞘翅跳跃的延迟落地重飞：在地面或预计下一刻着地时延后停飞同步，到离地后再处理。 */
public class LandingDelayResetHandler implements DelayHandler<ElytraDelayResetManager> {
    private final ElytraJump jump;
    // 这次延后里第一次不允许放行的 tick，没有时为 null：其他 handler 先延后的时间不计入
    private Integer holdStartTick;

    public LandingDelayResetHandler(ElytraJump jump) {
        this.jump = jump;
    }

    @Override
    public boolean isEnabled(ElytraDelayResetManager manager) {
        return jump.shouldDelayGlideReset();
    }

    // 不再延后上一次放行前就已收到的包，否则达到最大刻数放行的包会立刻又被扣下
    @Override
    public boolean shouldStartDelay(ElytraDelayResetManager manager, PacketStorage.Recv reset) {
        return isEnabled(manager) && reset.timestampNanos() - manager.getReleaseNanos() > 0;
    }

    @Override
    public boolean canStopDelay(ElytraDelayResetManager manager) {
        if (!jump.shouldDelayGlideReset()) return true;
        int tick = Tasks.getTick();
        if (holdStartTick == null) holdStartTick = tick;
        return tick - holdStartTick >= jump.glideResetMaxDelayTicks.get().getValue();
    }

    @Override
    public void onStartDelay(ElytraDelayResetManager manager) {
        holdStartTick = null;
    }
}
