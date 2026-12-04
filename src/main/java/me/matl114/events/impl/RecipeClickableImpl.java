package me.matl114.events.impl;

import java.util.List;
import java.util.Optional;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

public record RecipeClickableImpl(RecipeDisplayId recipeId) implements RecipeClickable {
    public Optional<RecipeDisplayId> getInternalId() {
        return Optional.ofNullable(recipeId);
    }

    @Override
    public List<Ingredient> getIngredients() {
        RecipeDisplayEntry entry =
                ((ClientRecipeBook) Minecraft.getInstance().player.getRecipeBook()).known.get(recipeId);
        if (entry == null) {
            return List.of();
        }
        return entry.craftingRequirements().orElse(List.of());
    }

    @Override
    public ItemStack getResultItem() {
        RecipeDisplayEntry entry =
                ((ClientRecipeBook) Minecraft.getInstance().player.getRecipeBook()).known.get(recipeId);
        if (entry == null) {
            return ItemStack.EMPTY;
        }
        ContextMap contextMap = SlotDisplayContext.fromLevel(Minecraft.getInstance().level);
        List<ItemStack> stacks = entry.resultItems(contextMap);
        return stacks.isEmpty() ? ItemStack.EMPTY : stacks.get(0);
    }

    @Override
    public void place(AbstractContainerMenu screenHandler, boolean craftAll) {
        Minecraft client = Minecraft.getInstance();
        if (client.gameMode != null) {
            client.gameMode.handlePlaceRecipe(screenHandler.containerId, recipeId, true);
        }
    }
}
