package me.matl114.registry.packet;

import me.matl114.registry.PacketRegistry;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ServerGamePacketListener;

public class PlayerPullBowC2SPacket implements Packet<ServerGamePacketListener> {
    @Override
    public PacketType<? extends Packet<ServerGamePacketListener>> type() {
        return PacketRegistry.PULL_BOW;
    }

    @Override
    public void handle(ServerGamePacketListener listener) {
        throw new UnsupportedOperationException("棍木");
    }
}
