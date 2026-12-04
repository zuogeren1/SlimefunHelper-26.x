package me.matl114.accessors.access;

import javax.annotation.Nonnull;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.PlayerNoFallStatusAccess;
import net.minecraft.client.player.LocalPlayer;

/**
 * @deprecated 改用 {@link me.matl114.accessors.events.ClientPlayerEntityAccess} 与 {@link me.matl114.accessors.hacks.PlayerNoFallStatusAccess}；
 *             此处仅为尚未迁移的调用点保留合并类型。
 */
@Deprecated
public interface ClientPlayerAccess extends ClientPlayerEntityAccess, PlayerNoFallStatusAccess {

    @Nonnull
    public static ClientPlayerAccess of(@Nonnull LocalPlayer player) {
        return (ClientPlayerAccess) player;
    }
}
