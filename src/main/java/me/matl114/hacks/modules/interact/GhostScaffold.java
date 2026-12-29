package me.matl114.hacks.modules.interact;

import java.util.List;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.packets.PacketStorage;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvDesyncFix;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.modules.mine.FakeBlockManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.entity.EntityMovementStatus;
import me.matl114.hacks.utils.enums.FakeBlockMode;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.managers.Configs;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** {@link Scaffold} that checks every tick and places client-side fake blocks, up to {@code mul} per tick. */
public class GhostScaffold extends BaseModule {
    public GhostScaffold() {
        super("GhostScaffold");
        bindFlag(enable);
    }

    final ModulePath scaffold = makePath(Configs.INTERACT_CONFIG, "interact-ghost-scaffold");

    public final FlagRef enable = flagBuilder(scaffold.addEnable()).build();

    public final KeyBindRef keyBind = moduleEntry(scaffold.addHotkey(), new MultiKeyBind(), scaffold.addEnable())
            .build();

    public final EnumRef<MultiTaskMode> eatingAbort = builder(scaffold.add("using-item-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final EnumRef<LegalInteractMode> legalMode = builder(
                    scaffold.add("legal-targeting"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.LEGACY_SLIENT_ROT)
            .build();

    public final EnumRef<FakeBlockMode> fakeBlockMode = builder(scaffold.add("fake-block-mode"), FakeBlockMode.class)
            .defaultValue(FakeBlockManager.DEFAULT_FAKE_BLOCK_MODE)
            .build();

    public final NBTRef<PlaceOption> placeOption = builder(scaffold.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final IntRef mul = intBuilder(scaffold.add("mul"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef fakeLag =
            flagBuilder(scaffold.add("fake-lag")).defaultValue(true).build();

    public final IntRef fakeLagMs = intBuilder(scaffold.add("fake-lag-ms"))
            .defaultValue(50)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final FlagRef resyncBackpack =
            flagBuilder(scaffold.add("resync-backpack")).build();

    public final IntRef resyncInterval = intBuilder(scaffold.add("resync-interval"))
            .defaultValue(20)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef onlyLand = flagBuilder(scaffold.add("only-land")).build();

    public final FlagRef offhand = flagBuilder(scaffold.add("offhand-enable")).build();

    public final FlagRef keepY = flagBuilder(scaffold.add("keep-y")).build();

    public final IntRef expandYDepth = builder(scaffold.add("expand-interact-y-depth"), IntRef.TYPE)
            .defaultValue(0)
            .validator(Configs.intRange(0, 3))
            .build();

    public final IntRef expandInteractRange = builder(scaffold.add("expand-interact-range"), IntRef.TYPE)
            .defaultValue(1)
            .validator(Configs.intRange(0, 4))
            .build();

    public final EnumRef<GhostHandMode> ghostHand = builder(scaffold.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final NBTRef<AnimationOption> swingHand = builder(scaffold.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInput);
        registerListener(PacketManager.getPacketQueueInEvent(), this::onPacketInBound, Integer.MIN_VALUE);
        // 关闭延迟时同样要先放行扣住的包
        fakeLag.addUpdateListener(value -> {
            if (!value) PacketManager.scheduleImmediateFlush();
        });
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        // release the held packets before the next packet arrives, so that it cannot overtake them
        PacketManager.scheduleImmediateFlush();
    }

    /** 与 {@link me.matl114.hacks.modules.extra.FakeLag} 相同：推迟 ack 等入站包，让假方块多保留一段时间。 */
    public void onPacketInBound(Event<PacketStorage.Recv> event) {
        if (checkNull() || !enable.get() || !fakeLag.get()) {
            return;
        }
        var storage = event.context;
        var type = storage.packetType();
        if (PacketManager.isAsyncOrNotTransactionS2CPacket(type) || PacketManager.isDisconnectOrRespawn(type)) {
            return;
        }
        if (PacketManager.getFlushInBoundNanos() - storage.timestampNanos() >= fakeLagMs.get() * 1_000_000L) {
            return;
        }
        event.cancel();
    }

    private int lastOnGroundY;
    private int resyncTimer;

    public void onPreInput() {
        if (checkNull()) {
            return;
        }
        boolean paused = eatingAbort.get().isMultiTask(mc.player);
        if (enable.get() && !paused) {
            tickResync();
        }
        if (mc.player.onGround()) {
            lastOnGroundY = mc.player.getBlockY();
        }
        if (!enable.get() || paused || !checkInteract()) {
            return;
        }
        tickPlace();
    }

    /** 定期点击背包的 0 号槽位，让服务端同步背包。 */
    private void tickResync() {
        if (!resyncBackpack.get() || ++resyncTimer < resyncInterval.get()) {
            return;
        }
        AbstractContainerMenu handler = InventoryManager.INSTANCE.getCurrentServerScreenHandler(mc.player);
        if (handler != mc.player.inventoryMenu) {
            return;
        }
        resyncTimer = 0;
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        // 错开 revision，服务端才会重发整个背包
        InvDesyncFix.makeDesync(-2);
        mc.gameMode.handleContainerInput(handler.containerId, 0, 0, ContainerInput.PICKUP, mc.player);
    }

    private void tickPlace() {
        // 假方块消失后只有一刻能续接，所以每一刻都要搜索，不能跳过脚在方块上半格的时候
        BlockPos target = Scaffold.findTarget(keepY.get(), lastOnGroundY, true);
        if (target == null) {
            return;
        }
        Vec3 playerPos = mc.player.position();
        List<BlockPos> path = Scaffold.findPlacementPath(
                playerPos, target, placeOption.get(), expandInteractRange.get(), expandYDepth.get());
        if (path == null || path.isEmpty()) {
            return;
        }
        FlagEntry<BlockHitResult> hitResult = Scaffold.getPlacementResult(playerPos, path.get(0), placeOption.get());
        if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
            return;
        }
        int count = DisablerManager.INSTANCE.isMultiRotPlaceCheckDisabled(
                        legalMode.get().canMultiRotPlace())
                ? Math.min(mul.get(), path.size())
                : 1;
        // 一刻内能放完整条路径，且不依赖 recentNonAir 时，可以等到落地前再放
        // 只需检查第一步：搜索到第一个能放置的位置就停止，后面的位置当时都无法点击自身，只能靠前一步的方块支撑
        if (onlyLand.get()
                && path.size() <= count
                && !InteractionTasks.isRecentNonAirPlacement(
                        path.get(0), hitResult.val(), placeOption.get().airPlace())
                && !isAboutToLandOn(target)) {
            return;
        }
        for (int i = 0; i < count; ++i) {
            if (i > 0) {
                // 依赖上一步刚放下的方块，需要重新计算
                hitResult = Scaffold.getPlacementResult(playerPos, path.get(i), placeOption.get());
                if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                    return;
                }
            }
            // 上一步可能用完了这一格的方块，每次重新查找
            int slot = Scaffold.supplyBlock(ghostHand.get(), offhand.get());
            if (slot < 0) {
                return;
            }
            if (!placeFakeBlock(slot, hitResult.val())) {
                return;
            }
        }
    }

    /** 返回是否已经完成交互，可以继续放下一个。 */
    private boolean placeFakeBlock(int slot, BlockHitResult result) {
        boolean offhandOk = offhand.get() || slot == 40;
        LegalInteractMode mode = legalMode.get();
        FakeBlockMode fakeMode = fakeBlockMode.get();
        // INV_SWAP 固定使用 INV_CLICK 切换
        GhostHandMode swapMode = fakeMode == FakeBlockMode.INV_SWAP ? GhostHandMode.INV_CLICK : ghostHand.get();
        // 切换和还原由 GhostHandInteraction 执行，这里只检查能否切换
        if (!InteractionTasks.canHandleInteract(mode, result)
                || !InvExtra.INSTANCE.canSwapItemToHand(slot, offhandOk, swapMode)) {
            return false;
        }
        IndexEntry<ItemStack> entry =
                new IndexEntry<>(slot, mc.player.getInventory().getItem(slot));
        InteractionHand hand = offhandOk ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return FakeBlockManager.INSTANCE
                .createCompensateStatePlacement(hand, entry, swapMode, fakeMode)
                .useOn(mode, hand, result, swingHand.get().swing())
                .isFinished();
    }

    /** 模拟本刻的移动：不放方块的话，玩家是否会落到 {@code target} 的顶面以下。 */
    private boolean isAboutToLandOn(BlockPos target) {
        EntityMovementStatus<LocalPlayer> movementSimulation = new EntityMovementStatus<>(mc.player);
        movementSimulation.simulateTravel(PlayerInputUtils.of(mc.options));
        return movementSimulation.pos.y < target.getY() + 1;
    }
}
