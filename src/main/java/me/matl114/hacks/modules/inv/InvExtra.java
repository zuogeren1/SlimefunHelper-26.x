package me.matl114.hacks.modules.inv;

import me.matl114.hacks.utils.ClientUtils;

import com.google.common.util.concurrent.Runnables;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import me.matl114.accessors.access.HandledScreenAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.events.impl.UseItem;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.move.MovExtra;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.task.PostManager;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.hooks.ViaProtocols;
import me.matl114.managers.Configs;
import me.matl114.managers.TaskManagers;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.collections.Point;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class InvExtra extends BaseModule {
    private static final int HOTBAR_ITEM_USAGE_WINDOW_SIZE = 27;
    public static InvExtra INSTANCE;
    private final Deque<Runnable> postTickGhostHandCallbacks = new ArrayDeque<>();
    private final Deque<Runnable> nextTickGhostHandCallbacks = new ArrayDeque<>();
    private final Deque<Item> hotbarItemUsageWindow = new ArrayDeque<>(HOTBAR_ITEM_USAGE_WINDOW_SIZE);
    private final Map<Item, Integer> hotbarItemUsageCounts = new HashMap<>();
    private int lastInvPacketTicks;
    public final ModulePath inventory = makePath(Configs.INV_CONFIG, "inventory");

    public InvExtra() {
        super("InvExtra");
        INSTANCE = this;
    }

    public final DoubleRef inventoryClickLimit = doubleBuilder(inventory.add("packet-limit"))
            .defaultValue(40.0D)
            .validator(Configs.doubleRange(0.0, 1000.0))
            .build();

    public final IntRef invPacketDelayLimitor =
            intBuilder(inventory.add("packet-delay-limitor")).defaultValue(0).build();

    public int getInventoryPacketDelay() {
        return Math.max(0, lastInvPacketTicks + invPacketDelayLimitor.get() - Tasks.getTick());
    }

    public void markInventory() {
        lastInvPacketTicks = Tasks.getTick();
    }

    public final FlagRef invGrimFix =
            flagBuilder(inventory.add("move-click-grim-fix")).build();

    public final FlagRef invSprintGrimFix =
            flagBuilder(inventory.add("sprint-click-grim-fix")).build();

    public final FlagRef expandInventory =
            flagBuilder(inventory.add("expand-backpack-inventory")).build();

    public final KeyBindRef pickItemHotkey = hotkey(inventory.add("pick-item"))
            .defaultValue(new MultiKeyBind(KeyCode.KEY_LEFT_CONTROL, KeyCode.MOUSE_BUTTON_3))
            .registerHotkey(HotKeyUtils.asHandler(this::onPickItem))
            .build();

    public final ModulePath keepInv = inventory.add("keep-inv");
    public final FlagRef enableKeepInv = flagBuilder(keepInv).build();

    public static final String CLEAR_KEEP = "clear-keep";

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreClickSlot(), this::onClickSlot);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundContainerClosePacket.class), this::onCloseScreen);
        registerListener(Listener.getPacketPoint().getChannel(ClientboundContainerSetContentPacket.class), event -> {
            if (event.context.containerId() != 0) {
                markInventory();
            }
        });
        registerListener(Listener.getPostGameTick(), this::onClientTickEnd, Integer.MAX_VALUE);
        registerListener(Listener.getPostTick(), this::onClientPostTickEnd, Integer.MIN_VALUE);
        registerListener(Listener.getPreTick(), this::onNewTick, Integer.MIN_VALUE + 11);
        registerListener(Listener.getPostPlayerUseItem(), this::onPostUseItem);
        registerListener(Listener.getPostPlayerUseItemOnBlock(), this::onPostUseItemOnBlock);
        registerListener(Listener.getServerLeavePoint(), event -> {
            postTickGhostHandCallbacks.clear();
            nextTickGhostHandCallbacks.clear();
            resetHotbarItemUsageWindow();
        });
        TaskManagers.getToggleManager().register(TaskManagers.PREFIX_BUTTON_TOGGLE + "." + "keep-inv", enableKeepInv);
        TaskManagers.getTaskManager().register(TaskManagers.PREFIX_BUTTON_TASKS + "." + CLEAR_KEEP, this::clearKeep);
    }

    public void onClickSlot(Event<SlotClickAction> event) {
        onInvClick(event.context.syncId());
    }

    public void onInvClick(int syncId) {
        // check if it is manually clicked
        if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> handled && handled.getMenu().containerId == syncId) {
            // do not fix all of them
            // some module may use MultiAction to gain advantage
            if (invSprintGrimFix.get()) {
                // fix GuiMove situation
                MovTasks.getMovExtra().sendSprintPacketsForInventoryAction();
            }
        }
        if (invGrimFix.get()) {
            // do not support viafabric, I guess
            // just send input packets, do not change sprint status
            // do not send the fucking sprint packets, shit
            MovTasks.getMovExtra().sendInputPacketsForInventoryAction();
        }
    }

    public void onCloseScreen(Event<ServerboundContainerClosePacket> closeS2C) {
        if (expandInventory.get() && closeS2C.context.getContainerId() == mc.player.inventoryMenu.containerId) {
            closeS2C.cancel();
        }
    }

    public void clearKeepedInventory() {
        InventoryManager.INSTANCE.closeServerScreen();
    }

    // tasks submitted by the ghost hand callbacks of this tick, in submission order
    private final List<InvCallback> inventoryCallbacks = new ArrayList<>();
    // INV and OTHER tasks waiting for the post tick, still in submission order
    private List<Runnable> postTickCallbacks = List.of();

    /**
     * Runs right before CLIENT_TICK_END. The packets of a tick that restores something, for clients that send it
     * (1.21.2+):
     *
     * <pre>
     * interaction -> movement packet (if any) -> stop sprinting -> CLIENT_TICK_END -> INV and OTHER tasks -> hotbar
     * </pre>
     *
     * <ul>
     *   <li>INV and OTHER tasks run after CLIENT_TICK_END, in {@link #onClientPostTickEnd}. Grim (PacketOrder checks)
     *       remembers the interactions of a tick until its movement packet, or until CLIENT_TICK_END when the tick had
     *       no movement packet. Before CLIENT_TICK_END, a hand swap would be cancelled whenever the player does not
     *       move. An interaction sent after the movement packet is remembered until the next movement packet.
     *   <li>The hotbar packet waits for the next transaction, at the latest the next pre tick: Grim (Post) flags it
     *       between the movement packet and the next transaction.
     *   <li>The sprint packet only serves the inventory clicks: Grim (MultiActionsC) cancels the clicks of a sprinting
     *       player. It does nothing while the inventory sprint fix ({@link DisablerManager#isInventorySprintFix}) is
     *       off.
     * </ul>
     */
    private void onClientTickEnd() {
        // Movement-post actions may add inventory callbacks during this packet's post-schedule phase.
        duringCallback = true;
        try {
            drainGhostHandCallbacks();
        } finally {
            duringCallback = false;
        }
        if (inventoryCallbacks.isEmpty()) return;
        List<Runnable> postTickTasks = new ArrayList<>();
        int invCount = 0;
        Hotbar lastHotbar = null;
        try {
            for (InvCallback callback : inventoryCallbacks) {
                switch (callback) {
                        // only the last selected slot matters
                    case Hotbar hotbar -> lastHotbar = hotbar;
                    case RunnableTask task -> {
                        postTickTasks.add(task.runnable());
                        if (task.type() == ActionType.INV) invCount++;
                    }
                }
            }
        } finally {
            inventoryCallbacks.clear();
        }
        postTickCallbacks = postTickTasks;
        if (invCount > 0) {
            // against MultiActionsC, no packet is sent while the inventory sprint fix is off
            MovTasks.getMovExtra().sendSprintPacketsForInventoryAction();
        }
        if (lastHotbar != null) {
            int lastSelected = lastHotbar.slot();
            InventoryUtils.setSelectedSlot(lastSelected);
            PostManager.INSTANCE.addNextTransactionAction((ch2) -> {
                PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(lastSelected);
            });
        }
    }

    /** Runs right after CLIENT_TICK_END, see {@link #onClientTickEnd} for the order. */
    private void onClientPostTickEnd() {
        try {
            for (var runnable : postTickCallbacks) {
                runnable.run();
            }
        } finally {
            postTickCallbacks = List.of();
        }
    }

    private void onNewTick() {
        if (checkNull()) return;
        tickNextTickCallbacks();
    }

    int lastRunningTicks;

    public void tickNextTickCallbacks() {
        if (lastRunningTicks != Tasks.getTick()) {
            lastRunningTicks = Tasks.getTick();
            while (!nextTickGhostHandCallbacks.isEmpty()) {
                Runnable r = nextTickGhostHandCallbacks.removeLast();
                r.run();
            }
        }
    }

    public boolean pushPostTickGhostHandCallback(Runnable callback) {
        if (callback != null && callback != Runnables.doNothing()) {
            postTickGhostHandCallbacks.push(callback);
            return true;
        }
        return false;
    }

    public void pushHotbarRestoreAfterTick(int hotbarSlot) {
        if (hotbarSlot < 0 || hotbarSlot >= 9) return;
        pushPostTickGhostHandCallback(() -> {
            if (mc.player != null) {
                PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(hotbarSlot);
            }
        });
    }

    public boolean pushNextTickGhostHandCallback(Runnable runnable) {
        // must ensure that this tick 's nextTick Task already processed
        tickNextTickCallbacks();
        if (runnable != null && runnable != Runnables.doNothing()) {
            nextTickGhostHandCallbacks.addLast(runnable);
            return true;
        }
        return false;
    }

    public boolean pushNextTickPostTickGhostHandCallback(Runnable callback) {
        if (callback == null || callback == Runnables.doNothing()) {
            return false;
        }
        return pushNextTickGhostHandCallback(() -> postTickGhostHandCallbacks.addLast(callback));
    }

    public boolean hasPostTickGhostHandCallback() {
        return !postTickGhostHandCallbacks.isEmpty();
    }

    public boolean hasNextTickGhostHandCallback() {
        return !nextTickGhostHandCallbacks.isEmpty();
    }

    public void drainGhostHandCallbacks() {
        while (!postTickGhostHandCallbacks.isEmpty()) {
            postTickGhostHandCallbacks.pop().run();
        }
    }

    public Runnable switchOrSwapInventoryIndexToHand(int hand) {
        int selected = InventoryUtils.getSelectedSlot();
        if (selected != hand) {
            if (hand < 9) {
                PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(hand);
                return wrapHotbarTask(selected);
            } else {
                AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
                OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), hand);
                if (slotIndex.isPresent()) {
                    int swapped = slotIndex.getAsInt();
                    if (swapped >= 0) {
                        MovExtra.INSTANCE.sendPacketsForInventoryAction();
                        mc.gameMode.handleContainerInput(
                                handler.containerId, swapped, selected, ContainerInput.SWAP, mc.player);
                        return wrapInvTask(() -> {
                            AbstractContainerMenu handler2 = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
                            OptionalInt slotIndex2 = handler2.findSlot(mc.player.getInventory(), hand);
                            if (slotIndex2.isPresent()) {
                                int swapped2 = slotIndex2.getAsInt();
                                mc.gameMode.handleContainerInput(
                                        handler2.containerId, swapped2, selected, ContainerInput.SWAP, mc.player);
                            }
                        });
                    } else {
                        return null;
                    }
                } else {
                    return null;
                }
            }
        }
        return Runnables.doNothing();
    }

    public boolean canSwapItemToHand(int hand, boolean offhand, GhostHandMode mode) {
        if (mc.player == null || hand < 0 || hand >= InventoryUtils.getPlayerInvSize()) return false;
        if (mode == GhostHandMode.HOT_BAR_ONLY && !offhand && hand != 40) return hand < 9;
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        return handler != null && handler.findSlot(mc.player.getInventory(), hand).isPresent();
    }

    public Runnable swapItemToHand(int hand, boolean offhand) {
        if (offhand) {
            return swapInventoryIndexToOffhand(hand);
        }
        if (hand == 40) {
            return swapInventoryIndexToHand(40);
        }
        if (hand >= 0 && hand < 9) {
            return swapInventoryHotBar(hand);
        }
        return swapInventoryIndexToHand(hand);
    }

    public Runnable swapInventoryToHand(int itemIndex, int hotbarIndex) {
        if (mc.player == null
                || hotbarIndex < 0
                || hotbarIndex >= 9
                || itemIndex < 0
                || itemIndex >= InventoryUtils.getPlayerInvSize()) return null;
        if (itemIndex == hotbarIndex) return Runnables.doNothing();
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), itemIndex);
        if (slotIndex.isEmpty() || slotIndex.getAsInt() < 0) return null;
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        mc.gameMode.handleContainerInput(
                handler.containerId, slotIndex.getAsInt(), hotbarIndex, ContainerInput.SWAP, mc.player);
        return wrapInvTask(() -> {
            AbstractContainerMenu currentHandler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
            currentHandler
                    .findSlot(mc.player.getInventory(), itemIndex)
                    .ifPresent(index -> mc.gameMode.handleContainerInput(
                            currentHandler.containerId, index, hotbarIndex, ContainerInput.SWAP, mc.player));
        });
    }

    public Runnable swapItemToHand(int hand, boolean offhand, GhostHandMode mode) {
        if (offhand) {
            return swapInventoryIndexToOffhand(hand);
        }
        if (hand == 40) {
            return swapInventoryIndexToHand(40);
        }
        return switch (mode) {
            case INV_SWAP -> swapInventoryIndexToHand(hand);
            case INV_CLICK -> clickInventoryIndexToHand(hand);
            case HOT_BAR_ONLY -> swapInventoryHotBar(hand);
            case MIXED -> hand >= 0 && hand < 9 ? swapInventoryHotBar(hand) : swapInventoryIndexToHand(hand);
            case HOT_BAR_CACHED -> swapItemToHotbarCache(hand);
        };
    }

    /** Whether {@link #swapSlotToHand} accepts this slot of the current server screen. */
    public boolean canSwapSlotToHand(Slot slot, boolean offhand, GhostHandMode mode) {
        return mc.player != null && mode.isSlotAcceptable(slot, offhand) && slot.mayPickup(mc.player);
    }

    /**
     * Swaps the item of a slot into the hand, following the ghost hand mode. {@code slotIndex} is a slot index of the
     * current server screen handler, not a player inventory index. A player inventory slot goes through
     * {@link #swapItemToHand(int, boolean, GhostHandMode)}. A slot of another container of the screen is handled the way
     * each mode handles a player inventory item outside the hotbar: swapped with the selected hotbar slot (INV_SWAP,
     * MIXED), swapped by cursor clicks (INV_CLICK), or moved into a hotbar cache slot that is then selected
     * (HOT_BAR_CACHED); HOT_BAR_ONLY never
     * takes one, see {@link GhostHandMode#isSlotAcceptable}. Returns the restore callback, or {@code null} when the
     * slot cannot be swapped.
     */
    public Runnable swapSlotToHand(int slotIndex, boolean offhand, GhostHandMode mode) {
        if (mc.player == null) return null;
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        if (slotIndex < 0 || slotIndex >= handler.slots.size()) return null;
        Slot slot = handler.slots.get(slotIndex);
        if (!canSwapSlotToHand(slot, offhand, mode)) return null;
        if (slot.container instanceof Inventory) {
            return swapItemToHand(slot.getContainerSlot(), offhand, mode);
        }
        if (offhand) {
            return swapContainerSlot(handler, slotIndex, Inventory.SLOT_OFFHAND);
        }
        return switch (mode) {
            case INV_SWAP, MIXED -> swapContainerSlot(handler, slotIndex, InventoryUtils.getSelectedSlot());
            case INV_CLICK -> clickContainerSlotToHand(handler, slotIndex);
            case HOT_BAR_ONLY -> null;
            case HOT_BAR_CACHED -> swapContainerSlotToHotbarCache(handler, slotIndex);
        };
    }

    /**
     * INV_CLICK: moves a player inventory item into the main hand with cursor clicks, as a player would with the mouse.
     * Falls back to {@link #swapInventoryIndexToHand} when the clicks cannot swap (see {@link #clickSwapSlots}) or a
     * slot is not in the open screen (the offhand outside the player's own screen).
     */
    private Runnable clickInventoryIndexToHand(int itemIndex) {
        int selected = InventoryUtils.getSelectedSlot();
        if (itemIndex == selected) return Runnables.doNothing();
        Inventory inventory = mc.player.getInventory();
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt from = handler.findSlot(inventory, itemIndex);
        OptionalInt to = handler.findSlot(inventory, selected);
        if (from.isEmpty() || to.isEmpty() || !clickSwapSlots(handler, from.getAsInt(), to.getAsInt())) {
            return swapInventoryIndexToHand(itemIndex);
        }
        return wrapInvTask(() -> {
            AbstractContainerMenu current = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
            OptionalInt from2 = current.findSlot(inventory, itemIndex);
            OptionalInt to2 = current.findSlot(inventory, selected);
            if (from2.isEmpty() || to2.isEmpty()) return;
            if (!clickSwapSlots(current, from2.getAsInt(), to2.getAsInt())) {
                mc.gameMode.handleContainerInput(
                        current.containerId, from2.getAsInt(), selected, ContainerInput.SWAP, mc.player);
            }
        });
    }

    /** INV_CLICK for a slot of another container of the screen; falls back to {@link #swapContainerSlot}. */
    private Runnable clickContainerSlotToHand(AbstractContainerMenu handler, int slotIndex) {
        int selected = InventoryUtils.getSelectedSlot();
        ItemStack held = mc.player.getInventory().getItem(selected);
        if (!held.isEmpty() && !handler.slots.get(slotIndex).mayPlace(held)) return null;
        OptionalInt to = handler.findSlot(mc.player.getInventory(), selected);
        if (to.isEmpty() || !clickSwapSlots(handler, slotIndex, to.getAsInt())) {
            return swapContainerSlot(handler, slotIndex, selected);
        }
        int syncId = handler.containerId;
        int toSlot = to.getAsInt();
        return wrapInvTask(() -> {
            // the slot only exists while the same screen is open
            AbstractContainerMenu current = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
            if (current == null || current.containerId != syncId || slotIndex >= current.slots.size()) return;
            if (!clickSwapSlots(current, slotIndex, toSlot)) {
                mc.gameMode.handleContainerInput(syncId, slotIndex, selected, ContainerInput.SWAP, mc.player);
            }
        });
    }

    /**
     * Swaps two slots of the screen with cursor clicks: pick up the first, click the second (which swaps them on the
     * cursor), put the cursor back into the first. Clicks only when the cursor is empty, the two stacks would not merge
     * and neither is a bundle; returns whether it clicked.
     */
    private boolean clickSwapSlots(AbstractContainerMenu handler, int from, int to) {
        if (from == to) return true;
        if (!handler.getCarried().isEmpty()) return false;
        ItemStack first = handler.slots.get(from).getItem();
        ItemStack second = handler.slots.get(to).getItem();
        if (first.isEmpty() && second.isEmpty()) return true;
        if (!first.isEmpty() && !second.isEmpty() && ItemStack.isSameItemSameComponents(first, second)) return false;
        // a click with or onto a bundle puts the item into the bundle instead of swapping
        if (first.has(DataComponents.BUNDLE_CONTENTS) || second.has(DataComponents.BUNDLE_CONTENTS)) {
            return false;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        int syncId = handler.containerId;
        if (!first.isEmpty()) {
            mc.gameMode.handleContainerInput(syncId, from, 0, ContainerInput.PICKUP, mc.player);
        }
        mc.gameMode.handleContainerInput(syncId, to, 0, ContainerInput.PICKUP, mc.player);
        if (!second.isEmpty()) {
            mc.gameMode.handleContainerInput(syncId, from, 0, ContainerInput.PICKUP, mc.player);
        }
        return true;
    }

    /** {@link #swapItemToHotbarCache} for a slot of another container of the screen. */
    private Runnable swapContainerSlotToHotbarCache(AbstractContainerMenu handler, int slotIndex) {
        int selected = InventoryUtils.getSelectedSlot();
        // use inv for tools
        if (isToolsForHotbar(handler.slots.get(slotIndex).getItem())) {
            return swapContainerSlot(handler, slotIndex, selected);
        }
        int hotbarSlot = findHotbarCacheSlot();
        if (hotbarSlot < 0 || hotbarSlot >= 9) {
            return swapContainerSlot(handler, slotIndex, selected);
        }
        // the item stays in the cache slot, as in swapItemToHotbarCache: only the selection is restored
        if (swapContainerSlot(handler, slotIndex, hotbarSlot) == null) return null;
        return swapInventoryHotBar(hotbarSlot);
    }

    /**
     * Swaps a slot of another container of the screen with a hotbar slot (0-8) or the offhand (40), and returns the
     * swap back. {@code null} when the slot would refuse the item it receives.
     */
    private Runnable swapContainerSlot(AbstractContainerMenu handler, int slotIndex, int button) {
        ItemStack incoming = mc.player.getInventory().getItem(button);
        if (!incoming.isEmpty() && !handler.slots.get(slotIndex).mayPlace(incoming)) return null;
        int syncId = handler.containerId;
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        mc.gameMode.handleContainerInput(syncId, slotIndex, button, ContainerInput.SWAP, mc.player);
        return wrapInvTask(() -> {
            // the slot only exists while the same screen is open
            AbstractContainerMenu current = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
            if (current != null && current.containerId == syncId && slotIndex < current.slots.size()) {
                mc.gameMode.handleContainerInput(syncId, slotIndex, button, ContainerInput.SWAP, mc.player);
            }
        });
    }

    public Runnable swapItemToHotbarCache(int inventoryIndex) {
        if (mc.player == null || inventoryIndex < 0) return null;

        if (inventoryIndex < 9) {
            return swapInventoryHotBar(inventoryIndex);
        }
        ItemStack currentStack = mc.player.getInventory().getItem(inventoryIndex);
        // use inv for tools
        if (isToolsForHotbar(currentStack)) {
            return swapInventoryIndexToHand(inventoryIndex);
        }
        // swap it to cache slots for non-tools
        int hotbarSlot = findHotbarCacheSlot();
        if (hotbarSlot < 0 || hotbarSlot >= 9) {
            return swapInventoryIndexToHand(inventoryIndex);
        }
        if (swapInventoryToHand(inventoryIndex, hotbarSlot) == null) return null;
        return swapInventoryHotBar(hotbarSlot);
    }

    private boolean isToolsForHotbar(ItemStack stack) {
        if (stack.get(DataComponents.MAX_DAMAGE) != null || stack.is(Items.TOTEM_OF_UNDYING)) {
            return true;
        }
        return false;
    }

    private int findHotbarCacheSlot() {
        Inventory playerInventory = mc.player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (playerInventory.getItem(slot).isEmpty()) {
                return slot;
            }
        }
        Set<Item> seenItems = new HashSet<>();
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = playerInventory.getItem(slot);
            if (!isToolsForHotbar(stack) && !seenItems.add(stack.getItem())) {
                return slot;
            }
        }
        int leastUsedSlot = -1;
        int leastUsage = Integer.MAX_VALUE;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = playerInventory.getItem(slot);
            if (isToolsForHotbar(stack)) {
                continue;
            }
            int usage = hotbarItemUsageCounts.getOrDefault(stack.getItem(), 0);
            if (usage < leastUsage) {
                leastUsedSlot = slot;
                leastUsage = usage;
            }
        }
        return leastUsedSlot;
    }

    private void onPostUseItemOnBlock(Event<UseItemOnBlock> event) {
        recordMainHandUse(event.context.hand(), event.context.handItem());
    }

    private void onPostUseItem(Event<UseItem> event) {
        recordMainHandUse(event.context.hand(), event.context.handItem());
    }

    private void recordMainHandUse(InteractionHand hand, ItemStack stack) {
        if (mc.player == null || hand != InteractionHand.MAIN_HAND || stack.isEmpty()) return;
        Item item = stack.getItem();
        if (hotbarItemUsageWindow.size() == HOTBAR_ITEM_USAGE_WINDOW_SIZE) {
            Item evicted = hotbarItemUsageWindow.removeFirst();
            hotbarItemUsageCounts.computeIfPresent(evicted, (ignored, count) -> count == 1 ? null : count - 1);
        }
        hotbarItemUsageWindow.addLast(item);
        hotbarItemUsageCounts.merge(item, 1, Integer::sum);
    }

    private void resetHotbarItemUsageWindow() {
        hotbarItemUsageWindow.clear();
        hotbarItemUsageCounts.clear();
    }

    private Runnable swapInventoryIndexToHand(int hand) {
        int selected = InventoryUtils.getSelectedSlot();
        if (selected != hand) {
            //            if (hand < 9) {
            //                PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(hand);
            //                return () -> {
            //                    PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(selected);
            //                };
            //            } else {
            AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
            // 界面上没有副手/背包槽时也能借 40 号交换：用当前选中槽位替它做占位
            if (hand == 40) {
                OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), selected);
                if (slotIndex.isPresent()) {
                    int swapped = slotIndex.getAsInt();
                    if (swapped >= 0) {
                        MovTasks.getMovExtra().sendPacketsForInventoryAction();
                        mc.gameMode.handleContainerInput(handler.containerId, swapped, hand, ContainerInput.SWAP, mc.player);
                        return wrapInvTask(() -> {
                            AbstractContainerMenu handler2 = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
                            OptionalInt slotIndex2 = handler2.findSlot(mc.player.getInventory(), selected);
                            if (slotIndex2.isPresent()) {
                                int swapped2 = slotIndex2.getAsInt();
                                mc.gameMode.handleContainerInput(
                                        handler2.containerId, swapped2, hand, ContainerInput.SWAP, mc.player);
                            }
                        });
                    } else {
                        return null;
                    }
                } else {
                    return null;
                }
            } else {
                OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), hand);
                if (slotIndex.isPresent()) {
                    int swapped = slotIndex.getAsInt();
                    if (swapped >= 0) {
                        MovTasks.getMovExtra().sendPacketsForInventoryAction();
                        mc.gameMode.handleContainerInput(
                                handler.containerId, swapped, selected, ContainerInput.SWAP, mc.player);
                        return wrapInvTask(() -> {
                            AbstractContainerMenu handler2 = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
                            OptionalInt slotIndex2 = handler2.findSlot(mc.player.getInventory(), hand);
                            if (slotIndex2.isPresent()) {
                                int swapped2 = slotIndex2.getAsInt();
                                mc.gameMode.handleContainerInput(
                                        handler2.containerId, swapped2, selected, ContainerInput.SWAP, mc.player);
                            }
                        });
                    } else {
                        return null;
                    }
                } else {
                    return null;
                }
            }
            // }
        }
        return Runnables.doNothing();
    }

    private Runnable swapInventoryIndexToOffhand(int hand) {
        if (hand == 40) return Runnables.doNothing();
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), hand);
        if (slotIndex.isPresent()) {
            int swapped = slotIndex.getAsInt();
            if (swapped >= 0) {
                MovTasks.getMovExtra().sendPacketsForInventoryAction();

                mc.gameMode.handleContainerInput(handler.containerId, swapped, 40, ContainerInput.SWAP, mc.player);
                return wrapInvTask(() -> {
                    AbstractContainerMenu handler2 = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
                    OptionalInt slotIndex2 = handler2.findSlot(mc.player.getInventory(), hand);
                    if (slotIndex2.isPresent()) {
                        int swapped2 = slotIndex2.getAsInt();
                        mc.gameMode.handleContainerInput(handler2.containerId, swapped2, 40, ContainerInput.SWAP, mc.player);
                    }
                });
            } else {
                return null;
            }
        } else {
            return null;
        }
    }

    public Runnable swapInventoryHotBar(int hand) {
        if (hand < 0 || hand >= 9) return null;
        int selected = InventoryUtils.getSelectedSlot();
        if (selected == hand) {
            return Runnables.doNothing();
        }
        PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(hand);
        return wrapHotbarTask(selected);
    }

    //    public Runnable swapInventoryIndex(int a, int b){
    //
    //    }

    public Runnable swapInventorySlotToHand(int slot) {
        int selected = InventoryUtils.getSelectedSlot();
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), selected);
        if (slotIndex.isPresent()) {
            return swapScreenSlots(slot, slotIndex.getAsInt());
        } else {
            return null;
        }
    }

    public Runnable swapInventorySlotToOffhand(int slot) {
        int selected = 40;
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), selected);
        if (slotIndex.isPresent()) {
            return swapScreenSlots(slot, slotIndex.getAsInt());
        } else {
            return null;
        }
    }

    public Runnable swapInventoryIndexes(int slot1, int slot2) {
        ;
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        OptionalInt slotIndex = handler.findSlot(mc.player.getInventory(), slot1);
        OptionalInt slotIndex2 = handler.findSlot(mc.player.getInventory(), slot2);
        if (slotIndex.isPresent() && slotIndex2.isPresent()) {
            return swapScreenSlots(slotIndex.getAsInt(), slotIndex2.getAsInt());
        } else {
            return null;
        }
    }

    public Runnable swapScreenSlots(int armorSlot, int targetSlot) {
        if (armorSlot == targetSlot) return Runnables.doNothing();
        var handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        var slots = handler.slots;
        if (slots.size() <= armorSlot || slots.size() <= targetSlot) {
            return null;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        var targetSlotInstance = handler.slots.get(targetSlot);
        if (targetSlotInstance.container instanceof Inventory
                && (targetSlotInstance.getContainerSlot() < 9 || targetSlotInstance.getContainerSlot() == 40)) {
            // use number operation
            int target = targetSlotInstance.getContainerSlot();
            mc.gameMode.handleContainerInput(handler.containerId, armorSlot, target, ContainerInput.SWAP, mc.player);
            return wrapInvTask(() -> {
                mc.gameMode.handleContainerInput(handler.containerId, armorSlot, target, ContainerInput.SWAP, mc.player);
            });
        } else {
            var armorSlotInstance = handler.slots.get(armorSlot);
            if (armorSlotInstance.container instanceof Inventory
                    && (armorSlotInstance.getContainerSlot() < 9 || armorSlotInstance.getContainerSlot() == 40)) {
                int target = armorSlotInstance.getContainerSlot();
                mc.gameMode.handleContainerInput(handler.containerId, targetSlot, target, ContainerInput.SWAP, mc.player);
                return wrapInvTask(() -> {
                    mc.gameMode.handleContainerInput(handler.containerId, targetSlot, target, ContainerInput.SWAP, mc.player);
                });
            } else {
                // fuck, do not kick me.
                swapTwoIdiotSlot(handler, targetSlot, armorSlot);
                return wrapInvTask(() -> {
                    swapTwoIdiotSlot(handler, targetSlot, armorSlot);
                });
            }
        }
    }

    public void mergeScreenSlotTo(int from, int to) {
        if (from == to) return;
        var handler = InvTasks.getCurrentHandler();
        var slots = handler.slots;
        if (slots.size() <= from || slots.size() <= to) {
            return;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        var fromSlotInstance = handler.slots.get(from);
        var toSlotInstance = handler.slots.get(to);
        ItemStack fromStack = fromSlotInstance.getItem();
        if (fromStack.isEmpty()) {
            return;
        }
        if (!toSlotInstance.mayPlace(fromStack)) {
            return;
        }

        if (toSlotInstance.getItem().isEmpty()
                || !ItemStack.isSameItemSameComponents(fromStack, toSlotInstance.getItem())) {
            swapScreenSlots(from, to);
        } else {
            ItemStack toStack = toSlotInstance.getItem();
            int maxSize = toStack.getMaxStackSize();
            boolean overStack = fromStack.getCount() + toStack.getCount() > maxSize;
            ItemStack stackInCursor = handler.getCarried();
            mc.gameMode.handleContainerInput(handler.containerId, from, 0, ContainerInput.PICKUP, mc.player);
            mc.gameMode.handleContainerInput(handler.containerId, to, 0, ContainerInput.PICKUP, mc.player);
            if (overStack) {
                mc.gameMode.handleContainerInput(handler.containerId, from, 0, ContainerInput.PICKUP, mc.player);
            }
        }
    }

    private void swapTwoIdiotSlot(AbstractContainerMenu handler, int targetSlot, int armorSlot) {
        int fuckingHotbar114514 = InventoryUtils.getSelectedSlot() == 8 ? 7 : 8;
        // swap target to hotbar, hotbar to target
        mc.gameMode.handleContainerInput(
                handler.containerId, targetSlot, fuckingHotbar114514, ContainerInput.SWAP, mc.player);
        // swap hotbar to armor, armor to hotbar
        mc.gameMode.handleContainerInput(
                handler.containerId, armorSlot, fuckingHotbar114514, ContainerInput.SWAP, mc.player);
        // swap the rest
        mc.gameMode.handleContainerInput(
                handler.containerId, targetSlot, fuckingHotbar114514, ContainerInput.SWAP, mc.player);
    }

    boolean duringCallback = false;

    /** Whether the ghost hand callbacks of this tick are running: an inventory restore is delayed to the post tick. */
    public boolean isRunningPostTickCallbacks() {
        return duringCallback;
    }

    /** An inventory click: delayed to the post tick, after the sprint packets, when run by a ghost hand callback. */
    public Runnable wrapInvTask(Runnable runnable) {
        return () -> {
            if (duringCallback) {
                inventoryCallbacks.add(new RunnableTask(ActionType.INV, runnable));
            } else {
                MovTasks.getMovExtra().sendPacketsForInventoryAction();
                runnable.run();
            }
        };
    }

    /** Any other task that must keep its order with the inventory tasks; it needs no sprint or input packets. */
    public Runnable wrapPostTickTask(Runnable runnable) {
        return () -> {
            if (duringCallback) {
                inventoryCallbacks.add(new RunnableTask(ActionType.OTHER, runnable));
            } else {
                runnable.run();
            }
        };
    }

    private Runnable wrapHotbarTask(int swap) {
        return () -> {
            if (duringCallback) {
                inventoryCallbacks.add(new Hotbar(swap));
            } else {
                PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(swap);
            }
        };
    }

    public boolean onPickItem() {

        if (mc.player == null) return false;
        Screen nowScreen = InvTasks.getCurrentServerScreen(mc.player);
        if (!mc.player.isCreative() && nowScreen instanceof AbstractContainerScreen<?> handled) {
            Point mouseCoord = ScreenUtils.getMouseCoord(mc);
            Slot slot = HandledScreenAccess.of(handled).reallyGetSlotAt(mouseCoord.x, mouseCoord.y);
            if (slot != null) {
                if (slot.container instanceof Inventory) {
                    if (slot.getContainerSlot() >= 36) {
                        logI18N("message.module.inv-extra.invalid-player-slot", slot.getContainerSlot());
                    } else {
                        if (ViaFabricPlusHooks.getInstance().isViaEnabled()
                                && ViaFabricPlusHooks.getInstance()
                                        .getCurrentVersion()
                                        .isLowerOrEqualTo(21, 3)) {
                            // use via shit to send pickup packet
                            var wrapper = ViaFabricPlusHooks.getInstance().createViaPacket();
                            wrapper.writePacketType(
                                    ViaProtocols.V1_21_2_TO_1_21_4, "pick_item".toUpperCase(Locale.ROOT));
                            wrapper.write("VAR_INT", slot.getContainerSlot());
                            wrapper.scheduleSendToServer(ViaProtocols.V1_21_2_TO_1_21_4, true);
                            logI18N("message.module.inv-extra.pickup-sent");
                        } else {
                            logI18N(
                                    "message.module.inv-extra.unsupported-pickup-version",
                                    ViaFabricPlusHooks.getInstance().getCurrentVersion());
                        }
                        // mc.gameMode.pickFromInventory(slot.getIndex());
                    }
                    return true;
                } else {
                    logI18N("message.module.inv-extra.invalid-outside-player-inventory");
                }
            }
        }
        return false;
    }

    public void clearKeep() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            clearKeepedInventory();
            logI18N("message.module.inv-extra.history-cleared");
        }
    }

    public enum ActionType {
        INV,
        HOT_BAR,
        OTHER;
    }

    private sealed interface InvCallback permits RunnableTask, Hotbar {
        ActionType type();
    }

    /** An {@link ActionType#INV} or {@link ActionType#OTHER} task. */
    private record RunnableTask(ActionType type, Runnable runnable) implements InvCallback {}

    private record Hotbar(int slot) implements InvCallback {
        @Override
        public ActionType type() {
            return ActionType.HOT_BAR;
        }
    }
}
