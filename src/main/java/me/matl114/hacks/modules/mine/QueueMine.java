package me.matl114.hacks.modules.mine;

import java.awt.*;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public class QueueMine extends BaseModule {
    public static QueueMine INSTANCE;

    public QueueMine() {
        super("QueueMine");
        INSTANCE = this;
        bindFlag(enable);
    }

    public ModulePath packetMine = makePath(Configs.MINE_CONFIG, "queue-mine");
    public final FlagRef enable = flagBuilder(packetMine.addEnable()).build();

    public final KeyBindRef hotkey = moduleEntry(packetMine.addHotkey(), new MultiKeyBind(), packetMine.addEnable())
            .build();

    public final IntRef queueSize = intBuilder(packetMine.add("queue-size"))
            .defaultValue(2)
            .validator(Configs.intRange(0, 100))
            .build();

    public final FlagRef useDoubleBreak =
            flagBuilder(packetMine.add("double-break")).build();

    public final FlagRef ignoreCooldown =
            flagBuilder(packetMine.add("ignore-cooldown")).build();

    public final FlagRef supportDoubleBreakGhostHand =
            flagBuilder(packetMine.add("double-break-ghost-hand")).build();

    public final EnumRef<MultiTaskMode> eatingAbort = builder(packetMine.add("eating-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final EnumRef<LegalMiningMode> legalMiningMode = builder(
                    packetMine.add("legal-mining-mode"), LegalMiningMode.class)
            .defaultValue(LegalMiningMode.NONE)
            .build();

    public final EnumRef<GhostHandMode> ghostHandPreferredMode = builder(
                    packetMine.add("ghost-hand-preferred-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final FlagRef render = flagBuilder(packetMine.add("render")).build();

    public final NBTRef<WrapColor> color = builder(packetMine.add("render-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.GREEN)))
            .build();

    public final Queue<BlockPos> breakRequest = new ArrayDeque<>();

    /** Returns true when no block is queued in {@link #breakRequest}. */
    public boolean isEmpty() {
        return breakRequest.isEmpty();
    }

    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPostHandleInputEvents(), this::onPostInputEvent);
        registerListener(Listener.getMineBlockAction(), this::handleQueueSumbit);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
    }

    int lastSumitTick = 0;
    final RenderCollector<AABB> outline = RenderCollectors.createBoxCollector(true, false, false);
    boolean lastRequestContainsDoubleBreak = false;

    public void onPostInputEvent() {
        if (checkNull()) return;

        if (!eatingAbort.get().isMultiTask(mc.player)) {
            if (lastSumitTick != Tasks.getTick()) {
                tickQueue();
            }
            if (PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos() != null) {
                if (useDoubleBreak.get() && supportDoubleBreakGhostHand.get() && lastRequestContainsDoubleBreak) {
                    MineExtra.INSTANCE.tickGhostHandDoubleBreak(null, ghostHandPreferredMode.get(), false);
                }
            } else {
                lastRequestContainsDoubleBreak = false;
            }
        }
        outline.clear();
        for (var re : breakRequest) {
            outline.submit(new AABB(re).inflate(-0.2), color.get().withAlpha(255));
        }
    }

    private Optional<GhostHandMode> useGhostHand() {
        return Optional.of(ghostHandPreferredMode.get());
    }

    public void tickQueue() {

        var access = PlayerInteractionAccess.of(mc.gameMode);
        if (access == null) return;
        // do not try mine which is far away from us, it may stuck here
        while (!breakRequest.isEmpty()
                && !InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), breakRequest.peek())) {
            breakRequest.poll();
        }

        while (!breakRequest.isEmpty()) {
            BlockPos posLatest = breakRequest.peek();
            BlockPos currentMiningPos = access.getCurrentMiningPos();
            boolean currentCanDoubleBreak = useDoubleBreak.get() && access.getCurrentFailBreakPos() == null;

            if (Objects.equals(currentMiningPos, posLatest)) {
                // 双挖：提前检查，发送之后再转头
                if (currentCanDoubleBreak
                        && MineExtra.INSTANCE.canHandleMineMode(posLatest, legalMiningMode.get())
                        && access.sendFailBreakCurrentPos(null)) {
                    MineExtra.INSTANCE.handleMineMode(posLatest, legalMiningMode.get());
                    lastRequestContainsDoubleBreak = true;
                    breakRequest.poll();
                } else {
                    break;
                }
            } else {
                boolean shouldTryStartBreak =
                        ignoreCooldown.get() || MineExtra.INSTANCE.getOptimMiningPacketCooldown(1) <= 0;
                if (!shouldTryStartBreak) {
                    break;
                }

                if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), posLatest)) {
                    breakRequest.poll();
                    continue;
                }
                BlockState state = mc.level.getBlockState(posLatest);
                if (state.getBlock().defaultDestroyTime() < 0.0F || state.liquid() || state.isAir()) {
                    breakRequest.poll();
                    continue;
                }
                // START（及双挖）：提前检查，发送之后再转头
                if (!MineExtra.INSTANCE.canHandleMineMode(posLatest, legalMiningMode.get())) {
                    break;
                }
                access.sendStartBreakPacket(posLatest, useGhostHand());
                boolean doubleBreakSent = currentCanDoubleBreak && access.sendFailBreakCurrentPos(null);
                MineExtra.INSTANCE.handleMineMode(posLatest, legalMiningMode.get());
                if (doubleBreakSent) {
                    lastRequestContainsDoubleBreak = true;
                    breakRequest.poll();
                } else {
                    if (Objects.equals(access.getCurrentMiningPos(), posLatest)) {
                        access.sendAbortBreakPacket();
                        break;
                    } else {
                        // instant break, next block
                        breakRequest.poll();
                    }
                }
            }
        }
        if (!breakRequest.isEmpty()) {
            BlockPos posLatest = breakRequest.peek();
            if (Objects.equals(posLatest, access.getCurrentMiningPos())
                    && InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), posLatest)) {
                // breakIfComplete：提前检查，挖掘成功后再发送转头
                if (MineExtra.INSTANCE.canHandleMineMode(posLatest, legalMiningMode.get())
                        && access.breakIfComplete(useGhostHand())) {
                    MineExtra.INSTANCE.handleMineMode(posLatest, legalMiningMode.get());
                    breakRequest.poll();
                }
            }
        }
    }

    public void handleQueueSumbit(Event<HitResult> event) {
        if (enable.get()) {
            HitResult hitResult = event.context;
            if (hitResult.getType() == HitResult.Type.BLOCK) {
                BlockHitResult blockHitResult = (BlockHitResult) hitResult;
                BlockPos pos = blockHitResult.getBlockPos().immutable();
                event.cancel();
                if (sumitMine(pos)) {
                    if (!eatingAbort.get().isMultiTask(mc.player)) {
                        lastSumitTick = Tasks.getTick();
                        tickQueue();
                    }
                    if (breakRequest.size() > queueSize.get()) {
                        breakRequest.poll();
                    }
                }
            }
        }
    }

    /** Removes targets a module queued earlier, e.g. when that module is turned off. */
    public void cancelMines(Collection<BlockPos> targets) {
        if (!targets.isEmpty()) {
            breakRequest.removeAll(targets);
        }
    }

    public boolean sumitMine(BlockPos pos) {
        if (!breakRequest.isEmpty() && breakRequest.stream().anyMatch(pos::equals)) {
            return false;
        }
        if (Objects.equals(PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos(), pos)) {
            return false;
        }
        breakRequest.add(pos);
        return true;
    }

    public void onRender(Event<Render3D> eventRender) {
        if (render.get()) {
            RenderUtils.startDrawVirtual(eventRender.context.stack());
            try {
                outline.render3D(eventRender.context.stack(), eventRender.context.partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(eventRender.context.stack());
            }
        }
    }
}
