package me.matl114.hacks.modules.interact;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.Getter;
import me.matl114.accessors.access.PendingUpdateManagerAccess;
import me.matl114.accessors.access.PlayerInteractBlockC2SPacketAccess;
import me.matl114.accessors.access.PlayerInteractItemC2SPacketAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.channels.EventChannelDispatcher;
import me.matl114.events.impl.BlockBreak;
import me.matl114.events.impl.BlockUpdate;
import me.matl114.events.impl.SequencedAction;
import me.matl114.events.impl.UseItem;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.utils.interact.EntityInteractionTracker;
import me.matl114.managers.Tasks;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

public class SequencedActionManager extends BaseModule {
    public static SequencedActionManager INSTANCE;

    @Getter
    private final EntityInteractionTracker entityInteractTracker = new EntityInteractionTracker();

    public SequencedActionManager() {
        super("SequencedActionManager");
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPlayerRespawnPoint(), this::onPlayerRespawn);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundUseItemOnPacket.class),
                this::onInteractBlock,
                Integer.MAX_VALUE);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundUseItemPacket.class),
                this::onInteractItem,
                Integer.MAX_VALUE);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerActionPacket.class),
                this::onBlockBreak,
                Integer.MAX_VALUE);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundBlockChangedAckPacket.class), this::onAck);
        registerListener(Listener.getBlockAckUpdate(), this::onBlockAckUpdate);
    }

    int maxSeq = 0;
    private int maxAckSeq = 0;
    Deque<IndexEntry<UseItemOnBlock>> blockPlaceSequences = new ArrayDeque<>(8);
    Deque<IndexEntry<UseItem>> itemUsageSequences = new ArrayDeque<>(8);
    Deque<IndexEntry<BlockBreak>> blockBreakSequences = new ArrayDeque<>(8);
    public IndexEntry<UseItemOnBlock> lastBlockPlace;
    public int lastBlockPlaceTick;
    public IndexEntry<UseItem> lastItemUse;
    public int lastItemUseTick;

    /** BlockAck 的保留时长（tick） */
    private static final int BLOCK_ACK_KEEP_TICKS = 20;

    /** 按时间升序，只在主线程访问 */
    private final Deque<BlockAck> blockAcks = new ArrayDeque<>();

    @Broadcast
    @Getter
    public static EventChannelDispatcher<IndexEntry<? extends SequencedAction>> sequencedActionResponse =
            new EventChannelDispatcher<>(entry -> entry.val().getClass());

    private void onPlayerRespawn() {
        maxSeq = 0;
        maxAckSeq = 0;
        blockPlaceSequences.forEach(sequencedActionResponse::broadcast);
        itemUsageSequences.forEach(sequencedActionResponse::broadcast);
        blockBreakSequences.forEach(sequencedActionResponse::broadcast);
        blockPlaceSequences.clear();
        itemUsageSequences.clear();
        blockBreakSequences.clear();
        blockAcks.clear();
        lastBlockPlace = null;
        lastItemUse = null;
    }

    private void onInteractBlock(Event<ServerboundUseItemOnPacket> event) {
        if (event.isCancelled()) return;
        // ignore fake sequence
        //#if MC >= 260300
        //$$ maxSeq = Math.max(maxSeq, event.context.sequence());
        //#else
        maxSeq = Math.max(maxSeq, event.context.getSequence());
        //#endif
        var context = PlayerInteractBlockC2SPacketAccess.of(event.context).getUseContext();
        var stack = context != null && context.stack() != null
                ? context.stack()
                //#if MC >= 260300
                //$$ : mc.player.getItemInHand(event.context.hand());
                //#else
                : mc.player.getItemInHand(event.context.getHand());
                //#endif
        blockPlaceSequences.addLast(
                lastBlockPlace = new IndexEntry<>(
                        //#if MC >= 260300
                        //$$ event.context.sequence(),
                        //#else
                        event.context.getSequence(),
                        //#endif
                        new UseItemOnBlock(
                                //#if MC >= 260300
                                //$$ event.context.hitResult(),
                                //#else
                                event.context.getHitResult(),
                                //#endif
                                InteractionResult.SUCCESS,
                                context != null ? context.placePos() : Optional.empty(),
                                //#if MC >= 260300
                                //$$ event.context.hand(),
                                //#else
                                event.context.getHand(),
                                //#endif
                                stack)));
        lastBlockPlaceTick = Tasks.getTick();
    }

    private void onInteractItem(Event<ServerboundUseItemPacket> event) {
        if (event.isCancelled()) return;
        // ignore fake sequence
        //#if MC >= 260300
        //$$ maxSeq = Math.max(maxSeq, event.context.sequence());
        //#else
        maxSeq = Math.max(maxSeq, event.context.getSequence());
        //#endif
        ItemStack stack = PlayerInteractItemC2SPacketAccess.of(event.context).getItemStack();
        itemUsageSequences.add(
                lastItemUse = new IndexEntry<>(
                        //#if MC >= 260300
                        //$$ event.context.sequence(),
                        //#else
                        event.context.getSequence(),
                        //#endif
                        //#if MC >= 260300
                        //$$ new UseItem(InteractionResult.SUCCESS, event.context.hand(), stack)));
                        //#else
                        new UseItem(InteractionResult.SUCCESS, event.context.getHand(), stack)));
                        //#endif
        lastItemUseTick = Tasks.getTick();
    }

    private void onBlockBreak(Event<ServerboundPlayerActionPacket> event) {
        if (event.isCancelled()) return;
        // not sequenced packet
        if (event.context.getSequence() == 0) return;
        if (event.context.getAction() != ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                && event.context.getAction() != ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            return;
        }
        maxSeq = Math.max(maxSeq, event.context.getSequence());
        ItemStack stack = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
        blockBreakSequences.add(new IndexEntry<>(
                event.context.getSequence(),
                new BlockBreak(
                        event.context.getPos(),
                        event.context.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                                ? BlockBreak.Stage.PRE
                                : BlockBreak.Stage.POST,
                        stack.copy(),
                        1.0F)));
    }

    private <W extends SequencedAction> void updateACK(Deque<IndexEntry<W>> ackList, int ack) {
        IndexEntry<W> value;
        while ((value = ackList.peek()) != null && value.index() <= ack) {
            var pollOut = ackList.pollFirst();
            if (pollOut != null) {
                sequencedActionResponse.broadcast(pollOut);
            }
        }
        if (!ackList.isEmpty()) {
            var iter = ackList.iterator();
            while (iter.hasNext()) {
                var s = iter.next();
                if (s.index() <= ack) {
                    iter.remove();
                    sequencedActionResponse.broadcast(s);
                }
            }
        }
    }

    public boolean isWaitingBlockResponse(BlockPos bp) {
        return blockPlaceSequences.stream()
                .anyMatch(s -> Objects.equals(s.val().hitResult().getBlockPos(), bp));
    }

    public boolean isWaitingBlockResponse(int sequenceId) {
        return blockPlaceSequences.stream().anyMatch(s -> s.index() == sequenceId);
    }

    public boolean isWaitingBlockResponse(BlockPos bp, Predicate<ItemStack> placeBlock) {
        return blockPlaceSequences.stream()
                .anyMatch(s -> Objects.equals(s.val().hitResult().getBlockPos(), bp)
                        && placeBlock.test(s.val().handItem()));
    }

    public boolean isWaitingBlockPlaceResponse(BlockPos pos) {
        return blockPlaceSequences.stream()
                .anyMatch(s -> s.val().placingBlockPos().isPresent()
                        && Objects.equals(s.val().placingBlockPos().get(), pos));
    }

    public boolean isWaitingBlockResponse(BlockPos bp, BiPredicate<Integer, ItemStack> placeBlock) {
        return blockPlaceSequences.stream()
                .anyMatch(s -> Objects.equals(s.val().hitResult().getBlockPos(), bp)
                        && placeBlock.test(s.index(), s.val().handItem()));
    }

    public boolean isWaitingBlockUseOnResponse(Predicate<UseItemOnBlock> bp) {
        return blockPlaceSequences.stream().anyMatch(s -> bp.test(s.val()));
    }

    public boolean isWaitingBlockUseOnResponse(BiPredicate<Integer, UseItemOnBlock> bp) {
        return blockPlaceSequences.stream().anyMatch(s -> bp.test(s.index(), s.val()));
    }

    public boolean isWaitingItemResponse(Predicate<ItemStack> stack) {
        return itemUsageSequences.stream().anyMatch(s -> stack.test(s.val().handItem()));
    }

    public boolean isWaitingItemResponse(BiPredicate<Integer, ItemStack> stack) {
        return itemUsageSequences.stream()
                .anyMatch(s -> stack.test(s.index(), s.val().handItem()));
    }

    public boolean isWaitingItemUseResponse(Predicate<UseItem> bp) {
        return itemUsageSequences.stream().anyMatch(s -> bp.test(s.val()));
    }

    public boolean isWaitingItemUseResponse(BiPredicate<Integer, UseItem> bp) {
        return itemUsageSequences.stream().anyMatch(s -> bp.test(s.index(), s.val()));
    }

    public boolean isWaitingItemUseResponse(int sequenceId) {
        return itemUsageSequences.stream().anyMatch(s -> s.index() == sequenceId);
    }

    public int getMaxAckSeq() {
        return maxAckSeq;
    }

    public boolean isWaitingStopBreakResponse(BlockPos pos) {
        return isWaitingStopBreakResponse(pos::equals);
    }

    public boolean isWaitingStopBreakResponse(Predicate<BlockPos> bp) {
        return blockBreakSequences.stream()
                .anyMatch(s -> s.val().stage() == BlockBreak.Stage.POST
                        && bp.test(s.val().blockPos()));
    }

    public boolean isWaitingStopBreakResponse(BiPredicate<Integer, BlockPos> bp) {
        return blockBreakSequences.stream()
                .anyMatch(s -> s.val().stage() == BlockBreak.Stage.POST
                        && bp.test(s.index(), s.val().blockPos()));
    }

    public boolean isWaitingStartBreakResponse(BlockPos pos) {
        return isWaitingStartBreakResponse(pos::equals);
    }

    public boolean isWaitingStartBreakResponse(Predicate<BlockPos> bp) {
        return blockBreakSequences.stream()
                .anyMatch(s -> s.val().stage() == BlockBreak.Stage.PRE
                        && bp.test(s.val().blockPos()));
    }

    public boolean isWaitingStartBreakResponse(BiPredicate<Integer, BlockPos> bp) {
        return blockBreakSequences.stream()
                .anyMatch(s -> s.val().stage() == BlockBreak.Stage.PRE
                        && bp.test(s.index(), s.val().blockPos()));
    }

    public boolean isWaitingBlockBreakResponse(Predicate<BlockBreak> bp) {
        return blockBreakSequences.stream().anyMatch(s -> bp.test(s.val()));
    }

    public boolean isWaitingBlockBreakResponse(BiPredicate<Integer, BlockBreak> bp) {
        return blockBreakSequences.stream().anyMatch(s -> bp.test(s.index(), s.val()));
    }

    /** Whether a START_DESTROY_BLOCK or STOP_DESTROY_BLOCK packet of {@code pos} still waits for its ack. */
    public boolean isWaitingBlockAction(BlockPos pos) {
        return blockBreakSequences.stream()
                .anyMatch(
                        s -> (s.val().stage() == BlockBreak.Stage.PRE || s.val().stage() == BlockBreak.Stage.POST)
                                && Objects.equals(pos, s.val().blockPos()));
    }

    public boolean isWaitingBlockBreakResponse(BlockPos pos) {
        return blockBreakSequences.stream()
                .anyMatch(s -> Objects.equals(pos, s.val().blockPos()));
    }

    public Stream<UseItemOnBlock> getCurrentPendingBlockPlace() {
        return blockPlaceSequences.stream().map(IndexEntry::val);
    }

    public void onAck(Event<ClientboundBlockChangedAckPacket> event) {
        int response = event.context.sequence();
        maxAckSeq = Math.max(maxAckSeq, response);
        updateACK(itemUsageSequences, response);
        updateACK(blockPlaceSequences, response);
        updateACK(blockBreakSequences, response);
    }

    public boolean appendBlockBreakPrediction(BlockPos pos, BlockState state) {
        var predictionHandler = mc.level.getBlockStatePredictionHandler();
        if (predictionHandler.isPredicting()) {
            // ClientLevel.setBlock already retains the known server state while predicting
            return mc.level.setBlock(pos, state, 11, 512);
        } else {
            BlockState oldState = mc.level.getBlockState(pos);
            boolean success = mc.level.setBlock(pos, state, 11, 512);
            if (success) {
                predictionHandler.retainKnownServerState(pos, oldState, mc.player);
            }
            return success;
        }
    }

    public Optional<BlockState> getBeforeBreakPredictionState(BlockPos pos) {
        var latestAction = blockBreakSequences.stream()
                .filter(s -> Objects.equals(s.val().blockPos(), pos))
                .max(Comparator.comparingInt(IndexEntry::index))
                .orElse(null);
        if (latestAction != null) {
            return PendingUpdateManagerAccess.of(mc.level.getBlockStatePredictionHandler())
                    .getPendingBlockState(latestAction.index(), pos);
        } else {
            return Optional.empty();
        }
    }

    /** 每个由 ack 引起的方块更新调用一次（无论 setBlockState 是否成功），早于 {@link #onAck}。 */
    private void onBlockAckUpdate(Event<BlockUpdate> event) {
        removeExpiredBlockAcks();
        BlockUpdate update = event.context;
        blockAcks.addLast(
                new BlockAck(update.pos().immutable(), update.oldState(), update.newState(), Tasks.getTick()));
    }

    /** 最近 {@link #BLOCK_ACK_KEEP_TICKS} tick 内由 ack 引起的方块更新，按时间升序。 */
    public Iterable<BlockAck> getRecentBlockAcks() {
        removeExpiredBlockAcks();
        return blockAcks;
    }

    /** {@code pos} 当前既不是空气也不是液体，或者最近 1 tick 内有 ack 把它从这样的方块更新成了其他状态。 */
    public boolean isRecentNonAirLiquid(BlockPos pos) {
        if (isNonAirLiquid(mc.level.getBlockState(pos))) return true;
        int minTick = Tasks.getTick() - 1;
        for (BlockAck ack : blockAcks) {
            if (ack.tick() >= minTick
                    && ack.oldState() != ack.newState()
                    && isNonAirLiquid(ack.oldState())
                    && ack.pos().equals(pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNonAirLiquid(BlockState state) {
        return !state.isAir() && !state.liquid();
    }

    private void removeExpiredBlockAcks() {
        int now = Tasks.getTick();
        while (!blockAcks.isEmpty() && now - blockAcks.peekFirst().tick() >= BLOCK_ACK_KEEP_TICKS) {
            blockAcks.pollFirst();
        }
    }

    /** ack 引起的方块更新：oldState 为更新前的客户端（预测）状态，newState 为更新后的状态，没有更新成功时与 oldState 相同。 */
    public record BlockAck(BlockPos pos, BlockState oldState, BlockState newState, int tick) {}
}
