package me.matl114.hooks.mixin.viaversion;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.protocol.packet.PacketWrapperImpl;
import me.matl114.events.Event;
import me.matl114.events.PacketManager;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.hooks.impl.viaversion.PacketWrapperSendStorageImpl;
import me.matl114.hooks.impl.viaversion.ViaPacketSendImpl;
import me.matl114.hooks.interfaces.viaversion.ViaPacketSend;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Environment(EnvType.CLIENT)
@Pseudo
@Mixin(PacketWrapperImpl.class)
public abstract class PacketWrapperSendEvents implements PacketWrapper {

    @WrapMethod(
            method = "Lcom/viaversion/viaversion/protocol/packet/PacketWrapperImpl;sendToServer0(Ljava/lang/Class;ZZ)V",
            remap = false,
            require = 0)
    public void onSendToServer(
            Class<?> protocol, boolean skipCurrentPipeline, boolean currentThread, Operation<Void> operation) {
        if (user() != null && user().getChannel() != null) {
            if (this.getPacketType() != null && this.getPacketType().state() == State.PLAY) {
                if (this.isCancelled()) return;
                if (!ViaFabricPlusHooks.getViaPacketSendPoint().isEmpty()) {
                    Event<ViaPacketSend> sendEvent =
                            new Event<>(new ViaPacketSendImpl(this, protocol, skipCurrentPipeline), true);
                    ViaFabricPlusHooks.getViaPacketSendPoint().handleValue(sendEvent);
                    if (sendEvent.isCancelled()) return;
                }
                long timestampNanos = System.nanoTime();
                PacketWrapperSendStorageImpl storageImpl = new PacketWrapperSendStorageImpl(
                        timestampNanos,
                        this,
                        this.user().getChannel(),
                        (bl) -> operation.call(protocol, skipCurrentPipeline, true));
                // queue only in event loop, through the same entry as native packets
                Runnable task = () -> PacketManager.queueNew(storageImpl);
                if (user().getChannel().eventLoop().inEventLoop()) {
                    task.run();
                } else {
                    user().getChannel().eventLoop().execute(task);
                }
                return;
            }
            operation.call(protocol, skipCurrentPipeline, currentThread);
        }
    }
}
