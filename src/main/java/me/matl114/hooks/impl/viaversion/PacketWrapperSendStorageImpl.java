package me.matl114.hooks.impl.viaversion;

import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import io.netty.channel.Channel;
import java.util.function.Consumer;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import org.jetbrains.annotations.Nullable;

public class PacketWrapperSendStorageImpl implements PacketStorage.Send {
    long timestampNanos;
    PacketType<?> type0;

    PacketWrapper wrapper;
    Channel channel;
    Consumer<Boolean> sendOperation;

    public PacketWrapperSendStorageImpl(
            long timestampNanos, PacketWrapper wrapper, Channel channel, Consumer<Boolean> sendOperation) {
        this.timestampNanos = timestampNanos;
        this.wrapper = wrapper;
        this.channel = channel;
        this.sendOperation = sendOperation;
    }

    PacketQueueStatus status = PacketQueueStatus.FLUSH;

    @Override
    public long timestampNanos() {
        return this.timestampNanos;
    }

    @Override
    public PacketQueueStatus getStatus() {
        return this.status;
    }

    @Override
    public void setStatus(PacketQueueStatus status) {
        this.status = status;
    }

    @Nullable
    @Override
    public PacketType<?> packetType() {
        if (type0 == null) {
            type0 = ViaPacketSendImpl.resolvePacketType(this.wrapper);
        }
        return type0;
    }

    @Override
    public PacketFlow side() {
        return PacketFlow.SERVERBOUND;
    }

    @Override
    public void send(boolean forceFlush) {
        this.sendOperation.accept(channel.eventLoop().inEventLoop());
    }
}
