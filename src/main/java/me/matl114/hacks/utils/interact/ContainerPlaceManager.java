package me.matl114.hacks.utils.interact;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import lombok.val;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.hacks.utils.tasks.CounterExecutor;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.collections.FlagEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A FIFO queue of single block interactions: placing a container block and opening it. Requests run one at a time.
 *
 * <p>A request only knows whether it has interacted yet. Until then it tries to interact every tick, and is failed
 * and evicted when the interaction is impossible (target gone, out of range, nothing to place). After the
 * interaction packet is sent it waits for the server's ack of that sequence ({@link SequencedActionManager}), and the
 * ack evicts it. The server acks at the end of its tick, after the screen packets of a successful open, so an open
 * that is acked before its screen arrived did not open.
 *
 * <p>Placing and opening are two requests queued together and sharing one set of callbacks. {@code postPlace}
 * receives the position once the container block is there (after the placement ack, or right after sending when
 * opening on the client prediction is allowed), {@code postInteract} the position after the opening packet is sent,
 * and {@code postOpen} the handler after its inventory contents arrive. Each non-null callback is called exactly once;
 * on failure the ones not called yet receive {@code null} in the order {@code postPlace}, {@code postInteract},
 * {@code postOpen}. A place-or-open target that opens an existing container never calls {@code postPlace}.
 *
 * <p>{@code postOpen} runs while the screen's inventory packet is being handled. Container clicks work there, but
 * closing the screen in the same call makes the server drop those clicks; defer the close, e.g. with
 * {@code Tasks.scheduleDelayed(..., 0)}.
 */
public abstract class ContainerPlaceManager {
    /**
     * Ticks a sent interaction may wait for its ack before an off-hand item use is sent. The server acks that use's
     * newer sequence, and an ack covers every lower sequence, so an interaction the server dropped without an ack
     * (e.g. out of range) still ends.
     */
    private static final int ACK_NUDGE_TICKS = 30;

    protected final Minecraft mc = Minecraft.getInstance();
    private final Deque<Request> queue = new ArrayDeque<>();
    private Request active;
    /**
     * Shared with the open request whose ack is awaited. A screen future only counts while this is still the token
     * of its own interaction, so a screen of a later interaction is never taken for an earlier one.
     */
    private Object waitingOpenToken;

    /** One caller request: its target position and callbacks, shared by its place and open requests. */
    private static final class Target {
        private BlockPos pos;
        private final Slot itemSlot;
        private final boolean openSameTick;
        // positions this target may place at or open an existing container at; checked again before each packet
        private final Predicate<BlockPos> posFilter;
        private final Consumer<BlockPos> postPlace;
        private final Consumer<BlockPos> postInteract;
        private final Consumer<AbstractContainerMenu> postOpen;
        private boolean failed;
        private boolean opened;
        private boolean placeNotified;
        private boolean interactNotified;
        private boolean openNotified;
        // the target is an existing container, so it never places
        private boolean existing;

        private Target(
                @Nullable BlockPos pos,
                @Nullable Slot itemSlot,
                boolean openSameTick,
                @Nullable Predicate<BlockPos> posFilter,
                @Nullable Consumer<BlockPos> postPlace,
                @Nullable Consumer<BlockPos> postInteract,
                @Nullable Consumer<AbstractContainerMenu> postOpen) {
            this.pos = pos;
            this.itemSlot = itemSlot;
            this.openSameTick = openSameTick;
            this.posFilter = posFilter == null ? p -> true : posFilter;
            this.postPlace = postPlace;
            this.postInteract = postInteract;
            this.postOpen = postOpen;
        }
    }

    /** One interaction of a target. */
    private static final class Request {
        private final Target target;
        private final boolean place;
        // place request of placeOrOpen: skipped when an existing container is found
        private final boolean openExisting;
        private BlockHitResult finalHitResult;
        // a PENDING_SUCCESS interaction whose packet is only sent later in this tick
        private boolean sending;
        private int lowSeq = -1;
        private int highSeq = -1;
        // ticks waited for the ack since the interaction was sent or since the last off-hand use
        private final CounterExecutor ackWait = new CounterExecutor();
        // open request: token of its sent interaction, shared with ContainerPlaceManager.waitingOpenToken
        private Object openToken;

        private Request(Target target, boolean place, boolean openExisting) {
            this.target = target;
            this.place = place;
            this.openExisting = openExisting;
        }
    }

    protected abstract boolean isContainerBlock(BlockPos pos);

    protected abstract boolean canOpen(BlockPos pos, BlockState state);

    @Nullable
    protected abstract BlockState getBlockPlacement(BlockHitResult hit);

    public abstract boolean hasPlaceItem(@Nullable Slot itemSlot);

    protected abstract InteractResult interactPlace(
            BlockHitResult hit, BlockState targetState, @Nullable Slot itemSlot);

    public void requestOpen(
            @Nullable BlockPos pos,
            @Nullable Consumer<BlockPos> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        Target target =
                new Target(pos == null ? null : pos.immutable(), null, false, null, null, postInteract, postOpen);
        target.existing = true;
        if (pos == null) {
            failTarget(target);
            return;
        }
        queue.addLast(new Request(target, false, false));
    }

    public void requestPlace(
            @Nullable Slot itemSlot,
            boolean openSameTick,
            @Nullable Consumer<BlockPos> postPlace,
            @Nullable Consumer<BlockPos> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        requestPlace(itemSlot, openSameTick, null, postPlace, postInteract, postOpen);
    }

    /**
     * Like {@link #requestPlace(Slot, boolean, Consumer, Consumer, Consumer)}, placing only at a position accepted
     * by {@code posFilter} (in addition to the interaction range); the target fails when none is.
     */
    public void requestPlace(
            @Nullable Slot itemSlot,
            boolean openSameTick,
            @Nullable Predicate<BlockPos> posFilter,
            @Nullable Consumer<BlockPos> postPlace,
            @Nullable Consumer<BlockPos> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        Target target = new Target(null, itemSlot, openSameTick, posFilter, postPlace, postInteract, postOpen);
        queue.addLast(new Request(target, true, false));
        queue.addLast(new Request(target, false, false));
    }

    public void placeOrOpen(
            boolean openSameTick,
            @Nullable Consumer<BlockPos> postPlace,
            @Nullable Consumer<BlockPos> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        placeOrOpen(openSameTick, null, postPlace, postInteract, postOpen);
    }

    /**
     * Like {@link #placeOrOpen(boolean, Consumer, Consumer, Consumer)}, opening an existing container or placing
     * only at a position accepted by {@code posFilter} (in addition to the interaction range).
     */
    public void placeOrOpen(
            boolean openSameTick,
            @Nullable Predicate<BlockPos> posFilter,
            @Nullable Consumer<BlockPos> postPlace,
            @Nullable Consumer<BlockPos> postInteract,
            @Nullable Consumer<AbstractContainerMenu> postOpen) {
        Target target = new Target(null, null, openSameTick, posFilter, postPlace, postInteract, postOpen);
        queue.addLast(new Request(target, true, true));
        queue.addLast(new Request(target, false, false));
    }

    public void reset() {
        clear();
    }

    boolean waitNextTick = false;

    public void tick(boolean someBusy) {
        if (mc.player == null || mc.level == null) {
            clear();
            return;
        }
        waitNextTick = false;
        // a request evicted without waiting (skipped, failed, acked) lets the next one start in the same tick
        while (true) {
            if (waitNextTick) {
                return;
            }
            if (active == null) {
                active = queue.pollFirst();
                if (active == null) return;
            }
            Request request = active;
            if (request.target.failed) {
                evict(request);
                continue;
            }
            if (request.sending) return;
            if (request.finalHitResult != null) {
                if (SequencedActionManager.INSTANCE.isWaitingBlockUseOnResponse((val, useItem) -> {
                    return val > request.lowSeq
                            && val <= request.highSeq
                            && Objects.equals(useItem.hitResult().getBlockPos(), request.finalHitResult.getBlockPos())
                            && Objects.equals(useItem.hitResult().getDirection(), request.finalHitResult.getDirection());
                })) {
                    // no ack for too long: an off-hand item use gets a newer sequence acked, which also acks this
                    // one (the awaited range stays as it is)
                    request.ackWait.countdown(
                            ACK_NUDGE_TICKS, () -> InteractionTasks.interactItem(InteractionHand.OFF_HAND, true, false));
                    return;
                }
                onAck(request);
            } else if (request.place) {
                if ((!someBusy || !request.target.openSameTick)
                        && (!request.target.openSameTick || InvExtra.INSTANCE.getInventoryPacketDelay() <= 0)) {
                    tryPlace(request);
                }
            } else {
                if (!someBusy && InvExtra.INSTANCE.getInventoryPacketDelay() <= 0) {
                    tryOpen(request);
                }
            }
            if (active == request) return;
        }
    }

    private void onAck(Request request) {
        Target target = request.target;
        evict(request);
        if (request.place) {
            if (isContainerBlock(target.pos)) {
                notifyPlace(target, target.pos);
            } else {
                // placement rejected by the server
                failTarget(target);
            }
        } else if (!target.opened) {
            // acked without a screen: the container did not open
            failTarget(target);
        }
    }

    private void tryPlace(Request request) {
        Target target = request.target;
        BlockHitResult hit;
        if (target.pos == null) {
            if (request.openExisting) {
                BlockPos existing =
                        searchBlocks().filter(target.posFilter).findFirst().orElse(null);
                if (existing != null) {
                    target.pos = existing.immutable();
                    target.existing = true;
                    evict(request);
                    return;
                }
            }
            Pair<BlockPos, BlockHitResult> placement = hasPlaceItem(target.itemSlot)
                    ? searchPlaces()
                            .filter(pair -> target.posFilter.test(pair.getFirst()))
                            .findFirst()
                            .orElse(null)
                    : null;
            if (placement == null) {
                fail(request);
                return;
            }
            target.pos = placement.getFirst().immutable();
            hit = placement.getSecond();
        } else {
            // a retry in a later tick: the previous hit may be outdated, e.g. it relied on a recent non-air block
            hit = findPlaceHit(mc.player.position(), target.pos);
            if (hit == null) {
                fail(request);
                return;
            }
        }
        BlockState targetState = getBlockPlacement(hit);
        if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), target.pos)
                || !InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), hit.getBlockPos())
                || !target.posFilter.test(target.pos)
                || targetState == null) {
            fail(request);
            return;
        }
        int previous = mc.level.getBlockStatePredictionHandler().currentSequence();
        InteractResult result = interactPlace(hit, targetState, target.itemSlot);
        if (result == InteractResult.OUT_OF_RANGE) {
            fail(request);
            return;
        }
        if (!result.isSuccess()) return;

        if (result.isDelayedFinish()) {
            request.sending = true;
            Tasks.scheduleDelayed(
                    () -> {
                        onSent(request, previous, hit);
                        evict(request);
                        notifyPlace(target, target.pos);
                    },
                    0);
            return;
        }
        onSent(request, previous, hit);
        evict(request);
        notifyPlace(target, target.pos);
        if (!(target.openSameTick)) {
            // open on the client prediction in this tick instead of waiting for the placement ack
            waitNextTick = true;
        }
    }

    private void tryOpen(Request request) {
        Target target = request.target;
        if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), target.pos)
                || !target.posFilter.test(target.pos)
                || !isContainerBlock(target.pos)
                || !canOpen(target.pos, mc.level.getBlockState(target.pos))) {
            fail(request);
            return;
        }
        if (mc.player.isSecondaryUseActive()) {
            PlayerInputManager.INSTANCE.addSneakModifier(0, false, 0);
            return;
        }
        var previous = mc.level.getBlockStatePredictionHandler().currentSequence();
        BlockHitResult hit = InteractionTasks.createHitResult(target.pos, mc.player.position());
        InteractResult result = Interact.INSTANCE.interactBlock(hit);
        if (result == InteractResult.OUT_OF_RANGE) {
            fail(request);
            return;
        }
        if (!result.isSuccess()) return;
        if (result.isDelayedFinish()) {
            request.sending = true;
            Tasks.scheduleDelayed(() -> onSent(request, previous, hit), 0);
            return;
        }
        onSent(request, previous, hit);
    }

    /**
     * Marks the request interacted when its packet was really sent; otherwise it interacts again next tick.
     * Ignored when the request already ended (failed or cleared).
     */
    private void onSent(Request request, int beforeSequence, BlockHitResult hitResult) {
        request.sending = false;
        var current = SequencedActionManager.INSTANCE.lastBlockPlace;
        request.finalHitResult = hitResult;
        request.lowSeq = beforeSequence;
        request.highSeq = current.index();
        if (!request.place) {
            InvExtra.INSTANCE.markInventory();
            Object token = new Object();
            request.openToken = token;
            waitingOpenToken = token;
            ScreenUtils.getOpenScreenFuture().thenAcceptAsync(screen -> onScreen(token, request, screen), mc::execute);
            notifyInteract(request.target, request.target.pos);
        }
    }

    private void onScreen(Object token, Request request, @Nullable AbstractContainerScreen<?> screen) {
        // only the screen of the interaction whose ack is still awaited counts
        if (waitingOpenToken != token || request.target.failed) return;
        AbstractContainerMenu handler = screen == null ? null : screen.getMenu();
        if (handler == null) {
            fail(request);
            return;
        }
        // the request stays until its ack evicts it
        request.target.opened = true;
        notifyOpen(request.target, handler);
    }

    private void evict(Request request) {
        if (active == request) active = null;
        if (request.openToken != null && waitingOpenToken == request.openToken) waitingOpenToken = null;
    }

    public boolean clear() {
        boolean hadRequests = active != null || !queue.isEmpty();
        List<Request> cancelled = new ArrayList<>();
        if (active != null) cancelled.add(active);
        cancelled.addAll(queue);
        active = null;
        queue.clear();
        waitingOpenToken = null;
        cancelled.forEach(request -> failTarget(request.target));
        return hadRequests;
    }

    public boolean isWaitingOpen() {
        return active != null && !active.place && active.finalHitResult != null;
    }

    @Nullable
    public BlockPos getCurrent() {
        return active == null ? null : active.target.pos;
    }

    public Stream<BlockPos> searchBlocks() {
        if (mc.player == null || mc.level == null) return Stream.empty();
        Vec3 feet = mc.player.position();
        BlockPos origin = mc.player.blockPosition();
        return InteractExtra.INSTANCE.getCurrentInteractBlocksAround(feet).stream()
                .filter(this::isContainerBlock)
                .filter(pos -> InteractExtra.INSTANCE.isWithinInteractRange(feet, pos))
                .filter(pos -> canOpen(pos, mc.level.getBlockState(pos)))
                .filter(pos -> !SequencedActionManager.INSTANCE.isWaitingBlockPlaceResponse(pos))
                .sorted(Comparator.comparingDouble(pos -> pos.distSqr(origin)));
    }

    public Stream<Pair<BlockPos, BlockHitResult>> searchPlaces() {
        if (mc.player == null || mc.level == null) return Stream.empty();
        Vec3 feet = mc.player.position();
        BlockPos origin = mc.player.blockPosition();
        return InteractExtra.INSTANCE.getCurrentInteractBlocksAround(feet).stream()
                .map(pos -> {
                    BlockHitResult hit = findPlaceHit(feet, pos);
                    return hit == null ? null : Pair.of(pos, hit);
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(pair -> pair.getFirst().distSqr(origin)));
    }

    /** The hit that places an openable container at {@code pos} now, or {@code null} when there is none. */
    @Nullable
    private BlockHitResult findPlaceHit(Vec3 feet, BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!state.isAir() && !state.liquid() && !state.canBeReplaced()) return null;
        if (!InteractExtra.INSTANCE.isWithinInteractRange(feet, pos)) return null;

        List<FlagEntry<BlockHitResult>> candidates =
                Interact.INSTANCE.getAllPlaceSupportingResult(feet, pos, mc.player.getNearestViewDirection());
        return candidates.stream()
                .filter(candidate -> InteractUtils.canInteractAndPlace(mc.player, candidate))
                .map(FlagEntry::val)
                .filter(candidate -> InteractExtra.INSTANCE.isWithinInteractRange(feet, candidate.getBlockPos()))
                .filter(candidate -> {
                    BlockState targetState = getBlockPlacement(candidate);
                    return targetState != null && canOpen(pos, targetState);
                })
                .findFirst()
                .orElse(null);
    }

    private void fail(Request request) {
        evict(request);
        failTarget(request.target);
    }

    private void failTarget(Target target) {
        if (target.failed) return;
        target.failed = true;
        if (!target.existing) notifyPlace(target, null);
        notifyInteract(target, null);
        notifyOpen(target, null);
    }

    private void notifyPlace(Target target, @Nullable BlockPos pos) {
        if (target.placeNotified || target.postPlace == null) return;
        target.placeNotified = true;
        try {
            target.postPlace.accept(pos);
        } catch (Throwable e) {
            Debug.info(e);
        }
    }

    private void notifyInteract(Target target, @Nullable BlockPos pos) {
        if (target.interactNotified || target.postInteract == null) return;
        target.interactNotified = true;
        try {
            target.postInteract.accept(pos);
        } catch (Throwable e) {
            Debug.info(e);
        }
    }

    private void notifyOpen(Target target, @Nullable AbstractContainerMenu handler) {
        if (target.openNotified || target.postOpen == null) return;
        target.openNotified = true;
        try {
            target.postOpen.accept(handler);
        } catch (Throwable e) {
            Debug.info(e);
        }
    }
}
