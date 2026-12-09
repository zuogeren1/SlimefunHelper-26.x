package me.matl114.hacks.utils.survival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.RegistryUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Repairs damaged Mending items chosen by a predicate with thrown experience bottles. Vanilla bottles grant 3 to 11
 * XP (7 XP expected), and Mending repairs 2 durability per XP on equipped items.
 */
public class MendingManager {
    public enum State {
        IDLE,
        PREPARE,
        THROW,
        WAIT_ORBS,
        CHECK,
        RESTORE,
        DONE
    }

    public record Result(int repaired, int stillDamaged, int bottlesThrown) {}

    public static final int XP_PER_BOTTLE_EXPECTED = 7;
    public static final int XP_PER_BOTTLE_MIN = 3;
    public static final int DURABILITY_PER_XP = 2;
    // Half a stack repairs one fully broken elytra (432 durability) on average.
    public static final int BOTTLES_PER_ITEM = 32;
    public static final Predicate<ItemStack> ELYTRA = stack -> stack.is(Items.ELYTRA);
    private static final int THROW_PER_TICK = 4;
    private static final int ORB_WAIT_MIN_TICKS = 10;
    // A player absorbs at most one orb every 2 ticks (vanilla experiencePickUpDelay) and a bottle splits into up to
    // three orbs, so half a stack of bottles can take over 6 s to absorb.
    // Treat unchanged nearby XP entity counts as stale after 10 seconds and continue the repair check.
    private static final int ORB_COUNT_STABLE_TICKS = 200;
    private static final int MAX_TOP_UP_ROUNDS = 4;
    // Orbs follow the closest player within 8 blocks.
    private static final double ORB_SCAN_RADIUS = 8.0D;

    private static final Minecraft mc = Minecraft.getInstance();

    private final Set<ItemStack> skipped = Collections.newSetFromMap(new IdentityHashMap<>());

    private Predicate<ItemStack> filter = ELYTRA;
    private State state = State.IDLE;
    private CompletableFuture<Result> future;
    private int originalSelectedSlot;
    private int repaired;
    private int stillDamaged;
    private int bottlesThrown;
    private int bottlesToThrow;
    private int waitTicks;
    private int lastNearbyExperienceEntityCount;
    private int orbCountStableTicks;
    private int topUpRounds;
    private ItemStack mainHandTarget;
    // swaps the damaged non-target Mending item parked out of the off hand back; null when nothing is parked
    private Runnable offHandRestore;

    public State getState() {
        return state;
    }

    public boolean isRunning() {
        return state != State.IDLE && state != State.DONE;
    }

    public CompletableFuture<Result> start() {
        return start(ELYTRA);
    }

    public CompletableFuture<Result> start(Predicate<ItemStack> filter) {
        if (isRunning()) {
            return future;
        }

        this.filter = Objects.requireNonNull(filter, "filter");
        repaired = 0;
        stillDamaged = 0;
        bottlesThrown = 0;
        bottlesToThrow = 0;
        waitTicks = 0;
        lastNearbyExperienceEntityCount = 0;
        orbCountStableTicks = 0;
        topUpRounds = 0;
        mainHandTarget = null;
        offHandRestore = null;
        skipped.clear();
        originalSelectedSlot = InventoryUtils.getSelectedSlot();
        future = new CompletableFuture<>();
        state = State.PREPARE;
        return future;
    }

    public void cancel() {
        if (!isRunning()) {
            return;
        }

        if (mc.player != null) {
            InventoryUtils.setSelectedSlot(originalSelectedSlot);
            restoreOffHand();
        }
        state = State.IDLE;
        future.completeExceptionally(new CancellationException("Mending repair cancelled."));
    }

    public void tick() {
        if (mc.player == null || mc.level == null || mc.gameMode == null || !isRunning()) {
            return;
        }
        switch (state) {
            case PREPARE -> prepare();
            case THROW -> throwBottles();
            case WAIT_ORBS -> waitForOrbs();
            case CHECK -> checkRepair();
            case RESTORE -> restore();
            case IDLE, DONE -> {
                // Nothing to do.
            }
        }
    }

    private void prepare() {
        if (!clearOffHand()) {
            return;
        }
        Inventory inventory = mc.player.getInventory();
        // main-hand candidates: targets outside the equipment slots (the off hand and armor are repaired in place)
        List<Target> targets = new ArrayList<>();
        for (int index = 0; index < Inventory.INVENTORY_SIZE; index++) {
            addTarget(targets, index, inventory.getItem(index));
        }
        targets.sort(Comparator.comparingInt(target -> remainingDurability(target.stack())));

        boolean equippedNeedsRepair = isActiveTarget(inventory.getItem(Inventory.SLOT_OFFHAND));
        for (EquipmentSlot slot :
                List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            if (isActiveTarget(mc.player.getItemBySlot(slot))) {
                equippedNeedsRepair = true;
                break;
            }
        }
        if (targets.isEmpty() && !equippedNeedsRepair) {
            state = State.RESTORE;
            return;
        }
        if (countExperienceBottles() == 0) {
            state = State.RESTORE;
            return;
        }

        mainHandTarget = null;
        if (!targets.isEmpty()) {
            Target target = targets.get(0);
            if (target.index() < 9) {
                InventoryUtils.setSelectedSlot(target.index());
            } else if (InvExtra.INSTANCE.swapInventoryIndexes(target.index(), InventoryUtils.getSelectedSlot())
                    == null) {
                return;
            }
            mainHandTarget = target.stack();
        } else if (!holdUnrepairable()) {
            return;
        }

        topUpRounds = 0;
        bottlesToThrow = Math.min(countExperienceBottles(), Math.max(1, estimateEquippedBottles()));
        state = State.THROW;
    }

    private void addTarget(List<Target> targets, int index, ItemStack stack) {
        if (isActiveTarget(stack)) {
            targets.add(new Target(index, stack));
        }
    }

    /** A target not given up on yet. */
    private boolean isActiveTarget(ItemStack stack) {
        return isTarget(stack) && !skipped.contains(stack);
    }

    /** Mending cannot put XP into it: not a Mending item, or not damaged (empty included). */
    private static boolean isUnrepairable(ItemStack stack) {
        return !isMendingItem(stack) || !stack.isDamaged();
    }

    /**
     * No target is left for the main hand: holds a slot Mending cannot repair, so the XP does not go into another
     * item. Prefers the selected slot, then an empty hotbar slot, then another hotbar slot, otherwise swaps such a
     * stack in from the main inventory. Returns false when a swap could not be sent (retried next tick).
     */
    private boolean holdUnrepairable() {
        Inventory inventory = mc.player.getInventory();
        int selected = InventoryUtils.getSelectedSlot();
        if (isUnrepairable(inventory.getItem(selected))) {
            return true;
        }
        int hotbar = findUnrepairable(0, Inventory.getSelectionSize());
        if (hotbar >= 0) {
            InventoryUtils.setSelectedSlot(hotbar);
            return true;
        }
        int main = findUnrepairable(Inventory.getSelectionSize(), Inventory.INVENTORY_SIZE);
        // every slot holds a damaged Mending item: nothing to switch to
        return main < 0 || InvExtra.INSTANCE.swapInventoryIndexes(main, selected) != null;
    }

    /** An empty slot in [from, to), otherwise one Mending cannot repair that holds no XP bottles; -1 when none. */
    private static int findUnrepairable(int from, int to) {
        Inventory inventory = mc.player.getInventory();
        int other = -1;
        for (int index = from; index < to; index++) {
            ItemStack stack = inventory.getItem(index);
            if (stack.isEmpty()) {
                return index;
            }
            if (other < 0 && isUnrepairable(stack) && !stack.is(Items.EXPERIENCE_BOTTLE)) {
                other = index;
            }
        }
        return other;
    }

    /**
     * Keeps the off hand from taking XP: a damaged Mending item there that is not an active target is parked in the
     * main inventory (an empty slot first) and put back by {@link #restoreOffHand()}. A target stays and is repaired
     * in place. Returns false when the swap could not be sent (retried next tick).
     */
    private boolean clearOffHand() {
        ItemStack offHand = mc.player.getInventory().getItem(Inventory.SLOT_OFFHAND);
        if (offHandRestore != null || isUnrepairable(offHand) || isActiveTarget(offHand)) {
            return true;
        }
        int slot = findUnrepairable(Inventory.getSelectionSize(), Inventory.INVENTORY_SIZE);
        if (slot < 0) {
            int hotbar = findUnrepairable(0, Inventory.getSelectionSize());
            slot = hotbar == InventoryUtils.getSelectedSlot() ? -1 : hotbar;
        }
        if (slot < 0) {
            // no slot to park it in
            return true;
        }
        Runnable restore = InvExtra.INSTANCE.swapInventoryIndexes(Inventory.SLOT_OFFHAND, slot);
        if (restore == null) {
            return false;
        }
        offHandRestore = restore;
        return true;
    }

    /** Puts the parked off-hand item back; idempotent. */
    private void restoreOffHand() {
        if (offHandRestore != null) {
            Runnable restore = offHandRestore;
            offHandRestore = null;
            restore.run();
        }
    }

    private void throwBottles() {
        var entry = InventoryUtils.findPlayerItem(stack -> stack.is(Items.EXPERIENCE_BOTTLE), true, false);
        if (entry == null) {
            beginOrbWait();
            return;
        }

        boolean offhand = entry.index() == Inventory.SLOT_OFFHAND;
        Runnable restore = offhand ? null : InvExtra.INSTANCE.swapItemToHotbarCache(entry.index());
        if (!offhand && restore == null) {
            return;
        }

        int thrown =
                Math.min(Math.min(THROW_PER_TICK, bottlesToThrow), entry.val().getCount());
        for (int i = 0; i < thrown; i++) {
            InteractionTasks.interactItem(
                    offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, 90.0F, mc.player.getYRot(), true, true);
        }
        if (restore != null) restore.run();
        bottlesThrown += thrown;
        bottlesToThrow -= thrown;
        if (bottlesToThrow <= 0) {
            beginOrbWait();
        }
    }

    private void beginOrbWait() {
        waitTicks = 0;
        lastNearbyExperienceEntityCount = countNearbyExperienceEntities();
        orbCountStableTicks = 0;
        state = State.WAIT_ORBS;
    }

    private void waitForOrbs() {
        waitTicks++;
        int entityCount = countNearbyExperienceEntities();
        if (entityCount == lastNearbyExperienceEntityCount) {
            orbCountStableTicks++;
        } else {
            lastNearbyExperienceEntityCount = entityCount;
            orbCountStableTicks = 0;
        }

        if (waitTicks >= ORB_WAIT_MIN_TICKS && entityCount == 0 || orbCountStableTicks >= ORB_COUNT_STABLE_TICKS) {
            state = State.CHECK;
        }
    }

    private int countNearbyExperienceEntities() {
        var searchBox = mc.player.getBoundingBox().inflate(ORB_SCAN_RADIUS);
        return mc.level
                        .getEntitiesOfClass(ExperienceOrb.class, searchBox, entity -> true)
                        .size()
                + mc.level
                        .getEntitiesOfClass(ThrownExperienceBottle.class, searchBox, entity -> true)
                        .size();
    }

    private void checkRepair() {
        List<ItemStack> damaged = getEquippedTargets();
        if (damaged.isEmpty()) {
            if (mainHandTarget != null) {
                repaired++;
            }
            mainHandTarget = null;
            state = State.PREPARE;
            return;
        }
        if (countExperienceBottles() == 0) {
            state = State.RESTORE;
            return;
        }
        if (topUpRounds < MAX_TOP_UP_ROUNDS) {
            if (!clearOffHand()) {
                return;
            }
            topUpRounds++;
            bottlesToThrow = Math.min(countExperienceBottles(), Math.max(1, estimateEquippedBottles()));
            state = State.THROW;
            return;
        }

        if (mainHandTarget != null) {
            skipped.add(mainHandTarget);
        } else {
            skipped.addAll(damaged);
        }
        mainHandTarget = null;
        state = State.PREPARE;
    }

    private void restore() {
        InventoryUtils.setSelectedSlot(originalSelectedSlot);
        restoreOffHand();
        stillDamaged = countDamagedMendingItems(filter);
        state = State.DONE;
        future.complete(new Result(repaired, stillDamaged, bottlesThrown));
    }

    private int estimateEquippedBottles() {
        int total = 0;
        for (ItemStack stack : getEquippedTargets()) {
            total += estimateBottles(stack);
        }
        for (EquipmentSlot slot :
                List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            ItemStack stack = mc.player.getItemBySlot(slot);
            if (isMendingItem(stack) && stack.isDamaged() && !isTarget(stack)) {
                total += estimateBottles(stack);
            }
        }
        return total;
    }

    private boolean isTarget(ItemStack stack) {
        return isDamagedMendingItem(stack, filter);
    }

    private List<ItemStack> getEquippedTargets() {
        List<ItemStack> damaged = new ArrayList<>(6);
        addEquippedTarget(damaged, mc.player.getMainHandItem());
        addEquippedTarget(damaged, mc.player.getOffhandItem());
        addEquippedTarget(damaged, mc.player.getItemBySlot(EquipmentSlot.HEAD));
        addEquippedTarget(damaged, mc.player.getItemBySlot(EquipmentSlot.CHEST));
        addEquippedTarget(damaged, mc.player.getItemBySlot(EquipmentSlot.LEGS));
        addEquippedTarget(damaged, mc.player.getItemBySlot(EquipmentSlot.FEET));
        return damaged;
    }

    private void addEquippedTarget(List<ItemStack> targets, ItemStack stack) {
        if (isTarget(stack)) {
            targets.add(stack);
        }
    }

    private static int countExperienceBottles() {
        if (mc.player == null) {
            return 0;
        }
        Inventory inventory = mc.player.getInventory();
        int count = 0;
        for (int index = 0; index <= Inventory.SLOT_OFFHAND; index++) {
            ItemStack stack = inventory.getItem(index);
            if (stack.is(Items.EXPERIENCE_BOTTLE)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    public static boolean isMendingElytra(ItemStack stack) {
        return stack != null && stack.is(Items.ELYTRA) && isMendingItem(stack);
    }

    public static boolean isMendingItem(ItemStack stack) {
        if (stack == null || stack.isEmpty() || mc.getConnection() == null) {
            return false;
        }
        Holder<Enchantment> mending =
                RegistryUtils.getRegistryEntry(ItemStackUtils.registry(), Enchantments.MENDING);
        return mending != null && EnchantmentHelper.getItemEnchantmentLevel(mending, stack) > 0;
    }

    public static int estimateBottles(ItemStack stack) {
        return estimateBottlesFor(stack, DURABILITY_PER_XP * XP_PER_BOTTLE_EXPECTED);
    }

    public static int estimateMaxBottles(ItemStack stack) {
        return estimateBottlesFor(stack, DURABILITY_PER_XP * XP_PER_BOTTLE_MIN);
    }

    private static int estimateBottlesFor(ItemStack stack, int durabilityPerBottle) {
        if (stack == null || stack.isEmpty() || !stack.isDamaged()) {
            return 0;
        }
        return (stack.getDamageValue() + durabilityPerBottle - 1) / durabilityPerBottle;
    }

    public static int countDamagedMendingElytra() {
        return countDamagedMendingItems(ELYTRA);
    }

    public static int countDamagedMendingItems(Predicate<ItemStack> filter) {
        Objects.requireNonNull(filter, "filter");
        if (mc.player == null) {
            return 0;
        }
        Inventory inventory = mc.player.getInventory();
        int count = 0;
        for (int index = 0; index < Inventory.INVENTORY_SIZE; index++) {
            if (isDamagedMendingItem(inventory.getItem(index), filter)) {
                count++;
            }
        }
        if (isDamagedMendingItem(inventory.getItem(Inventory.SLOT_OFFHAND), filter)) {
            count++;
        }
        for (EquipmentSlot slot :
                List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            if (isDamagedMendingItem(mc.player.getItemBySlot(slot), filter)) {
                count++;
            }
        }
        return count;
    }

    public static int requiredBottlesForSupply() {
        return requiredBottlesForSupply(ELYTRA);
    }

    public static int requiredBottlesForSupply(Predicate<ItemStack> filter) {
        int xp = calculateXPCount(filter);
        return (xp + XP_PER_BOTTLE_EXPECTED - 1) / XP_PER_BOTTLE_EXPECTED;
    }

    /**
     * XP needed for the targets anywhere in the inventory plus every damaged Mending armor piece (worn armor takes XP
     * and is not moved). Non-target items in either hand are not counted: the manager moves them out of the hands.
     */
    public static int calculateXPCount(Predicate<ItemStack> filter) {
        Objects.requireNonNull(filter, "filter");
        if (mc.player == null || countDamagedMendingItems(filter) == 0) {
            return 0;
        }
        int durability = 0;
        Inventory inventory = mc.player.getInventory();
        for (int index = 0; index < Inventory.INVENTORY_SIZE; index++) {
            ItemStack stack = inventory.getItem(index);
            if (isDamagedMendingItem(stack, filter)) {
                durability += stack.getDamageValue();
            }
        }
        ItemStack offhand = inventory.getItem(Inventory.SLOT_OFFHAND);
        if (isDamagedMendingItem(offhand, filter)) {
            durability += offhand.getDamageValue();
        }
        for (EquipmentSlot slot :
                List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            ItemStack stack = mc.player.getItemBySlot(slot);
            if (isMendingItem(stack) && stack.isDamaged()) {
                durability += stack.getDamageValue();
            }
        }
        return (durability + DURABILITY_PER_XP - 1) / DURABILITY_PER_XP;
    }

    private static boolean isDamagedMendingItem(ItemStack stack, Predicate<ItemStack> filter) {
        return isMendingItem(stack) && stack.isDamaged() && filter.test(stack);
    }

    private static int remainingDurability(ItemStack stack) {
        if (stack.get(DataComponents.UNBREAKABLE) != null || !stack.isDamageableItem()) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    private record Target(int index, ItemStack stack) {}
}
