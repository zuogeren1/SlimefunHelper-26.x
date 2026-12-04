package me.matl114.hacks.modules.inv;

import java.util.Set;
import lombok.Getter;
import me.matl114.accessors.access.HandledScreenAccess;
import me.matl114.accessors.access.MerchantScreenAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.RecipeClickable;
import me.matl114.gui.basic.*;
import me.matl114.hacks.utils.gui.TradeInformationSubScreen;
import me.matl114.gui.elements.SlotElement;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.RecipeTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.managers.Configs;
import me.matl114.managers.TaskManagers;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Unique;

public class FastCraft extends BaseModule {
    public final ModulePath fastCraft = makePath(Configs.INV_CONFIG, "fast-craft");
    public static FastCraft INSTANCE;

    public FastCraft() {
        super("FastCraft");
        bindFlag(enable);
        INSTANCE = this;
    }

    public final FlagRef enable =
            flagBuilder(fastCraft.add("enable-fastcraft-buttons")).build();

    public final FlagRef dropCraft = flagBuilder(fastCraft.add("drop-craft")).build();

    public final KeyBindRef craftHotkey = hotkey(fastCraft.add("craft-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asNonInputHandler(this::craftCurrentScreen))
            .build();

    public final KeyBindRef tradeHotkey = hotkey(fastCraft.add("trade-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asNonInputHandler(this::tradeCurrentScreen))
            .build();

    public final FlagRef autoSelect = flagBuilder(fastCraft.add("auto-select")).build();

    public final NBTRef<EntrySet<Item>> autoSelectTrades = builder(
                    fastCraft.add("auto-select-trades"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, Set.of()))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPostInitializeScreen().getChannel(AbstractContainerScreen.class), this::onCraftScreenInitialize);
        registerListener(Listener.getClickCraftingRecipe(), this::onRecipeClicked);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundMerchantOffersPacket.class),
                this::onTradeOffersUpdated);
        TaskManagers.getToggleManager().register(TaskManagers.PREFIX_BUTTON_TOGGLE + "." + "drop-craft", dropCraft);
    }

    public void onCraftScreenInitialize(Event<Screen> event) {
        if (checkNull()) return;
        if (enable.get()) {
            if (event.context instanceof CraftingScreen craftingScreen) {
                addCraftingInventoryButton(craftingScreen);
            } else if (event.context instanceof InventoryScreen inventoryScreen) {
                if (!mc.gameMode.getPlayerMode().isCreative()) {
                    addInventoryButton(inventoryScreen);
                }
            } else if (event.context instanceof MerchantScreen merchantScreen) {
                addMerchantInformation(merchantScreen);
            }
        }
    }

    public void onRecipeClicked(Event<RecipeClickable> event) {
        if (!isLock()) {
            lastCrafted = event.context();
        }
    }

    @Getter
    private RecipeClickable lastCrafted;

    private boolean craftCurrentScreen() {
        if (checkNull() || !enable.get()) return false;

        if (ClientUtils.getScreen(mc) instanceof CraftingScreen craftingScreen) {
            placeLastCraftingRecipe(craftingScreen, true);
            return true;
        }
        if (ClientUtils.getScreen(mc) instanceof InventoryScreen inventoryScreen
                && !mc.gameMode.getPlayerMode().isCreative()) {
            placeLastCraftingRecipe(inventoryScreen, true);
            return true;
        }
        return false;
    }

    private boolean tradeCurrentScreen() {
        if (checkNull() || !enable.get()) return false;

        if (ClientUtils.getScreen(mc) instanceof MerchantScreen merchantScreen) {
            craftSelectedTrade(merchantScreen);
            return true;
        }
        return false;
    }

    public void craftSelectedTrade(MerchantScreen screen) {
        if (checkNull()) return;
        var access = MerchantScreenAccess.of(screen);
        int index = access.getSelectedIndex();
        var offers = screen.getMenu().getOffers();
        if (index < 0 || index >= offers.size()) return;
        InvTasks.getClickExecutor().execute(() -> {
            access.setSelectedIndex(index);
            return false;
        });

        MerchantOffer offer = offers.get(index);
        ItemStack output = offer.getResult();
        if (!output.isEmpty()) {
            int maxCraft = (int) Math.ceil((float) output.getMaxStackSize() / (float) output.getCount());
            maxCraft = Math.min(maxCraft, offer.getMaxUses() - offer.getUses());
            craftAtSlotIndex(screen, output, maxCraft, 2);
        }
    }

    private void onTradeOffersUpdated(Event<ClientboundMerchantOffersPacket> event) {
        if (checkNull()
                || !(ClientUtils.getScreen(mc) instanceof MerchantScreen screen)
                || screen.getMenu().containerId != event.context.getContainerId()) return;
        if (autoSelect.get()) {
            selectMatchingTrade(screen);
        }
    }

    private void selectMatchingTrade(MerchantScreen screen) {
        var items = autoSelectTrades.get();
        if (items.set().isEmpty()) return;
        var offers = screen.getMenu().getOffers();
        int lastDisabledIndex = -1;
        for (int index = 0; index < offers.size(); index++) {
            MerchantOffer offer = offers.get(index);
            if (items.test(offer.getCostA().getItem())
                    || items.test(offer.getCostB().getItem())
                    || items.test(offer.getResult().getItem())) {
                if (!offer.isOutOfStock()) {
                    MerchantScreenAccess.of(screen).selectIndexLocally(index);
                    return;
                }
                lastDisabledIndex = index;
            }
        }
        if (lastDisabledIndex >= 0) {
            MerchantScreenAccess.of(screen).selectIndexLocally(lastDisabledIndex);
        }
    }

    public void placeLastCraftingRecipe(
            AbstractContainerScreen<? extends AbstractCraftingMenu> craftingScreen, boolean doCraft) {
        // var recipeBook = craftingScreen.getRecipeBookWidget();
        RecipeClickable last = lastCrafted;
        if (last != null) {
            last.place(craftingScreen.getMenu(), true);
            if (doCraft) {
                int maxCraft = 64;

                for (Ingredient material : last.getIngredients()) {
                    for (ItemStack val :
                            RecipeTasks.streamIngredientOptions(material).toList()) {
                        maxCraft = Math.min(maxCraft, val.getMaxStackSize());
                    }
                }
                int slot = craftingScreen.getMenu().getResultSlot().getContainerSlot();
                craftAtSlotIndex(craftingScreen, getDisplayItemStack(), maxCraft, slot);
            }
        } else {
            logI18N("message.module.fast-craft.history-empty");
        }
    }

    public void craftAtSlotIndex(AbstractContainerScreen<?> screen, ItemStack resultItem, int maxCraft, int slot) {
        var handler = screen.getMenu();
        InvTasks.getClickExecutor().execute(() -> craftAtSlotIndex(handler, slot, dropCraft.get()));
    }

    public boolean craftAtSlotIndex(AbstractContainerMenu handler, int slot, boolean dropCraft) {
        if (mc.gameMode == null || mc.player == null || InvTasks.getCurrentHandler() != handler) {
            return false;
        }
        mc.gameMode.handleContainerInput(
                handler.containerId, slot, 1, dropCraft ? ContainerInput.THROW : ContainerInput.QUICK_MOVE, mc.player);
        return true;
    }

    @Getter
    boolean lock;

    private ItemStack getDisplayItemStack() {
        if (lastCrafted != null) {
            return lastCrafted.getResultItem();
        } else {
            return new ItemStack(Items.BARRIER);
        }
    }

    private ItemStack getLockItem() {
        if (lock) {
            return new ItemStack(Items.BARRIER);
        } else {
            return ItemStack.EMPTY;
        }
    }

    @Unique
    private void addCraftingInventoryButton(CraftingScreen screen) {
        HandledScreenAccess access = HandledScreenAccess.of(screen);
        DynamicSubScreenWidget recipeSubScreen =
                new DynamicSubScreenWidget(ValueAccessor.ofIgnore(access::getScreenX), ValueAccessor.ofIgnore(0));

        ELEMENT_FACTORY
                .createExecuteButton(
                        "widget.fast-craft.craft",
                        ButtonAction.run(() -> placeLastCraftingRecipe(screen, ScreenUtils.hasShiftDown())),
                        120,
                        screen.height / 2 - 25,
                        24,
                        12)
                .addToSub(recipeSubScreen);

        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-craft.lock",
                        ValueAccessor.of(() -> lock, (bl) -> lock = (boolean) bl),
                        95,
                        screen.height / 2 - 25,
                        24,
                        12)
                .addToSub(recipeSubScreen);
        Runnable toggle = HotKeyUtils.wrapFlagAsToggle("fast-craft.drop-craft", dropCraft);
        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-craft.toggle-drop",
                        ValueAccessor.of(dropCraft::get, (bl) -> {
                            if (bl != dropCraft.get()) {
                                toggle.run();
                            }
                        }),
                        120,
                        screen.height / 2 - 72,
                        24,
                        12)
                .addToSub(recipeSubScreen);

        createElement(
                        new SlotElement(this::getDisplayItemStack).setSlotFrame(false),
                        null,
                        null,
                        150,
                        access.getScreenY() + 56,
                        18,
                        18)
                .addToSub(recipeSubScreen);

        createElement(
                        new SlotElement(this::getLockItem)
                                .setInSlot(false)
                                .setSlotFrame(false)
                                .withRenderCondition(v -> isLock()),
                        null,
                        null,
                        150 + 10,
                        access.getScreenY() + 56 + 10,
                        7,
                        7)
                .setRenderHandler(new SlotElement(this::getLockItem)
                        .setInSlot(false)
                        .setSlotFrame(false)
                        .withRenderCondition(v -> isLock()))
                .addToSub(recipeSubScreen);

        access.addDrawableChildTo(recipeSubScreen);
    }

    @Unique
    private void addInventoryButton(InventoryScreen screen) {
        HandledScreenAccess access = HandledScreenAccess.of(screen);
        DynamicSubScreenWidget recipeSubScreen =
                new DynamicSubScreenWidget(ValueAccessor.ofIgnore(access::getScreenX), ValueAccessor.ofIgnore(0));

        ELEMENT_FACTORY
                .createExecuteButton(
                        "widget.fast-craft.craft",
                        ButtonAction.run(() -> placeLastCraftingRecipe(screen, ScreenUtils.hasShiftDown())),
                        150,
                        screen.height / 2 - 38,
                        24,
                        12)
                .addToSub(recipeSubScreen);

        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-craft.lock",
                        ValueAccessor.of(() -> lock, (bl) -> lock = (boolean) bl),
                        150,
                        screen.height / 2 - 25,
                        24,
                        12)
                .addToSub(recipeSubScreen);
        Runnable toggle = HotKeyUtils.wrapFlagAsToggle("fast-craft.drop-craft", dropCraft);
        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-craft.toggle-drop",
                        ValueAccessor.of(dropCraft::get, (bl) -> {
                            if (bl != dropCraft.get()) {
                                toggle.run();
                            }
                        }),
                        150,
                        screen.height / 2 - 72,
                        24,
                        12)
                .addToSub(recipeSubScreen);

        createElement(
                        new SlotElement(this::getDisplayItemStack)
                                .setSlotFrame(false)
                                .setInSlot(false),
                        null,
                        null,
                        132,
                        access.getScreenY() + 55,
                        18,
                        18)
                .addToSub(recipeSubScreen);

        createElement(
                        new SlotElement(this::getLockItem)
                                .setInSlot(false)
                                .setSlotFrame(false)
                                .withRenderCondition(v -> isLock()),
                        null,
                        null,
                        132 + 10,
                        access.getScreenY() + 55 + 10,
                        7,
                        7)
                .setRenderHandler(new SlotElement(this::getLockItem)
                        .setInSlot(false)
                        .setSlotFrame(false)
                        .withRenderCondition(v -> isLock()))
                .addToSub(recipeSubScreen);

        access.addDrawableChildTo(recipeSubScreen);
    }

    private void addMerchantInformation(MerchantScreen merchantScreen) {
        var access = HandledScreenAccess.of(merchantScreen);
        access.addDrawableChildTo(new TradeInformationSubScreen(
                access.getScreenX(), access.getScreenY(), (MerchantScreen) merchantScreen));
    }
}
