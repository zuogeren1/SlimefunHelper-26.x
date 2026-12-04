package me.matl114.hacks.utils.recipes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.crafting.BannerDuplicateRecipe;
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.DyeRecipe;
import net.minecraft.world.item.crafting.FireworkRocketRecipe;
import net.minecraft.world.item.crafting.FireworkStarFadeRecipe;
import net.minecraft.world.item.crafting.FireworkStarRecipe;
import net.minecraft.world.item.crafting.ImbueRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.MapExtendingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraft.world.item.crafting.ShieldDecorationRecipe;
import net.minecraft.world.item.crafting.TransmuteRecipe;
//#if MC >= 260300
//$$ import net.minecraft.world.item.crafting.TransmuteResult;
//#endif
import net.minecraft.world.level.Level;

/*
 * 26.2 起这些原版配方改为数据包驱动：构造器要求显式给出原料与 ItemStackTemplate 产物，
 * 只带配方分类的旧构造器已不存在。这里按原版 data/minecraft/recipe/*.json 重建等价实例；
 * 原版把同一行为拆成多条配方（每种可染色装备、每种颜色的横幅各一条），
 * 因此与具体物品相关的原料和产物模板按当前合成格推导，其余用固定物品常量。
 */
public final class SpecialCraftingRules {
    private SpecialCraftingRules() {}

    private abstract static class VanillaRule<T extends CraftingRecipe> implements SpecialCraftingRule {
        protected abstract T recipe(CraftingInput input);

        @Override
        public boolean matches(CraftingInput input, Level world) {
            T recipe = this.recipe(input);
            return recipe != null && recipe.matches(input, world);
        }

        @Override
        public ItemStack craft(CraftingInput input, HolderLookup.Provider registries) {
            T recipe = this.recipe(input);
            return recipe == null ? ItemStack.EMPTY : recipe.assemble(input);
        }
    }

    private abstract static class UnavailableRule implements SpecialCraftingRule {
        @Override
        public boolean matches(CraftingInput input, Level world) {
            return false;
        }

        @Override
        public ItemStack craft(CraftingInput input, HolderLookup.Provider registries) {
            return ItemStack.EMPTY;
        }
    }

    private static Recipe.CommonInfo commonInfo() {
        return new Recipe.CommonInfo(true);
    }

    private static CraftingRecipe.CraftingBookInfo bookInfo() {
        return new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, "");
    }

    private static Ingredient ingredientOf(CraftingInput input, Predicate<ItemStack> filter) {
        List<Item> items = new ArrayList<>();
        for (int slot = 0; slot < input.size(); ++slot) {
            ItemStack stack = input.getItem(slot);
            if (!stack.isEmpty() && filter.test(stack) && !items.contains(stack.getItem())) {
                items.add(stack.getItem());
            }
        }
        return items.isEmpty() ? null : Ingredient.of(items.stream());
    }

    private static Item itemOf(CraftingInput input, Predicate<ItemStack> filter) {
        for (int slot = 0; slot < input.size(); ++slot) {
            ItemStack stack = input.getItem(slot);
            if (!stack.isEmpty() && filter.test(stack)) {
                return stack.getItem();
            }
        }
        return null;
    }

    private static boolean isDye(ItemStack stack) {
        return stack.getItem() instanceof DyeItem;
    }

    private static Ingredient dyeOf(CraftingInput input) {
        return ingredientOf(input, SpecialCraftingRules::isDye);
    }

    public static final class ArmorDye extends VanillaRule<DyeRecipe> {
        @Override
        protected DyeRecipe recipe(CraftingInput input) {
            Item target = itemOf(input, stack -> !isDye(stack));
            Ingredient dye = dyeOf(input);
            if (target == null || dye == null) {
                return null;
            }
            return new DyeRecipe(commonInfo(), bookInfo(), Ingredient.of(target), dye, new ItemStackTemplate(target));
        }
    }

    public static final class BannerDuplicate extends VanillaRule<BannerDuplicateRecipe> {
        @Override
        protected BannerDuplicateRecipe recipe(CraftingInput input) {
            Item banner = itemOf(input, stack -> stack.getItem() instanceof BannerItem);
            return banner == null
                    ? null
                    : new BannerDuplicateRecipe(Ingredient.of(banner), new ItemStackTemplate(banner));
        }
    }

    public static final class BookCloning extends VanillaRule<BookCloningRecipe> {
        @Override
        protected BookCloningRecipe recipe(CraftingInput input) {
            return new BookCloningRecipe(
                    Ingredient.of(Items.WRITTEN_BOOK),
                    Ingredient.of(Items.WRITABLE_BOOK),
                    BookCloningRecipe.DEFAULT_BOOK_GENERATION_RANGES,
                    new ItemStackTemplate(Items.WRITTEN_BOOK));
        }
    }

    public static final class FireworkRocket extends VanillaRule<FireworkRocketRecipe> {
        @Override
        protected FireworkRocketRecipe recipe(CraftingInput input) {
            return new FireworkRocketRecipe(
                    Ingredient.of(Items.PAPER),
                    Ingredient.of(Items.GUNPOWDER),
                    Ingredient.of(Items.FIREWORK_STAR),
                    new ItemStackTemplate(Items.FIREWORK_ROCKET, 3));
        }
    }

    public static final class FireworkStar extends VanillaRule<FireworkStarRecipe> {
        @Override
        protected FireworkStarRecipe recipe(CraftingInput input) {
            Ingredient dye = dyeOf(input);
            if (dye == null) {
                return null;
            }
            Map<FireworkExplosion.Shape, Ingredient> shapes = Map.of(
                    FireworkExplosion.Shape.BURST, Ingredient.of(Items.FEATHER),
                    FireworkExplosion.Shape.CREEPER, Ingredient.of(
                            Items.PLAYER_HEAD,
                            Items.CREEPER_HEAD,
                            Items.ZOMBIE_HEAD,
                            Items.SKELETON_SKULL,
                            Items.WITHER_SKELETON_SKULL,
                            Items.DRAGON_HEAD,
                            Items.PIGLIN_HEAD),
                    FireworkExplosion.Shape.LARGE_BALL, Ingredient.of(Items.FIRE_CHARGE),
                    FireworkExplosion.Shape.STAR, Ingredient.of(Items.GOLD_NUGGET));
            return new FireworkStarRecipe(
                    shapes,
                    Ingredient.of(Items.DIAMOND),
                    Ingredient.of(Items.GLOWSTONE_DUST),
                    Ingredient.of(Items.GUNPOWDER),
                    dye,
                    new ItemStackTemplate(Items.FIREWORK_STAR));
        }
    }

    public static final class FireworkStarFade extends VanillaRule<FireworkStarFadeRecipe> {
        @Override
        protected FireworkStarFadeRecipe recipe(CraftingInput input) {
            Ingredient dye = dyeOf(input);
            return dye == null
                    ? null
                    : new FireworkStarFadeRecipe(
                            Ingredient.of(Items.FIREWORK_STAR), dye, new ItemStackTemplate(Items.FIREWORK_STAR));
        }
    }

    public static final class MapCloning extends VanillaRule<TransmuteRecipe> {
        @Override
        protected TransmuteRecipe recipe(CraftingInput input) {
            return new TransmuteRecipe(
                    commonInfo(),
                    bookInfo(),
                    Ingredient.of(Items.FILLED_MAP),
                    Ingredient.of(Items.MAP),
                    TransmuteRecipe.FULL_RANGE_MATERIAL_COUNT,
                    //#if MC >= 260300
//$$                     TransmuteResult.fromTemplate(new ItemStackTemplate(Items.FILLED_MAP)),
                    //#else
                    new ItemStackTemplate(Items.FILLED_MAP),
                    //#endif
                    true);
        }
    }

    public static final class MapExtending extends VanillaRule<MapExtendingRecipe> {
        @Override
        protected MapExtendingRecipe recipe(CraftingInput input) {
            return new MapExtendingRecipe(
                    Ingredient.of(Items.FILLED_MAP),
                    Ingredient.of(Items.PAPER),
                    //#if MC >= 260300
//$$                     TransmuteResult.fromTemplate(new ItemStackTemplate(Items.FILLED_MAP)));
                    //#else
                    new ItemStackTemplate(Items.FILLED_MAP));
                    //#endif
        }
    }

    public static final class MapLocking extends UnavailableRule {}

    public static final class NetheriteUpgrade extends UnavailableRule {}

    public static final class RepairItem extends VanillaRule<RepairItemRecipe> {
        @Override
        protected RepairItemRecipe recipe(CraftingInput input) {
            return new RepairItemRecipe();
        }
    }

    public static final class ShieldDecoration extends VanillaRule<ShieldDecorationRecipe> {
        @Override
        protected ShieldDecorationRecipe recipe(CraftingInput input) {
            Ingredient banner = ingredientOf(input, stack -> stack.getItem() instanceof BannerItem);
            return banner == null
                    ? null
                    : new ShieldDecorationRecipe(
                            banner, Ingredient.of(Items.SHIELD), new ItemStackTemplate(Items.SHIELD));
        }
    }

    public static final class TippedArrow extends VanillaRule<ImbueRecipe> {
        @Override
        protected ImbueRecipe recipe(CraftingInput input) {
            return new ImbueRecipe(
                    commonInfo(),
                    bookInfo(),
                    Ingredient.of(Items.LINGERING_POTION),
                    Ingredient.of(Items.ARROW),
                    new ItemStackTemplate(Items.TIPPED_ARROW, 8));
        }
    }
}
