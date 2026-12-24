package me.matl114.hooks.interfaces.viaversion;

import me.matl114.hooks.ViaFabricPlusHooks;
import net.minecraft.network.protocol.PacketType;
import org.jetbrains.annotations.Nullable;

/**
 * {@link ViaFabricPlusHooks#getViaPacketSendPoint()} 的事件内容。只用原版和 JDK 类型，没装 Via 时也能加载；实现见 ViaPacketSendImpl。
 */
public interface ViaPacketSend {
    /** 对应的原版包类型：按 Via 包类型的名字查找，找不到（例如旧版本独有的包）时为 null。 */
    @Nullable
    PacketType<?> packetType();

    /** Via 包类型的名字（构造这个包时所在协议版本的枚举名），没有类型时为 null。 */
    @Nullable
    String viaPacketTypeName();

    /** 发送时指定的 Via 协议类。 */
    Class<?> protocol();

    boolean skipCurrentPipeline();

    /** 底层的 Via PacketWrapper，还没经过协议转换，可以读取或修改。调用方需要自行确认装了 Via 再转型。 */
    Object viaWrapper();
}
