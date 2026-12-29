package me.matl114.hacks.utils.move;

import lombok.Getter;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.utils.transaction.TransactionDelayManager;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.GamePacketTypes;

/**
 * 滑翔时延后最后一个烟花的移除，由 {@link ElytraExtra} 持有。只负责识别包和流程，要不要延后、延后多久由注册的 handler 决定。烟花移除
 * 前不一定有 ping，所以不补 ping，也不停留。
 */
public class FireworkDelayManager extends TransactionDelayManager<FireworkDelayManager> {
    private final ElytraExtra extra;

    /** 上一次延后的烟花移除包的接收时间（ns），没有时为 null，结束后仍保留。只在 event loop 上写，任意线程可读。 */
    @Getter
    private volatile Long delayStartNanos = null;

    public FireworkDelayManager(ElytraExtra extra) {
        this.extra = extra;
    }

    @Override
    protected boolean canEnterDelay() {
        return mc.player.isFallFlying();
    }

    @Override
    protected boolean ignoreCancelled() {
        return true;
    }

    @Override
    protected boolean isKeyPacket(Packet<?> packet) {
        return extra.isLastFireworkRemoval(packet);
    }

    @Override
    protected boolean shouldForceDelay(PacketStorage.Recv storage) {
        return super.shouldForceDelay(storage)
                || storage.packetType() == GamePacketTypes.CLIENTBOUND_PLAYER_POSITION
                || PacketManager.isDisconnectOrRespawn(storage.packetType());
    }

    @Override
    protected void onDelayStart(PacketStorage.Recv removal) {
        delayStartNanos = removal.timestampNanos();
    }

    @Override
    protected void resetBody() {
        super.resetBody();
        delayStartNanos = null;
    }
}
