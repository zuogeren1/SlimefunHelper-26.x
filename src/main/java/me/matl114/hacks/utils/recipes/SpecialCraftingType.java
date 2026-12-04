package me.matl114.hacks.utils.recipes;

import me.matl114.managers.config.ConfigEnum;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

public enum SpecialCraftingType implements ConfigEnum {
    BANNER_DUPLICATE(
            "crafting_special_bannerduplicate",
            "two matching banners",
            new SpecialCraftingRules.BannerDuplicate(),
            whiteBanner(),
            true),
    BOOK_CLONING(
            "crafting_special_bookcloning",
            "written book + blank books",
            new SpecialCraftingRules.BookCloning(),
            Items.WRITTEN_BOOK,
            false),
    FIREWORK_ROCKET(
            "crafting_special_firework_rocket",
            "paper + 1-3 gunpowder + optional firework stars",
            new SpecialCraftingRules.FireworkRocket(),
            Items.FIREWORK_ROCKET,
            true),
    FIREWORK_STAR_FADE(
            "crafting_special_firework_star_fade",
            "firework star + dye",
            new SpecialCraftingRules.FireworkStarFade(),
            Items.FIREWORK_STAR,
            false),
    MAP_CLONING(
            "crafting_special_mapcloning",
            "filled map + empty maps",
            new SpecialCraftingRules.MapCloning(),
            Items.FILLED_MAP,
            false),
    MAP_LOCKING(
            "cartography_map_locking",
            "filled map + glass pane",
            new SpecialCraftingRules.MapLocking(),
            Items.FILLED_MAP,
            false),
    MAP_EXTENDING(
            "crafting_special_mapextending",
            "filled map + 8 paper",
            new SpecialCraftingRules.MapExtending(),
            Items.FILLED_MAP,
            true),
    NETHERITE_UPGRADE(
            "smithing_netherite_upgrade",
            "netherite upgrade template + diamond equipment + netherite ingot",
            new SpecialCraftingRules.NetheriteUpgrade(),
            Items.NETHERITE_SWORD,
            false);

    private final String recipeId;
    private final String inputRule;
    private final SpecialCraftingRule rule;
    private final Item displayOutput;
    private final boolean needsPaper;

    SpecialCraftingType(
            String recipeId, String inputRule, SpecialCraftingRule rule, Item displayOutput, boolean needsPaper) {
        this.recipeId = recipeId;
        this.inputRule = inputRule;
        this.rule = rule;
        this.displayOutput = displayOutput;
        this.needsPaper = needsPaper;
    }

    public String recipeId() {
        return recipeId;
    }

    public String inputRule() {
        return inputRule;
    }

    public Item displayOutput() {
        return displayOutput;
    }

    public boolean needsPaper() {
        return needsPaper;
    }

    public boolean requiresManualPlacement() {
        return this == FIREWORK_ROCKET || this == NETHERITE_UPGRADE;
    }

    public boolean requiresFullBatch() {
        return this != BOOK_CLONING;
    }

    public boolean isCartography() {
        return this == MAP_EXTENDING || this == MAP_CLONING || this == MAP_LOCKING;
    }

    public boolean isProduct(ItemStack stack, net.minecraft.core.HolderLookup.Provider registries) {
        if (stack.isEmpty()) {
            return false;
        }
        return switch (this) {
            case BANNER_DUPLICATE -> stack.getItem() instanceof BannerItem;
            case FIREWORK_STAR_FADE -> stack.is(Items.FIREWORK_STAR);
            default -> stack.is(displayOutput);
        };
    }

    public boolean matches(net.minecraft.world.item.crafting.CraftingInput input, Level world) {
        return rule.matches(input, world);
    }

    public ItemStack craft(net.minecraft.world.item.crafting.CraftingInput input, net.minecraft.core.HolderLookup.Provider registries) {
        return rule.craft(input, registries);
    }

    public static boolean isDye(ItemStack stack) {
        return stack.getItem() instanceof DyeItem;
    }

    public static boolean isBanner(ItemStack stack) {
        return stack.getItem() instanceof BannerItem;
    }

    @Override
    public String getConfigEnumType() {
        return "special-crafting-type";
    }


    /** 26.2 起原版横幅改成共享 BANNER 集合，旧版本仍是逐色常量。 */
    private static net.minecraft.world.item.Item whiteBanner() {
        //#if MC >= 260200
        return Items.BANNER.pick(net.minecraft.world.item.DyeColor.WHITE);
        //#else
        //$$ return Items.WHITE_BANNER;
        //#endif
    }
}
