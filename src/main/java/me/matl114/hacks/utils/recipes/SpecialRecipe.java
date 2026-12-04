package me.matl114.hacks.utils.recipes;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

public record SpecialRecipe(
        String recipeType,
        String recipeId,
        ItemStack workType,
        ItemStack output,
        RecipeIngredient[] ingredient,
        Consumer<AbstractContainerMenu> placer)
        implements WrapRecipe {
    public SpecialRecipe {
        Objects.requireNonNull(recipeType);
        Objects.requireNonNull(recipeId);
        Objects.requireNonNull(workType);
        Objects.requireNonNull(output);
        Objects.requireNonNull(ingredient);
        Objects.requireNonNull(placer);
    }

    @Override
    public List<Ingredient> getIngredients() {
        return List.of();
    }

    @Override
    public ItemStack getResultItem() {
        return null;
    }

    @Override
    public void place(AbstractContainerMenu screenHandler, boolean craftAll) {
        placer.accept(screenHandler);
    }
}
