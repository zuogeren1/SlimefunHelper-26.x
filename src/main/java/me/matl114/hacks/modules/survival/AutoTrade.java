package me.matl114.hacks.modules.survival;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import me.matl114.accessors.access.MerchantScreenAccess;
import me.matl114.accessors.events.EntityAccess;
import me.matl114.accessors.interfaces.EntityInventory;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.Render3D;
import me.matl114.events.impl.SlotUpdate;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.EntryPairList;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.interact.ContainerEntityManager;
import me.matl114.hacks.utils.move.AdjustmentSchedular;
import me.matl114.hacks.utils.move.PathingSchedular;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.MathUtils;
import me.matl114.utils.algorithms.StateMachine;
import me.matl114.utils.algorithms.TspApprox;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

public class AutoTrade extends BaseModule {
    private static final double FAR_FROM_ANCHOR = 256.0D;
    private static final int ROUND_REFRESH_TICKS = 20;
    private static final int STORE_RESCAN_TICKS = 200;
    private static final int SUPPLY_RETRY_TICKS = 600;
    /** Entity metadata key (under this module) of a villager's last trade time, wall-clock milliseconds. */
    private static final String KEY_TRADE_TIME = "slimefunhelper:auto-trade/last-time";
    /**
     * Below this many loose emeralds PATH crafts blocks and STORE without blocks waits for supply; a villager's emerald
     * cost is capped at it.
     */
    private static final int LOW_EMERALDS = 64;

    private static final TourPlanner TOUR_PLANNER = AutoTrade::tspOrder;

    public AutoTrade() {
        super("AutoTrade");
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "survival-interact-utils.auto-trade");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final NBTRef<EntryPairList<VillagerProfession, Item>> trades = builder(
                    root.add("trades"), EntryPairList.<VillagerProfession, Item>entryParameter())
            .defaultValue(new EntryPairList<VillagerProfession, Item>(
                    "widget.auto-trade.profession",
                    "widget.auto-trade.item",
                    BuiltInRegistries.VILLAGER_PROFESSION,
                    BuiltInRegistries.ITEM,
                    List.of(Pair.of(
                            BuiltInRegistries.VILLAGER_PROFESSION.getValue(VillagerProfession.CLERIC), Items.EXPERIENCE_BOTTLE))))
            .build();

    public final FlagRef skipRaisedPrice = builder(root.add("skip-raised-price"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef buyGoods =
            builder(root.add("buy-goods"), Boolean.class).defaultValue(true).build();

    public final FlagRef sellGoods =
            builder(root.add("sell-goods"), Boolean.class).defaultValue(false).build();

    /** Closes a traded screen in manual use (enable only); with automation on a traded screen is always closed. */
    public final FlagRef autoClose =
            builder(root.add("auto-close"), Boolean.class).defaultValue(false).build();

    public final ModulePath automation = root.add("automation");

    public final FlagRef automationEnable =
            flagBuilder(automation.addEnable()).defaultValue(false).build();

    public final KeyBindRef autoHotkey = toggleHotkey(
                    automation.addHotkey(), new MultiKeyBind(), automation.addEnable())
            .build();

    /** Villager refresh time in ticks. */
    public final IntRef refreshTime = intBuilder(automation.add("refresh-time"))
            .defaultValue(2400)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef searchRadius = intBuilder(automation.add("search-radius"))
            .defaultValue(32)
            .validator(Configs.INT_POSITIVE)
            .build();

    /** Blocks a workstation stands on, as in AutoLibrarian; they mark the workstation instead of its POI state. */
    public final NBTRef<EntrySet<Block>> workstationDownBlocks = builder(
                    automation.add("work-station-down-block"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.BLOCK, List.of(Blocks.MAGMA_BLOCK, Blocks.OAK_FENCE)))
            .build();

    public final IntRef emeraldBlockAmount = intBuilder(automation.add("emerald-block-amount"))
            .defaultValue(192)
            .validator(Configs.INT_POSITIVE)
            .build();

    private final PathingSchedular pathingSchedular = new PathingSchedular();
    private final AdjustmentSchedular adjustmentSchedular = new AdjustmentSchedular();
    private final ContainerEntityManager entityManager = new ContainerEntityManager();

    // The start; centre of the villager search and storage. Kept over disconnects, cleared when automation or the
    // module
    // is turned off.
    private BlockPos anchor;
    private List<RoundTarget> roundTargets;
    private List<Pair<VillagerProfession, Item>> roundTradeSnapshot = List.of();
    private boolean clicking;
    /** Set when the craft result is shift-clicked; cleared by onCraftResynced when the server's result arrives. */
    private boolean waitingResyncInv;

    /** PAUSE goes to PATH every ROUND_REFRESH_TICKS; marked ready when PAUSE is entered. */
    private final TimerExecutor pauseTimer = new TimerExecutor();
    /** While STORE waits with a full inventory, the containers are rescanned every STORE_RESCAN_TICKS. */
    private final TimerExecutor storeRescanTimer = new TimerExecutor();
    /** True when STORE found no emerald blocks in any container; PAUSE retries STORE every SUPPLY_RETRY_TICKS. */
    private boolean waitingSupply;
    /** Measures the delay between entering the supply wait and retrying STORE. */
    private final TimerExecutor supplyRetryTimer = new TimerExecutor();
    /** Measures WAIT_VILLAGER_REFRESH, from entering it to refresh-time ticks later. */
    private final TimerExecutor villagerRefreshTimer = new TimerExecutor();

    private boolean farWarned;

    private boolean storeWarned;
    private final StateMachine machine = createStateMachine();

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.interact.interact-all.use-argument", 0, dblank, dx, dy));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundMerchantOffersPacket.class),
                this::onMerchantOffersUpdated);
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(Listener.getSlotUpdatePoint(), this::onSlotUpdate);
        automationEnable.addUpdateListener(on -> {
            if (!on && !enable.get()) {
                resetAll();
            }
        });
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        if (!automationEnable.get()) {
            resetAll();
        }
    }

    /**
     * Trading on an opened villager screen runs while either {@code enable} or {@code automation.enable} is on;
     * everything else (anchor, pathing, the state machine) is controlled by {@code automation.enable} alone.
     */
    private boolean isTradingActive() {
        return enable.get() || automationEnable.get();
    }

    /**
     * Resets everything when both switches are off; called from the switch events (enable off, automation off), which
     * may come outside the game.
     */
    private void resetAll() {
        if (!checkNull()) {
            // end a villager session of automation before it is cleared
            closeFinishedMerchantScreen();
        }
        clearState();
        clearTradeTimes();
        clicking = false;
        waitingResyncInv = false;
    }

    private void clearState() {
        anchor = null;
        clearRunState();
    }

    private void clearRunState() {
        entityManager.clear();
        pathingSchedular.disable();
        resetRound();
        machine.setState(Stage.PAUSE.ordinal());
        waitingSupply = false;
        farWarned = false;
        storeWarned = false;
    }

    private void onServerLeave() {
        clearRunState();
        clicking = false;
        waitingResyncInv = false;
    }

    private void onRender(Event<Render3D> event) {
        if (automationEnable.get()) {
            pathingSchedular.renderPathing(event);
            adjustmentSchedular.renderAdjustment(event);
        }
    }

    private void onPreInputEvent(Event<Void> event) {
        if (checkNull()) {
            return;
        }
        if (!automationEnable.get()) {
            if (anchor != null) {
                // automation was just turned off: end its villager session, then drop its state
                closeFinishedMerchantScreen();
                clearState();
            }
            return;
        }
        if (anchor == null && !startAutomation()) {
            return;
        }
        // sessions exist only in automation: their screens are closed before the entity manager sends the next one
        closeFinishedMerchantScreen();
        entityManager.tick(isInventoryBusy());
        // a click batch or an inventory resync is still running: no transition until it is done
        if (clicking || waitingResyncInv) {
            return;
        }
        machine.step();
    }

    private boolean startAutomation() {
        if (!BaritoneHooks.getInstance().isBaritoneAPISupported()) {
            logI18N("message.module.auto-trade.no-baritone");
            automationEnable.set(false);
            return false;
        }
        anchor = mc.player.blockPosition();
        return true;
    }

    private boolean isAwayFromAnchor() {
        if (anchor == null) {
            return false;
        }
        double dx = mc.player.getX() - (anchor.getX() + 0.5D);
        double dz = mc.player.getZ() - (anchor.getZ() + 0.5D);
        return dx * dx + dz * dz > FAR_FROM_ANCHOR * FAR_FROM_ANCHOR;
    }

    private void onMerchantOffersUpdated(Event<ClientboundMerchantOffersPacket> event) {
        if (checkNull()
                || !isTradingActive()
                || !(ClientUtils.getScreen(mc) instanceof MerchantScreen screen)
                || screen.getMenu().containerId != event.context().getContainerId()) {
            return;
        }

        MerchantMenu handler = screen.getMenu();
        // every offers packet is handled, so the same screen trades again when the villager resends its offers
        // (restock, level up); clicking keeps one batch at a time
        if (clicking
                || !(screen instanceof EntityInventory<?> inventory)
                || !(inventory.getOwner() instanceof Villager villager)) {
            return;
        }

        VillagerProfession profession = villager.getVillagerData().profession().value();
        EntryPairList<VillagerProfession, Item> configuredTrades = trades.get();
        if (!configuredTrades.containsFirst(profession)) {
            return;
        }
        if (InventoryUtils.findPlayerItem(ItemStack::isEmpty, InventoryUtils.getPlayerBackpackSize(), false, true)
                == null) {
            return;
        }

        List<Item> listedItems = configuredTrades.getSeconds(profession);
        List<Integer> offerIndices = new ArrayList<>();
        // emeralds all remaining uses of the wanted offers cost at their current price
        int emeraldCost = 0;
        for (int index = 0; index < handler.getOffers().size(); index++) {
            MerchantOffer offer = handler.getOffers().get(index);
            if (!offer.isOutOfStock()
                    && (!skipRaisedPrice.get()
                            || offer.getCostA().getCount()
                                    <= offer.getBaseCostA().getCount())
                    && matchesConfiguredTrade(offer, listedItems)) {
                emeraldCost += (offer.getMaxUses() - offer.getUses()) * emeraldPrice(offer);
                if (hasRequiredBuyItems(offer)) {
                    offerIndices.add(index);
                }
            }
        }

        // capped at LOW_EMERALDS, the most STORE asks for before it stops waiting for supply: a dearer villager is
        // traded as far as the emeralds go instead of sending automation back and forth
        if (automationEnable.get() && Math.min(emeraldCost, LOW_EMERALDS) > countMainItem(Items.EMERALD)) {
            // not enough for every remaining trade: leave it untraded (no trade time, so it is still due and opened
            // again later; the session screen is closed); in PATH go to CRAFT, which crafts emerald blocks or, with
            // none or no room for the output, goes to GO_STORE in the same tick. This handler runs outside
            // machine.step().
            if (currentStage() == Stage.PATH) {
                machine.setState(Stage.CRAFT.ordinal());
            }
            return;
        }
        submitTradeBatch(screen, handler, villager, offerIndices);
    }

    /** A traded screen is closed in automation, otherwise when auto-close is on. */
    private void closeTradedScreen(MerchantScreen screen, MerchantMenu handler) {
        if ((automationEnable.get() || autoClose.get()) && isTradeScreenCurrent(screen, handler)) {
            InvTasks.closeServerScreen();
        }
    }

    /** The emeralds one use of the offer costs at its current (displayed) price. */
    private static int emeraldPrice(MerchantOffer offer) {
        int price = 0;
        ItemStack first = offer.getCostA();
        if (first.is(Items.EMERALD)) {
            price += first.getCount();
        }
        ItemStack second = offer.getCostB();
        if (second.is(Items.EMERALD)) {
            price += second.getCount();
        }
        return price;
    }

    private boolean matchesConfiguredTrade(MerchantOffer offer, List<Item> listedItems) {
        for (Item item : listedItems) {
            if (buyGoods.get() && offer.getResult().is(item)) {
                return true;
            }
            if (sellGoods.get()
                    && (offer.getCostA().is(item)
                            || offer.getCostB().is(item))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasRequiredBuyItems(MerchantOffer offer) {
        if (!hasMainItem(offer.getCostA().getItem())) {
            return false;
        }
        return offer.getCostB().isEmpty()
                || hasMainItem(offer.getCostB().getItem());
    }

    private boolean hasMainItem(Item item) {
        return InventoryUtils.findPlayerItem(s -> s.is(item), InventoryUtils.getPlayerBackpackSize(), false, false)
                != null;
    }

    private void submitTradeBatch(
            MerchantScreen screen, MerchantMenu handler, Villager villager, List<Integer> offerIndices) {
        clicking = true;
        for (int index : offerIndices) {
            MerchantOffer offer = handler.getOffers().get(index);
            boolean hasSecondBuyItem = !offer.getCostB().isEmpty();
            InvTasks.getClickExecutor().execute(() -> {
                if (!isTradeScreenCurrent(screen, handler)) {
                    return false;
                }
                MerchantScreenAccess.of(screen).setSelectedIndex(index);
                return true;
            });
            InvTasks.getClickExecutor().execute(() -> clickTradeSlot(screen, handler, 2));
            InvTasks.getClickExecutor().execute(() -> clickTradeSlot(screen, handler, 0));
            if (hasSecondBuyItem) {
                InvTasks.getClickExecutor().execute(() -> clickTradeSlot(screen, handler, 1));
            }
        }

        markTradeTime(villager);
        // after the batch's clicks: release clicking and close the screen in a later main thread task
        InvTasks.getClickExecutor().execute(() -> {
            mc.execute(() -> {
                clicking = false;
                closeTradedScreen(screen, handler);
            });
            return false;
        });
    }

    private boolean clickTradeSlot(MerchantScreen screen, MerchantMenu handler, int slot) {
        if (!isTradeScreenCurrent(screen, handler)) {
            return false;
        }
        mc.gameMode.handleContainerInput(handler.containerId, slot, 0, ContainerInput.QUICK_MOVE, mc.player);
        return true;
    }

    private boolean isTradeScreenCurrent(MerchantScreen screen, MerchantMenu handler) {
        return isTradingActive()
                && mc.player != null
                && ClientUtils.getScreen(mc) == screen
                && InvTasks.getCurrentServerScreenHandler(mc.player) == handler;
    }

    /**
     * Trade times live in the villager entity's metadata, so they last as long as the client entity does (not over
     * an unload or a reconnect).
     */
    private void markTradeTime(Villager villager) {
        EntityAccess.of(villager).getMetadata().put(this, KEY_TRADE_TIME, System.currentTimeMillis());
    }

    @Nullable
    public Long getTradeTime(Entity entity) {
        return EntityAccess.of(entity).getMetadata().get(this, KEY_TRADE_TIME);
    }

    /** Removes the trade times of the loaded villagers (a null value removes the key). */
    private void clearTradeTimes() {
        if (mc.level == null) {
            return;
        }
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof Villager) {
                EntityAccess.of(entity).getMetadata().put(this, KEY_TRADE_TIME, null);
            }
        }
    }

    /** PATH crafts blocks when emeralds run low (a villager refused for want of emeralds sets CRAFT directly). */
    private boolean shouldCraftEmeralds() {
        return countMainItem(Items.EMERALD_BLOCK) > 0 && countMainItem(Items.EMERALD) < LOW_EMERALDS;
    }

    /** Submits crafting one stack of emerald blocks; false when there is none or no room for nine emeralds. */
    private boolean submitEmeraldCraft() {
        InventoryMenu handler = mc.player.inventoryMenu;
        int emeraldBlockSlot = -1;
        for (int slot = 9; slot <= 44; slot++) {
            if (handler.getSlot(slot).getItem().is(Items.EMERALD_BLOCK)) {
                emeraldBlockSlot = slot;
                break;
            }
        }
        if (emeraldBlockSlot < 0) {
            return false;
        }

        int blockSlot = emeraldBlockSlot;
        // the stack goes to the grid through this hotbar slot (number key), which is empty afterwards and takes back
        // the blocks split off
        int hotbar = hotbarIndexOf(blockSlot);
        boolean viaHotbar = hotbar < 0;
        if (viaHotbar) {
            hotbar = swapHotbarIndex(handler);
        }
        if (emeraldRoomExcept(hotbar) < 9) {
            return false;
        }

        clicking = true;
        InvTasks.getClickExecutor().execute(() -> {
            if (!isPlayerScreenCurrent(handler) && isTradingActive() && mc.player != null) {
                InvTasks.closeServerScreen();
            }
            return false;
        });
        // the grid must hold nothing but the emerald blocks
        for (int gridSlot = 1; gridSlot <= 4; gridSlot++) {
            if (!handler.getSlot(gridSlot).getItem().isEmpty()) {
                queuePlayerClick(handler, gridSlot, 0, ContainerInput.QUICK_MOVE);
            }
        }
        int hotbarKey = hotbar;
        if (viaHotbar) {
            queuePlayerClick(handler, blockSlot, hotbarKey, ContainerInput.SWAP);
        }
        queuePlayerClick(handler, 1, hotbarKey, ContainerInput.SWAP);
        // shift-clicking the result crafts until the grid is empty and vanilla drops the output that does not fit:
        // while blocks x 9 emeralds do not fit, split half off (right-click) and put it back in the hotbar slot
        InvTasks.getClickExecutor().execute(() -> {
            if (!isPlayerScreenCurrent(handler)) {
                return false;
            }
            int backSlot = InventoryMenu.USE_ROW_SLOT_START + hotbarKey;
            while (handler.getSlot(1).getItem().is(Items.EMERALD_BLOCK)
                    && handler.getSlot(1).getItem().getCount() * 9 > emeraldRoomExcept(hotbarKey)) {
                int count = handler.getSlot(1).getItem().getCount();
                // one block that does not fit goes back whole (left-click) instead of splitting
                mc.gameMode.handleContainerInput(
                        handler.containerId, 1, count == 1 ? 0 : 1, ContainerInput.PICKUP, mc.player);
                mc.gameMode.handleContainerInput(handler.containerId, backSlot, 0, ContainerInput.PICKUP, mc.player);
            }
            return true;
        });
        // the craft happens on the server only (recipes are server side): onSlotUpdate waits for the server's result
        // slot update and then calls onCraftResynced.
        InvTasks.getClickExecutor().execute(() -> {
            if (!isPlayerScreenCurrent(handler)) {
                clicking = false;
                return false;
            }
            waitingResyncInv = true;
            mc.gameMode.handleContainerInput(handler.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
            return true;
        });
        return true;
    }

    /**
     * The server sends result slot 0 on every grid change (CraftingMenu.updateResult); the shift-click crafts
     * until the grid is empty, so an empty result for the player screen (or a full sync) ends the craft.
     */
    private void onSlotUpdate(Event<SlotUpdate> event) {
        SlotUpdate update = event.context();
        if (!waitingResyncInv || mc.player == null || update.getSyncId() != mc.player.inventoryMenu.containerId) {
            return;
        }
        if (update.isFullSync()
                || (update.contains(InventoryMenu.RESULT_SLOT)
                        && update.getUpdateStack(InventoryMenu.RESULT_SLOT)
                                .isEmpty())) {
            onCraftResynced();
        }
    }

    /**
     * Called from onSlotUpdate (outside machine.step()): releases the click gate and goes from CRAFT straight to PATH.
     * The emerald slots follow in the same server batch, so they are applied before the next tick.
     */
    private void onCraftResynced() {
        waitingResyncInv = false;
        clicking = false;
        if (currentStage() == Stage.CRAFT) {
            machine.setState(Stage.PATH.ordinal());
        }
    }

    /** The hotbar index (number key) of a player screen slot, or -1 for a main inventory slot. */
    private static int hotbarIndexOf(int slot) {
        return slot >= InventoryMenu.USE_ROW_SLOT_START && slot < InventoryMenu.USE_ROW_SLOT_END
                ? slot - InventoryMenu.USE_ROW_SLOT_START
                : -1;
    }

    /** An empty hotbar slot to swap through, else the last one. */
    private static int swapHotbarIndex(InventoryMenu handler) {
        for (int index = 0; index < 9; index++) {
            if (handler.getSlot(InventoryMenu.USE_ROW_SLOT_START + index)
                    .getItem()
                    .isEmpty()) {
                return index;
            }
        }
        return 8;
    }

    private void queuePlayerClick(InventoryMenu handler, int slot, int button, ContainerInput action) {
        InvTasks.getClickExecutor().execute(() -> {
            if (!isPlayerScreenCurrent(handler)) {
                return false;
            }
            mc.gameMode.handleContainerInput(handler.containerId, slot, button, action, mc.player);
            return true;
        });
    }

    private boolean isPlayerScreenCurrent(InventoryMenu handler) {
        return isTradingActive() && mc.player != null && InvTasks.getCurrentServerScreenHandler(mc.player) == handler;
    }

    private int countMainItem(Item item) {
        return (int) InventoryUtils.computePlayerInventory(
                s -> {
                    if (s.is(item)) {
                        return (double) s.getCount();
                    }
                    return null;
                },
                InventoryUtils.getPlayerBackpackSize(),
                false);
    }

    /**
     * Emeralds the main inventory can still take (empty slots and room in emerald stacks), without the hotbar slot
     * that takes back split-off blocks.
     */
    private int emeraldRoomExcept(int hotbarIndex) {
        int room = 0;
        for (int index = 0; index < InventoryUtils.getPlayerBackpackSize(); index++) {
            ItemStack stack = mc.player.getInventory().getItem(index);
            if (index == hotbarIndex) {
                continue;
            }
            if (stack.isEmpty()) {
                room += Items.EMERALD.getDefaultMaxStackSize();
            } else if (stack.is(Items.EMERALD)) {
                room += stack.getMaxStackSize() - stack.getCount();
            }
        }
        return room;
    }

    private int emptyMainSlots() {
        return (int) InventoryUtils.computePlayerInventory(
                s -> {
                    if (s.isEmpty()) {
                        return 1.0D;
                    } else {
                        return null;
                    }
                },
                InventoryUtils.getPlayerBackpackSize(),
                true);
    }

    /**
     * Takes emerald blocks from an open replenish container up to emerald-block-amount. Enough taken (or no room):
     * closes it and returns true, so the container stays a replenish source; false only when it has no emerald
     * blocks left (PathingSchedular then drops it as a source).
     */
    private boolean replenishEmeraldBlocks(AbstractContainerScreen<?> screen) {
        Container topInventory = InventoryUtils.getTopInventory(screen);
        int actionLimit = SchedularSettings.INSTANCE.defaultInventoryActionPerTick.get();
        for (int slot = 0; slot < topInventory.getContainerSize(); slot++) {
            if (countMainItem(Items.EMERALD_BLOCK) >= emeraldBlockAmount.get() || emptyMainSlots() == 0) {
                screen.onClose();
                return true;
            }
            if (topInventory.getItem(slot).is(Items.EMERALD_BLOCK)) {
                if (actionLimit <= 0) {
                    return true;
                }
                mc.gameMode.handleContainerInput(
                        screen.getMenu().containerId, slot, 0, ContainerInput.QUICK_MOVE, mc.player);
                actionLimit--;
            }
        }
        if (!hasMoreEmeraldBlocks(topInventory)) {
            return false;
        }
        if (countMainItem(Items.EMERALD_BLOCK) >= emeraldBlockAmount.get() || emptyMainSlots() == 0) {
            screen.onClose();
        }
        return true;
    }

    private boolean hasMoreEmeraldBlocks(Container inventory) {
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (inventory.getItem(slot).is(Items.EMERALD_BLOCK)) {
                return true;
            }
        }
        return false;
    }

    /**
     * At most one empty main slot. Only trade products are stored, so when the rest is not one STORE cannot help and
     * waits there with the no-storage warning.
     */
    private boolean isInventoryFull() {
        return emptyMainSlots() <= 1;
    }

    /**
     * Blocks still being crafted count: the client knows no recipes (they are server side), so after the result
     * shift-click the blocks stay in the grid until the server's slot updates bring the emeralds.
     */
    private boolean needsEmeralds() {
        return countMainItem(Items.EMERALD_BLOCK) + craftingEmeraldBlocks() == 0 && countMainItem(Items.EMERALD) == 0;
    }

    /** Emerald blocks in the 2x2 crafting grid and on the cursor of the player screen. */
    private int craftingEmeraldBlocks() {
        InventoryMenu handler = mc.player.inventoryMenu;
        int count = 0;
        for (int slot = 1; slot <= 4; slot++) {
            ItemStack stack = handler.getSlot(slot).getItem();
            if (stack.is(Items.EMERALD_BLOCK)) {
                count += stack.getCount();
            }
        }
        ItemStack cursor = handler.getCarried();
        return cursor.is(Items.EMERALD_BLOCK) ? count + cursor.getCount() : count;
    }

    private boolean shouldDischargeAtStore() {
        return currentStage() == Stage.STORE
                && InventoryUtils.findPlayerItem(
                                this::canDischargeStack, InventoryUtils.getPlayerBackpackSize(), false, true)
                        != null
                && pathingSchedular.canStoreMore();
    }

    private boolean shouldReplenishAtStore() {
        return currentStage() == Stage.STORE
                && countMainItem(Items.EMERALD_BLOCK) < emeraldBlockAmount.get()
                && emptyMainSlots() > 0
                && !pathingSchedular.replenishSource().isEmpty();
    }

    /** Only trade products are stored: bought items of the trade list, never what is sold to villagers. */
    private boolean canDischargeStack(ItemStack stack) {
        if (stack.isEmpty() || !buyGoods.get() || isConfiguredSellItem(stack.getItem())) {
            return false;
        }
        List<Pair<VillagerProfession, Item>> configuredTrades =
                roundTargets == null ? trades.get().entryList() : roundTradeSnapshot;
        return configuredTrades.stream().anyMatch(pair -> stack.is(pair.getSecond()));
    }

    private boolean holdsOnlyTradeProducts(Container inventory) {
        List<Pair<VillagerProfession, Item>> configuredTrades = trades.get().entryList();
        boolean any = false;
        for (ItemStack stack : InventoryUtils.iterable(inventory)) {
            if (stack.isEmpty()) {
                continue;
            }
            if (configuredTrades.stream().noneMatch(pair -> stack.is(pair.getSecond()))) {
                return false;
            }
            any = true;
        }
        return any;
    }

    private boolean isConfiguredSellItem(Item item) {
        if (!sellGoods.get()) {
            return false;
        }
        List<Pair<VillagerProfession, Item>> configuredTrades =
                roundTargets == null ? trades.get().entryList() : roundTradeSnapshot;
        return configuredTrades.stream().anyMatch(pair -> pair.getSecond() == item);
    }

    private void buildRound() {
        roundTradeSnapshot = List.copyOf(trades.get().entryList());
        List<RoundTarget> candidates = new ArrayList<>();
        for (Villager villager : mc.level.getEntities(
                EntityTypes.VILLAGER, new AABB(anchor).inflate(searchRadius.get()), entity -> true)) {
            if (!EntityUtils.isEntityValid(villager)) {
                continue;
            }
            VillagerProfession profession =
                    villager.getVillagerData().profession().value();
            if (!roundTradeSnapshot.stream().anyMatch(pair -> pair.getFirst().equals(profession))) {
                continue;
            }
            if (!isTradeDue(villager)) {
                continue;
            }

            BlockPos workstation = findWorkstation(villager);
            if (workstation == null) {
                continue;
            }
            BlockPos standPoint = findStandPoint(villager, workstation);
            if (standPoint == null) {
                continue;
            }
            candidates.add(new RoundTarget(villager, standPoint));
        }

        List<BlockPos> points = candidates.stream().map(RoundTarget::point).toList();
        List<Integer> order = TOUR_PLANNER.order(anchor, points);
        roundTargets = order.stream().map(candidates::get).toList();
    }

    /**
     * Whether the villager has no trade time within the refresh time. Trade times are wall-clock milliseconds;
     * refresh-time is in ticks of 50 ms. A villager traded (or that did not respond) this round is no longer due.
     */
    private boolean isTradeDue(Villager villager) {
        Long tradeTime = getTradeTime(villager);
        return tradeTime == null || tradeTime < System.currentTimeMillis() - refreshTime.get() * 50L;
    }

    /**
     * The block the player stands on to trade: one block outward from the workstation (the side away from the
     * villager; in a trading hall the workstation sits between the villager and the aisle), at the workstation's level
     * or up to two blocks below it. A hall built this way always lets the player reach the villager from there; null
     * (the villager is skipped) when that column has no foothold.
     */
    @Nullable
    private BlockPos findStandPoint(Villager villager, BlockPos workstation) {
        Direction front =
                MathUtils.getHorizontalFacing(Vec3.atCenterOf(workstation).subtract(villager.position()));
        BlockPos column = workstation.relative(front);
        for (int dy = 0; dy >= -2; dy--) {
            BlockPos standPos = column.above(dy);
            if (PathingSchedular.isStandablePos(standPos)) {
                return standPos;
            }
        }
        return null;
    }

    /**
     * The villager's workstation: a block next to it, at its feet level (a hall where the workstation stands level with
     * the villager) or one below (the villager stands on a raised block), standing on one of the work-station-down-block
     * blocks, with air above.
     */
    private BlockPos findWorkstation(Villager villager) {
        EntrySet<Block> downBlocks = workstationDownBlocks.get();
        for (BlockPos base : List.of(villager.blockPosition(), villager.getOnPos())) {
            for (Direction direction : MathUtils.HORIZONTALS) {
                BlockPos workstation = base.relative(direction);
                if (downBlocks.test(mc.level.getBlockState(workstation.below()).getBlock())
                        && mc.level.getBlockState(workstation.above()).isAir()) {
                    return workstation;
                }
            }
        }
        return null;
    }

    private IPathGoal processGoal() {
        Stage stage = currentStage();
        if (stage == Stage.PATH) {
            // a villager is still being opened or traded with: only the path already submitted is finished, the next
            // stand point is submitted once that interaction is over
            if (isInteractionPending()) {
                return pathingSchedular.engine().getCurrentGoal();
            }
            RoundTarget next = nextTarget();
            if (next == null) {
                return null;
            }
            if (TargetSelector.INSTANCE.isWithinAttackRange(mc.player.position(), next.villager())) {
                return currentGoalOr(next);
            }

            IPathGoal goal = new GoalBlockPos(next.point());
            if (goal.isInGoal(mc.player.position())) {
                return null;
            }
            lastRoundGoal = goal;
            return goal;
        }
        if (stage == Stage.GO_STORE) {
            return isAtAnchor() ? null : anchorGoal();
        }
        if (stage == Stage.CRAFT) {
            // finish the path already submitted, submit no new point
            return pathingSchedular.engine().getCurrentGoal();
        }
        return null;
    }

    private GoalNear anchorGoal() {
        return new GoalNear(anchor, 1.0D);
    }

    private boolean isAtAnchor() {
        if (anchor == null || mc.player == null) {
            return false;
        }
        Vec3 center = Vec3.atBottomCenterOf(anchor);
        Vec3 playerPos = mc.player.position();
        double dx = center.x - playerPos.x;
        double dz = center.z - playerPos.z;
        return anchorGoal().isInGoal(playerPos)
                || Math.abs(center.y - playerPos.y) < 2.5D && dx * dx + dz * dz <= 1.5D * 1.5D;
    }

    private IPathGoal lastRoundGoal;

    private RoundTarget firstInRangeDue() {
        if (roundTargets == null) {
            return null;
        }
        for (RoundTarget target : roundTargets) {
            if (EntityUtils.isEntityValid(target.villager())
                    && isTradeDue(target.villager())
                    && TargetSelector.INSTANCE.isWithinAttackRange(mc.player.position(), target.villager())) {
                return target;
            }
        }
        return null;
    }

    private RoundTarget nextTarget() {
        if (roundTargets == null) {
            return null;
        }
        for (RoundTarget target : roundTargets) {
            if (EntityUtils.isEntityValid(target.villager()) && isTradeDue(target.villager())) {
                return target;
            }
        }
        return null;
    }

    private IPathGoal currentGoalOr(RoundTarget fallback) {
        IPathGoal currentGoal = pathingSchedular.engine().getCurrentGoal();
        if (currentGoal != null) {
            return currentGoal;
        }
        return lastRoundGoal != null ? lastRoundGoal : new GoalBlockPos(fallback.point());
    }

    private Vec3 adjustmentCenter() {
        if (mc.player == null) {
            return null;
        }
        IPathGoal goal = pathingSchedular.engine().getCurrentGoal();
        if (goal == null) {
            return null;
        }
        Vec3 point = goal.sample();
        if (point == null || mc.player.position().distanceToSqr(point) > 4.0D) {
            return null;
        }
        return Vec3.atBottomCenterOf(BlockPos.containing(point));
    }

    public boolean isInventoryBusy() {
        return clicking;
    }

    private void resetRound() {
        roundTargets = null;
        roundTradeSnapshot = List.of();
        lastRoundGoal = null;
    }

    private StateMachine createStateMachine() {
        StateMachine.StateAction[] actions = new StateMachine.StateAction[Stage.values().length];
        actions[Stage.PATH.ordinal()] = machine -> pathAction(machine).ordinal();
        actions[Stage.PAUSE.ordinal()] = machine -> pauseAction(machine).ordinal();
        actions[Stage.GO_STORE.ordinal()] = machine -> goStoreAction(machine).ordinal();
        actions[Stage.STORE.ordinal()] = machine -> storeAction(machine).ordinal();
        actions[Stage.CRAFT.ordinal()] = machine -> craftAction(machine).ordinal();
        actions[Stage.WAIT_VILLAGER_REFRESH.ordinal()] =
                machine -> waitVillagerRefreshAction(machine).ordinal();
        StateMachine machine = new StateMachine(Stage.PAUSE.ordinal(), this::onTickStateUpdate, actions);
        machine.registerListener(Stage.PAUSE.ordinal(), entering -> {
            if (entering) {
                entityManager.clear();
                // Baritone stops, but the schedular keeps its containers so the next STORE needs no rescan
                pathingSchedular.engine().sumitGoal(null);
                PathingSchedular.ensureEnd(pathingSchedular);
                resetRound();
                pauseTimer.mark(-ROUND_REFRESH_TICKS);
                if (waitingSupply) {
                    supplyRetryTimer.mark();
                }
            }
        });
        machine.registerListener(Stage.STORE.ordinal(), entering -> {
            if (entering) {
                storeRescanTimer.mark();
                storeWarned = false;
            }
        });
        machine.registerListener(Stage.WAIT_VILLAGER_REFRESH.ordinal(), entering -> {
            if (entering) {
                villagerRefreshTimer.mark();
            }
        });
        return machine;
    }

    private int onTickStateUpdate(StateMachine machine, int state) {
        if (state != Stage.PAUSE.ordinal() && isAwayFromAnchor()) {
            // far away the containers are forgotten and scanned again on return
            pathingSchedular.disable();
            return Stage.PAUSE.ordinal();
        }
        return state;
    }

    private Stage currentStage() {
        return Stage.values()[machine.getState()];
    }

    private Stage pauseAction(StateMachine machine) {
        machine.markForEndState();
        if (isAwayFromAnchor()) {
            if (!farWarned) {
                farWarned = true;
                logI18N("message.module.auto-trade.far-from-anchor");
            }
            return Stage.PAUSE;
        }
        farWarned = false;
        if (isInventoryBusy() || entityManager.isBusy()) {
            return Stage.PAUSE;
        }
        if (waitingSupply) {
            if (!supplyRetryTimer.run(SUPPLY_RETRY_TICKS)) {
                return Stage.PAUSE;
            }
            // Reset makes the schedular scan and open every container again in case the supply was refilled.
            pathingSchedular.reset();
            return Stage.STORE;
        }
        return pauseTimer.run(ROUND_REFRESH_TICKS) ? Stage.PATH : Stage.PAUSE;
    }

    /** Refresh-time is configured in ticks, with the config read every tick. */
    private Stage waitVillagerRefreshAction(StateMachine machine) {
        machine.markForEndState();
        return villagerRefreshTimer.run(refreshTime.get()) ? Stage.PATH : Stage.WAIT_VILLAGER_REFRESH;
    }

    private Stage pathAction(StateMachine machine) {
        machine.markForEndState();
        // The round is planned when PATH starts (from PAUSE or WAIT_VILLAGER_REFRESH; CRAFT keeps the round); with no
        // due villager wait a full refresh time instead of starting a round with only part of the villagers due.
        if (roundTargets == null) {
            buildRound();
            if (roundTargets.isEmpty()) {
                resetRound();
                return Stage.WAIT_VILLAGER_REFRESH;
            }
        }
        tickPathing();
        if (isInventoryBusy() || entityManager.isBusy()) {
            return Stage.PATH;
        }
        if (nextTarget() == null || needsEmeralds() || isInventoryFull()) {
            return Stage.GO_STORE;
        }
        if (shouldCraftEmeralds()) {
            return Stage.CRAFT;
        }
        if (!pathingSchedular.isProcessing()) {
            return Stage.PATH;
        }
        // the entity manager is not busy here, so the last request has ended: a traded or unresponsive villager has
        // its trade time and is no longer due
        RoundTarget target = firstInRangeDue();
        if (target != null) {
            Villager villager = target.villager();
            entityManager.requestOpen(villager, null, handler -> {
                // no screen came of the interaction: count the villager as traded until its refresh time
                if (handler == null) {
                    markTradeTime(villager);
                }
            });
        }
        return Stage.PATH;
    }

    /**
     * Keeps the current path goal and submits no new one. Checks the emerald blocks before markForEndState, so without
     * blocks (or without room for the output) GO_STORE runs in the same tick; otherwise crafts a stack, and when the
     * server's empty craft result arrives, onCraftResynced releases clicking and switches straight to PATH.
     */
    private Stage craftAction(StateMachine machine) {
        if (countMainItem(Items.EMERALD_BLOCK) == 0) {
            return Stage.GO_STORE;
        }
        if (!entityManager.isBusy() && !submitEmeraldCraft()) {
            // no room for the emeralds: store first
            return Stage.GO_STORE;
        }
        // crafting (or the villager session is still ending): stay
        machine.markForEndState();
        tickPathing();
        return Stage.CRAFT;
    }

    private Stage goStoreAction(StateMachine machine) {
        machine.markForEndState();
        tickPathing();
        return isAtAnchor() || pathingSchedular.isGoalUnreachable(anchorGoal()) ? Stage.STORE : Stage.GO_STORE;
    }

    private Stage storeAction(StateMachine machine) {
        machine.markForEndState();
        tickPathing();
        if (isInventoryBusy()
                || !pathingSchedular.isProcessing()
                || shouldDischargeAtStore()
                || shouldReplenishAtStore()) {
            return Stage.STORE;
        }
        if (countMainItem(Items.EMERALD_BLOCK) == 0 && countMainItem(Items.EMERALD) < LOW_EMERALDS) {
            // Every container has been explored, but none gave emerald blocks, and the loose emeralds are low.
            if (!waitingSupply) {
                logI18N("message.module.auto-trade.no-emerald");
            }
            waitingSupply = true;
            return Stage.PAUSE;
        }
        waitingSupply = false;
        if (isInventoryFull()) {
            if (!storeWarned) {
                storeWarned = true;
                logI18N("message.module.auto-trade.no-storage");
            }
            if (storeRescanTimer.run(STORE_RESCAN_TICKS)) {
                pathingSchedular.reset();
            }
            return Stage.STORE;
        }
        return Stage.PAUSE;
    }

    private boolean isInteractionPending() {
        return isInventoryBusy() || entityManager.isBusy();
    }

    /**
     * Each tick, while no click batch runs, closes the screen of the entity manager's session (acked, so its offers
     * have been handled and any trades are already queued); a traded screen is closed by the end of its trade batch.
     * Closing ends the session, so the entity manager sends the next interaction only after this close. The session
     * screen is closed even once automation was just turned off, before the session is cleared.
     */
    private void closeFinishedMerchantScreen() {
        if (clicking
                || !(InvTasks.getCurrentServerScreenHandler(mc.player) instanceof MerchantMenu handler)
                || entityManager.getSessionHandler() != handler) {
            return;
        }
        InvTasks.closeServerScreen();
    }

    private void tickPathing() {
        pathingSchedular.tickPathing(mc.player);
        adjustmentSchedular.tickAdjustment(mc.player);
    }

    /** Orders target points as an approximate shortest closed tour that starts and ends at the anchor. */
    private static List<Integer> tspOrder(BlockPos anchor, List<BlockPos> points) {
        if (points.isEmpty()) {
            return List.of();
        }
        if (points.size() == 1) {
            return List.of(0);
        }
        List<IndexedPoint> nodes = new ArrayList<>(points.size() + 1);
        nodes.add(new IndexedPoint(-1, Vec3.atCenterOf(anchor)));
        for (int index = 0; index < points.size(); index++) {
            nodes.add(new IndexedPoint(index, Vec3.atCenterOf(points.get(index))));
        }
        List<IndexedPoint> tour = new TspApprox<>(IndexedPoint::pos).solveCycle(nodes, 0);
        List<Integer> ordered = new ArrayList<>(points.size());
        for (IndexedPoint node : tour) {
            if (node.index() >= 0) {
                ordered.add(node.index());
            }
        }
        return ordered;
    }

    {
        pathingSchedular
                .active(() -> automationEnable.get()
                        && anchor != null
                        && currentStage() != Stage.PAUSE
                        && currentStage() != Stage.WAIT_VILLAGER_REFRESH)
                .storageOrigin(() -> anchor)
                .storageActive(() -> currentStage() == Stage.STORE)
                .processGoal(this::processGoal)
                .discharge(this::shouldDischargeAtStore)
                .dischargePlayerInventory(this::canDischargeStack)
                .replenish(this::shouldReplenishAtStore)
                .replenishmentSourcePredicate(
                        (pos, inventory) -> InventoryUtils.findItem(inventory, Items.EMERALD_BLOCK) != null)
                // besides empty containers (always accepted), containers that hold only configured trade products,
                // so earlier deliveries are added to and unrelated containers are never used
                .dischargeSourcePredicate((pos, inventory) -> holdsOnlyTradeProducts(inventory))
                .replenishAction(this::replenishEmeraldBlocks);
        adjustmentSchedular.adjustRange(1.0D).center(this::adjustmentCenter);
    }

    private record RoundTarget(Villager villager, BlockPos point) {}

    private record IndexedPoint(int index, Vec3 pos) {}

    private interface TourPlanner {
        List<Integer> order(BlockPos start, List<BlockPos> points);
    }

    private enum Stage {
        // Plans a round on start and walks it in order to each villager's workstation, trading in reach; with no due
        // villager, waits in WAIT_VILLAGER_REFRESH before planning again.
        PATH,
        // Idles with pathing off; after ROUND_REFRESH_TICKS goes to PATH unless far away, busy, or waiting for emerald
        // supply; that wait retries STORE every SUPPLY_RETRY_TICKS.
        PAUSE,
        // Walks back to the anchor.
        GO_STORE,
        // Explores every container at the anchor, stores items and takes emerald blocks; without emerald blocks it
        // goes to PAUSE.
        STORE,
        // Crafts emerald blocks into emeralds in the 2x2 grid, then goes back to PATH.
        CRAFT,
        // Only keeps time: entered when PATH plans its round and no villager is due; after refresh-time ticks (every
        // villager traded before has become due again) goes back to PATH, so a round does not start while only part of
        // the villagers are due.
        WAIT_VILLAGER_REFRESH
    }
}
