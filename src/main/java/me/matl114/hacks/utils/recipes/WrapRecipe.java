package me.matl114.hacks.utils.recipes;

import java.util.Arrays;
import java.util.List;
import me.matl114.events.impl.RecipeClickable;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ItemLike;

public interface WrapRecipe extends RecipeEntry, RecipeClickable {
    default List<Ingredient> getIngredients() {
        return Arrays.stream(ingredient())
                .map(s -> Ingredient.of(
                        Arrays.stream(s.matchingStack()).map(ItemStack::getItem).toArray(ItemLike[]::new)))
                .toList();
    }

    default ItemStack getResultItem() {
        return this.output();
    }

    ItemStack workType();
}
