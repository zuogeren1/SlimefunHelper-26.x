package me.matl114.mixins.hack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.datafixers.util.Pair;
import java.util.Objects;
import java.util.Optional;
import javax.annotation.Nullable;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hacks.CombatTasks;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.modules.mine.MineExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.task.ServerFeature;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.managers.Tasks;
import me.matl114.hacks.utils.AttributeUtils;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.utils.collections.IndexEntry;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.PredictiveAction;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Environment(EnvType.CLIENT)
@Mixin(MultiPlayerGameMode.class)
public abstract class ClientPlayerInteractionManagerMixin implements PlayerInteractionAccess {
    @Shadow
    private float destroyProgress;

    @Shadow
    private boolean isDestroying;

    @Shadow
    private ItemStack destroyingItem;

    @Shadow
    protected abstract void startPrediction(ClientLevel world, PredictiveAction packetCreator);

    @Shadow
    public abstract boolean destroyBlock(BlockPos pos);

    @Shadow
    private int destroyDelay;

    @Shadow
    private BlockPos destroyBlockPos;

    /**
     * doubleBreak / failMine 使用的备用挖掘槽位。
     *
     * <p>主挖掘位置切走后，旧位置如果仍值得继续复用，就暂存在这里，等待后续 stop 或自动完成逻辑消费。
     */
    @Nullable
    @Unique
    private BlockPos currentFailBreakPos = null;

    /**
     * failBreak 槽位建立时对应的 start tick。
     *
     * <p>它和 {@link #currentFailBreakPos} 一起构成“备用挖掘会话”的最小状态，用于按服务端 start/stop
     * 状态机推导理论进度，而不是依赖客户端原版破坏动画。
     */
    @Unique
    private int failBreakStartTick;

    /**
     * 返回当前主挖掘槽位绑定的位置。
     *
     * <p>这是服务端后续 stop 包默认要对应的位置，也是 optimizeOneBlock 复用的主状态位。
     */
    @Override
    public BlockPos getCurrentMiningPos() {
        return destroyBlockPos;
    }

    /**
     * 本地清空当前主挖掘位。
     *
     * <p>这里只处理客户端会话态，不主动补发 stop。调用方通常在确定该上下文已经无效、或者需要显式重建
     * start 上下文时使用它。
     */
    @Override
    public void resetCurrentMiningPos() {
        destroyBlockPos = new BlockPos(-1, -1, -1);
        resetLocalMiningProgress();
    }

    /**
     * 读取当前 failBreak 槽位。
     *
     * <p>这里直接暴露当前备用槽位本身，不再由 doubleBreak 开关决定可见性；是否允许写入或消费该槽位，
     * 由具体调用路径自行判断。
     */
    @Override
    @Nullable
    public BlockPos getCurrentFailBreakPos() {
        return currentFailBreakPos;
    }

    /**
     * 占住备用挖掘槽位并记录起始 tick。
     *
     * <p>槽位已被占用时返回 false，调用方据此判定这次失败确认被丢弃。
     */
    @Override
    @Unique
    public boolean commitFailBreak(BlockPos pos, int startTick) {
        if (currentFailBreakPos != null) return false;
        currentFailBreakPos = pos.immutable();
        failBreakStartTick = startTick;
        return true;
    }

    @Override
    @Unique
    public void clearActiveFailBreak() {
        currentFailBreakPos = null;
        failBreakStartTick = 0;
    }

    /**
     * 判断 failBreak 槽位当前是否空闲。
     *
     * <p>这是对外暴露的稳定语义，调用方不需要再依赖 null 细节自行拼装状态判断。
     */
    @Override
    @Unique
    public boolean isFailBreakEmpty() {
        return currentFailBreakPos == null;
    }

    @Override
    @Unique
    public int getFailBreakMiningTicks() {
        return Tasks.getTick() - failBreakStartTick;
    }

    @Override
    @Unique
    public int getMiningCooldown() {
        return destroyDelay;
    }

    @Override
    @Unique
    public void setMiningCooldown(int val) {
        destroyDelay = val;
    }
    /**
     * 读取当前主挖掘位进度。
     *
     * <p>传入 null 时，优先返回原版仍然有效的本地缓存进度；只有在 stop 判定显式传入工具时，才按指定工具速度回退到
     * start tick 推导值。
     */
    @Override
    public float getCurrentMiningProgress(@Nullable ItemStack tool) {
        BlockState block = Minecraft.getInstance().level.getBlockState(destroyBlockPos);
        if (block.isAir()) {
            return -1.0F;
        }
        // force return 0 if not mining
        if (!isDestroying && !MineExtra.INSTANCE.optimizeOneBlock.get()) {
            return -1.0F;
        }
        if (tool == null && (isDestroying && sameDestroyTarget(destroyBlockPos))) {
            return this.destroyProgress == 0.0F ? -1.0F : this.destroyProgress;
        }

        ItemStack usedTool = tool == null ? this.minecraft.player.getMainHandItem() : tool;
        return predictCurrentMiningProgressWithTool(usedTool);
    }

    /**
     * 显式建立一个 failBreak 槽位。
     *
     * <p>成功时会同时：
     * <ul>
     *     <li>登记备用位置</li>
     *     <li>把当前主挖掘位切到该位置，便于后续 stop 复用同一套位置语义</li>
     *     <li>记录该会话对应的 start tick</li>
     * </ul>
     *
     * <p>如果槽位已被占用，则拒绝覆盖，避免多个未完成的备用会话互相踩状态。
     */
    @Unique
    public boolean beginFailBreak(BlockPos pos) {
        if (currentFailBreakPos == null) {
            currentFailBreakPos = pos;
            destroyBlockPos = pos;
            failBreakStartTick = MineExtra.INSTANCE.getMiningStartTick();
            return true;
        }
        return false;
    }

    /**
     * 尝试把当前主挖掘位整体迁入 failBreak 槽位。
     *
     * <p>这是 doubleBreak / 切块续挖最常用的入口，用于在开始处理新方块前，先保留旧方块的服务端挖掘上下文。
     */
    @Unique
    public boolean moveCurrentMiningToFailBreak() {
        return beginFailBreak(destroyBlockPos);
    }

    /**
     * 清空 failBreak 槽位和它的时间基线。
     *
     * <p>一旦调用，表示这段备用挖掘上下文已经失效、完成或不再值得继续复用。
     */
    @Unique
    public void clearFailBreak() {
        currentFailBreakPos = null;
        failBreakStartTick = 0;
    }

    /**
     * 只复位本地缓存的破坏进度。
     *
     * <p>这是一个纯本地 helper，不做位置切换，也不修改发包状态，用于把多个 stop/start 分支里的进度清理收口。
     */
    @Unique
    private void resetLocalMiningProgress() {
        destroyProgress = 0.0F;
    }

    /**
     * 清理“原版仍在持续挖掘”的本地标记。
     *
     * <p>很多 bypass 分支在提前 stop 时，都需要先把原版 breaking 标志降下来，避免后续 tick 继续按普通挖掘流推进。
     */
    @Unique
    private void clearBreakingState() {
        this.isDestroying = false;
    }

    /**
     * 执行一次 stop 之后的本地统一收尾。
     *
     * <p>它集中维护三类状态：
     * <ul>
     *     <li>是否清空本地进度缓存</li>
     *     <li>声音冷却归零</li>
     *     <li>交互冷却按 MineExtra 策略重置</li>
     * </ul>
     *
     * <p>这样不同 stop 路径就不需要再各自散写相同字段。
     */
    @Unique
    private void applyPostStopState(boolean resetProgress) {
        if (resetProgress) {
            resetLocalMiningProgress();
        }
        this.destroyDelay =
                MineExtra.INSTANCE.cooldownOverride.get() ? MineExtra.INSTANCE.getMiningPacketCooldown(0) : 5;
    }

    /**
     * 创造模式即时破坏之后的冷却收尾。
     *
     * <p>创造模式一次破坏只发 START_DESTROY_BLOCK，包冷却的记账点不会推进，
     * {@link MineExtra#getMiningPacketCooldown(int)} 恒为 0；直接套 {@link #applyPostStopState} 会把原版写入的
     * 5 tick 冷却抹成 0，于是按住左键时每 tick 都能破一块。包冷却确实在计时时才允许覆盖。
     */
    @Unique
    private void applyCreativeBreakCooldown() {
        int cooldown = MineExtra.INSTANCE.getMiningPacketCooldown(0);
        if (cooldown > 0) {
            this.destroyDelay = cooldown;
        }
    }

    @Override
    @Unique
    public void sendBreakPacket(BlockPos pos, Direction direction, boolean silent) {
        this.startPrediction(Minecraft.getInstance().level, (sequence -> {
            if (!silent) {
                destroyBlock(pos);
            }
            return new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, sequence);
        }));
    }

    @Unique
    private void continueSameBlockMining(BlockPos pos, Direction direction) {
        this.destroyBlockPos = pos;
        this.destroyProgress = getCurrentMiningProgress(null);
        this.destroyDelay = 0;
        this.isDestroying = true;
        this.destroyingItem = this.minecraft.player.getMainHandItem();
        this.minecraft.level.destroyBlockProgress(
                this.minecraft.player.getId(), this.destroyBlockPos, this.getDestroyStage());
        this.continueDestroyBlock(pos, direction);
    }

    @Unique
    private boolean tryAbortCurrentMiningIntoFailBreak() {
        if (!MineExtra.INSTANCE.canUseDoubleBreak() || !isFailBreakEmpty()) {
            return false;
        }
        LocalPlayer playerEntity = this.minecraft.player;
        if (!InteractExtra.INSTANCE.isWithinInteractRange(playerEntity.position(), this.destroyBlockPos)) {
            return false;
        }
        BlockState state = this.minecraft.level.getBlockState(this.destroyBlockPos);
        if (state.isAir() || state.liquid()) {
            return false;
        }
        AttributeUtils.updateAttribute(this.minecraft.player);
        float speed = WorldUtils.calcBlockBreakingDelta(state, this.minecraft.level, destroyBlockPos);
        if (speed <= 0) {
            return false;
        }
        moveCurrentMiningToFailBreak();
        MineExtra.INSTANCE.onPostStopMiningFastBreak(destroyBlockPos, speed, destroyProgress);
        return true;
    }

    /**
     * 判断当前 failBreak 槽位是否已经不值得继续保留。
     *
     * <p>清理条件包括：
     * <ul>
     *     <li>玩家或模式已经不再允许继续按生存挖掘处理</li>
     *     <li>槽位方块已空气化或液体化</li>
     *     <li>按 start tick 推导已经理论完成，不再需要继续挂起</li>
     *     <li>玩家与该位置距离过远，继续复用失去意义</li>
     * </ul>
     */
    @Unique
    private boolean shouldClearFailBreakBecauseInvalidState() {
        if (this.minecraft.level == null) {
            return true;
        }
        BlockState state = this.minecraft.level.getBlockState(currentFailBreakPos);
        if (minecraft.player == null || localPlayerMode != GameType.SURVIVAL) {
            return true;
        }
        if (state == null || state.isAir() || state.liquid()) {
            return true;
        }
        AttributeUtils.updateAttribute(this.minecraft.player);
        float speed = WorldUtils.calcBlockBreakingDelta(state, this.minecraft.level, currentFailBreakPos);
        // in the case of server lag
        if (speed > 0.0F && ((Tasks.getTick() - failBreakStartTick - 1) * speed > 1.0F)) {
            return true;
        }
        return minecraft.player != null
                && minecraft.player.position().distanceToSqr(Vec3.atCenterOf(destroyBlockPos)) > 225;
    }

    @Shadow
    private GameType localPlayerMode;

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private ClientPacketListener connection;

    @Unique
    public boolean calculateInstantBlockBreakingDeltaWithGhostHand(BlockState instance, BlockPos pos) {
        return calculateInstantBlockBreakingDeltaWithGhostHand(instance, pos, MineExtra.INSTANCE.getDefaultGhostHand());
    }

    @Unique
    public boolean calculateInstantBlockBreakingDeltaWithGhostHand(
            BlockState instance, BlockPos pos, Optional<GhostHandMode> useGhostHand) {
        if (useGhostHand.isPresent()) {
            var bestTool = MineExtra.INSTANCE.getGhostHandMiningTool(
                    instance, ServerFeature.INSTANCE.attributeSwap.get(), useGhostHand);
            boolean instantBreak = WorldUtils.calcBlockBreakingDelta(
                            instance,
                            minecraft.level,
                            pos,
                            WorldUtils.getPlayerBlockBreakingSpeedWithCanMineMultiply(
                                    minecraft.player,
                                    instance,
                                    bestTool.val(),
                                    ServerFeature.INSTANCE.attributeSwap.get()))
                    >= 1.0;
            if (MineExtra.INSTANCE.ghostHandSwapWhenStart.get() || instantBreak) {
                GhostHandMode preferred = useGhostHand.get();
                GhostHandMode modeSelect = preferred.getPreferredMode(bestTool.index());
                MineExtra.INSTANCE.instaBreakGhostHand = Pair.of(
                        instantBreak
                                ? InvExtra.INSTANCE.swapItemToHand(bestTool.index(), false, modeSelect)
                                : MineExtra.INSTANCE.executeGrimGhostHand(bestTool.index(), modeSelect, instance, true),
                        pos);
                return instantBreak;
            }
        }
        return false;
    }
    /**
     * 对外暴露的 start 语义入口。
     *
     * <p>调用时会复位本地进度，并在非 instant break 情况下切换主挖掘位置。这样外部模块就不需要再知道
     * “什么时候改 currentBreakingPos、什么时候只发 start 包” 这类内部细节。
     */
    @Override
    @Unique
    public boolean startMiningBlock(BlockPos pos, Direction direction, Optional<GhostHandMode> useGhostHand) {
        MutableBoolean instantBreak = new MutableBoolean(false);
        this.startPrediction(Minecraft.getInstance().level, (sequence -> {
            BlockState state = minecraft.level.getBlockState(pos);
            DisablerManager.INSTANCE.flushACPlaceBreakQueue();
            if (this.minecraft.player.getAbilities().instabuild
                    || (!state.isAir()
                            && (calculateInstantBlockBreakingDeltaWithGhostHand(state, pos, useGhostHand)
                                    || WorldUtils.calcBlockBreakingDelta(state, this.minecraft.level, pos) > 1.0))) {
                this.destroyBlock(pos);
                instantBreak.setValue(true);
                // insta break do not change current breaking pos
            } else {
                resetLocalMiningProgress();
                destroyBlockPos = pos;
            }
            return new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, direction, sequence);
        }));
        return instantBreak.getValue();
    }

    public void abortBreak(Direction direction) {
        this.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, this.destroyBlockPos, direction));
    }

    @Override
    @Unique
    public void syncSelectedHotbar(int x) {
        minecraft.player.getInventory().setSelectedSlot(x);
        this.ensureHasSentCarriedItem();
    }
    //    public void autoSendStopPacket(){
    //        if(currentBreakingPos != null){
    //            sendStopBreakPacket(currentBreakingPos, Direction.UP);
    //        }
    //    }

    @Override
    @Unique
    public boolean breakIfComplete(Optional<GhostHandMode> useGhostHand) {
        BlockState state = this.minecraft.level.getBlockState(destroyBlockPos);
        if (state.isAir() || state.liquid()) {
            return true;
        }
        Vec3 shouldFacing = Vec3.atCenterOf(destroyBlockPos)
                .subtract(Minecraft.getInstance().player.getEyePosition());
        Direction direction = Direction.getApproximateNearest(shouldFacing).getOpposite();
        return breakIfComplete(destroyBlockPos, state, direction, useGhostHand);
    }

    @Unique
    public boolean breakIfComplete(BlockPos pos, BlockState blockState, Direction direction) {
        return breakIfComplete(pos, blockState, direction, MineExtra.INSTANCE.getDefaultGhostHand());
    }

    @Unique
    public boolean breakIfComplete(
            BlockPos pos, BlockState blockState, Direction direction, Optional<GhostHandMode> useGhostHand) {
        if (blockState.isAir() || blockState.liquid()) {
            return true;
        }
        if (blockState.getDestroySpeed(this.minecraft.level, pos) < 0) {
            return false;
        }
        MineExtra mineExtra = MineExtra.INSTANCE;
        // if the pickaxe is ok to mine at current status( keeping current mining efficiency issues ), then mine
        IndexEntry<ItemStack> tool = MineExtra.INSTANCE.getGhostHandMiningTool(
                blockState, ServerFeature.INSTANCE.attributeSwap.get(), useGhostHand);
        // Without a ghost hand the tool is the held item, so the swap below is a no-op whatever the mode.
        GhostHandMode preferred = useGhostHand.orElse(MineExtra.INSTANCE.ghostHandPreferredMode.get());
        int currentMiningTicks = getCurrentMiningTicks();
        int extraTicks = MineExtra.INSTANCE.canUseQuickMine() ? MineExtra.INSTANCE.breakSpeedExtraTicks.get() : 0;
        float naturalProgress = predictCurrentMiningProgressWithTool(tool.val(), currentMiningTicks + extraTicks);
        MineExtra.INSTANCE.submitProgress(naturalProgress);
        GhostHandMode modeSelect = preferred.getPreferredMode(tool.index());
        if (mineExtra.shouldExecuteFastBreak(naturalProgress)) {
            if (!MineExtra.INSTANCE.sendBreakSameTick.get()
                    && Tasks.getTick() == MineExtra.INSTANCE.lastStartMineTick) {
                return false;
            }
            Runnable fastBreakGhostHand =
                    MineExtra.INSTANCE.executeGrimGhostHand(tool.index(), modeSelect, blockState, false);
            if (!MineExtra.INSTANCE.canSatisfyServerViewMaxSpeed(
                    blockState, this.minecraft.player.getItemInHand(InteractionHand.MAIN_HAND))) {
                if (fastBreakGhostHand != null) {
                    fastBreakGhostHand.run();
                }
                return false;
            }
            this.destroyProgress = naturalProgress;
            DisablerManager.INSTANCE.flushACPlaceBreakQueue();
            clearBreakingState();
            float speed = WorldUtils.calcBlockBreakingDelta(
                    blockState, this.minecraft.level, pos, this.minecraft.player, this.minecraft.player.getMainHandItem());
            this.startPrediction(Minecraft.getInstance().level, (sequence) -> {
                this.destroyBlock(pos);
                return new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction, sequence);
            });
            if (fastBreakGhostHand != null) {
                MineExtra.INSTANCE.finishMineGhostHand(fastBreakGhostHand);
            }
            mineExtra.onPostStopMiningFastBreak(pos, speed, this.destroyProgress);
            applyPostStopState(!mineExtra.optimizeOneBlock.get());
            return true;
        } else {
            if (MineExtra.INSTANCE.grimAttributeSwapSimulation.get()
                    && tool.index() != InventoryUtils.getSelectedSlot()) {
                int predictedLagTime = 3;
                if (MineExtra.INSTANCE.shouldExecuteGrimGhostHand(tool.index(), blockState, predictedLagTime)) {
                    MineExtra.INSTANCE
                            .launchGrimGhostHand(tool.index(), modeSelect, blockState)
                            .run();
                }
            }
            if (ServerFeature.INSTANCE.attributeSwap.get()) {
                // if not, and attributeSwap, then predict with attributeSwap = false to predict the future attribute
                // change
                tool = mineExtra.getGhostHandMiningTool(blockState, false, useGhostHand);
                if (tool.index() != InventoryUtils.getSelectedSlot()) {
                    float progressPrediction = predictCurrentMiningProgressWithTool(
                            tool.val(), currentMiningTicks + extraTicks + 1, false);
                    float progressPrePrediction =
                            predictCurrentMiningProgressWithTool(tool.val(), currentMiningTicks + extraTicks, false);
                    MineExtra.INSTANCE.submitProgress(progressPrePrediction);
                    if (mineExtra.shouldExecuteFastBreak(progressPrediction)) {
                        Runnable fastBreakGhostHand = InvExtra.INSTANCE.swapItemToHand(tool.index(), false, modeSelect);
                        if (fastBreakGhostHand != null) {
                            MineExtra.INSTANCE.finishMineGhostHand(fastBreakGhostHand);
                        }
                    }
                    return false;
                }
            }
        }
        return false;
    }

    // speed up with early packet when progress>0.7
    @Inject(
            method = "continueDestroyBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/tutorial/Tutorial;onDestroyBlock(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;F)V",
                            ordinal = 1,
                            shift = At.Shift.AFTER),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILSOFT)
    public void fastbreak(
            BlockPos pos,
            Direction direction,
            CallbackInfoReturnable<Boolean> cir,
            net.minecraft.world.level.block.state.BlockState blockState) {
        if (breakIfComplete(pos, blockState, direction)) {
            cir.setReturnValue(true);
        }
    }

    @WrapOperation(
            method = "continueDestroyBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startDestroyBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z"))
    private boolean fastbreakAfterAttackBlock(
            MultiPlayerGameMode instance, BlockPos pos, Direction direction, Operation<Boolean> original) {
        boolean attackStarted = original.call(instance, pos, direction);
        if (attackStarted
                && sameDestroyTarget(pos)
                && MineExtra.INSTANCE.canUseQuickMine()
                && breakIfComplete(pos, this.minecraft.level.getBlockState(pos), direction)) {
            return true;
        }
        return attackStarted;
    }

    //
    // fixme: fix
    @Inject(
            method = "startDestroyBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startPrediction(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/multiplayer/prediction/PredictiveAction;)V",
                            ordinal = 1,
                            shift = At.Shift.BEFORE),
            locals = LocalCapture.CAPTURE_FAILHARD,
            cancellable = true)
    public void samePositionOptimize(
            BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir, BlockState blockState) {
        // remove the flag, can work even if fastbreak off
        MineExtra mineExtra = MineExtra.INSTANCE;
        if (mineExtra.optimizeOneBlock.get()) {

            if (Objects.equals(pos, destroyBlockPos)) {

                if (!mineExtra.shouldExecuteOptimizeOneBlock()) {
                    return;
                }
                continueSameBlockMining(pos, direction);
                cir.setReturnValue(true);
            } else {
                float predictedProgress = getCurrentMiningProgress(null);
                if (mineExtra.shouldTryDoubleBreak(predictedProgress) && mineExtra.doubleBreakVanilla.get()) {
                    if (sendFailBreakCurrentPos(direction)) {
                        if (mineExtra.doubleBreakVanillaConsiderCooldown.get()
                                && MineExtra.INSTANCE.getOptimMiningPacketCooldown(1) > 0) {
                            this.destroyDelay = MineExtra.INSTANCE.getOptimMiningPacketCooldown(1);
                            cir.setReturnValue(true);
                        }
                        if (!mineExtra.doubleBreakMultiBreakTick.get()) {
                            cir.setReturnValue(true);
                        }
                    }
                }
            }
        }
    }

    @WrapOperation(
            method = "stopDestroyBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void onDoubleBreak(ClientPacketListener instance, Packet packet, Operation<Void> original) {

        if (!MineExtra.INSTANCE.optimizeOneBlock.get() && MineExtra.INSTANCE.doubleBreakVanilla.get()) {
            // we make optimizeOneBlockMine delay its destroy packet to changing the currentPosition in method
            // sameBlockOptimize
            if (sendFailBreakCurrentPos(null)) {
                if (MineExtra.INSTANCE.doubleBreakVanillaConsiderCooldown.get()) {
                    this.destroyDelay = MineExtra.INSTANCE.getOptimMiningPacketCooldown(1);
                }
                return;
            }
        }
        original.call(instance, packet);
    }

    @Unique
    @Override
    public boolean sendFailBreakCurrentPos(@Nullable Direction direction) {
        if (!MineExtra.INSTANCE.canUseDoubleBreak() || !isFailBreakEmpty()) {
            return false;
        }
        if (!MineExtra.INSTANCE.doubleBreakMultiBreakTick.get()
                && MineExtra.INSTANCE.lastStartMineTick == Tasks.getTick()) {
            return false;
        }
        LocalPlayer playerEntity = this.minecraft.player;
        if (!InteractExtra.INSTANCE.isWithinInteractRange(playerEntity.position(), this.destroyBlockPos)) {
            return false;
        }
        BlockState state = this.minecraft.level.getBlockState(this.destroyBlockPos);
        if (state.isAir() || state.liquid()) {
            return false;
        }
        float speed = WorldUtils.calcBlockBreakingDelta(state, this.minecraft.level, destroyBlockPos);
        if (speed <= 0) {
            return false;
        }
        if (direction == null) {
            Vec3 shouldFacing = Vec3.atCenterOf(destroyBlockPos)
                    .subtract(Minecraft.getInstance().player.getEyePosition());
            direction = Direction.getApproximateNearest(shouldFacing).getOpposite();
        }
        MineExtra mineExtra = MineExtra.INSTANCE;
        int extraTicks = mineExtra.canUseQuickMine() ? mineExtra.breakSpeedExtraTicks.get() : 0;
        float progress = speed * (getCurrentMiningTicks() + extraTicks);
        if (mineExtra.shouldExecuteFastBreak(progress)) {
            this.destroyProgress = progress;
            DisablerManager.INSTANCE.flushACPlaceBreakQueue();
            sendBreakPacket(destroyBlockPos, direction, false);
            mineExtra.onPostStopMiningFastBreak(destroyBlockPos, speed, destroyProgress);
            applyPostStopState(!mineExtra.optimizeOneBlock.get());
            return true;
        }
        int startBreakTick = mineExtra.getMiningStartTick();
        if (!commitFailBreak(destroyBlockPos, startBreakTick)) {
            return false;
        }
        sendBreakPacket(destroyBlockPos, direction, true);
        mineExtra.onPostStopMiningFastBreak(destroyBlockPos, speed, destroyProgress);
        applyPostStopState(false);
        return true;
    }

    @Inject(
            method = "startDestroyBlock",
            at =
                    @At(
                            value = "FIELD",
                            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;isDestroying:Z",
                            shift = At.Shift.BEFORE,
                            ordinal = 1),
            cancellable = true)
    private void onDoubleBreak2(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        // conflict with optimizeOneBlock

        if (isDestroying
                && !MineExtra.INSTANCE.optimizeOneBlock.get()
                && MineExtra.INSTANCE.doubleBreakVanilla.get()) {
            // we make optimizeOneBlockMine delay its destroy packet to check onDoubleBreakAbort() and  changing the
            // currentPosition in method sameBlockOptimize
            if (sendFailBreakCurrentPos(direction)) {
                isDestroying = false;
                if (MineExtra.INSTANCE.doubleBreakVanillaConsiderCooldown.get()) {
                    this.destroyDelay = MineExtra.INSTANCE.getOptimMiningPacketCooldown(1);
                    if (this.destroyDelay > 0) {
                        cir.setReturnValue(false);
                        return;
                    }
                }
                if (!MineExtra.INSTANCE.doubleBreakMultiBreakTick.get()) {
                    cir.setReturnValue(false);
                    return;
                }
            }
        }
    }

    @Shadow
    protected abstract int getDestroyStage();

    @Shadow
    public abstract boolean continueDestroyBlock(BlockPos pos, Direction direction);

    @Shadow
    protected abstract boolean sameDestroyTarget(BlockPos pos);

    @Shadow
    protected abstract void ensureHasSentCarriedItem();

    @Shadow
    protected abstract InteractionResult performUseItemOn(
            LocalPlayer player, InteractionHand hand, BlockHitResult hitResult);

    @Inject(
            method = "startDestroyBlock",
            at =
                    @At(
                            value = "FIELD",
                            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;destroyDelay:I",
                            shift = At.Shift.AFTER))
    public void creativeCooldownOverride(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        applyCreativeBreakCooldown();
    }

    @WrapOperation(
            // 26.2: 中间名已不存在，对应 lambda$startDestroyBlock$1(BlockState, BlockPos, Direction, int)
            method = "lambda$startDestroyBlock$1",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/world/level/block/state/BlockState;getDestroyProgress(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
    public float fastBreakGhostHand(
            BlockState instance, Player player, BlockGetter blockView, BlockPos blockPos, Operation<Float> original) {
        if (calculateInstantBlockBreakingDeltaWithGhostHand(instance, blockPos)) {
            if (!ServerFeature.INSTANCE.attributeSwap.get()) {
                AttributeUtils.updateAttribute(player);
            }
            return WorldUtils.calcBlockBreakingDelta(instance, blockView, blockPos, player, player.getMainHandItem());
        }
        return original.call(instance, player, blockView, blockPos);
    }

    @Inject(
            method = "continueDestroyBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startPrediction(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/multiplayer/prediction/PredictiveAction;)V",
                            ordinal = 0,
                            shift = At.Shift.AFTER))
    public void instaBreakPacketWhenUpdate(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        applyCreativeBreakCooldown();
    }

    //    @Inject(method = "getReachDistance",at = @At(value = "HEAD"),cancellable = true)
    //    public void widerReachDistance(CallbackInfoReturnable<Float> cir){
    //
    //    }
    @Inject(method = "hasMissTime", at = @At(value = "HEAD"), cancellable = true)
    public void cancelAttackSpeedLimit(CallbackInfoReturnable<Boolean> cir) {
        if (CombatTasks.getCombatExtra().noCooldown.get()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "tick", at = @At("RETURN"))
    public void onTickPost(CallbackInfo ci) {
        if (!isFailBreakEmpty() && shouldClearFailBreakBecauseInvalidState()) {
            clearFailBreak();
        }
    }

    @ModifyExpressionValue(
            method = "handleContainerInput",
            at =
                    @At(
                            value = "FIELD",
                            target =
                                    "Lnet/minecraft/world/entity/player/Player;containerMenu:Lnet/minecraft/world/inventory/AbstractContainerMenu;"))
    public AbstractContainerMenu onClickSlot(AbstractContainerMenu original, @Local(argsOnly = true) Player player) {
        return player instanceof LocalPlayer clientPlayer
                ? InventoryManager.INSTANCE.getCurrentServerScreenHandler(clientPlayer)
                : original;
    }

    @Override
    @Unique
    public void syncDestroyingItem() {
        if (this.isDestroying && this.minecraft.player != null) {
            this.destroyingItem = this.minecraft.player.getMainHandItem();
        }
    }

    @Inject(method = "sameDestroyTarget", at = @At("HEAD"), cancellable = true)
    public void onCurrentlyBreaking(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        // completely ignore the damage change
        cir.setReturnValue(Objects.equals(pos, destroyBlockPos)
                && ItemStackUtils.matchItemMiningAbility(this.minecraft.player.getMainHandItem(), this.destroyingItem));
    }

    @Inject(
            method = "useItem",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V",
                            shift = At.Shift.AFTER),
            order = -114514)
    private void onInteractPreSend(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        LegacySnapRotManager.INSTANCE.betweenViaPacket = true;
    }

    @Inject(
            method = "useItem",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lorg/apache/commons/lang3/mutable/MutableObject;<init>()V",
                            remap = false),
            order = 114514)
    private void onInteractPostSend(
            Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        LegacySnapRotManager.INSTANCE.betweenViaPacket = false;
    }
}
