package me.matl114.hacks.utils.move.elytra;

import lombok.Getter;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.utils.transaction.TransactionDelayManager;
import me.matl114.versioned.api.VDataFlag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.world.entity.EntityEvent;

/** 延后服务端的停飞同步（fall-flying 变为 false 的 metadata），由 {@link ElytraExtra} 持有。只在滑翔时进入延后，触发图腾、断线或重生时强制放行。 */
public class ElytraDelayResetManager extends TransactionDelayManager<ElytraDelayResetManager> {
    private final ElytraExtra extra;

    /** 延后期间是否扣下了烟花移除包，任意线程可读。 */
    @Getter
    private volatile boolean fireworkRemovalHeld;

    public ElytraDelayResetManager(ElytraExtra extra) {
        this.extra = extra;
    }

    // only a true -> false transition is a glide reset
    @Override
    protected boolean canEnterDelay() {
        return mc.player.isFallFlying();
    }

    // 10ms isn't a big deal
    @Override
    protected long getPeekDelayNs() {
        return 10_000_000L;
    }

    // Grim 一定会在玩家自己的停飞 metadata 前发 ping
    @Override
    protected boolean shouldAddPingPacket() {
        return true;
    }

    @Override
    protected boolean isKeyPacket(Packet<?> packet) {
        int playerId = getLocalPlayerId();
        if (playerId == 0) return false;
        return Boolean.FALSE.equals(readGlideFlag(packet, playerId));
    }

    // 26.2 起 Entity#getId() 在 handleLogin 尚未调用 setId 时会抛 IllegalStateException；
    // Netty 收包线程可能正好落在 mc.player 已赋值但 id 仍为 0 的窗口内。
    private static int getLocalPlayerId() {
        var player = mc.player;
        if (player == null) return 0;
        try {
            return player.getId();
        } catch (IllegalStateException ignored) {
            return 0;
        }
    }

    @Override
    protected boolean shouldForceDelay(PacketStorage.Recv storage) {
        return super.shouldForceDelay(storage)
                || isTotemPop(storage)
                || PacketManager.isDisconnectOrRespawn(storage.packetType());
    }

    private static boolean isTotemPop(PacketStorage.Recv storage) {
        return storage instanceof PacketStorageRecvImpl impl
                && impl.packet() instanceof ClientboundEntityEventPacket status
                && status.getEventId() == EntityEvent.PROTECTED_FROM_DEATH
                && status.getEntity(mc.level) == mc.player;
    }

    @Override
    protected void onHoldPacket(PacketStorage.Recv storage, Packet<?> packet) {
        if (storage.getStatus() == PacketQueueStatus.FLUSH && extra.containsFireworkRemoval(packet)) {
            fireworkRemovalHeld = true;
        }
    }

    @Override
    protected void onDelayEnd() {
        fireworkRemovalHeld = false;
    }

    // 包里玩家最终的滑翔标志，没有时为 null
    private static Boolean readGlideFlag(Packet<?> packet, int playerId) {
        Boolean flag = null;
        if (packet instanceof ClientboundSetEntityDataPacket update && update.id() == playerId) {
            for (var entry : update.packedItems()) {
                if (entry.id() == VDataFlag.ID_FLAGS && entry.value() instanceof Byte flags) {
                    flag = (flags & (1 << VDataFlag.FALL_FLYING_FLAG_INDEX)) != 0;
                }
            }
        } else if (packet instanceof ClientboundBundlePacket bundle) {
            for (var child : bundle.subPackets()) {
                Boolean childFlag = readGlideFlag(child, playerId);
                if (childFlag != null) flag = childFlag;
            }
        }
        return flag;
    }
}
