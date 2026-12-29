package me.matl114.events.packets;

import java.util.function.BiConsumer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import org.jetbrains.annotations.Nullable;

public class PacketStorageSendImpl implements PacketStorage.Send {
    private final Packet<?> packet;
    private final long timestampNanos;
    private final BiConsumer<Packet<?>, Boolean> callback;
    private PacketQueueStatus status = PacketQueueStatus.FLUSH;

    public PacketStorageSendImpl(Packet<?> packet, long timestampNanos, BiConsumer<Packet<?>, Boolean> callback) {
        this.packet = packet;
        this.timestampNanos = timestampNanos;
        this.callback = callback;
    }

    public Packet<?> packet() {
        return packet;
    }

    @Override
    public long timestampNanos() {
        return timestampNanos;
    }

    public BiConsumer<Packet<?>, Boolean> callback() {
        return callback;
    }

    @Nullable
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
    public void send(boolean forceFlush) {
        callback.accept(packet, forceFlush);
    }

    @Override
    public String toString() {
        return "PacketStorageSendImpl{packet=" + packet + ", timestampNanos=" + timestampNanos + ", status=" + status
                + "}";
    }
}
