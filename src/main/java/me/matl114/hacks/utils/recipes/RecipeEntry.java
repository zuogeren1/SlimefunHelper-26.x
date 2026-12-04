package me.matl114.hacks.utils.recipes;

import java.util.Arrays;
import net.minecraft.world.item.ItemStack;

public interface RecipeEntry {
    public String recipeType();

    public String recipeId();

    public RecipeIngredient[] ingredient();

    public ItemStack output();

    public static final RecipeEntry EMPTY = new RecipeEntry() {
        @Override
        public String recipeType() {
            return "";
        }

        @Override
        public String recipeId() {
            return "";
        }

        private static final RecipeIngredient[] EMPTY = new RecipeIngredient[9];

        static {
            Arrays.fill(EMPTY, RecipeIngredient.EMPTY);
        }

        @Override
        public RecipeIngredient[] ingredient() {
            return EMPTY.clone();
        }

        @Override
        public ItemStack output() {
            return ItemStack.EMPTY;
        }
    };
}
