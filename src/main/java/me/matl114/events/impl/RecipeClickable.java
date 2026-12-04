package me.matl114.events.impl;

import java.util.List;
import java.util.Optional;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;

public interface RecipeClickable {
    default Optional<RecipeDisplayId> getInternalId() {
        return Optional.empty();
    }

    public List<Ingredient> getIngredients();

    public ItemStack getResultItem();

    public void place(AbstractContainerMenu screenHandler, boolean craftAll);

    default void place(AbstractContainerMenu screenHandler) {
        place(screenHandler, true);
    }
}
