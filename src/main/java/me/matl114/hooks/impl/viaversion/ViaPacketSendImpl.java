package me.matl114.hooks.impl.viaversion;

import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import java.util.Locale;
import me.matl114.events.Listener;
import me.matl114.hooks.interfaces.viaversion.ViaPacketSend;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/** {@link ViaPacketSend} 的 Via 实现，只在装了 Via 时由 PacketWrapperSendEvents 创建。 */
public record ViaPacketSendImpl(PacketWrapper wrapper, Class<?> protocol, boolean skipCurrentPipeline)
        implements ViaPacketSend {

    @Override
    @Nullable
    public PacketType<?> packetType() {
        return resolvePacketType(wrapper);
    }

    @Override
    @Nullable
    public String viaPacketTypeName() {
        var type = wrapper.getPacketType();
        return type == null ? null : type.getName();
    }

    @Override
    public Object viaWrapper() {
        return wrapper;
    }

    /** 按 Via 包类型的名字查找对应的原版 C2S 包类型，找不到时为 null。 */
    @Nullable
    public static PacketType<?> resolvePacketType(PacketWrapper wrapper) {
        com.viaversion.viaversion.api.protocol.packet.PacketType type = wrapper.getPacketType();
        if (type == null) return null;
        Identifier id = Identifier.withDefaultNamespace(type.getName().toLowerCase(Locale.ROOT));
        return Listener.getPacketTypeById(id, false);
    }
}
