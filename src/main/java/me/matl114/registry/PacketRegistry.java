package me.matl114.registry;

import me.matl114.registry.packet.PlayerPullBowC2SPacket;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.resources.Identifier;

public class PacketRegistry {

    public static final PacketType<PlayerPullBowC2SPacket> PULL_BOW =
            new PacketType<>(PacketFlow.SERVERBOUND, Identifier.withDefaultNamespace("pull_bow"));
}
