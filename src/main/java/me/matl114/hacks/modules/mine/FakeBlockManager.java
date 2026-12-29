package me.matl114.hacks.modules.mine;

import com.google.common.util.concurrent.Runnables;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import me.matl114.accessors.access.PendingUpdateManagerAccess;
import me.matl114.accessors.events.ClientPlayerInteractionManagerAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.UseItem;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.task.ServerFeature;
import me.matl114.hacks.utils.NetworkUtils;
import me.matl114.hacks.utils.enums.FakeBlockMode;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.interact.GhostHandInteraction;
import me.matl114.hacks.utils.interact.InteractHandler;
import me.matl114.hacks.utils.interact.UseHandler;
import me.matl114.hacks.utils.interact.UseOnBlockHandler;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.transaction.PacketGateOut;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.apache.commons.lang3.function.Consumers;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.apache.commons.lang3.mutable.MutableInt;
import org.apache.commons.lang3.mutable.MutableObject;

public class FakeBlockManager extends BaseModule {
    public static FakeBlockManager INSTANCE;

    public FakeBlockManager() {
        super("FakeBlockManager");
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPlayerRespawnPoint(), this::onWorldSwitch);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundBlockChangedAckPacket.class), this::onBlockACK);
        // 保险：还原因为异常没有执行时，不会一直扣包
        registerListener(Listener.getPreTick(), this::stopSwapQueue, Integer.MIN_VALUE);
        registerListener(Listener.getServerLeavePoint(), this::clearHandSwap);
        swapGate.registerAll();
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        swapGate.unregisterAll();
    }

    // 方法级出站层：从切换物品到还原之间扣包，一次性放行，避免这些包因为网络分散到不同的服务端 tick
    private final PacketGateOut swapGate = new PacketGateOut(PacketManager.getPacketQueue(PacketManager.pseudoRandom(
            "FakeBlockManager#swap", PacketManager.METHOD_LEVEL_QUEUE, PacketManager.TICK_LEVEL_QUEUE)));

    // 服务端的两只手已经对调，还没有换回来；期间不能操作物品栏和快捷栏
    private boolean serverHandsSwapped = false;

    private void stopSwapQueue() {
        swapGate.stopQueue();
    }

    private void clearHandSwap() {
        serverHandsSwapped = false;
    }

    /** 把服务端的两只手换回来。{@code slot} 是对调时选中的快捷栏：服务端按当前选中的格子对调，必须先选回去。 */
    private void swapHandsBack(int slot) {
        // 期间离开了服务器
        if (!serverHandsSwapped || mc.player == null) return;
        serverHandsSwapped = false;
        int current = InventoryUtils.getSelectedSlot();
        PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(slot);
        sendSwapOffhand();
        if (current != slot) InventoryUtils.setSelectedSlot(current);
    }

    final Int2ObjectOpenHashMap<BlockPos> fakeMiningBlocks = new Int2ObjectOpenHashMap<>(4);
    final List<IndexEntry<BlockPos>> fakePlaceOrUseBlocks = new ArrayList<>(4);
    final Set<BlockPos> permanentFakeMiningBlocks = new HashSet<>();

    public void onWorldSwitch(Event<LocalPlayer> event) {
        fakeMiningBlocks.clear();
    }

    public void addFakeCompensateState(BlockPos pos) {
        addFakeCompensateState(pos, false);
    }

    public void addFakeCompensateState(BlockPos pos, boolean force) {
        if (!force && fakeMiningBlocks.containsValue(pos)) {
            return;
        }
        boolean isInstantBreak = preBreak(pos);
        if (!isInstantBreak) {
            Direction direction = Direction.getApproximateNearest(mc.player.getEyePosition().subtract(Vec3.atCenterOf(pos)));
            int seq = NetworkUtils.generateNextSequence();
            mc.getConnection()
                    .send(new ServerboundPlayerActionPacket(
                            ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, seq));
            BlockPos pos2 = fakeMiningBlocks.put(seq, pos);
            if (pos2 != null) {
                permanentFakeMiningBlocks.add(pos2);
            }
        }
    }

    public void addCompensateState(BlockPos pos) {
        addCompensateState(pos, false);
    }

    public void addCompensateState(BlockPos pos, boolean force) {
        if (!force && fakeMiningBlocks.containsValue(pos)) {
            return;
        }
        boolean isInstantBreak = preBreak(pos);
        if (!isInstantBreak) {
            Direction direction = Direction.getApproximateNearest(mc.player.getEyePosition().subtract(Vec3.atCenterOf(pos)));
            mc.gameMode.startPrediction(mc.level, (seq) -> {
                mc.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 11, 512);
                BlockPos pos2 = fakeMiningBlocks.put(seq, pos);
                if (pos2 != null) {
                    permanentFakeMiningBlocks.add(pos2);
                }
                return new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, seq);
            });
        }
    }

    private boolean preBreak(BlockPos pos) {
        Direction direction = Direction.getApproximateNearest(mc.player.getEyePosition().subtract(Vec3.atCenterOf(pos)));
        boolean isInstantBreak = false;
        if (DisablerManager.INSTANCE.needBreakStart.get()
                || Objects.equals(
                        PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos(),
                        new BlockPos(-1, -1, -1))) {
            BlockState state = mc.level.getBlockState(pos);
            if (!state.isAir()) {
                isInstantBreak = PlayerInteractionAccess.of(mc.gameMode)
                        .sendStartBreakPacket(pos, direction, Optional.empty());
            }
        }
        return isInstantBreak;
    }

    public static final FakeBlockMode DEFAULT_FAKE_BLOCK_MODE = FakeBlockMode.INV_SWAP;

    private static LegalInteractMode defaultInteractMode() {
        return Interact.INSTANCE.blockMode.get();
    }

    private static boolean defaultAirPlace() {
        return Interact.INSTANCE.blockPlaceOption.get().airPlace();
    }

    public InteractionResult placeCompensateState(
            BlockHitResult hitResult,
            InteractionHand hand,
            IndexEntry<ItemStack> entry,
            GhostHandMode ghostHandMode,
            FakeBlockMode mode) {
        return placeNow(createCompensateStatePlacement(hand, entry, ghostHandMode, mode), hand, hitResult);
    }

    public GhostHandInteraction createCompensateStatePlacement(
            InteractionHand hand, IndexEntry<ItemStack> entry, GhostHandMode handMode, FakeBlockMode mode) {
        return executeFakePlaceMode(hand, entry, handMode, mode, this::placeHandler);
    }

    public InteractionResult placeFakeCompensateState(
            BlockHitResult hitResult,
            InteractionHand hand,
            IndexEntry<ItemStack> entry,
            GhostHandMode ghostHandMode,
            FakeBlockMode mode) {
        return placeNow(createFakeCompensateStatePlacement(hand, entry, ghostHandMode, mode), hand, hitResult);
    }

    public GhostHandInteraction createFakeCompensateStatePlacement(
            InteractionHand hand, IndexEntry<ItemStack> entry, GhostHandMode handMode, FakeBlockMode mode) {
        return executeFakePlaceMode(
                hand, entry, handMode, mode, sandwich -> placeHandler(sandwich.withoutSimulation()));
    }

    public InteractionResult useCompensateState(
            InteractionHand hand,
            Rotation rotation,
            IndexEntry<ItemStack> entry,
            GhostHandMode ghostHandMode,
            FakeBlockMode mode) {
        return useNow(createCompensateStateUse(hand, entry, ghostHandMode, mode), hand, rotation);
    }

    public GhostHandInteraction createCompensateStateUse(
            InteractionHand hand, IndexEntry<ItemStack> entry, GhostHandMode handMode, FakeBlockMode mode) {
        return executeFakePlaceMode(hand, entry, handMode, mode, this::useHandler);
    }

    public InteractionResult useFakeCompensateState(
            InteractionHand hand,
            Rotation rotation,
            IndexEntry<ItemStack> entry,
            GhostHandMode ghostHandMode,
            FakeBlockMode mode) {
        return useNow(createFakeCompensateStateUse(hand, entry, ghostHandMode, mode), hand, rotation);
    }

    public GhostHandInteraction createFakeCompensateStateUse(
            InteractionHand hand, IndexEntry<ItemStack> entry, GhostHandMode handMode, FakeBlockMode mode) {
        return executeFakePlaceMode(hand, entry, handMode, mode, sandwich -> useHandler(sandwich.withoutSimulation()));
    }

    private UseOnBlockHandler placeHandler(SendPacketSandwich sandwich) {
        return (hand, hitResult) -> placeInternal(sandwich, hitResult, hand);
    }

    private UseHandler useHandler(SendPacketSandwich sandwich) {
        return (hand, rotation) -> useInternal(sandwich, hand, rotation);
    }

    private static InteractionResult placeNow(GhostHandInteraction interaction, InteractionHand hand, BlockHitResult hitResult) {
        interaction.swap().run();
        InteractionResult result = interaction.useOnBlockHandler().interact(hand, hitResult);
        interaction.restore().run();
        return result;
    }

    private static InteractionResult useNow(GhostHandInteraction interaction, InteractionHand hand, Rotation rotation) {
        interaction.swap().run();
        InteractionResult result = interaction.useHandler().interact(hand, rotation);
        interaction.restore().run();
        return result;
    }

    /** 切换失败时不做任何事；能否切换由调用方提前检查。 */
    private static Runnable swapItemToHand(int index, boolean offhand, GhostHandMode mode) {
        return Objects.requireNonNullElse(
                InvExtra.INSTANCE.swapItemToHand(index, offhand, mode), Runnables.doNothing());
    }

    private GhostHandInteraction executeFakePlaceMode(
            InteractionHand hand,
            IndexEntry<ItemStack> entry,
            GhostHandMode ghostHandMode,
            FakeBlockMode mode,
            Function<SendPacketSandwich, InteractHandler> handlerFactory) {
        boolean offhand = hand == InteractionHand.OFF_HAND;
        // 切换后才有还原回调；没有切换过时还原不做任何事
        MutableObject<Runnable> callback = new MutableObject<>(Runnables.doNothing());
        // 两只手还没换回来时切换物品会弄乱服务端的物品栏，放弃这次交互
        MutableBoolean aborted = new MutableBoolean(false);
        Runnable swap = () -> callback.setValue(swapItemToHand(entry.index(), offhand, ghostHandMode));
        SendPacketSandwich sandwich =
                switch (mode) {
                    case INV_SWAP -> {
                        // 切换发生在发包之后，属于交互的一部分
                        swap = Runnables.doNothing();
                        boolean inHand = entry.index() == (offhand ? 40 : InventoryUtils.getSelectedSlot());
                        yield new SendPacketSandwich(false, Consumers.nop(), simulate -> {
                            if (inHand) simulate.run();
                            // force invclick，已经在手上时换到另一只手
                            Runnable swapBack =
                                    swapItemToHand(entry.index(), offhand != inHand, GhostHandMode.INV_SWAP);
                            if (!inHand) simulate.run();
                            callback.setValue(() -> {
                                DisablerManager.INSTANCE.flushACPlaceQueue();
                                swapBack.run();
                            });
                        });
                    }
                        // 对调两只手在 swap / restore 中进行
                    case OFFHAND_SWAP -> new SendPacketSandwich(true, Consumers.nop(), Consumers.nop());
                    case OVER_INTERACT -> new SendPacketSandwich(
                            true,
                            simulate -> sendOverInteract(offhand ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND),
                            Consumers.nop());
                };
        Runnable swapItem = swap;
        // 这次交互对调两只手时选中的快捷栏，没有对调则为 -1；同一 tick 里前一次交互已经对调过时，由前一次负责换回来
        MutableInt swapHandsSlot = new MutableInt(-1);
        return new GhostHandInteraction(
                () -> {
                    boolean inHand = entry.index() == (offhand ? 40 : InventoryUtils.getSelectedSlot());
                    aborted.setValue(serverHandsSwapped && (mode != FakeBlockMode.OFFHAND_SWAP || !inHand));
                    if (aborted.isTrue()) return;
                    swapGate.startQueue();
                    swapItem.run();
                    if (mode == FakeBlockMode.OFFHAND_SWAP && !serverHandsSwapped) {
                        swapHandsSlot.setValue(InventoryUtils.getSelectedSlot());
                        // 对调的是服务端选中的格子
                        PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(swapHandsSlot.intValue());
                        sendSwapOffhand();
                        serverHandsSwapped = true;
                    }
                },
                abortable(handlerFactory.apply(sandwich), aborted),
                () -> {
                    if (aborted.isTrue()) return;
                    if (swapHandsSlot.intValue() >= 0) {
                        // 必须先换回两只手再还原物品，所以放在同一个任务里
                        InvExtra.INSTANCE
                                .wrapPostTickTask(() -> {
                                    try {
                                        swapHandsBack(swapHandsSlot.intValue());
                                        callback.getValue().run();
                                    } finally {
                                        stopSwapQueue();
                                    }
                                })
                                .run();
                    } else {
                        callback.getValue().run();
                        InvExtra.INSTANCE
                                .wrapPostTickTask(() -> {
                                    // 前一次交互还没有换回两只手，由它放行
                                    if (!serverHandsSwapped) stopSwapQueue();
                                })
                                .run();
                    }
                });
    }

    private static InteractHandler abortable(InteractHandler handler, MutableBoolean aborted) {
        return switch (handler) {
            case UseOnBlockHandler useOnBlock -> (UseOnBlockHandler)
                    (hand, hitResult) -> aborted.isTrue() ? InteractionResult.FAIL : useOnBlock.interact(hand, hitResult);
            case UseHandler use -> (UseHandler)
                    (hand, rotation) -> aborted.isTrue() ? InteractionResult.FAIL : use.interact(hand, rotation);
        };
    }

    private void sendSwapOffhand() {
        mc.getConnection()
                .send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
    }

    /** 用 {@code hand} 交互，直到达到服务端的交互包上限。 */
    private void sendOverInteract(InteractionHand hand) {
        for (var i = PlayerStateManager.INSTANCE.getInteractPacketCount();
                i < ServerFeature.INSTANCE.interactPacketLimit.get();
                ++i) {
            InteractionTasks.interactItem(
                    hand, PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw);
        }
    }

    private InteractionResult placeInternal(SendPacketSandwich handler, BlockHitResult hitResult, InteractionHand hand) {
        if (handler.simple()) {
            return placeSimpleInternal(handler, hitResult, hand);
        } else {
            return placeCustomizedInternal(handler, hitResult, hand);
        }
    }

    private InteractionResult placeSimpleInternal(SendPacketSandwich handler, BlockHitResult hitResult, InteractionHand hand) {
        handler.simulationBeforePacket().accept(Runnables.doNothing());
        InteractionResult result = InteractionTasks.interactBlock(hand, hitResult);
        handler.simulationAfterPacket().accept(Runnables.doNothing());
        return result;
    }

    private InteractionResult placeCustomizedInternal(SendPacketSandwich handler, BlockHitResult hitResult, InteractionHand hand) {
        MutableObject<InteractionResult> result = new MutableObject<>(InteractionResult.PASS);
        ItemStack currentStack = mc.player.getItemInHand(hand);
        Event<UseItemOnBlock> blockHitResultEvent = new Event<>(
                new UseItemOnBlock(hitResult, InteractionResult.SUCCESS, Optional.empty(), hand, currentStack), true, false);
        Listener.getPrePlayerUseItemAtBlock().handleValue(blockHitResultEvent);
        if (blockHitResultEvent.isCancelled()) {
            return blockHitResultEvent.context.actionResult();
        } else {
            hitResult = blockHitResultEvent.context.hitResult();
        }
        BlockHitResult finalHitResult = hitResult;

        int pendingSequence;
        MutableObject<ItemStack> stackCopy =
                new MutableObject<>(mc.player.getItemInHand(hand).copy());
        try (BlockStatePredictionHandler pendingUpdateManager =
                mc.level.getBlockStatePredictionHandler().startPredicting()) {
            pendingSequence = pendingUpdateManager.currentSequence();
            Runnable simulate = () -> {
                stackCopy.setValue(mc.player.getItemInHand(hand).copy());
                InteractionResult result2 = ClientPlayerInteractionManagerAccess.of(mc.gameMode)
                        .simulateInteractBlock(hand, finalHitResult);
                result.setValue(result2);
            };
            handler.simulationBeforePacket().accept(simulate);
            PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(InventoryUtils.getSelectedSlot());
            mc.getConnection().send(new ServerboundUseItemOnPacket(hand, finalHitResult, pendingSequence));
            handler.simulationAfterPacket().accept(simulate);
        }
        Event<UseItemOnBlock> eventResult = new Event<>(
                new UseItemOnBlock(finalHitResult, result.getValue(), Optional.empty(), hand, stackCopy.getValue()),
                false,
                false);
        Listener.getPostPlayerUseItemOnBlock().handleValue(eventResult);
        result.setValue(eventResult.context.actionResult());
        for (var re : PendingUpdateManagerAccess.of(mc.level.getBlockStatePredictionHandler())
                .getPendingBlockStates(pendingSequence)
                .keySet()) {
            fakePlaceOrUseBlocks.add(new IndexEntry<>(pendingSequence, re));
        }
        return result.getValue();
    }

    private InteractionResult useInternal(SendPacketSandwich handler, InteractionHand hand, Rotation rotation) {
        if (handler.simple()) {
            return useSimpleInternal(handler, hand, rotation);
        } else {
            return useCustomizedInternal(handler, hand, rotation);
        }
    }

    private InteractionResult useSimpleInternal(SendPacketSandwich handler, InteractionHand hand, Rotation rotation) {
        handler.simulationBeforePacket().accept(Runnables.doNothing());
        InteractionResult result = InteractionTasks.interactItem(hand, rotation);
        handler.simulationAfterPacket().accept(Runnables.doNothing());
        return result;
    }

    private InteractionResult useCustomizedInternal(SendPacketSandwich handler, InteractionHand hand, Rotation rotation) {
        // 与 InteractionTasks.interactItem(InteractionHand, Rotation) 一致：空的角度使用玩家当前的客户端角度
        float pitch = rotation.getPitch(mc.player.getXRot());
        float yaw = rotation.getYaw(mc.player.getYRot());
        MutableObject<InteractionResult> result = new MutableObject<>(InteractionResult.PASS);
        ItemStack currentStack = mc.player.getItemInHand(hand);
        Event<UseItem> blockHitResultEvent =
                new Event<>(new UseItem(InteractionResult.SUCCESS, hand, currentStack), true, false);
        Listener.getPrePlayerUseItem().handleValue(blockHitResultEvent);
        if (blockHitResultEvent.isCancelled()) {
            return blockHitResultEvent.context.actionResult();
        }

        int pendingSequence;
        MutableObject<ItemStack> stackCopy =
                new MutableObject<>(mc.player.getItemInHand(hand).copy());
        try (BlockStatePredictionHandler pendingUpdateManager =
                mc.level.getBlockStatePredictionHandler().startPredicting()) {
            pendingSequence = pendingUpdateManager.currentSequence();

            Runnable simulate = () -> {
                stackCopy.setValue(mc.player.getItemInHand(hand).copy());
                InteractionResult result2 = ClientPlayerInteractionManagerAccess.of(mc.gameMode)
                        .simulateInteractItem(hand);
                result.setValue(result2);
            };
            handler.simulationBeforePacket().accept(simulate);
            PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(InventoryUtils.getSelectedSlot());
            if (ViaFabricPlusHooks.isSupportDupRot()) {
                LegacySnapRotManager.INSTANCE.snapAt(pitch, yaw, true);
            }
            mc.getConnection().send(new ServerboundUseItemPacket(hand, pendingSequence, yaw, pitch));
            handler.simulationAfterPacket().accept(simulate);
        }
        Event<UseItem> eventResult =
                new Event<>(new UseItem(result.getValue(), hand, stackCopy.getValue()), false, false);
        Listener.getPostPlayerUseItem().handleValue(eventResult);
        result.setValue(eventResult.context.actionResult());
        for (var re : PendingUpdateManagerAccess.of(mc.level.getBlockStatePredictionHandler())
                .getPendingBlockStates(pendingSequence)
                .keySet()) {
            fakePlaceOrUseBlocks.add(new IndexEntry<>(pendingSequence, re));
        }
        return result.getValue();
    }

    public boolean isCurrentlyFakeState(BlockPos pos) {
        return fakeMiningBlocks.containsValue(pos);
    }

    public void addPermanentFakeCompensateState(BlockPos pos) {
        // todo
        // howto: send two packet with same sequence, the first one will be permanent fake state
    }
    // 交互不能产生假方块， see ACK
    // 交互可以产生假方块? 但是不能产生BlockUpdate

    public void onBlockACK(Event<ClientboundBlockChangedAckPacket> event) {
        if (!fakeMiningBlocks.isEmpty()) {
            int prediction = event.context.sequence();
            for (Iterator<Int2ObjectMap.Entry<BlockPos>> it =
                            fakeMiningBlocks.int2ObjectEntrySet().iterator();
                    it.hasNext(); ) {
                var iter = it.next();
                if (iter.getIntKey() <= prediction) {
                    it.remove();
                }
            }
        }
        // if (!fakePlacingBlocks.isEmpty()) {}
    }

    /**
     * 交互包前后要执行的操作，参数为客户端模拟交互。{@code simple} 为 true 时使用原版交互（自带模拟），传入的模拟为空。
     */
    private record SendPacketSandwich(
            boolean simple, Consumer<Runnable> simulationBeforePacket, Consumer<Runnable> simulationAfterPacket) {
        SendPacketSandwich withoutSimulation() {
            return new SendPacketSandwich(
                    simple,
                    simulate -> simulationBeforePacket.accept(Runnables.doNothing()),
                    simulate -> simulationAfterPacket.accept(Runnables.doNothing()));
        }
    }
}
