package me.matl114.events.packets;

import java.util.function.Consumer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;

public class PacketStorageRecvImpl implements PacketStorage.Recv {
    private final Packet<?> packet;
    private final long timestampMS;
    private final Connection connection;
    // 处理包的原始操作，由调用方注入（例如 WrapOperation 的 original.call）
    private final Consumer<Packet<?>> callback;
    private PacketQueueStatus status = PacketQueueStatus.FLUSH;

    public PacketStorageRecvImpl(
            Packet<?> packet, long timestampMS, Connection connection, Consumer<Packet<?>> callback) {
        this.packet = packet;
        this.timestampMS = timestampMS;
        this.connection = connection;
        this.callback = callback;
    }

    public Packet<?> packet() {
        return packet;
    }

    @Override
    public long timestampMS() {
        return timestampMS;
    }

    public Connection connection() {
        return connection;
    }

    public Consumer<Packet<?>> callback() {
        return callback;
    }

    @Override
    public PacketType<?> packetType() {
        return packet.type();
    }

    @Override
    public PacketQueueStatus getStatus() {
        return status;
    }

    @Override
    public void setStatus(PacketQueueStatus status) {
        this.status = status;
    }

    @Override
    public void handle() {
        try {
            callback.accept(packet);
        } catch (Throwable throwable) {
        }
    }

    @Override
    public String toString() {
        return "PacketStorageRecvImpl{packet=" + packet + ", timestampMS=" + timestampMS + ", status=" + status + "}";
    }
}
