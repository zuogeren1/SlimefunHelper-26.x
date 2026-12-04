package me.matl114.hacks.utils.recipes;

import java.util.List;
import java.util.Optional;
import me.matl114.hacks.RecipeTasks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;

public record NetworkRecipe(
        net.minecraft.world.item.crafting.display.RecipeDisplayEntry entry, ItemStack workType, ItemStack output, RecipeIngredient[] ingredient)
        implements WrapRecipe {
    public static NetworkRecipe of(net.minecraft.world.item.crafting.display.RecipeDisplayEntry entry, net.minecraft.util.context.ContextMap context) {
        return new NetworkRecipe(
                entry,
                entry.display().craftingStation().resolveForFirstStack(context),
                entry.display().result().resolveForFirstStack(context),
                RecipeTasks.transfer3x3RecipeDisplay(entry.display(), context));
    }

    @Override
    public String recipeType() {
        return BuiltInRegistries.ITEM.getKey(workType.getItem()).toString();
    }

    @Override
    public String recipeId() {
        return Identifier.withDefaultNamespace(String.valueOf(entry.id().index())).toString();
    }

    @Override
    public void place(AbstractContainerMenu screenHandler, boolean craftAll) {
        Minecraft client = Minecraft.getInstance();
        if (client.gameMode != null) {
            client.gameMode.handlePlaceRecipe(screenHandler.containerId, entry.id(), craftAll);
        }
    }

    @Override
    public List<Ingredient> getIngredients() {
        return entry.craftingRequirements().orElse(List.of());
    }

    @Override
    public Optional<RecipeDisplayId> getInternalId() {
        return Optional.ofNullable(entry.id());
    }
}
