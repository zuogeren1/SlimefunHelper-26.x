package me.matl114.events.packets;

import javax.annotation.Nullable;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;

public interface PacketStorage {
    /**
     * 创建时的单调时间（纳秒），来自 {@link System#nanoTime()}：要用相减的方式比较，不能和
     * {@link System#currentTimeMillis()} 混用。入站包按到达顺序严格递增。
     */
    long timestampNanos();

    /** {@link #timestampNanos()} 换算成的毫秒，同样是单调时间，不能和 {@link System#currentTimeMillis()} 比较。 */
    default long timestampMS() {
        return timestampNanos() / 1_000_000L;
    }

    @Nullable
    PacketType<?> packetType();

    PacketFlow side();

    PacketQueueStatus getStatus();

    void setStatus(PacketQueueStatus status);

    public interface Recv extends PacketStorage {
        default PacketFlow side() {
            return PacketFlow.CLIENTBOUND;
        }

        void handle();
    }

    public interface Send extends PacketStorage {
        default PacketFlow side() {
            return PacketFlow.SERVERBOUND;
        }

        void send(boolean forceFlush);
    }
}
