package me.matl114.mixins.hack;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import me.matl114.hacks.modules.extra.ClientExtra;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.network.PacketDecoder;
import net.minecraft.network.codec.StreamCodec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Environment(EnvType.CLIENT)
@Mixin(PacketDecoder.class)
public abstract class DecoderHandlerMixin {
    @WrapOperation(
            method = "decode",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/codec/StreamCodec;decode(Ljava/lang/Object;)Ljava/lang/Object;"))
    public Object onDecodeException(StreamCodec instance, Object object, Operation<Object> original) {
        try {
            return original.call(instance, object);
        } catch (DecoderException exception) {
            if (ClientExtra.INSTANCE.noDecodeException.get() && object instanceof ByteBuf buf) {
                buf.skipBytes(buf.readableBytes());
            }
            throw exception;
        }
    }
}
