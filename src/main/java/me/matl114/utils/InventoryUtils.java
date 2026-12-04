package me.matl114.utils;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.Nonnull;
import me.matl114.accessors.events.PlayerEntityAccess;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.inventory.*;
import me.matl114.versioned.api.VItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Helpers for creating inventories and searching inventory, screen, and player slots.
 *
 * <p>Methods returning an {@link IndexEntry} pair an index with the matching stack or slot. The
 * meaning of the index depends on the method: it may be an inventory index, an index in a supplied
 * list, or a screen-handler slot index. Methods returning an {@link Container} document whether
 * they expose a backing inventory, a slot-backed segment, or a read-only view.
 */
@ApiMethod
public class InventoryUtils {
    /** Returns the inventory itself as an iterable over its stacks. */
    public static Iterable<ItemStack> iterable(Container inventory) {
        return inventory;
    }

    /**
     * Creates a read-only inventory with one slot whose value is fetched from {@code itemStackSupplier}
     * on every read. Container write operations are ignored; the supplied stack is returned directly,
     * not copied.
     */
    public static Container createReadOnlyOneItemInventory(Supplier<ItemStack> itemStackSupplier) {
        return new ImmutableInventory() {
            @Override
            public int getContainerSize() {
                return 1;
            }

            @Override
            public ItemStack getItem(int slot) {
                return itemStackSupplier.get();
            }
        };
    }

    /**
     * Codec for an item stack paired with its slot index. The encoded object uses {@code Slot}
     * (defaulting to {@code 0} when absent) and the item-stack map codec for the stack value.
     */
    public static final Codec<IndexEntry<ItemStack>> STACK_WITH_SLOT_CODEC = RecordCodecBuilder.create((instance) -> {
        return instance.group(
                        ExtraCodecs.UNSIGNED_BYTE.fieldOf("Slot").orElse(0).forGetter(IndexEntry::index),
                        VItem.ITEM_STACK_MAP_CODEC.forGetter(IndexEntry::val))
                .apply(instance, IndexEntry::new);
    });

    /**
     * Codec for an item-stack NBT compound paired with its numeric {@code Slot}. Decoding requires
     * both {@code id} and {@code Slot}, and removes {@code Slot} from the returned NBT value;
     * encoding copies the value and writes its index as a byte-valued {@code Slot} field.
     */
    public static final Codec<IndexEntry<CompoundTag>> NBT_STACK_WITH_SLOT_CODEC = CompoundTag.CODEC.comapFlatMap(
            s -> {
                if (!s.contains("id")) {
                    return DataResult.error(() -> "Can not find field \"id\"");
                }
                if (s.get("Slot") instanceof NumericTag number) {
                    CompoundTag nbt2 = new CompoundTag(new HashMap<>(s.tags));
                    nbt2.remove("Slot");
                    return DataResult.success(new IndexEntry<>(number.intValue(), nbt2));
                } else {
                    return DataResult.error(() -> "Can not find field \"Slot\"");
                }
            },
            s -> {
                CompoundTag compound = new CompoundTag(new HashMap<>(s.val().tags));
                compound.putByte("Slot", (byte) s.index());
                return compound;
            });

    /**
     * Wraps the supplied list in a read-only inventory. Slot indices address the same list, and
     * changes to the list remain visible; inventory write operations are ignored. Stack objects are
     * shared with the list and are not copied.
     */
    public static Container createReadOnlyInventory(List<ItemStack> itemStackSupplier) {
        return new ImmutableListInventory(itemStackSupplier);
    }

    /**
     * Wraps the supplied list as a mutable inventory without adding slots; its size is the list's
     * size. Slot writes update the supplied list.
     */
    public static Container createInventory(List<ItemStack> itemStackSupplier) {
        return createInventory(itemStackSupplier.size(), itemStackSupplier);
    }

    /**
     * Wraps the list as a mutable inventory, appending empty stacks until it contains at least
     * {@code size} entries. A list already larger than {@code size} is not truncated. Slot writes
     * update the supplied list.
     */
    public static Container createInventory(int size, List<ItemStack> itemStackSupplier) {
        return new MutableInventory(size, itemStackSupplier);
    }

    /** Wraps the supplied array as a mutable inventory; slot reads and writes use that array directly. */
    public static Container createInventory(ItemStack[] array) {
        return new MutableArrayInventory(array);
    }

    /**
     * Creates a read-only view of the half-open source range {@code [from, to)}. For a valid range,
     * view slot {@code i} reads source slot {@code from + i}; changes to the source are visible.
     * Container write operations on the view are ignored, but returned stack objects are shared
     * with the source and are not copied.
     */
    public static Container createSubInventoryView(Container view, int from, int to) {

        return new ImmutableInventory() {
            @Override
            public int getContainerSize() {
                return Math.min(view.getContainerSize(), to) - Math.min(view.getContainerSize(), from);
            }

            @Override
            public ItemStack getItem(int slot) {
                return view.getItem(slot + from);
            }
        };
    }

    /**
     * Streams stacks in slot order. A {@link Inventory} is read through slot index 40
     * (inclusive); other inventories are read through {@link Container#size()}.
     */
    public static Stream<ItemStack> streamInventory(Container inv) {
        return IntStream.range(0, inv instanceof Inventory pinv ? getPlayerInvSize() : inv.getContainerSize())
                .mapToObj(inv::getItem);
    }

    /**
     * Returns whether this handler is not a creative, player, or crafting handler. This is a type
     * classification only; it does not check whether the handler actually contains a container.
     */
    public static boolean isContainer(AbstractContainerMenu handler) {
        return !(handler instanceof CreativeModeInventoryScreen.ItemPickerMenu)
                && !(handler instanceof InventoryMenu)
                && !(handler instanceof CraftingMenu);
    }

    /**
     * Returns the upper inventory for a screen. Generic container screens expose their backing
     * inventory directly; other screens expose a writable view of slots before the first player
     * inventory slot (or all slots if none belongs to a player inventory). Indices in the returned
     * view are relative to that view. Writes through a slot-backed view are forwarded to its
     * underlying screen slots.
     */
    public static Container getTopInventory(AbstractContainerScreen<?> screen) {
        if (screen instanceof ContainerScreen generic) {
            return generic.getMenu().getContainer();
        } else {
            List<Slot> slots = screen.getMenu().slots;
            int index = 0;
            for (var i = 0; i < slots.size(); i++) {
                if (slots.get(i).container instanceof Inventory pinv) {
                    index = i;
                    break;
                }
            }
            return new SlotInventory(slots.subList(0, index));
        }
    }

    /** Same upper-inventory mapping as {@link #getTopInventory(AbstractContainerScreen)}, for a handler. */
    public static Container getTopInventory(AbstractContainerMenu screen) {
        if (screen instanceof ChestMenu generic) {
            return generic.getContainer();
        } else {
            List<Slot> slots = screen.slots;
            int index = 0;
            for (var i = 0; i < slots.size(); i++) {
                if (slots.get(i).container instanceof Inventory pinv) {
                    index = i;
                    break;
                }
            }
            return new SlotInventory(slots.subList(0, index));
        }
    }

    /**
     * Returns a writable view of screen-handler slots from the first player inventory slot through
     * the end of the slot list. If there is no player inventory slot, the view contains all slots.
     * Indices in the returned view start at zero and are not handler slot indices. Writes are
     * forwarded to the underlying screen slots.
     */
    public static Container getBottomInventory(AbstractContainerScreen<?> screen) {
        List<Slot> slots = screen.getMenu().slots;
        int index = 0;
        for (var i = 0; i < slots.size(); i++) {
            if (slots.get(i).container instanceof Inventory pinv) {
                index = i;
                break;
            }
        }
        return new SlotInventory(slots.subList(index, slots.size()));
    }

    /** Same bottom-slot mapping as {@link #getBottomInventory(AbstractContainerScreen)}, for a handler. */
    public static Container getBottomInventory(AbstractContainerMenu handler) {
        List<Slot> slots = handler.slots;
        int index = 0;
        for (var i = 0; i < slots.size(); i++) {
            if (slots.get(i).container instanceof Inventory pinv) {
                index = i;
                break;
            }
        }
        return new SlotInventory(slots.subList(index, slots.size()));
    }

    /**
     * Returns non-empty stacks as entries whose {@code index} is the original inventory slot and
     * whose {@code val} is that slot's stack. Empty slots are omitted.
     */
    public static List<IndexEntry<ItemStack>> getInventoryEntries(Container inv) {
        List<IndexEntry<ItemStack>> entries = new ArrayList<>();
        for (var re = 0; re < inv.getContainerSize(); ++re) {
            ItemStack stack = inv.getItem(re);
            if (!stack.isEmpty()) {
                entries.add(new IndexEntry<>(re, stack));
            }
        }
        return entries;
    }

    /** Returns the container component's stacks in component order. */
    public static List<ItemStack> getContainerInventory(ItemContainerContents container) {
        // 上游是 yarn ContainerComponent.stream()（**全部槽位**，空槽给 EMPTY 占位）→ mojmap 对应 allItemsCopyStream()。
        // nonEmptyItemCopyStream() 对应的是 yarn streamNonEmpty()，会把空槽过滤掉、索引不再与槽位对齐。
        //#if MC >= 260300
        //$$ return container.itemCopies().toList();
        //#else
        return container.allItemsCopyStream().toList();
        //#endif
    }

    /**
     * Returns the stacks stored in the item's container component, or {@code null} if the item has
     * no container component in its patch.
     */
    public static List<ItemStack> getContainerFromItem(ItemStack itemStack) {
        if (ItemStackUtils.hasInPatch(itemStack, DataComponents.CONTAINER)) {
            ItemContainerContents component = ItemStackUtils.getInPatch(itemStack, DataComponents.CONTAINER);
            if (component != null) {
                return getContainerInventory(component);
            }
        }
        return null;
    }

    private static final Minecraft mc = Minecraft.getInstance();

    /**
     * Finds the first matching player stack, testing the selected hand first and returning it
     * immediately when it matches. The returned {@code index} is the player-inventory slot and
     * {@code val} is its stack; a match in the offhand has index {@code 40}. Returns {@code null}
     * when no eligible stack matches.
     */
    public static IndexEntry<ItemStack> findPlayerItem(
            Predicate<ItemStack> predicate, boolean doNotFSearchWhenOpenOtherScreen, boolean acceptEmpty) {
        return findPlayerItem(predicate, doNotFSearchWhenOpenOtherScreen, acceptEmpty, true);
    }

    /**
     * Like {@link #findPlayerItem(Predicate, boolean, boolean)}, limiting the inventory scan to
     * indices below {@code size}. The selected stack is tested before this bounded scan.
     */
    public static IndexEntry<ItemStack> findPlayerItem(
            Predicate<ItemStack> predicate, int size, boolean doNotFSearchWhenOpenOtherScreen, boolean acceptEmpty) {
        return findPlayerItem(predicate, size, doNotFSearchWhenOpenOtherScreen, acceptEmpty, true, false);
    }

    /**
     * Finds a matching player stack, optionally preferring the selected hand. If
     * {@code handPriority} is false, a matching selected stack is not returned immediately and the
     * inventory scan may return another match first.
     */
    public static IndexEntry<ItemStack> findPlayerItem(
            Predicate<ItemStack> predicate,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty,
            boolean handPriority) {
        return findPlayerItem(predicate, doNotFSearchWhenOpenOtherScreen, acceptEmpty, handPriority, false);
    }

    /**
     * Finds a matching player stack with a bounded inventory scan and configurable hand priorities.
     * A returned {@code index} is a player-inventory index; the offhand is {@code 40}. When the
     * selected hand matches and {@code handPriority} is true it wins immediately; otherwise an
     * offhand match can win immediately when {@code offHandPriority} is true and the selected hand
     * did not match.
     */
    public static IndexEntry<ItemStack> findPlayerItem(
            Predicate<ItemStack> predicate,
            int size,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty,
            boolean handPriority,
            boolean offHandPriority) {
        return findPlayerInventory(
                (val) -> predicate.test(val.val()),
                size,
                doNotFSearchWhenOpenOtherScreen,
                acceptEmpty,
                handPriority,
                offHandPriority);
    }

    /**
     * Finds a matching player stack with configurable hand priorities. The returned index is a
     * player-inventory index, with offhand at {@code 40}; returns {@code null} if none matches.
     */
    public static IndexEntry<ItemStack> findPlayerItem(
            Predicate<ItemStack> predicate,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty,
            boolean handPriority,
            boolean offHandPriority) {
        return findPlayerInventory(
                (val) -> predicate.test(val.val()),
                getPlayerInvSize(),
                doNotFSearchWhenOpenOtherScreen,
                acceptEmpty,
                handPriority,
                offHandPriority);
    }

    /**
     * Finds the first player-inventory entry accepted by {@code predicate}. The predicate receives
     * an entry whose {@code index} is the player-inventory slot and whose {@code val} is its stack.
     * This overload scans the full 41-slot player inventory and gives the selected slot priority.
     */
    public static IndexEntry<ItemStack> findPlayerInventory(
            Predicate<IndexEntry<ItemStack>> predicate, boolean doNotFSearchWhenOpenOtherScreen, boolean acceptEmpty) {
        return findPlayerInventory(
                predicate, getPlayerInvSize(), doNotFSearchWhenOpenOtherScreen, acceptEmpty, true, false);
    }

    /**
     * Finds the first accepted player-inventory entry, scanning indices {@code [0, searchTo)} after
     * checking the selected slot. Entries carry the player-inventory index in {@code index} and the
     * stack in {@code val}. If another screen is open, slots 36 through 39 are skipped; when
     * {@code doNotFSearchWhenOpenOtherScreen} is true, only the selected slot is considered.
     * Returns {@code null} if no entry is accepted.
     */
    public static IndexEntry<ItemStack> findPlayerInventory(
            Predicate<IndexEntry<ItemStack>> predicate,
            int searchTo,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty,
            boolean handPriority,
            boolean offHandPriority) {
        Inventory pinv = mc.player.getInventory();
        ItemStack item = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
        // we assert player hold block while scaffold, or it will be really annoying
        // the holding block must be a full cube
        int selecedSlot = pinv.getSelectedSlot();
        IndexEntry<ItemStack> result = null;
        IndexEntry<ItemStack> test;
        if ((acceptEmpty || item.count() != 0) && predicate.test((test = new IndexEntry<>(selecedSlot, item)))) {
            result = test;
        }
        if (handPriority && result != null) {
            return result;
        }
        if (result == null && offHandPriority) {
            item = mc.player.getItemInHand(InteractionHand.OFF_HAND);
            if ((acceptEmpty || item.count() != 0) && predicate.test((test = new IndexEntry<>(40, item)))) {
                result = test;
            }
            if (result != null) {
                return result;
            }
        }
        // while player is open Screen
        boolean openScreen = PlayerEntityAccess.of(mc.player).getCurrentServerHandler().containerId
                != mc.player.inventoryMenu.containerId;
        if (doNotFSearchWhenOpenOtherScreen && openScreen) {
            return result;
        }
        for (var i = 0; i < searchTo; ++i) {
            if (openScreen && i >= 36 && i < 40) {
                continue;
            }
            ItemStack stack = pinv.getItem(i);
            test = new IndexEntry<>(i, stack);
            if ((acceptEmpty || !stack.isEmpty()) && predicate.test(test)) {
                //                if(keepInHand.get()){
                //                    MovTasks.getMovExtra().sendPacketsForInventoryAction();
                //                    OptionalInt slotIndex = mc.player.currentScreenHandler.getSlotIndex(pinv, i);
                //                    if(slotIndex.isPresent()){
                //                        mc.gameMode.handleContainerInput(mc.player.currentScreenHandler.syncId,
                // slotIndex.getAsInt(), selecedSlot, ContainerInput.SWAP, mc.player);
                //                        return selecedSlot;
                //                    }
                //                }else
                return new IndexEntry<>(i, stack);
            }
        }
        return null;
    }

    /**
     * Searches the selected hotbar slot, optionally the offhand, then the other hotbar slots in
     * ascending order. The returned index is the player-inventory slot (offhand is {@code 40});
     * returns {@code null} if no eligible stack matches.
     */
    public static IndexEntry<ItemStack> findPlayerHotBarItem(
            Predicate<ItemStack> predicate, boolean acceptEmpty, boolean acceptOffhand) {
        Inventory pinv = mc.player.getInventory();
        ItemStack item = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
        // we assert player hold block while scaffold, or it will be really annoying
        // the holding block must be a full cube
        int selecedSlot = pinv.getSelectedSlot();
        if ((acceptEmpty || item.count() != 0) && predicate.test(item)) {
            return new IndexEntry<>(selecedSlot, item);
        }
        if (acceptOffhand) {
            item = mc.player.getItemInHand(InteractionHand.OFF_HAND);
            if ((acceptEmpty || item.count() != 0) && predicate.test(item)) {
                return new IndexEntry<>(40, item);
            }
        }

        for (var i = 0; i < 9; ++i) {
            ItemStack stack = pinv.getItem(i);
            if (i == selecedSlot) continue;
            if ((acceptEmpty || !stack.isEmpty()) && predicate.test(stack)) {
                //                if(keepInHand.get()){
                //                    MovTasks.getMovExtra().sendPacketsForInventoryAction();
                //                    OptionalInt slotIndex = mc.player.currentScreenHandler.getSlotIndex(pinv, i);
                //                    if(slotIndex.isPresent()){
                //                        mc.gameMode.handleContainerInput(mc.player.currentScreenHandler.syncId,
                // slotIndex.getAsInt(), selecedSlot, ContainerInput.SWAP, mc.player);
                //                        return selecedSlot;
                //                    }
                //                }else
                return new IndexEntry<>(i, stack);
            }
        }
        return null;
    }

    /**
     * Returns the player stack with the greatest non-null score from {@code maxFunction}. A
     * returned entry's index is a player-inventory slot and its value is the stack; ties keep the
     * first candidate. The selected slot is considered first and wins a tie.
     */
    public static IndexEntry<ItemStack> findBestPlayerItem(
            Function<ItemStack, Double> maxFunction, boolean doNotFSearchWhenOpenOtherScreen, boolean acceptEmpty) {
        return findBestPlayerInventory(
                s -> {
                    return maxFunction.apply(s.val());
                },
                doNotFSearchWhenOpenOtherScreen,
                acceptEmpty);
    }

    /** Same as {@link #findBestPlayerItem(Function, boolean, boolean)}, with the scan bounded by {@code size}. */
    public static IndexEntry<ItemStack> findBestPlayerItem(
            Function<ItemStack, Double> maxFunction,
            int size,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty) {
        return findBestPlayerInventory(
                s -> {
                    return maxFunction.apply(s.val());
                },
                size,
                doNotFSearchWhenOpenOtherScreen,
                acceptEmpty);
    }

    /**
     * Returns the player-inventory entry with the greatest non-null score. The function receives
     * each candidate's player-inventory index and stack; ties keep the first candidate. Returns
     * {@code null} if all candidates are excluded or score {@code null}.
     */
    public static IndexEntry<ItemStack> findBestPlayerInventory(
            Function<IndexEntry<ItemStack>, Double> maxFunction,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty) {
        return findBestPlayerInventory(maxFunction, getPlayerInvSize(), doNotFSearchWhenOpenOtherScreen, acceptEmpty);
    }

    /**
     * Scores eligible entries in player-inventory indices {@code [0, searchTo)} and returns the
     * entry with the greatest non-null score. Its {@code index} is the player-inventory slot and
     * its {@code val} is that slot's stack. When another screen is open, indices 36 through 39 are
     * skipped; if searching is disabled in that state, only the selected slot is considered.
     * Equal scores keep the earlier candidate (the selected slot is considered first when
     * {@code handPriority} is true). Returns {@code null} if no candidate scores.
     */
    public static IndexEntry<ItemStack> findBestPlayerInventory(
            Function<IndexEntry<ItemStack>, Double> maxFunction,
            int searchTo,
            boolean doNotFSearchWhenOpenOtherScreen,
            boolean acceptEmpty) {
        // while player is open Screen
        Inventory pinv = mc.player.getInventory();
        ItemStack item = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
        // we assert player hold block while scaffold, or it will be really annoying
        // the holding block must be a full cube
        int selecedSlot = pinv.getSelectedSlot();
        Double maxValue = null;
        IndexEntry<ItemStack> result = null;
        IndexEntry<ItemStack> test = null;
        if ((acceptEmpty || item.count() != 0)) {
            test = new IndexEntry<>(selecedSlot, item);
            maxValue = maxFunction.apply(test);
            if (maxValue != null) {
                result = test;
            }
        }
        boolean openScreen = PlayerEntityAccess.of(mc.player).getCurrentServerHandler().containerId
                != mc.player.inventoryMenu.containerId;
        if (doNotFSearchWhenOpenOtherScreen && openScreen) {
            return result;
        }

        Double currentValue;
        for (var i = 0; i < searchTo; ++i) {
            if (openScreen && i >= 36 && i < 40) {
                continue;
            }
            ItemStack stack = pinv.getItem(i);
            test = new IndexEntry<>(i, stack);
            if ((acceptEmpty || !stack.isEmpty()) && (currentValue = maxFunction.apply(test)) != null) {
                if (maxValue == null || currentValue > maxValue) {
                    maxValue = currentValue;
                    result = test;
                }
            }
        }
        return result;
    }

    /**
     * Returns the first matching slot in {@code slots}. The entry index is the slot's position in
     * that list (not its screen-handler index), and its value is the {@link Slot}. Empty slots are
     * skipped unless {@code acceptEmpty} is true; returns {@code null} when none matches.
     */
    public static IndexEntry<Slot> findScreenSlot(List<Slot> slots, Predicate<Slot> predicate, boolean acceptEmpty) {
        for (var i = 0; i < slots.size(); ++i) {
            var slot = slots.get(i);
            ItemStack stack = slot.getItem();
            if (!acceptEmpty && stack.isEmpty()) continue;
            if (predicate.test(slot)) {
                return new IndexEntry<>(i, slot);
            }
        }
        return null;
    }

    /**
     * Finds the first eligible player slot whose stack matches {@code predicate}. The result index
     * is the corresponding screen-handler slot index and the value is that {@link Slot}; returns
     * {@code null} when no mapped slot matches.
     */
    public static IndexEntry<Slot> findPlayerBackpackItem(
            Predicate<ItemStack> predicate, boolean acceptEmpty, boolean includeCraft) {
        return findPlayerBackpackSlot((slot) -> predicate.test(slot.getItem()), acceptEmpty, includeCraft);
    }

    /**
     * Searches the player's crafting input slots (when the player screen is open and
     * {@code includeCraft} is true), then mapped player-inventory slots. The returned index is a
     * slot index in the current server screen handler, and the value is the corresponding
     * {@link Slot} from the player screen handler. Returns {@code null} when no eligible slot
     * matches.
     */
    public static IndexEntry<Slot> findPlayerBackpackSlot(
            Predicate<Slot> predicate, boolean acceptEmpty, boolean includeCraft) {
        var handler = mc.player.inventoryMenu;
        var serverHandler = PlayerEntityAccess.of(mc.player).getCurrentServerHandler();
        if (serverHandler == handler) {
            if (includeCraft) {
                for (var i = 1; i < 5; ++i) {
                    var slot = handler.slots.get(i);
                    if (!acceptEmpty && slot.getItem().isEmpty()) continue;
                    if (predicate.test(slot)) {
                        return new IndexEntry<>(i, slot);
                    }
                }
            }
        }
        var pinv = mc.player.getInventory();
        for (var i = 0; i < getPlayerInvSize(); ++i) {
            OptionalInt slotIndex = serverHandler.findSlot(pinv, i);
            if (slotIndex.isPresent()) {
                var slot = serverHandler.slots.get(slotIndex.getAsInt());
                if (!acceptEmpty && slot.getItem().isEmpty()) continue;
                if (predicate.test(slot)) {
                    return new IndexEntry<>(slotIndex.getAsInt(), slot);
                }
            }
        }
        return null;
    }

    /**
     * Returns the slot with the greatest non-null score in {@code slots}. The entry index is its
     * position in the supplied list and the value is the {@link Slot}; ties keep the first slot.
     * Empty slots are skipped unless {@code acceptEmpty} is true. Returns {@code null} if no slot
     * receives a score.
     */
    public static IndexEntry<Slot> findBestScreenSlot(
            List<Slot> slots, Function<Slot, Double> maxFunction, boolean acceptEmpty) {
        IndexEntry<Slot> result = null;
        Double maxVal = null;
        for (var i = 0; i < slots.size(); ++i) {
            var slot = slots.get(i);
            ItemStack stack = slot.getItem();
            if (!acceptEmpty && stack.isEmpty()) continue;
            Double val = maxFunction.apply(slot);
            if (val != null) {
                if (maxVal == null || maxVal < val) {
                    maxVal = val;
                    result = new IndexEntry<>(i, slot);
                }
            }
        }
        return result;
    }

    /**
     * Returns the first slot whose stack matches {@code predicate}. The entry index is its position
     * in {@code slots} and the value is the {@link Slot}; empty stacks are skipped unless
     * {@code acceptEmpty} is true. Returns {@code null} when no slot matches.
     */
    public static IndexEntry<Slot> findScreenItem(
            List<Slot> slots, Predicate<ItemStack> predicate, boolean acceptEmpty) {
        for (var i = 0; i < slots.size(); ++i) {
            var slot = slots.get(i);
            ItemStack stack = slot.getItem();
            if (!acceptEmpty && stack.isEmpty()) continue;
            if (predicate.test(stack)) {
                return new IndexEntry<>(i, slot);
            }
        }
        return null;
    }

    /** Counts the total number of items of the given type in the 41 player-inventory slots. */
    public static int computePlayerInventory(Item maxFunction) {
        return (int) computePlayerInventory(
                (stack) -> {
                    if (stack.is(maxFunction)) {
                        return (double) stack.getCount();
                    } else {
                        return null;
                    }
                },
                false);
    }

    /**
     * Sums non-null values returned by {@code maxFunction} over the 41 player-inventory slots.
     * Empty stacks are skipped unless {@code acceptEmpty} is true; the sum starts at {@code 0.0}.
     */
    public static double computePlayerInventory(Function<ItemStack, Double> maxFunction, boolean acceptEmpty) {
        return computePlayerInventory(maxFunction, getPlayerInvSize(), acceptEmpty);
    }

    public static double computePlayerInventory(
            Function<ItemStack, Double> maxFunction, int size, boolean acceptEmpty) {
        double sum = 0.0D;
        Double currentValue;
        Inventory pinv = mc.player.getInventory();
        for (var i = 0; i < size; ++i) {
            ItemStack stack = pinv.getItem(i);
            if ((acceptEmpty || !stack.isEmpty()) && (currentValue = maxFunction.apply(stack)) != null) {
                sum += currentValue;
            }
        }
        return sum;
    }

    /** Returns the number of main-inventory and hotbar slots (indices 0 through 35). */
    public static int getPlayerBackpackSize() {
        return 36;
    }

    /**
     * Returns the number of player-inventory indices searched by these helpers: 36 storage/hotbar
     * slots, 4 armor slots, and the offhand slot at index 40.
     */
    public static int getPlayerInvSize() {
        // 傻逼mojang你给玩家放特么的saddle槽位干什么
        return 41;
    }

    /**
     * Finds the first stack of {@code item}; for {@link Items#AIR}, empty slots are also eligible.
     * The result index is the inventory slot and the value is its stack; returns {@code null} if
     * none matches.
     */
    public static IndexEntry<ItemStack> findItem(Container inventory, Item predicate) {
        return findItem(inventory, (v) -> v.is(predicate), predicate == Items.AIR);
    }

    /**
     * Returns the first stack accepted by {@code predicate}. The result index is the inventory
     * slot and the value is its stack. Empty stacks are skipped unless {@code acceptEmpty} is true;
     * returns {@code null} when no stack matches.
     */
    public static IndexEntry<ItemStack> findItem(
            Container inventory, Predicate<ItemStack> predicate, boolean acceptEmpty) {
        for (var i = 0; i < inventory.getContainerSize(); ++i) {
            if (!acceptEmpty && inventory.getItem(i).isEmpty()) continue;
            if (predicate.test(inventory.getItem(i))) {
                return new IndexEntry<>(i, inventory.getItem(i));
            }
        }
        return null;
    }

    /**
     * Returns the first inventory entry accepted by {@code predicate}. Each entry's {@code index}
     * is the inventory slot and its {@code val} is the stack in that slot. Empty stacks are
     * skipped unless {@code acceptEmpty} is true; returns {@code null} when no entry matches.
     */
    public static IndexEntry<ItemStack> findInventory(
            Container inventory, Predicate<IndexEntry<ItemStack>> predicate, boolean acceptEmpty) {
        IndexEntry<ItemStack> result;
        for (var i = 0; i < inventory.getContainerSize(); ++i) {
            if (!acceptEmpty && inventory.getItem(i).isEmpty()) continue;
            if (predicate.test(result = new IndexEntry<>(i, inventory.getItem(i)))) {
                return result;
            }
        }
        return null;
    }

    /**
     * Returns the inventory stack with the greatest non-null score from {@code predicate}. The
     * result index is the inventory slot and the value is its stack; ties keep the first slot.
     * Returns {@code null} if no eligible stack receives a score.
     */
    public static IndexEntry<ItemStack> findBestItem(
            Container inventory, Function<ItemStack, Double> predicate, boolean acceptEmpty) {
        return findBestInventory(inventory, (v) -> predicate.apply(v.val()), acceptEmpty);
    }

    /**
     * Returns the inventory entry with the greatest non-null score from {@code predicate}. The
     * function receives entries containing the inventory slot index and its stack; the returned
     * entry has the same meaning. Empty stacks are skipped unless {@code acceptEmpty} is true, and
     * ties keep the first slot. Returns {@code null} if no eligible entry receives a score.
     */
    public static IndexEntry<ItemStack> findBestInventory(
            Container inventory, Function<IndexEntry<ItemStack>, Double> predicate, boolean acceptEmpty) {
        IndexEntry<ItemStack> maxResult = null;

        Double maxValue = null;
        for (var i = 0; i < inventory.getContainerSize(); ++i) {
            if (!acceptEmpty && inventory.getItem(i).isEmpty()) continue;
            IndexEntry<ItemStack> result = new IndexEntry<>(i, inventory.getItem(i));
            Double value = predicate.apply(result);
            if (value == null) {
                continue;
            } else if (maxValue == null || maxValue < value) {
                maxValue = value;
                maxResult = result;
            }
        }
        return maxResult;
    }

    /** Returns the selected hotbar slot index from the local player's inventory. */
    public static int getSelectedSlot() {
        return mc.player.getInventory().getSelectedSlot();
    }

    /** Sets the selected hotbar slot index in the local player's inventory. */
    public static void setSelectedSlot(int val) {
        mc.player.getInventory().setSelectedSlot(val);
    }

    /**
     * Returns the selected hotbar stack as an entry whose {@code index} is the selected player
     * inventory slot and whose {@code val} is the selected stack.
     */
    @Nonnull
    public static IndexEntry<ItemStack> getSelectedItem() {
        return new IndexEntry<>(
                InventoryUtils.getSelectedSlot(), mc.player.getInventory().getSelectedItem());
    }

    /**
     * Groups the iterable's stacks by {@link ItemStackSample} and records their zero-based
     * iteration positions. Each map value contains all original indices for that sample, in
     * encounter order.
     */
    public static Map<ItemStackSample, IntList> collectItemIndexes(Iterable<ItemStack> stacks) {
        Map<ItemStackSample, IntList> indexMap = new LinkedHashMap<>();
        int idx = 0;
        for (ItemStack stack : stacks) {
            indexMap.computeIfAbsent(ItemStackSample.of(stack), (i) -> new IntArrayList())
                    .add(idx);
            idx += 1;
        }
        return indexMap;
    }

    /**
     * Copies all 41 player-inventory slots from {@code from} to {@code to}, copying each stack,
     * then copies the selected hotbar slot. The destination must support those slot indices.
     */
    public static void copyInventory(Inventory from, Inventory to) {
        for (var re = 0; re < InventoryUtils.getPlayerInvSize(); ++re) {
            to.setItem(re, from.getItem(re).copy());
        }
        to.setSelectedSlot(from.getSelectedSlot());
    }
}
