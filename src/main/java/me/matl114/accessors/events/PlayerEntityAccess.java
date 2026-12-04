package me.matl114.accessors.events;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

public interface PlayerEntityAccess<T extends Player> extends LivingEntityAccess<T> {
    default AbstractContainerMenu getCurrentServerHandler() {
        return ((Player) this).containerMenu;
    }

    public static PlayerEntityAccess of(Player player) {
        return (PlayerEntityAccess) player;
    }
}
