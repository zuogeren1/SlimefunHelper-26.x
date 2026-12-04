package me.matl114.hacks.utils.recipes;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public interface SpecialCraftingRule {
    boolean matches(net.minecraft.world.item.crafting.CraftingInput input, Level world);

    ItemStack craft(net.minecraft.world.item.crafting.CraftingInput input, net.minecraft.core.HolderLookup.Provider registries);
}
