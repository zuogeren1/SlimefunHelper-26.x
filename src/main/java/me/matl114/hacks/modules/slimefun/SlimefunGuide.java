package me.matl114.hacks.modules.slimefun;

import me.matl114.hacks.utils.recipes.WrapRecipe;
import static me.matl114.gui.FilterService.*;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Function;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.basic.InputHandler;
import me.matl114.hacks.utils.gui.slimefun.SavedItemWidget;
import me.matl114.hacks.utils.gui.slimefun.SlimefunChoiceScreen;
import me.matl114.hacks.utils.gui.slimefun.SlimefunEntryListScreen;
import me.matl114.gui.elements.SlotElement;
import me.matl114.gui.presets.choices.QuestionScreen;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.RecipeTasks;
import me.matl114.hacks.SlimefunTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.utils.recipes.RecipeEntry;
import me.matl114.managers.TaskManagers;
import me.matl114.utils.Debug;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.ScreenUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public class SlimefunGuide extends BaseModule {
    // todo: support big recipe
    /// gui
    public SlimefunGuide() {
        super("SlimefunGuide");
    }

    public static final String OPEN_GUIDE = "slime-guide";

    @Override
    public void registerAll() {
        super.registerAll();
        TaskManagers.getTaskManager()
                .register(TaskManagers.PREFIX_BUTTON_TASKS + "." + OPEN_GUIDE, this::openMainGuideMenu);
    }

    public void handleAutoEnable() {
        RecipeDatabase database = SlimefunTasks.getRecipeDatabase();
        database.enable.set(true);
        database.saveData.set(true);
        Debug.chat(Component.translatable("message.module.slimefun-guide.auto-record-enabled"));
        Debug.chat(Component.translatable("message.module.slimefun-guide.version-compatibility-warning")
                .withStyle(ChatFormatting.YELLOW));
    }

    private boolean reject = false;

    public void handleRejectEnable() {
        Debug.chat(Component.translatable("message.module.slimefun-guide.question-dismissed"));
        reject = true;
    }

    private static final Component QUESTION_NOT_ENABLE =
            Component.translatable("widget.module.slimefun-guide.question-not-enabled");
    private final List<QuestionScreen.Solution> QUESTION_SOLUTIONS = List.of(
            QuestionScreen.Solution.of(
                    Component.translatable("widget.module.slimefun-guide.enable-and-continue"), this::handleAutoEnable),
            QuestionScreen.Solution.of(
                    Component.translatable("widget.module.slimefun-guide.continue-without-enabling"),
                    this::handleRejectEnable),
            QuestionScreen.Solution.of(
                    Component.translatable("widget.module.slimefun-guide.enable-and-continue"), this::handleAutoEnable),
            QuestionScreen.Solution.of(
                    Component.translatable("widget.module.slimefun-guide.continue-without-enabling"),
                    this::handleRejectEnable),
            QuestionScreen.Solution.of(
                    Component.translatable("widget.module.slimefun-guide.enable-and-continue"), this::handleAutoEnable));

    public boolean handleNotEnable() {
        // 没有启用recipe或者没有启用
        RecipeDatabase database = SlimefunTasks.getRecipeDatabase();
        if ((!database.enable.get() || !database.saveData.get()) && !reject) {
            SlimefunTasks.openOrSwitch(new QuestionScreen(QUESTION_NOT_ENABLE, QUESTION_SOLUTIONS));
            return true;
        }
        return false;
    }
    // vanilla typed screen
    // optimize vanilla type display

    public void openRecipeEntryMenu(RecipeEntry recipe) {
        if (handleNotEnable()) return;
        SlimefunTasks.openOrSwitch(SlimefunEntryListScreen.recipeEntry(List.of(recipe)));
    }

    public void openCraftTypeMenu(RecipeDatabase.CraftingType type) {
        if (handleNotEnable()) return;
        SlimefunTasks.openOrSwitch(SlimefunEntryListScreen.recipeEntry(SlimefunTasks.getAllRecipes().values().stream()
                .filter(i -> Objects.equals(i.recipeType(), type.id()))
                .map(RecipeEntry.class::cast)
                .toList()));
    }

    private static final Component TITLE_ALL_ITEM = Component.translatable("widget.module.slimefun-guide.all-recorded-items");
    public static final List<Component> TOOLTIPS_ITEM_RULE = List.of(
            Component.translatable("widget.module.slimefun-guide.tooltip.view-item-recipes"),
            Component.translatable("widget.module.slimefun-guide.tooltip.view-recipes-containing-item"),
            Component.translatable("widget.module.slimefun-guide.tooltip.show-vanilla-recipes"),
            Component.translatable("widget.module.slimefun-guide.tooltip.get-item"));
    private static final Component TITLE_ALL_TYPE =
            Component.translatable("widget.module.slimefun-guide.all-recorded-recipe-types");
    private static final Component TITLE_ALL_VANILLA = Component.translatable("widget.module.slimefun-guide.all-vanilla-recipes");
    private static final Component TITLE_ALL_SAVED = Component.translatable("widget.module.slimefun-guide.all-saved-items");
    public static final List<Component> TOOLTIPS_SAVED_RULE = List.of(
            Component.translatable("widget.module.slimefun-guide.tooltip.get-item-stack-creative"),
            Component.translatable("widget.module.slimefun-guide.tooltip.copy-give-command"),
            Component.translatable("widget.module.slimefun-guide.tooltip.open-item-editor"));

    public void openMainGuideMenu() {
        if (handleNotEnable()) return;
        SlimefunTasks.openOrSwitch(new SlimefunChoiceScreen<>(
                        TITLE_ALL_ITEM,
                        TOOLTIPS_ITEM_RULE,
                        () -> SlimefunTasks.getRecipeDatabase().getId2Recipe().values().stream()
                                .toList(),
                        (entry) -> new ExecutableWidget(0, 0, 16, 16)
                                .setElementHandler(SlotElement.instance(
                                        entry.output().copyWithCount(1), (item, button) -> {
                                            if (button == 0) {
                                                openRecipeEntryMenu((RecipeEntry) entry);
                                                return true;
                                            } else if (button == 1) {
                                                onClickItemStack(item, ScreenUtils.hasShiftDown());
                                                return true;
                                            } else if (button == 2) {
                                                tryGetItemStack(item);
                                                return true;
                                            } else {
                                                return false;
                                            }
                                        })),
                        RecipeDatabase.SlimefunRecipeEntry::output)
                .setSearchFilter((BiPredicate) RECIPE_FILTER));
    }

    public void openSaveItemMenu() {
        if (handleNotEnable()) return;
        SlimefunTasks.openOrSwitch(new SlimefunChoiceScreen<>(
                        TITLE_ALL_SAVED,
                        TOOLTIPS_SAVED_RULE,
                        () -> InvTasks.getSaveItem().getSavedItemDataMap().keySet().stream()
                                .map(SlimefunTasks::byId)
                                .toList(),
                        (entry) -> new ExecutableWidget(0, 0, 16, 16)
                                .setElementHandler(SlotElement.instance(entry.copyWithCount(1), ((item, button) -> {
                                    if (button == 0) {
                                        tryGetItemStack(item);
                                        return true;
                                    } else if (button == 1) {
                                        SlimefunTasks.openOrSwitch(SlimefunEntryListScreen.mapToWidget(
                                                List.of(entry), (iv) -> new SavedItemWidget(0, 0, iv, null)));
                                        return true;
                                    } else return false;
                                }))),
                        Function.identity())
                .setSearchFilter(ITEM_FILTER));
    }

    public static BiPredicate<String, RecipeDatabase.CraftingType> RTYPE_FILTER = (str, i) -> nameMatch(i.id(), str);

    // rtype icon
    public void openCraftTypeMenu() {
        if (handleNotEnable()) return;
        SlimefunTasks.openOrSwitch(new SlimefunChoiceScreen<>(
                        TITLE_ALL_TYPE,
                        SlimefunTasks.getRecipeDatabase().getId2CraftType().values().stream()
                                .toList(),
                        (ct) -> new ExecutableWidget(0, 0, 16, 16)
                                .setElementHandler(SlotElement.instance(ct.iconStack())
                                        .withInputHandler(InputHandler.isLeft(t -> openCraftTypeMenu(ct)))),
                        RecipeDatabase.CraftingType::iconStack)
                .setSearchFilter(RTYPE_FILTER));
    }

    public void openVanillaRecipesMenu() {
        if (handleNotEnable()) return;
        // remake
        SlimefunTasks.openOrSwitch(new SlimefunChoiceScreen<>(
                        TITLE_ALL_VANILLA,
                        TOOLTIPS_ITEM_RULE,
                        () -> RecipeTasks.getAllRecipe().values().stream().toList(),
                        (rp) -> new ExecutableWidget(0, 0, 16, 16)
                                .setElementHandler(SlotElement.instance(
                                        rp.output().copyWithCount(1), (item, button) -> {
                                            if (button == 0) {
                                                openRecipeEntryMenu((RecipeEntry) rp);
                                                return true;
                                            } else if (button == 1) {
                                                onClickItemStack(rp.output(), ScreenUtils.hasShiftDown());
                                                return true;
                                            } else if (button == 2) {
                                                tryGetItemStack(rp.output());
                                                return true;
                                            } else {
                                                return false;
                                            }
                                        })),
                        WrapRecipe::output)
                .setSearchFilter((BiPredicate<String, WrapRecipe>) (BiPredicate) RECIPE_FILTER));
    }

    public void onClickRecipeType(String type, boolean isLeft) {
        if (handleNotEnable()) return;
        List<RecipeEntry> myEntry;

        if (RecipeTasks.isVanillaRecipeType(type)) {
            Map<Identifier, WrapRecipe> myCache = RecipeTasks.getAllRecipe();
            myEntry = myCache
                    .values() // RecipeTasks.getRecipeByType(type1)
                    .stream()
                    .filter(i -> Objects.equals(i.recipeType(), type))
                    .map(RecipeEntry.class::cast)
                    //  .map(i->(RecipeEntry)myCache.get(i.id()))
                    //  .filter(Objects::nonNull)
                    .toList();
        } else {

            myEntry = SlimefunTasks.getAllRecipes().values().stream()
                    .filter(i -> i.recipeType().equals(type))
                    .toList();
        }
        if (myEntry.isEmpty()) return;
        SlimefunTasks.openOrSwitch(SlimefunEntryListScreen.recipeEntry(myEntry));
    }

    public void tryGetItemStack(ItemStack item) {
        if (ScreenUtils.hasShiftDown()) {
            Debug.chat(Component.translatable("message.module.slimefun-guide.give-command-copied")
                    .withStyle(ChatFormatting.YELLOW));
            InvTasks.copyGiveCommand(item.copy());
        } else {
            if (mc.player != null && mc.gameMode.getPlayerMode().isCreative()) {
                InvTasks.creativeAddItem(item.copy(), 64);
            } else {
                Debug.chat(Component.translatable("message.module.slimefun-guide.not-creative-mode")
                        .withStyle(ChatFormatting.YELLOW));
                Debug.chat(Component.translatable("message.module.slimefun-guide.use-shift-click-for-command")
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
    }

    public void onClickItemStack(ItemStack item, boolean isLeft) {
        if (handleNotEnable()) return;
        if (item.count() == 0) {
            return;
        }
        List<RecipeEntry> resultToDisplay = new ArrayList<>();
        // logic remake
        boolean shiftDown = ScreenUtils.hasShiftDown();
        if (isLeft) {
            // 搞到当前物品的配方表
            // 显示每个输出和当前物品相同的配方表。使用sfid匹配sf物品，弱匹配 匹配其他物品
            // shift点击的时候以itemtype匹配
            String sfid = SlimefunTasks.generateId(item);
            for (var re : SlimefunTasks.getAllRecipes().values()) {
                if (shiftDown) {
                    if (Objects.equals(sfid, SlimefunTasks.generateId(re.output()))) {
                        resultToDisplay.add(re);
                        continue;
                    }
                } else {
                    if (ItemStackUtils.matchItemWithout(re.output(), item, false, false, false)) {
                        resultToDisplay.add(re);
                    }
                }
            }
            for (var re : RecipeTasks.getAllRecipe().values()) {
                if (shiftDown) {
                    if (re.output().is(item.getItem())) {
                        resultToDisplay.add(re);
                        continue;
                    }
                } else {
                    if (ItemStackUtils.matchItemWithout(re.output(), item, false, false, false)) {
                        resultToDisplay.add(re);
                    }
                }
            }
        } else {

            String generatedId = SlimefunTasks.generateId(item);
            search:
            for (var re : SlimefunTasks.getRecipeDatabase().getId2Recipe().values()) {
                for (var ingre : re.inputs()) {
                    if (shiftDown) {
                        if (Objects.equals(generatedId, SlimefunTasks.generateId(ingre))) {
                            resultToDisplay.add(re);
                            continue search;
                        }
                    } else {
                        if (ItemStackUtils.matchItemWithout(item, ingre, false, false, false)) {
                            resultToDisplay.add(re);
                            continue search;
                        }
                    }
                }
            }
            search:
            for (var re : RecipeTasks.getAllRecipe().values()) {
                for (var ingre : re.ingredient()) {
                    if (shiftDown) {
                        if (ingre.testItemType(item)) {
                            resultToDisplay.add(re);
                            continue search;
                        }
                    } else {
                        if (item.count() != 0) {
                            for (var matchingStack : ingre.matchingStack()) {
                                if (ItemStackUtils.matchItemWithout(matchingStack, item, false, false, false)) {
                                    resultToDisplay.add(re);
                                    continue search;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (resultToDisplay.isEmpty()) {
            return;
        }
        SlimefunTasks.openOrSwitch(SlimefunEntryListScreen.recipeEntry(resultToDisplay));
    }
}
