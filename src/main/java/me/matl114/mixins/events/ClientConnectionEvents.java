package me.matl114.mixins.events;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.handler.codec.DecoderException;
import javax.annotation.Nullable;
import me.matl114.accessors.events.ClientConnectionAccess;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.ConnectionEstablish;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.network.BandwidthDebugMonitor;
import net.minecraft.network.ClientboundPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
//#if MC >= 260400
//$$ import net.minecraft.network.ServerConnectionDetails;
//#endif
import net.minecraft.network.ServerboundPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.handshake.ClientIntent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
@Mixin(Connection.class)
public abstract class ClientConnectionEvents extends SimpleChannelInboundHandler<Packet<?>>
        implements ClientConnectionAccess {
    @Shadow
    protected abstract void channelRead0(ChannelHandlerContext channelHandlerContext, Packet<?> packet);

    @Shadow
    public Channel channel;

    @Shadow
    @Final
    private PacketFlow receiving;

    @Shadow
    private volatile @Nullable PacketListener packetListener;

    @Shadow
    private boolean handlingFault;

    @Shadow
    private int sentPackets;

    @Shadow
    private static <T extends PacketListener> void genericsFtw(Packet<T> packet, PacketListener listener) {}

    @Unique
    ProtocolInfo<?> currentInBoundState;

    @Unique
    ProtocolInfo<?> currentOutBoundState;

    public ProtocolInfo<?> getOutboundState() {
        return currentOutBoundState;
    }

    public ProtocolInfo<?> getInboundState() {
        return currentInBoundState;
    }

    public void sendByteBuf(ByteBuf buf) {
        ++this.sentPackets;
        if (this.channel.eventLoop().inEventLoop()) {
            this.channel.writeAndFlush(buf);
        } else {
            this.channel.eventLoop().execute(() -> {
                this.channel.writeAndFlush(buf);
            });
        }
    }

    @Inject(method = "validateListener", at = @At("HEAD"))
    private void onSetPacketListener(ProtocolInfo<?> state, PacketListener listener, CallbackInfo ci) {
        currentInBoundState = state;
    }

    @Inject(method = "setupOutboundProtocol", at = @At("HEAD"))
    private void onTransitionOutbound(ProtocolInfo<?> newState, CallbackInfo ci) {
        currentOutBoundState = newState;
    }

    //#if MC >= 260400
    //$$ @Inject(
    //$$         method =
    //$$                 "initiateServerboundConnection(Lnet/minecraft/network/ServerConnectionDetails;Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ClientboundPacketListener;Lnet/minecraft/network/protocol/handshake/ClientIntent;)V",
    //$$         at = @At("HEAD"))
    //$$ private void onConnection(
    //$$         ServerConnectionDetails hostInfo,
    //$$         ProtocolInfo<?> outboundState,
    //$$         ProtocolInfo<?> inboundState,
    //$$         ClientboundPacketListener prePlayStateListener,
    //$$         ClientIntent intent,
    //$$         CallbackInfo ci) {
    //$$     currentInBoundState = inboundState;
    //$$     currentOutBoundState = outboundState;
    //$$ }
    //#else
    @Inject(
            method =
                    "initiateServerboundConnection(Ljava/lang/String;ILnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ClientboundPacketListener;Lnet/minecraft/network/protocol/handshake/ClientIntent;)V",
            at = @At("HEAD"))
    private void onConnection(
            String address,
            int port,
            ProtocolInfo outboundState,
            ProtocolInfo inboundState,
            ClientboundPacketListener prePlayStateListener,
            ClientIntent intent,
            CallbackInfo ci) {
        currentInBoundState = inboundState;
        currentOutBoundState = outboundState;
    }
    //#endif

    @Inject(
            method = "exceptionCaught",
            at =
                    @At(
                            value = "FIELD",
                            target =
                                    "Lnet/minecraft/network/Connection;packetListener:Lnet/minecraft/network/PacketListener;",
                            shift = At.Shift.BEFORE),
            cancellable = true)
    private void onChannelException(ChannelHandlerContext context, Throwable ex, CallbackInfo ci) {
        // do not handle serverbound packet
        if (this.receiving == PacketFlow.SERVERBOUND) {
            return;
        }
        if (ex instanceof DecoderException decodeExp && decodeExp.getMessage().contains("Failed to decode packet")) {
            if (!Listener.handleException(
                    ex, Listener.ExceptionType.PACKET_DECODE_EXCEPTION, this.packetListener, this)) {
                // cancel exception
                handlingFault = false;
                ci.cancel();
            }
        } else {
            if (!Listener.handleException(
                    ex, Listener.ExceptionType.UNKNOWN_CHANNEL_EXCEPTION, this.packetListener, this)) {
                handlingFault = false;
                ci.cancel();
            }
        }
    }

    @WrapMethod(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V")
    private void onChannelRead0QueuePacket(
            ChannelHandlerContext channelHandlerContext, Packet<?> packet, Operation<Void> original) {
        // do not handle serverbound packet
        if (packet == null) {
            original.call(channelHandlerContext, null);
            return;
        }
        if (this.receiving == PacketFlow.SERVERBOUND) {
            original.call(channelHandlerContext, packet);
        } else {
            PacketManager.handleQueueInPacket(
                    packet, (packet2) -> original.call(channelHandlerContext, packet2), (Connection)
                            (Object) this);
        }
    }

    // some sb mod inject at this point, we fix it by order = -999
    @Inject(
            method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"),
            cancellable = true,
            order = -999)
    private void acceptPacket(
            ChannelHandlerContext channelHandlerContext,
            Packet<?> packet,
            CallbackInfo ci,
            @Local(argsOnly = true) LocalRef<Packet<?>> packetLocalRef) {
        if (packet == null) {
            ci.cancel();
            return;
        }
        // do not handle serverbound packet
        if (this.receiving == PacketFlow.SERVERBOUND) {
            return;
        }
        Packet<?> packetToRecv = Listener.acceptS2CPacket((Connection) (Object) this, packet);
        if (packetToRecv != packet) {
            if (packetToRecv == null) {
                ci.cancel();
            } else {
                packetLocalRef.set(packetToRecv);
            }
        }
    }

    //#if MC >= 260400
    //$$ @Inject(
    //$$         method =
    //$$                 "lambda$initiateServerboundConnection$0(Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ClientboundPacketListener;Lnet/minecraft/network/ServerConnectionDetails;Lnet/minecraft/network/protocol/handshake/ClientIntent;Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/Connection;)V",
    //$$         at = @At("RETURN"))
    //$$ private void onConnect(
    //$$         ProtocolInfo<?> inboundState,
    //$$         ClientboundPacketListener prePlayStateListener,
    //$$         ServerConnectionDetails hostInfo,
    //$$         ClientIntent connectionIntent,
    //$$         ProtocolInfo<?> outboundState,
    //$$         Connection connection,
    //$$         CallbackInfo ci) {
    //$$     Listener.getConnectionEstablish()
    //$$             .broadcast(new ConnectionEstablish(
    //$$                     (Connection) (Object) this, hostInfo.host(), hostInfo.port(), connectionIntent, prePlayStateListener));
    //$$ }
    //#else
    @Inject(method = "lambda$initiateServerboundConnection$0", at = @At("RETURN"))
    private void onConnect(
            ProtocolInfo<?> inboundState,
            ClientboundPacketListener prePlayStateListener,
            String address,
            int port,
            ClientIntent connectionIntent,
            ProtocolInfo<?> outboundState,
            Connection connection,
            CallbackInfo ci) {
        Listener.getConnectionEstablish()
                .broadcast(new ConnectionEstablish(
                        (Connection) (Object) this, address, port, connectionIntent, prePlayStateListener));
    }
    //#endif

    @Inject(
            method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            at = @At("HEAD"),
            cancellable = true)
    private void sendPacket(
            Packet<?> packet,
            ChannelFutureListener listener,
            boolean flush,
            CallbackInfo ci,
            @Local(argsOnly = true) LocalRef<Packet<?>> packetLocalRef) {
        // fix: null values from cancelled send Events
        if (packet == null) {
            ci.cancel();
            return;
        }
        // do not handle serverbound packet
        if (this.receiving == PacketFlow.SERVERBOUND) {
            return;
        }
        Packet<?> packetToSend = Listener.sendC2SPacket((Connection) (Object) this, packet);
        if (packetToSend != packet) {
            if (packetToSend == null) {
                ci.cancel();
            } else {
                packetLocalRef.set(packetToSend);
            }
        }
    }

    @Inject(method = "sendPacket", at = @At("RETURN"))
    private void sendImmediately(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        // do not handle serverbound packet
        if (this.receiving == PacketFlow.SERVERBOUND) {
            return;
        }
        Listener.getPacketPostScheduleSendPoint().broadcast(packet, this);
    }

    @WrapMethod(method = "doSendPacket")
    private void sendPacketPost(
            Packet<?> packet, ChannelFutureListener listener, boolean flush, Operation<Void> original) {
        // do not handle serverbound packet
        if (this.receiving != PacketFlow.SERVERBOUND) {
            if (PacketManager.handleQueueOutPacket(
                    packet,
                    (packet2, flush2) -> {
                        original.call(packet2, listener, flush2);
                    },
                    (Connection) (Object) this)) {
                return;
            }
        }
        original.call(packet, listener, flush);
    }

    @WrapOperation(
            method = "genericsFtw",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"))
    private static void applyPacketMainThread(Packet instance, PacketListener t, Operation<Void> original) {
        // do not handle serverbound packet
        if (t.flow() == PacketFlow.SERVERBOUND) {
            original.call(instance, t);
            return;
        }
        if (!Minecraft.getInstance().isSameThread() && !Listener.isAsyncImportantPacket(instance)) {
            original.call(instance, t);
            return;
        } else {
            Listener.callPacketHandleEvent(instance, t, original::call);
        }
    }

    @Inject(method = "configureSerialization", at = @At("HEAD"))
    private static void proxyChannelIp(
            ChannelPipeline pipeline,
            PacketFlow side,
            boolean local,
            BandwidthDebugMonitor packetSizeLogger,
            CallbackInfo ci) {
        // do not handle serverbound packet
        if (side == PacketFlow.SERVERBOUND) {
            return;
        }
        Listener.getConnectionChannelInitialize().broadcast(pipeline, side, local);
    }

    @Override
    public void applyPacket(Packet<?> packet, PacketListener listener) {
        genericsFtw(packet, listener);
    }

    @Override
    public void handlePacket(Packet<?> packet) {
        try {
            channelRead0(null, packet);
        } catch (NullPointerException e) {
            return;
        } catch (Throwable e) {
            throw e;
        }
    }
}
