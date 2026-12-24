package me.matl114.hacks.utils.interact;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import javax.annotation.Nullable;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.task.ServerFeature;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.managers.Tasks;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;

/** Runs placement requests in order and restores item swaps at the end of each tick. */
public final class InteractionQueue {
    private static final TaskAction COMPLETED = new TaskAction.Status(TaskAction.Action.SUCCESS);
    private static final TaskAction WAITING = new TaskAction.Status(TaskAction.Action.PAUSE);
    private static final TaskAction ABORTED = new TaskAction.Status(TaskAction.Action.TERMINATE);

    private final Deque<InteractRequest> requests = new ArrayDeque<>();
    private final Deque<SwapFrame> swaps = new ArrayDeque<>();
    private final int maxPerTick;
    private final InteractionHand hand;
    private final GhostHandMode ghostHandMode;
    private final LegalInteractMode interactMode;
    private final PlaceOption placeOption;
    private final boolean swingHand;
    private TaskAction.Action status = TaskAction.Action.SUCCESS;
    private boolean restorePending;
    private boolean ticking;
    private long tick;
    private long windowStart = -1;
    private int windowInteractions;

    public InteractionQueue(
            InteractionHand hand,
            GhostHandMode ghostHandMode,
            PlaceOption placeOption,
            LegalInteractMode interactMode,
            boolean swingHand) {
        this(
                ServerFeature.INSTANCE.interactPacketLimit.get(),
                hand,
                ghostHandMode,
                placeOption,
                interactMode,
                swingHand);
    }

    public InteractionQueue(
            int maxPerTick,
            InteractionHand hand,
            GhostHandMode ghostHandMode,
            PlaceOption placeOption,
            LegalInteractMode interactMode,
            boolean swingHand) {
        if (maxPerTick <= 0) throw new IllegalArgumentException("maxPerTick must be positive");
        this.maxPerTick = maxPerTick;
        this.hand = hand;
        this.ghostHandMode = ghostHandMode;
        this.placeOption = placeOption;
        this.interactMode = interactMode;
        this.swingHand = swingHand;
    }

    public void enqueueAll(Collection<? extends InteractRequest> batch) {
        requests.addAll(batch);
        if (!batch.isEmpty()) status = TaskAction.Action.PAUSE;
    }

    /** Inserts follow-up requests ahead of the remaining queue; call from a success callback. */
    public void enqueueNext(Collection<? extends InteractRequest> batch) {
        var reversed = new ArrayDeque<InteractRequest>();
        reversed.addAll(batch);
        while (!reversed.isEmpty()) requests.addFirst(reversed.removeLast());
        if (!batch.isEmpty()) status = TaskAction.Action.PAUSE;
    }

    public void clear() {
        requests.clear();
        status = TaskAction.Action.TERMINATE;
        if (!ticking) finishSwaps();
    }

    public boolean isEmpty() {
        return requests.isEmpty() && swaps.isEmpty() && !restorePending;
    }

    public boolean isWait() {
        return status == TaskAction.Action.PAUSE;
    }

    public boolean isSuccess() {
        return status == TaskAction.Action.SUCCESS;
    }

    public boolean isTerminate() {
        return status == TaskAction.Action.TERMINATE;
    }

    public PlaceOption placeOption() {
        return placeOption;
    }

    /**
     * Succeeds by using the item in this queue's hand on {@code hit}. To succeed without interacting call
     * {@link #success()}; a {@code null} {@code hit} still does the same, kept only for compatibility.
     */
    public TaskAction success(@Nullable BlockHitResult hit) {
        return success(UseOnBlockHandler.DEFAULT, hit, hand);
    }

    /** Like {@link #success(BlockHitResult)}, with {@code hand} ({@code null} means this queue's hand). */
    public TaskAction success(@Nullable BlockHitResult hit, @Nullable InteractionHand hand) {
        return success(UseOnBlockHandler.DEFAULT, hit, hand);
    }

    /** Like {@link #success(BlockHitResult)}, interacting through {@code handler}. */
    public TaskAction success(UseOnBlockHandler handler, @Nullable BlockHitResult hit) {
        return success(handler, hit, hand);
    }

    /** Like {@link #success(BlockHitResult)}, interacting through {@code handler} with {@code hand}. */
    public TaskAction success(UseOnBlockHandler handler, @Nullable BlockHitResult hit, @Nullable InteractionHand hand) {
        return hit == null ? COMPLETED : new TaskAction.UseOnBlock(handler, hand == null ? this.hand : hand, hit);
    }

    /**
     * Succeeds by using the item in this queue's hand while facing {@code rotation} (empty components are not
     * required, {@link Rotation#EMPTY} uses it without any rotation). To succeed without interacting call
     * {@link #success()}; a {@code null} {@code rotation} still does the same, kept only for compatibility.
     */
    public TaskAction success(@Nullable Rotation rotation) {
        return success(UseHandler.DEFAULT, rotation, hand);
    }

    /** Like {@link #success(Rotation)}, with {@code hand} ({@code null} means this queue's hand). */
    public TaskAction success(@Nullable Rotation rotation, @Nullable InteractionHand hand) {
        return success(UseHandler.DEFAULT, rotation, hand);
    }

    /** Like {@link #success(Rotation)}, using the item through {@code handler}. */
    public TaskAction success(UseHandler handler, @Nullable Rotation rotation) {
        return success(handler, rotation, hand);
    }

    /** Like {@link #success(Rotation)}, using the item through {@code handler} with {@code hand}. */
    public TaskAction success(UseHandler handler, @Nullable Rotation rotation, @Nullable InteractionHand hand) {
        return rotation == null
                ? COMPLETED
                : new TaskAction.UseItem(handler, hand == null ? this.hand : hand, rotation);
    }

    public TaskAction success() {
        return COMPLETED;
    }

    public TaskAction pause() {
        return WAITING;
    }

    public TaskAction abort() {
        return ABORTED;
    }

    public void tick() {
        if (Minecraft.getInstance().player == null) {
            requests.clear();
            swaps.clear();
            restorePending = false;
            status = TaskAction.Action.TERMINATE;
            return;
        }
        if (status == TaskAction.Action.TERMINATE) return;
        tick++;
        status = TaskAction.Action.PAUSE;
        if (restorePending) return;
        if (windowStart >= 0 && tick - windowStart >= 6) {
            windowStart = -1;
            windowInteractions = 0;
        }
        ticking = true;
        try {
            int executed = 0;
            while (executed < maxPerTick && !requests.isEmpty()) {
                if (windowInteractions >= 9) return;
                InteractRequest request = requests.peekFirst();
                IndexEntry<ItemStack> item = findItem(request);
                TaskAction result = request.tickTask(this, item != null);
                if (status == TaskAction.Action.TERMINATE) return;
                if (result == null || result.action() == TaskAction.Action.TERMINATE) {
                    clear();
                    return;
                }
                if (result.action() == TaskAction.Action.PAUSE) return;
                if (result.action() == TaskAction.Action.SUCCESS) {
                    InteractResult result0 = result.handler() == null ? null : place(request, item, result);
                    if (result0 != null && !result0.isSuccess()) {
                        clear();
                        return;
                    }
                    requests.removeFirst();
                    if (result0 == null || result0.isFinished()) {
                        request.successCallback(this);
                    } else if (result0.isDelayedFinish()) {
                        Tasks.scheduleDelayed(
                                () -> {
                                    request.successCallback(this);
                                },
                                0);
                    }
                    if (status == TaskAction.Action.TERMINATE) return;
                } else {
                    requests.removeFirst();
                }
                executed++;
            }
            if (status != TaskAction.Action.TERMINATE) {
                status = requests.isEmpty() ? TaskAction.Action.SUCCESS : TaskAction.Action.PAUSE;
            }
        } finally {
            ticking = false;
            finishSwaps();
        }
    }

    private IndexEntry<ItemStack> findItem(InteractRequest request) {
        if (InvExtra.INSTANCE == null) return null;
        IndexEntry<ItemStack> bestEntry = findInventoryItem(request, null, -1);
        Double bestScore = bestEntry == null ? null : request.itemScore(this, bestEntry.val());
        IndexEntry<ItemStack> selectedEntry = bestEntry;
        Double selectedScore = bestScore;
        boolean frameSelected = false;
        for (SwapFrame frame : swaps) {
            Double frameScore = request.itemScore(this, frame.previousHand());
            if (frameScore == null) continue;
            if (bestScore != null && frameScore < bestScore) continue;
            if (frameSelected && frameScore <= selectedScore) continue;
            IndexEntry<ItemStack> previousItem = findInventoryItem(request, frame.previousHand(), frame.previousSlot());
            if (previousItem != null) {
                selectedEntry = previousItem;
                selectedScore = frameScore;
                frameSelected = true;
            }
        }
        return frameSelected ? selectedEntry : bestEntry;
    }

    private IndexEntry<ItemStack> findInventoryItem(
            InteractRequest request, ItemStack preferredStack, int preferredSlot) {
        var inventory = Minecraft.getInstance().player.getInventory();
        if (preferredStack != null
                && preferredSlot >= 0
                && inventory.getItem(preferredSlot) == preferredStack
                && InvExtra.INSTANCE.canSwapItemToHand(preferredSlot, hand == InteractionHand.OFF_HAND, ghostHandMode)) {
            Double score = request.itemScore(this, preferredStack);
            if (score != null) return new IndexEntry<>(preferredSlot, preferredStack);
        }
        IndexEntry<ItemStack> item = InventoryUtils.findBestPlayerInventory(
                entry -> {
                    if (!InvExtra.INSTANCE.canSwapItemToHand(entry.index(), hand == InteractionHand.OFF_HAND, ghostHandMode)) {
                        return null;
                    }
                    if (preferredStack != null && entry.val() != preferredStack) return null;
                    return request.itemScore(this, entry.val());
                },
                InventoryUtils.getPlayerInvSize(),
                false,
                true);
        if (item == null) return null;
        Double score = request.itemScore(this, item.val());
        return score == null ? null : item;
    }

    private boolean matches(InteractRequest request, ItemStack stack) {
        return stack != null && request.itemScore(this, stack) != null;
    }

    private InteractResult place(InteractRequest request, IndexEntry<ItemStack> item, TaskAction action) {
        if (item == null || !InteractionTasks.canHandleInteract(interactMode, action))
            return InteractResult.UNREACHABLE_STATE;
        if (!selectItem(request, item)) return InteractResult.UNREACHABLE_STATE;
        InteractResult result = InteractionTasks.handlePlaceMode(interactMode, action, swingHand);
        if (!result.isSuccess()) {
            return result;
        }
        if (windowStart < 0) windowStart = tick;
        windowInteractions++;
        return result;
    }

    private boolean selectItem(InteractRequest request, IndexEntry<ItemStack> item) {
        if (item == null) return false;
        Double expectedScore = request.itemScore(this, item.val());
        if (expectedScore == null) return false;
        var player = Minecraft.getInstance().player;
        ItemStack held = player.getItemInHand(hand);
        boolean alreadySelected =
                hand == InteractionHand.MAIN_HAND ? item.index() == InventoryUtils.getSelectedSlot() : item.index() == 40;
        if (!alreadySelected) {
            int selectedBefore = InventoryUtils.getSelectedSlot();
            Runnable restore = InvExtra.INSTANCE.swapItemToHand(item.index(), hand == InteractionHand.OFF_HAND, ghostHandMode);
            if (restore == null) return false;
            // 原手持物要么仍留在原选中槽位(切换快捷栏)，要么被换到 item.index()(物品栏切换)；
            // 按实际位置判定，不依赖鬼手模式(HOT_BAR_CACHED/MIXED 的方式取决于槽位与物品)
            int previousSlot = hand == InteractionHand.MAIN_HAND && player.getInventory().getItem(selectedBefore) == held
                    ? selectedBefore
                    : item.index();
            ItemStack selected = player.getItemInHand(hand);
            // Keep the previous stack instance and its inventory slot so later requests can reuse it.
            swaps.push(new SwapFrame(held, previousSlot, restore));
            if (!hasItemScore(request, selected, expectedScore)) return false;
        }
        return hasItemScore(request, player.getItemInHand(hand), expectedScore);
    }

    private boolean hasItemScore(InteractRequest request, ItemStack stack, double expectedScore) {
        Double score = request.itemScore(this, stack);
        return score != null && Double.compare(score, expectedScore) == 0;
    }

    private void finishSwaps() {
        if (swaps.isEmpty() || restorePending) return;
        if (interactMode.canMultiRotPlace()) {
            unwindSwaps();
            return;
        }
        restorePending = true;
        if (status != TaskAction.Action.TERMINATE) status = TaskAction.Action.PAUSE;
        try {
            InteractionTasks.finishInteractGhostHand(interactMode, () -> {
                try {
                    unwindSwaps();
                } finally {
                    restorePending = false;
                    if (status != TaskAction.Action.TERMINATE) {
                        status = requests.isEmpty() ? TaskAction.Action.SUCCESS : TaskAction.Action.PAUSE;
                    }
                }
            });
        } catch (RuntimeException exception) {
            restorePending = false;
            throw exception;
        }
    }

    private void unwindSwaps() {
        while (!swaps.isEmpty()) swaps.pop().restore().run();
    }

    private record SwapFrame(ItemStack previousHand, int previousSlot, Runnable restore) {}
}

