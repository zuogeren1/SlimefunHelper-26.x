package me.matl114.events.impl;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;

/** The slowdown of the local player by the item in use, computed once per tick after the input tick. */
@Getter
@Setter
@AllArgsConstructor
public class ItemSlowDown {
    // whether using an item slows the player and blocks sprinting in this tick
    boolean apply;
    // multiplier of the movement input when it applies
    float slowFactor;
    // the active hand and the item in use, the item is empty when no item is used
    final InteractionHand hand;
    final ItemStack item;
}
