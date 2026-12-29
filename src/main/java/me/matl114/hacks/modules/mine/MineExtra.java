package me.matl114.hacks.modules.mine;

import com.google.common.util.concurrent.Runnables;
import com.mojang.datafixers.util.Pair;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import me.matl114.accessors.access.PendingUpdateManagerAccess;
import me.matl114.accessors.access.PlayerMoveC2SPacketAccess;
import me.matl114.accessors.events.ClientPlayerEntityAccess;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.*;
import me.matl114.events.Event;
import me.matl114.events.channels.EventChannelDispatcher;
import me.matl114.events.impl.BlockBreak;
import me.matl114.events.impl.BlockUpdate;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.WorldTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.modules.render.Xray;
import me.matl114.hacks.modules.task.ServerFeature;
import me.matl114.hacks.utils.AttributeUtils;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.NetworkUtils;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.inventory.ItemStackSample;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
//#if MC >= 260300
//$$ import net.minecraft.network.protocol.game.ServerboundPunchPacket;
//#else
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
//#endif
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.*;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.MustBeInvokedByOverriders;

public class MineExtra extends BaseModule {
    public static MineExtra INSTANCE;
    public static final EventChannelDispatcher<BlockBreak> doubleMineBreakTick =
            new EventChannelDispatcher<>(BlockBreak::stage);

    private record PendingFailBreak(int seqNum, BlockPos pos, int startBreakTick) {}

    private record PredictedDoubleBreak(BlockState state, int startTick, ClientLevel world) {}

    private record GrimGhostHandCallback(
            BlockState state, ItemStack callbackTool, int startSelectedHand, Runnable callback) {}

    private PendingFailBreak pendingFailBreak;
    private final Map<BlockPos, PredictedDoubleBreak> cacheMap = new HashMap<>();
    private GrimGhostHandCallback pendingGrimGhostHand;

    public MineExtra() {
        super("MineExtra");
        INSTANCE = this;
    }

    public final ModulePath fastbreak = makePath(Configs.MINE_CONFIG, "fast-break");

    public final ModulePath mineTweaks = fastbreak.add("mine-tweaks");

    public final EnumRef<Mode> calculationMode = builder(mineTweaks.add("calculation-mode"), Mode.class)
            .defaultValue(Mode.NO_BYPASS)
            .build();

    public final FlagRef optimizeOneBlock =
            flagBuilder(mineTweaks.add("same-block-optimize")).build();

    public final FlagRef bypassSameBlock = flagBuilder(mineTweaks.add("bypass-same-block-mine-new-grim-strict"), true)
            .show(() -> getController().isGrimNewStrict())
            .build();

    public final FlagRef bypassSpeedMine = flagBuilder(mineTweaks.add("bypass-speed-mine-new-grim-strict"))
            .show(() -> getController().isGrimNewStrict())
            .build();

    public final FlagRef bypassCooldown = flagBuilder(mineTweaks.add("bypass-cooldown-new-grim-strict"))
            .show(() -> getController().isGrimNewStrict())
            .build();

    public final FlagRef grimAttributeSwapSimulation =
            flagBuilder(mineTweaks.add("grim-attribute-swap-simulation")).build();

    public final ModulePath ghostHand = fastbreak.add("ghost-hand-mine");

    public final FlagRef ghostHandMine = flagBuilder(ghostHand.addEnable()).build();

    public final FlagRef ghostHandSwapWhenStart =
            flagBuilder(ghostHand.add("swap-when-start")).build();

    public final EnumRef<GhostHandMode> ghostHandPreferredMode = builder(
                    ghostHand.add("preferred-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final FlagRef preferredTools =
            flagBuilder(ghostHand.add("preferred-tools")).build();

    public final NBTRef<EntrySet<Block>> silkTouchBlock = builder(
                    ghostHand.add("silk-touch-blocks"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.BLOCK, List.of(Blocks.ENDER_CHEST)))
            .show(preferredTools::get)
            .build();

    public final NBTRef<EntrySet<Block>> fortuneBlock = builder(
                    ghostHand.add("fortune-blocks"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(
                    BuiltInRegistries.BLOCK,
                    Xray.ORES.stream().filter(b -> b != Blocks.ANCIENT_DEBRIS).toList()))
            .show(preferredTools::get)
            .build();

    public final ModulePath quickMineModule = fastbreak.add("quick-mine");

    public final FlagRef quickMine = flagBuilder(quickMineModule.addEnable()).build();

    public final KeyBindRef quickMineKeyBind = toggleHotkey(
                    quickMineModule.addHotkey(), new MultiKeyBind(), quickMineModule.addEnable())
            .build();

    public final DoubleRef breakThreshold = builder(quickMineModule.add("break-threshold"), Double.class)
            .defaultValue(0.99)
            .validator(Configs.doubleRange(0.0, 1.1))
            .build();

    public final IntRef breakSpeedExtraTicks = builder(quickMineModule.add("break-speed-extra-ticks"), IntRef.TYPE)
            .defaultValue(0)
            .validator(Configs.intRange(0, 5))
            .build();

    public final FlagRef sendBreakSameTick =
            flagBuilder(quickMineModule.add("send-break-same-tick")).build();

    public final ModulePath cooldownGroup = fastbreak.add("cooldown-manage");
    public final FlagRef cooldownOverride =
            flagBuilder(cooldownGroup.add("cooldown-override")).build();

    public final IntRef breakCooldown = builder(cooldownGroup.add("break-cooldown"), Integer.class)
            .defaultValue(5)
            .validator(Configs.INT_NONNEGATIVE)
            .build();

    public final IntRef optimCooldown = builder(cooldownGroup.add("optim-cooldown"), Integer.class)
            .defaultValue(0)
            .validator(Configs.intRange(0, 5))
            .build();

    public final IntRef forceCooldown = builder(cooldownGroup.add("force-cooldown-from-last-stop"), Integer.class)
            .defaultValue(0)
            .validator(Configs.intRange(0, 5))
            .build();

    public final IntRef grimAcCooldownThreshold = builder(
                    cooldownGroup.add("grim-cooldown-punishment-threshold"), Integer.class)
            .defaultValue(150)
            .validator(Configs.intRange(0, 1000))
            .show(this::canUseGrimCooldownReset)
            .build();
    public final NBTRef<OptionalPrimitive<Integer>> cooldownFix = builder(
                    cooldownGroup.add("cooldown-punishment-fix"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(true, NBTTypes.INT_TYPE, 5))
            .show(this::canUseGrimCooldownReset)
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> startCooldownFix = builder(
                    cooldownGroup.add("cooldown-punishment-fix-start-mine"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 8))
            .show(this::canUseGrimCooldownReset)
            .build();

    public final ModulePath doubleBreakMine = fastbreak.add("double-break-mine");

    public final FlagRef doubleBreak = flagBuilder(doubleBreakMine.addEnable()).build();

    public final FlagRef doubleBreakVanilla = builder(doubleBreakMine.add("enable-vanilla-behavior"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef doubleBreakVanillaConsiderCooldown = flagBuilder(
                    doubleBreakMine.add("vanilla-behavior-consider-cooldown"))
            .build();

    public final FlagRef doubleBreakMultiBreakTick =
            flagBuilder(doubleBreakMine.add("enable-one-tick-multi-break")).build();

    public final FlagRef ghostHandFailBreak =
            flagBuilder(doubleBreakMine.add("ghost-hand")).build();

    public final EnumRef<GhostHandMode> ghostHandFailBreakMode = builder(
                    doubleBreakMine.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final EnumRef<MultiTaskMode> ghostHandFailBreakEatingAbort = builder(
                    doubleBreakMine.add("eating-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> doubleBreakPredictDestroy = builder(
                    doubleBreakMine.add("predict-destroy"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 5))
            .build();

    public final ModulePath vanillaBreak = fastbreak.add("vanilla-break");

    public final FlagRef fasterVanillaBreak = builder(vanillaBreak.add("faster-vanilla-break"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef vanillaFastBreakFix = builder(vanillaBreak.add("vanilla-fast-break-fix"), Boolean.class)
            .defaultValue(false)
            .build();

    /** 原版挖掘是否挥手；为 false 时原版挖掘不挥手（原 no-swing-for-vanilla-break）。 */
    public final NBTRef<AnimationOption> swingForVanillaBreak = builder(
                    vanillaBreak.add("swing-for-vanilla-break"), AnimationOption.class)
            .defaultValue(AnimationOption.mine(true))
            .build();

    /** 原版挖掘是否不挥手，即 {@link #swingForVanillaBreak} 关闭。 */
    public boolean isVanillaBreakNoSwing() {
        return !swingForVanillaBreak.get().swing();
    }

    public final ModulePath rotations = fastbreak.add("rotation-fix");

    public final FlagRef rotationFix = flagBuilder(rotations.addEnable()).build();

    public final EnumRef<LegalMiningMode> rotationMode = builder(rotations.add("rotation-mode"), LegalMiningMode.class)
            .defaultValue(LegalMiningMode.NONE)
            .build();

    public final ModulePath badPackets = fastbreak.add("packet-fix");

    public final FlagRef silent = flagBuilder(badPackets.add("silent-break")).build();

    public final FlagRef multiBreakFix =
            flagBuilder(badPackets.add("fix-multi-break")).build();

    public final FlagRef swingFix =
            flagBuilder(badPackets.add("fix-swing-packet")).build();

    public final ModulePath render = fastbreak.add("render");

    public final FlagRef mineRender =
            flagBuilder(render.add("render-current-break-pos")).build();

    public final NBTRef<WrapColor> frameColor = builder(render.add("render-frame-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.BLUE)))
            .build();

    public final NBTRef<WrapColor> progressColor = builder(render.add("render-progress-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.YELLOW)))
            .build();

    public final NBTRef<WrapColor> doubleBreakColor = builder(render.add("double-break-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.MAGENTA)))
            .build();

    public final FlagRef renderOnlyWhenMine =
            flagBuilder(render.add("render-only-when-mine")).build();

    /** doubleBreak 是否可用，由当前模式的控制器判定。 */
    public boolean canUseDoubleBreak() {
        return getController().canUseDoubleBreak();
    }

    /** Grim 冷却重置相关设置是否可用，由当前模式的控制器判定。 */
    public boolean canUseGrimCooldownReset() {
        return getController().canUseGrimCooldownReset();
    }

    private IndexEntry<ItemStack> getBestMiningToFor(
            BlockState currentState, GhostHandMode mode, boolean attributeSwap) {
        IndexEntry<ItemStack> defaultEntry = InventoryUtils.getSelectedItem();
        BlockState calculatingState =
                (currentState.isAir() || currentState.liquid()) ? Blocks.OBSIDIAN.defaultBlockState() : currentState;
        float hardness = currentState.getBlock().defaultDestroyTime();
        // hand item is scored first
        double defaultScore =
                scoreGhostHandTool(currentState, calculatingState, hardness, defaultEntry.val(), attributeSwap);
        // hand item already at the progress cap and no enchant preference can beat it: keep hand item
        if (defaultScore >= MAX_GHOST_HAND_PROGRESS && !hasPreferredToolTarget(currentState)) {
            return defaultEntry;
        }
        // only select score > handItem, in the case that player holding a low dur tool
        IndexEntry<ItemStack> result = InventoryUtils.findBestPlayerItem(
                item -> {
                    if (!hasEnoughDurability(item)) return null;
                    double score = scoreGhostHandTool(currentState, calculatingState, hardness, item, attributeSwap);
                    return score > defaultScore ? score : null;
                },
                mode.getSearchSize(false),
                false,
                true);
        return result != null ? result : defaultEntry;
    }

    public static double scoreTool(BlockState state, ItemStack item, boolean attributeSwap) {
        return scoreTool(Minecraft.getInstance().player, state, item, attributeSwap);
    }

    /**
     * 工具对该方块的挖掘速度评分，结果限制在 [0, {@link #MAX_TOOL_SCORE}]，调用方可放心再乘倍率。
     */
    public static double scoreTool(Player player, BlockState state, ItemStack item, boolean attributeSwap) {
        if (state.getBlock().defaultDestroyTime() <= 0) {
            return MAX_TOOL_SCORE;
        }
        double speed = WorldUtils.getPlayerBlockBreakingSpeedWithCanMineMultiply(player, state, item, attributeSwap);
        if (Double.isNaN(speed) || speed <= 0) {
            return 0;
        }
        return Math.min(speed, MAX_TOOL_SCORE);
    }

    public static final double MAX_TOOL_SCORE = 1_000_000D;

    /**
     * 鬼手选工具时单刻挖掘进度的上限：进度超过 1 即可秒挖，再大没有区别。
     * 取 1.1 而不是 1，给客户端/服务端速度差异留容错，与原先的秒挖判定一致。
     */
    private static final double MAX_GHOST_HAND_PROGRESS = 1.1D;

    /**
     * 鬼手选工具评分：单刻挖掘进度（速度 / 硬度）先限制在 [0, {@link #MAX_GHOST_HAND_PROGRESS}]，
     * 再叠加精准采集/时运偏好倍率，使秒挖的附魔镐仍能胜过秒挖的普通工具。
     */
    private double scoreGhostHandTool(
            BlockState currentState,
            BlockState calculatingState,
            float hardness,
            ItemStack item,
            boolean attributeSwap) {
        double progress;
        if (hardness < 0) {
            progress = 0;
        } else if (hardness == 0) {
            progress = MAX_GHOST_HAND_PROGRESS;
        } else {
            progress = scoreTool(calculatingState, item, attributeSwap) / hardness;
        }
        progress = Math.clamp(progress, 0, MAX_GHOST_HAND_PROGRESS);
        return applyPreferredToolBonus(currentState, item, progress);
    }

    /** 偏好工具已开启，且该方块在精准采集或时运列表内。 */
    private boolean hasPreferredToolTarget(BlockState state) {
        if (!preferredTools.get()) {
            return false;
        }
        Block block = state.getBlock();
        return silkTouchBlock.get().test(block) || fortuneBlock.get().test(block);
    }

    /** 偏好工具的评分倍率：按比例放大，挖不动该方块的附魔工具仍然低分。 */
    private static final double PREFERRED_TOOL_MULTIPLIER = 2.0D;

    /**
     * 鬼手选工具专用：开启偏好工具时，方块在精准采集/时运列表内且镐子带对应附魔，评分乘以倍率。
     * 不放进 {@link #scoreTool}，以免影响其他模块的速度评分。
     */
    private double applyPreferredToolBonus(BlockState state, ItemStack item, double score) {
        if (!hasPreferredToolTarget(state) || item.isEmpty() || !item.is(ItemTags.PICKAXES)) {
            return score;
        }
        Block block = state.getBlock();
        boolean preferred = (silkTouchBlock.get().test(block)
                        && ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(item), Enchantments.SILK_TOUCH) > 0)
                || (fortuneBlock.get().test(block)
                        && ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(item), Enchantments.FORTUNE) > 0);
        return preferred ? score * PREFERRED_TOOL_MULTIPLIER : score;
    }

    public static boolean hasEnoughDurability(ItemStack item) {
        return item.isEmpty()
                || item.getMaxDamage() < 10
                || item.has(DataComponents.UNBREAKABLE)
                || item.getDamageValue() < item.getMaxDamage() - 10;
    }

    /**
     * 按 fast-break 设置得到的默认鬼手模式：开启鬼手挖掘时为优先模式，否则为空（只用手持物）。
     */
    public Optional<GhostHandMode> getDefaultGhostHand() {
        return ghostHandMine.get() ? Optional.of(ghostHandPreferredMode.get()) : Optional.empty();
    }

    public IndexEntry<ItemStack> getGhostHandMiningTool(BlockState currentState, boolean attributeSwap) {
        return getGhostHandMiningTool(currentState, attributeSwap, getDefaultGhostHand());
    }

    /**
     * 选择挖掘工具：{@code useGhostHand} 为空时只用手持物，否则在背包里找最快的工具。
     */
    public IndexEntry<ItemStack> getGhostHandMiningTool(
            BlockState currentState, boolean attributeSwap, Optional<GhostHandMode> useGhostHand) {
        if (useGhostHand.isEmpty()) {
            return InventoryUtils.getSelectedItem();
        }
        return getBestMiningToFor(currentState, GhostHandMode.INV_SWAP, attributeSwap);
    }

    /**
     * 每种计算模式一个控制器。挖掘包事件会分发给所有控制器：各控制器始终记录自己的状态（切换模式后状态仍然连续），
     * 但只有当前模式的控制器（{@link Controller#isMode()}）才会更新下方的全局挖掘状态、发包或取消事件。
     *
     * <p>控制器以字符串 {@link Controller#getMode()} 为键，不与 {@link Mode} 枚举绑定：其他模组可以通过 mixin 调用
     * {@link #registerController} 注册新的控制器，并修改 {@link #getMode()} 的返回值来选用它，无需 mixin 枚举。
     */
    private final Map<String, Controller> mineControllers = createControllers();

    private Map<String, Controller> createControllers() {
        Map<String, Controller> controllers = new LinkedHashMap<>();
        for (Controller controller : List.of(
                new NoBypassImpl(this),
                new BypassGrimLegitImpl(this),
                new GrimBadPacketsImpl(this),
                new GrimNewStrictImpl(this))) {
            controllers.put(controller.getMode(), controller);
        }
        return controllers;
    }

    /** 注册（或按相同的模式字符串替换）一个控制器。 */
    public void registerController(Controller controller) {
        mineControllers.put(controller.getMode(), controller);
    }

    public Map<String, Controller> getControllers() {
        return Collections.unmodifiableMap(mineControllers);
    }

    /** 当前模式字符串，用于选取 {@link #getController()}。 */
    public String getMode() {
        return calculationMode.get().name();
    }

    /** 当前模式的控制器；模式字符串未注册时退回 {@link Mode#NO_BYPASS} 的控制器。 */
    public Controller getController() {
        Controller controller = mineControllers.get(getMode());
        return controller != null ? controller : mineControllers.get(Mode.NO_BYPASS.name());
    }

    private GrimNewStrictImpl grimNewStrict() {
        return (GrimNewStrictImpl) mineControllers.get(Mode.GRIM_NEW_STRICT.name());
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getBlockUpdateListener(), event -> {
            grimNewStrict().onBlockUpdate(event);
        });
        registerListener(Listener.getPreTick(), this::onTickDoubleBreak, Integer.MIN_VALUE + 10);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(Listener.getGameJoinPoint(), this::resetStatistics);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerActionPacket.class), this::onMine, Integer.MAX_VALUE);
        registerListener(
                SequencedActionManager.getSequencedActionResponse().getChannel(BlockBreak.class), this::onFailBreakAck);
        registerListener(Listener.getBlockUpdateListener(), this::onFailBreakBlockUpdate);
        //#if MC >= 260300
        //$$ registerListener(
        //$$         Listener.getPacketPostScheduleSendPoint().getChannel(ServerboundPunchPacket.class),
        //$$         this::onLastSwing,
        //$$         true);
        //#else
        registerListener(
                Listener.getPacketPostScheduleSendPoint().getChannel(ServerboundSwingPacket.class),
                this::onLastSwing,
                true);
        //#endif
        registerListener(Listener.getPreGameTick(), this::onTickGrimGhostHand);
        registerListener(Listener.getPreGameTick(), this::onControllersPreGameTick);
        registerListener(Listener.getPacketPoint().getChannel(ServerboundMovePlayerPacket.class), this::onPlayerMove);
        registerListener(Listener.getPreGameTick(), this::onTickGhostHandFailBreak);
        registerListener(Listener.getPreTick(), this::onPreUpdateMineRender, Integer.MIN_VALUE + 100);
        registerListener(Listener.getPostTick(), this::onPostUpdateMineRender);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerActionPacket.class),
                this::onMinePacketRestoreOrRetrySamePosition);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundBlockUpdatePacket.class), this::onUpdateBlockPacket);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundSectionBlocksUpdatePacket.class),
                this::onUpdateBlockPacket2);
        registerListener(
                SequencedActionManager.getSequencedActionResponse().getChannel(BlockBreak.class),
                this::onBlockBreakAck);
    }

    private void onFailBreakBlockUpdate(Event<BlockUpdate> event) {
        BlockUpdate update = event.context();
        cacheMap.remove(update.pos());
        if (mc.gameMode == null) {
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (update.newState().isAir() && Objects.equals(access.getCurrentFailBreakPos(), update.pos())) {
            access.clearActiveFailBreak();
        }
    }

    private void onFailBreakAck(Event<IndexEntry<BlockBreak>> event) {
        if (checkNull()) return;
        if (pendingFailBreak == null) return;
        IndexEntry<BlockBreak> ackEntry = event.context();
        BlockBreak ack = ackEntry.val();
        PendingFailBreak pending = pendingFailBreak;
        // has more ack
        if (ackEntry.index() > pending.seqNum()) {
            pendingFailBreak = null;
            return;
        }
        if (ack.stage() != BlockBreak.Stage.POST || ackEntry.index() != pending.seqNum()) {
            return;
        }
        pendingFailBreak = null;
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (!access.isFailBreakEmpty()) {
            return;
        }
        if (mc.level.getBlockState(pending.pos()).isAir()) {
            return;
        }
        access.commitFailBreak(pending.pos(), pending.startBreakTick());
    }

    int lastSwingPacket = 0;

    public void onLastSwing() {
        lastSwingPacket = Tasks.getTick();
        updateControllers();
    }

    /** Grim 在挥手包和移动包时采样挖掘速度，两处都要通知所有控制器。 */
    private void updateControllers() {
        if (checkNull()) return;
        for (Controller controller : mineControllers.values()) {
            controller.onUpdate();
        }
    }

    public Pair<Runnable, BlockPos> instaBreakGhostHand;

    // ---- 与模式无关的全局挖掘状态，只由当前模式的控制器更新 ----
    /** 当前主挖掘进度的起算 tick（START 当前挖掘方块时重置），0 表示还没有开始过挖掘。 */
    public int lastStartMineTick = 0;
    /** 最近一次 STOP 的 tick，0 表示还没有挖完过方块。 */
    public int lastFinishBreakingTick;

    int lastFinishBreakingCooldownTill;
    int lastOptimFinishBreakCooldownTill;
    int thisTickStartBreakPackets = 0;
    boolean recursivelySendingPackets = false;

    public double getServerViewSpeed(BlockState state, ItemStack stack) {
        if (state.getBlock().defaultDestroyTime() == 0) {
            return Double.POSITIVE_INFINITY;
        }
        if (state.getBlock().defaultDestroyTime() < 0) {
            return 0;
        }
        float speed1 = WorldUtils.getPlayerBlockBreakingSpeedWithCanMineMultiply(
                PlayerStateManager.INSTANCE.lastServerAttributeContainer,
                state,
                stack,
                PlayerStateManager.INSTANCE.lastOnGround,
                mc.player.isEyeInFluid(FluidTags.WATER),
                WorldUtils.getHasteLevel(mc.player),
                WorldUtils.getMiningFatigueLevel(mc.player),
                !grimAttributeSwapSimulation.get());
        return WorldUtils.calcBlockBreakingDelta(state, speed1);
    }
    /** 本 tick（自上一个移动包起）是否已经发出过 START/STOP 挖掘包。 */
    boolean thisTickHasBroken;

    public void finishMineGhostHand(Runnable runnable) {
        if (ServerFeature.INSTANCE.attributeSwap.get()) {
            InvExtra.INSTANCE.pushNextTickPostTickGhostHandCallback(runnable);
        } else {
            runnable.run();
        }
    }

    public double getStartMiningServerViewMaxSpeed() {
        return getController().getLastStartMiningServerViewMaxSpeed();
    }

    public boolean canSatisfyServerViewMaxSpeed(BlockState state, ItemStack stack) {
        if (!grimAttributeSwapSimulation.get()) {
            return true;
        }
        double level0 = getStartMiningServerViewMaxSpeed();
        int ticks = getMiningTime();
        if (level0 >= 1 || ticks * level0 >= 1) {
            return true;
        }
        double level1 = getServerViewSpeed(state, stack);
        double level2 = Math.max(level1, level0);
        if (level2 >= 1 || ticks * level2 >= 1) {
            return true;
        } else {
            return false;
        }
    }

    public boolean shouldExecuteGrimGhostHand(int select, BlockState state, int extraTicks) {
        if (select == InventoryUtils.getSelectedSlot()) {
            return false;
        }
        if (!grimAttributeSwapSimulation.get()) {
            return false;
        }
        double level0 = getStartMiningServerViewMaxSpeed();
        int ticks = getMiningTime();
        ItemStack stack = mc.player.getInventory().getItem(select);
        double level = getServerViewSpeed(state, stack);
        level0 = Math.max(level, level0);
        // keep current speed can satisfy at extraTicks, no need to swith
        if (level0 >= 1 || ticks * level0 >= 1 || (ticks + extraTicks) * level0 >= 1) {
            return false;
        }

        double level2 = WorldUtils.calcBlockBreakingDelta(state, mc.player, stack, false);
        // can improve if fully synced ,and will satisfy at extraTicks
        if (level2 > level0 && (ticks + extraTicks) * level2 >= 1) {
            return true;
        }
        return false;
    }

    public Runnable executeGrimGhostHand(int select, GhostHandMode mode, BlockState state, boolean isStart) {
        // fast forward
        if (select == InventoryUtils.getSelectedSlot()) {
            return Runnables.doNothing();
        }
        if (grimAttributeSwapSimulation.get()) {
            ItemStack stack = mc.player.getInventory().getItem(select);
            double level = getServerViewSpeed(state, stack);
            double level2 = WorldUtils.calcBlockBreakingDelta(state, mc.player, stack, false);
            if (!isStart) {
                double level3 = getStartMiningServerViewMaxSpeed();
                level = Math.max(level3, level);
            }
            if (level < level2 && level < 1) {
                // abort current waiting
                return launchGrimGhostHand(select, mode, state);
            } else {
                return InvExtra.INSTANCE.swapItemToHand(select, false, mode);
            }
        } else {
            return InvExtra.INSTANCE.swapItemToHand(select, false, mode);
        }
    }

    public Runnable launchGrimGhostHand(int select, GhostHandMode mode, BlockState state) {
        ItemStack stack = mc.player.getInventory().getItem(select);
        Runnable lastCallback;
        if (pendingGrimGhostHand != null) {
            // no need to change anything, reuse current GhostHand Instance
            lastCallback = pendingGrimGhostHand.callback;
        } else {
            lastCallback = null;
        }
        // swap here
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(select, false, mode);
        GrimGhostHandCallback callbackInstance =
                new GrimGhostHandCallback(state, stack, InventoryUtils.getSelectedSlot(), () -> {
                    if (callback != null) {
                        callback.run();
                    }
                    if (lastCallback != null) {
                        lastCallback.run();
                    }
                });
        return () -> {
            pendingGrimGhostHand = callbackInstance;
        };
    }

    private void onTickGrimGhostHand() {
        if (pendingGrimGhostHand != null) {
            if (!grimAttributeSwapSimulation.get()) {
                runGrimGhostHandCallback(pendingGrimGhostHand.callback, true);
                pendingGrimGhostHand = null;
                return;
            }
            if (InventoryUtils.getSelectedSlot() != pendingGrimGhostHand.startSelectedHand()) {
                pendingGrimGhostHand.callback.run();
                pendingGrimGhostHand = null;
                return;
            }
            // player inv click?
            if (!ItemStackUtils.matchItemMiningAbility(
                    pendingGrimGhostHand.callbackTool, mc.player.getItemInHand(InteractionHand.MAIN_HAND))) {
                pendingGrimGhostHand = null;
                return;
            }
            BlockState state = pendingGrimGhostHand.state;
            BlockState miningState = mc.level.getBlockState(
                    PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos());
            if (miningState.getBlock() != state.getBlock()) {
                runGrimGhostHandCallback(pendingGrimGhostHand.callback, false);
                pendingGrimGhostHand = null;
                return;
            }

            double level = getServerViewSpeed(pendingGrimGhostHand.state, pendingGrimGhostHand.callbackTool);
            double level2 = WorldUtils.calcBlockBreakingDelta(
                    pendingGrimGhostHand.state, mc.player, pendingGrimGhostHand.callbackTool, false);
            double level3 = getStartMiningServerViewMaxSpeed();
            // meaningless when maxSpeed >= 1.0
            if (level3 >= 1.0) {
                runGrimGhostHandCallback(pendingGrimGhostHand.callback, true);
                pendingGrimGhostHand = null;
                return;
            }
            // final sync
            if (level >= level2) {
                GrimGhostHandCallback currentInstance = pendingGrimGhostHand;
                InvExtra.INSTANCE.pushNextTickGhostHandCallback(() -> {
                    if (pendingGrimGhostHand == currentInstance) {
                        pendingGrimGhostHand = null;
                        runGrimGhostHandCallback(currentInstance.callback, true);
                    }
                });
                // force update and send pos
                ClientPlayerEntityAccess.of(mc.player).setForceSendPacketUpdate(true);
            }
        }
    }

    private void onMine(Event<ServerboundPlayerActionPacket> packetEvent) {
        if (packetEvent.isCancelled()) {
            return;
        }
        ServerboundPlayerActionPacket.Action action = packetEvent.context().getAction();
        switch (action) {
            case START_DESTROY_BLOCK, STOP_DESTROY_BLOCK -> {
                if (rotationFix.get()) {
                    handleMineMode(packetEvent.context.getPos(), rotationMode.get());
                }
            }
        }
        for (Controller controller : mineControllers.values()) {
            switch (action) {
                case START_DESTROY_BLOCK -> controller.onStartMinePost(packetEvent);
                case STOP_DESTROY_BLOCK -> controller.onStopMinePost(packetEvent);
                case ABORT_DESTROY_BLOCK -> controller.onAbortMinePost(packetEvent);
                default -> {
                    return;
                }
            }
        }
        switch (action) {
            case START_DESTROY_BLOCK -> {
                consumeStartBreakGhostHand(packetEvent.context());
            }
        }
        // set after all controllers, so they still see whether an earlier packet was sent this tick
        if (action != ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK) {
            thisTickHasBroken = true;
        }
        if (action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            applySilentBreak(packetEvent.context());
        }
    }

    private void onControllersPreGameTick() {
        thisTickStartBreakPackets = 0;
        for (Controller controller : mineControllers.values()) {
            controller.onPreGameTick();
        }
    }

    public boolean isCurrentMiningPos(BlockPos pos) {
        return mc.gameMode != null
                && Objects.equals(
                        PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos(), pos);
    }

    /** Restores the hand tool and re-syncs destroyingItem so sameDestroyTarget does not loop ABORT/START. */
    private void runGrimGhostHandCallback(Runnable callback, boolean syncTargetItem) {
        if (callback != null) {
            callback.run();
        }
        if (syncTargetItem && mc.gameMode != null && mc.player != null) {
            PlayerInteractionAccess.of(mc.gameMode).syncDestroyingItem();
        }
    }

    /** 与模式无关的 START 处理，只由当前模式的控制器调用一次。 */
    private void consumeStartBreakGhostHand(ServerboundPlayerActionPacket packet) {
        if (instaBreakGhostHand != null
                && ghostHandMine.get()
                && mc.player != null
                && mc.gameMode != null
                && Objects.equals(packet.getPos(), instaBreakGhostHand.getSecond())) {
            if (instaBreakGhostHand.getFirst() != null) {
                Runnable first = instaBreakGhostHand.getFirst();
                BlockPos targetPos = packet.getPos();
                // no need to delay because instant mine do not delay
                PacketManager.schedulePostScheduleCallback(packet, () -> {
                    first.run();
                    if (mc.gameMode != null && mc.player != null && isCurrentMiningPos(targetPos)) {
                        PlayerInteractionAccess.of(mc.gameMode).syncDestroyingItem();
                    }
                });
            }
            instaBreakGhostHand = null;
        }
    }

    private void onActiveStartMine(Event<ServerboundPlayerActionPacket> packetEvent) {
        ServerboundPlayerActionPacket packet = packetEvent.context();
        // ghost hand callback of instant break
        if (isCurrentMiningPos(packet.getPos())) {
            if (mc.player != null && mc.level != null) {
                BlockState state = getObservedState(packet);
                if (WorldUtils.calcBlockBreakingDelta(state, mc.level, packet.getPos()) > 1.0F) {
                    return;
                }
            }
            lastStartMineTick = Tasks.getTick();
        }
    }

    private static BlockState getObservedState(ServerboundPlayerActionPacket packet) {
        return getObservedState(packet.getPos(), packet.getSequence());
    }

    /** START 包是否会瞬间破坏方块：这种情况不会再有 STOP 包。使用发包预测之前的方块状态。 */
    public static boolean isInstantBreak(ServerboundPlayerActionPacket packet) {
        BlockState state = getObservedState(packet);
        return !state.isAir() && WorldUtils.calcBlockBreakingDelta(state, mc.level, packet.getPos()) >= 1.0F;
    }

    private static BlockState getObservedState(BlockPos pos, int sequence) {
        return PendingUpdateManagerAccess.of(mc.level.getBlockStatePredictionHandler())
                .getPendingBlockState(sequence, pos)
                .orElseGet(() -> mc.level.getBlockState(pos));
    }

    /** silent break：在所有控制器处理完 START 之后调度，保证 ABORT 排在其他补发回调之后。 */
    private void applySilentBreak(ServerboundPlayerActionPacket packet) {
        if (silent.get() && isCurrentMiningPos(packet.getPos())) {
            BlockPos pos = packet.getPos();
            PacketManager.schedulePostScheduleCallback(packet, () -> {
                var acc = PlayerInteractionAccess.of(mc.gameMode);
                if (Objects.equals(pos, acc.getCurrentMiningPos())) {
                    acc.sendAbortBreakPacket();
                }
            });
        }
    }

    /** 与模式无关的 STOP 处理，只由当前模式的控制器调用一次。 */
    private void onActiveStopMine(Event<ServerboundPlayerActionPacket> packetEvent, Controller controller) {
        ServerboundPlayerActionPacket packet = packetEvent.context();
        // FastBreak cooldown tryBypass
        int tick = Tasks.getTick();
        lastFinishBreakingTick = tick;
        lastFinishBreakingCooldownTill = controller.getLastStartCooldownTick()
                + controller.cooldownManage(
                        (cooldownOverride.get() && breakCooldown.get() >= 0) ? breakCooldown.get() : 5);
        lastFinishBreakingCooldownTill =
                Math.max(lastFinishBreakingTick + forceCooldown.get(), lastFinishBreakingCooldownTill);
        lastOptimFinishBreakCooldownTill =
                controller.getLastStartCooldownTick() + controller.cooldownManage(optimCooldown.get());
        lastOptimFinishBreakCooldownTill =
                Math.max(lastFinishBreakingTick + forceCooldown.get(), lastOptimFinishBreakCooldownTill);
        if (mc.gameMode == null) {
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        boolean isCurrentMining = Objects.equals(access.getCurrentMiningPos(), packet.getPos());
        if (mc.level != null && access.isFailBreakEmpty() && pendingFailBreak == null && isCurrentMining) {
            pendingFailBreak =
                    new PendingFailBreak(packet.getSequence(), packet.getPos().immutable(), lastStartMineTick);
        }
        // swing packet fix
        if (swingFix.get() && tick != lastSwingPacket && isCurrentMining && mc.player != null) {
            // will set lastSwingPacket in the listener above
            ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
        }
    }

    private void onPlayerMove(Event<ServerboundMovePlayerPacket> packetEvent) {
        var pkt = PlayerMoveC2SPacketAccess.of(packetEvent.context);
        if (pkt.getCause() == PlayerMoveC2SPacketAccess.Cause.TRIGGER_SIMULATION) {
            return;
        }
        updateControllers();
        if (pkt.getCause() == PlayerMoveC2SPacketAccess.Cause.SET_BACK
                || pkt.getCause() == PlayerMoveC2SPacketAccess.Cause.LEGACY_SNAP) {
            return;
        }
        thisTickHasBroken = false;
    }

    private IndexEntry<BlockBreak> lastSuspectedFailedBreakingState = null;
    private int lastSuspectedSuccessTick = Tasks.getTick();

    private void onMinePacketRestoreOrRetrySamePosition(Event<ServerboundPlayerActionPacket> event) {
        if (checkNull()) return;
        var access = PlayerInteractionAccess.of(mc.gameMode);
        if (event.context.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            BlockPos pos = event.context.getPos();
            if (Objects.equals(pos, access.getCurrentMiningPos())) {
                lastSuspectedFailedBreakingState = null;
            }
        } else if (event.context.getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            BlockPos pos = event.context.getPos();
            if (!Objects.equals(pos, access.getCurrentMiningPos())) {
                return;
            }
            // duplicated STOP_BREAK on one pos
            if (lastSuspectedFailedBreakingState != null
                    && Objects.equals(
                            pos, lastSuspectedFailedBreakingState.val().blockPos())) {
                return;
            }
            BlockState state = getObservedState(event.context());
            if (state.isAir() || state.liquid()) {
                return;
            }
            float miningSpeed = WorldUtils.calcBlockBreakingDelta(state, mc.level, pos);
            // cannot break
            if (miningSpeed < 0) {
                return;
            }
            // fix packetmine may trigger this more frequently
            int time = Math.min(access.getCurrentMiningTicks(), Tasks.getTick() - lastSuspectedSuccessTick);
            // for those instant breakings
            if (time > 6) {
                float progress = time * miningSpeed;

                float threshold = 1.25F;
                // consider the onGround = false condition, may vary from server to client
                // inWater speed should be the same
                if (mc.player.onGround() || PlayerStateManager.INSTANCE.lastOnGround) {
                    threshold *= 5F;
                }
                if (progress > threshold) {
                    lastSuspectedFailedBreakingState = new IndexEntry<>(
                            event.context.getSequence(),
                            new BlockBreak(
                                    event.context.getPos(),
                                    BlockBreak.Stage.POST,
                                    mc.player.getItemInHand(InteractionHand.MAIN_HAND),
                                    progress));
                }
            }
        }
    }

    private void onUpdateBlockPacket(Event<ClientboundBlockUpdatePacket> eventUpdate) {
        if (lastSuspectedFailedBreakingState != null) {
            if (Objects.equals(lastSuspectedFailedBreakingState.val().blockPos(), eventUpdate.context().getPos())) {
                lastSuspectedSuccessTick = Tasks.getTick();
                lastSuspectedFailedBreakingState = null;
            }
        }
    }

    private void onUpdateBlockPacket2(Event<ClientboundSectionBlocksUpdatePacket> eventChunkUpdate) {
        if (lastSuspectedFailedBreakingState != null) {
            eventChunkUpdate.context.runUpdates((bp, st) -> {
                if (lastSuspectedFailedBreakingState != null) {
                    if (Objects.equals(
                            bp, lastSuspectedFailedBreakingState.val().blockPos())) {
                        lastSuspectedSuccessTick = Tasks.getTick();
                        lastSuspectedFailedBreakingState = null;
                    }
                }
            });
        }
    }

    private void onBlockBreakAck(Event<IndexEntry<BlockBreak>> event) {
        if (checkNull()) return;
        if (lastSuspectedFailedBreakingState != null
                && event.context.index() >= lastSuspectedFailedBreakingState.index()) {
            lastSuspectedFailedBreakingState = null;
            // reset all cooldowns
            for (Controller controller : mineControllers.values()) {
                controller.gainedAdvantageCooldown = 1000;
            }
            lastFinishBreakingCooldownTill = Tasks.getTick() + 5;
            lastOptimFinishBreakCooldownTill = Tasks.getTick() + 5;
            PlayerInteractionAccess.of(mc.gameMode).resetCurrentMiningPos();
        }
    }

    public void onTickGhostHandFailBreak() {
        if (checkNull()) return;
        InvExtra.INSTANCE.tickNextTickCallbacks();
        if (PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos() != null
                && ghostHandFailBreak.get()) {
            tickGhostHandDoubleBreak(null, ghostHandFailBreakMode.get(), false);
        }
    }

    private void onTickNaturalDoubleBreak() {
        if (checkNull()
                || mc.gameMode == null
                || mc.gameMode.getPlayerMode() != GameType.SURVIVAL) {
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        BlockPos failBreakPos = access.getCurrentFailBreakPos();
        if (failBreakPos == null) {
            return;
        }
        BlockState state = mc.level.getBlockState(failBreakPos);
        if (state.isAir() || state.liquid()) {
            return;
        }
        float progress = access.getFailBreakMiningProgress();
        if (progress > 1.0F) {
            dispatchDoubleMineBreakTick(new BlockBreak(
                    failBreakPos, BlockBreak.Stage.POST, mc.player.getItemInHand(InteractionHand.MAIN_HAND), progress));
        }
    }

    private void dispatchDoubleMineBreakTick(BlockBreak blockBreak) {
        BlockPos pos = blockBreak.blockPos().immutable();
        ClientLevel world = mc.level;
        BlockState capturedState = null;
        if (!(blockBreak.progress() > 1.0F)) {
            return;
        }
        if (doubleBreakPredictDestroy.get().isPresent() && world != null && !cacheMap.containsKey(pos)) {
            BlockState state = world.getBlockState(pos);
            if (!state.isAir() && !state.liquid()) {
                capturedState = state;
            }
        }
        doubleMineBreakTick.broadcast(blockBreak);
        if (capturedState != null
                && mc.level == world
                && capturedState.equals(world.getBlockState(pos))
                && world.setBlock(pos, Blocks.AIR.defaultBlockState(), 3, 512)) {
            cacheMap.put(pos, new PredictedDoubleBreak(capturedState, Tasks.getTick() + 1, world));
        }
    }

    private void onTickDoubleBreak() {
        onTickNaturalDoubleBreak();
        if (cacheMap.isEmpty()) {
            return;
        }
        int tick = Tasks.getTick();
        int restoreDelay = doubleBreakPredictDestroy.get().getValue();
        Iterator<Map.Entry<BlockPos, PredictedDoubleBreak>> iterator =
                cacheMap.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, PredictedDoubleBreak> entry = iterator.next();
            PredictedDoubleBreak cached = entry.getValue();
            if (mc.level != cached.world()) {
                iterator.remove();
                continue;
            }
            if ((long) tick < (long) cached.startTick() + restoreDelay) {
                continue;
            }
            iterator.remove();
            cached.world().setBlock(entry.getKey(), cached.state(), 3, 512);
        }
    }

    public int lastTickGhostHandFailBreak = 0;

    private boolean tickMineFailBreak(BlockState state, ItemStack tool, boolean groundDeceive) {
        // do not mine liquid, that's a disaster
        // do not mine air, shit
        if (state.getBlock().defaultDestroyTime() >= 0.0F && !state.liquid() && !state.isAir()) {
            var access = PlayerInteractionAccess.of(mc.gameMode);
            var speed = access.predictFailMiningProgressWithTool(tool, true);
            if (groundDeceive && !mc.player.onGround()) {
                speed *= 5;
            }
            submitFailBreakProgress(speed);
            return speed > 0.99;
        } else {
            submitFailBreakProgress(0.0F);
            return false;
        }
    }

    public boolean tickUpdateMiningProgress(BlockPos pos, boolean considerCooldown) {
        return tickUpdateMiningProgress(pos, considerCooldown, getDefaultGhostHand());
    }

    /**
     * Advances the mining of {@code pos} by one tick. Returns whether this call finished breaking the block: a START
     * packet that breaks it instantly (or creative mode), or a STOP packet sent because the progress is complete. A
     * tick skipped by the cooldown, a started or continued break, and an air block being mined return false.
     */
    public boolean tickUpdateMiningProgress(
            BlockPos pos, boolean considerCooldown, Optional<GhostHandMode> ghostHandMode) {
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (access == null) return false;
        access.syncSelectedHotbar(InventoryUtils.getSelectedSlot());
        if (considerCooldown) {
            int cooldown = getMiningPacketCooldown(1);
            if (cooldown > 0) {
                return false;
            }
        }
        if (mc.player.getAbilities().instabuild) {
            access.sendStartBreakPacket(pos, ghostHandMode);
            return true;
        } else if (Objects.equals(access.getCurrentMiningPos(), pos)) {
            if (mc.level.getBlockState(pos).isAir()) {
                return false;
            }
            return access.breakIfComplete(ghostHandMode);
        } else {
            boolean instantBreak = access.sendStartBreakPacket(pos, ghostHandMode);
            // same as the injected quickMine
            if (!instantBreak && canUseQuickMine()) {
                return access.breakIfComplete(ghostHandMode);
            }
            return instantBreak;
        }
    }

    public void tickGhostHandDoubleBreak(Runnable currentTickCallback, GhostHandMode mode, boolean groundDeceive) {
        if (lastTickGhostHandFailBreak == Tasks.getTick()) {
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
            return;
        }
        if (ghostHandFailBreakEatingAbort.get().isMultiTask(mc.player)) {
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
            return;
        }
        if (InvExtra.INSTANCE.hasNextTickGhostHandCallback()) {
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
            return;
        }
        lastTickGhostHandFailBreak = Tasks.getTick();

        BlockPos failPos = PlayerInteractionAccess.of(mc.gameMode).getCurrentFailBreakPos();
        if (failPos == null) {
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
            return;
        }
        BlockState blockState = mc.level.getBlockState(failPos);
        IndexEntry<ItemStack> currentItemSlot = getBestMiningToFor(blockState, GhostHandMode.INV_SWAP, false);
        ItemStack currentTool = currentItemSlot.val();
        if (tickMineFailBreak(blockState, currentTool, groundDeceive)) {
            // force delay, because it might save some packets
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
            GhostHandMode preferredMode = mode.getPreferredMode(currentItemSlot.index());
            Runnable callback = InvExtra.INSTANCE.swapItemToHand(currentItemSlot.index(), false, preferredMode);
            InvExtra.INSTANCE.pushNextTickGhostHandCallback(callback);
        } else {
            if (currentTickCallback != null) {
                finishMineGhostHand(currentTickCallback);
            }
        }
    }

    public void resetStatistics() {
        lastStartMineTick = 0;
        thisTickHasBroken = false;
        lastFinishBreakingTick = 0;
        lastFinishBreakingCooldownTill = 0;
        lastOptimFinishBreakCooldownTill = 0;
        for (Controller controller : mineControllers.values()) {
            controller.clear();
        }
        pendingFailBreak = null;
        lastSuspectedFailedBreakingState = null;
        // 旧的换回操作只对原来的背包有效，进入新世界后直接丢弃
        pendingGrimGhostHand = null;
    }

    public boolean isVanillaMineCooldownComplete(int extra) {
        return Tasks.getTick() - getController().getLastStartCooldownTick() >= 6 + extra;
    }

    public int getOptimMiningPacketCooldown(int extra) {
        return getController().getOptimMiningPacketCooldown(extra);
    }

    public int getMiningPacketCooldown(int extra) {
        return getController().getMiningPacketCooldown(extra);
    }

    /** 当前主挖掘进度的起算 tick，0 表示还没有开始过挖掘。 */
    public int getMiningStartTick() {
        return lastStartMineTick;
    }

    /** 当前主挖掘已经进行的 tick 数。 */
    public int getMiningTime() {
        return getController().getMiningTime();
    }

    /**
     * 本 tick 能否按 {@code mode} 处理对 {@code pos} 的挖掘（仿照 {@code InteractionTasks.canHandleInteract}）：
     * 服务端视角已能直接看到方块时可以；否则 NONE / LEGACY_SNAP 总是可以，DELAY_MOVEMENT 模拟提交本次转头请求：
     * 与已有请求视角兼容（例如同视角）时也能成功。只做判定，不转头。
     */
    public boolean canHandleMineMode(BlockPos pos, LegalMiningMode mode) {
        if (pos == null || mc.player == null) {
            return false;
        }
        if (canDirectHitMine(pos)) {
            return true;
        }
        return switch (mode) {
            case NONE, LEGACY_SNAP -> true;
            case DELAY_MOVEMENT -> {
                RotationManager manager = RotationManager.INSTANCE;
                yield manager != null && manager.canRequest(createMineRotationRequest(pos));
            }
        };
    }

    /** {@link #handleMineMode} 在 DELAY_MOVEMENT 下提交的转头请求。 */
    private static RotationManager.RotationRequest createMineRotationRequest(BlockPos pos) {
        return RotationManager.ofBlock(() -> pos).applyMoveFix(true);
    }

    /** 服务端最近一次的朝向是否已能直接射线命中 {@code pos}。 */
    public boolean canDirectHitMine(BlockPos pos) {
        return RaycastUtils.canRaycastHit(
                mc.player,
                PlayerStateManager.INSTANCE.lastPitch,
                PlayerStateManager.INSTANCE.lastYaw,
                pos,
                InteractExtra.INSTANCE.getBlockReachDistance());
    }

    public boolean handleMineMode(BlockPos pos, LegalMiningMode mode) {
        if (pos == null || mc.player == null) {
            return false;
        }
        if (mode == LegalMiningMode.NONE) {
            return true;
        }
        boolean directlyHit = canDirectHitMine(pos);
        return switch (mode) {
            case NONE -> true;
            case LEGACY_SNAP -> {
                if (!directlyHit) {
                    LegacySnapRotManager.INSTANCE.snapAt(
                            Vec3.atCenterOf(pos).subtract(mc.player.getEyePosition()).normalize(), false);
                }
                yield true;
            }
            case DELAY_MOVEMENT -> {
                if (directlyHit) {
                    yield true;
                }
                if (RotationManager.INSTANCE.request(createMineRotationRequest(pos))) {
                    RotationManager.INSTANCE.startQueuePacket();
                    yield true;
                }
                yield false;
            }
        };
    }

    /** quickMine 是否可用，由当前模式的控制器判定。 */
    public boolean canUseQuickMine() {
        return getController().canUseQuickMine();
    }

    /** fastbreak 发出 STOP 之后由 mixin 调用，转发给所有控制器统计。 */
    public void onPostStopMiningFastBreak(BlockPos pos, double speed, double currentProgress) {
        for (Controller controller : mineControllers.values()) {
            controller.onStopMineFastBreak(pos, speed, currentProgress);
        }
    }

    public boolean shouldExecuteOptimizeOneBlock() {
        return getMiningStartTick() != 0;
    }

    /**
     * 判断当前主挖掘进度是否已经可以直接走 fastbreak 收尾。
     */
    public boolean shouldExecuteFastBreak(float currentProgress) {
        return canUseQuickMine() ? (currentProgress >= breakThreshold.get()) : (currentProgress >= 1.0D);
    }

    /**
     * 判断当前挖掘速度是否达到瞬时破坏条件。
     */
    public boolean shouldTreatAsInstantBreak(float speed) {
        return speed >= 1.0F || (speed > breakThreshold.get() && canUseQuickMine());
    }

    /**
     * 切换到新方块时，旧方块是否仍值得转入 doubleBreak / failBreak 支线。
     */
    public boolean shouldTryDoubleBreak(float predictedProgress) {
        return canUseDoubleBreak() && predictedProgress <= 1.0F;
    }

    private boolean shouldRenderMine() {
        if (!renderOnlyWhenMine.get()) return true;
        if (!mc.gameMode.isDestroying() && !PacketMine.INSTANCE.autoEnable.get()) {
            if (!optimizeOneBlock.get()) {
                return false;
            }
            BlockPos blockPos =
                    PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos();
            BlockState state = mc.level.getBlockState(blockPos);
            if (state.isAir()) {
                return false;
            }
        }
        return true;
    }

    Pair<BlockPos, Float> currentMiningProgressTick = null;
    Pair<BlockPos, Float> currentFailMiningProgressTick = null;
    RenderCollector<AABB> mineBoxCollector = RenderCollectors.createBoxCollector(false, true, false);
    RenderCollector<AABB> mineFrameCollector = RenderCollectors.createBoxCollector(true, false, false);

    private void onPreUpdateMineRender() {

        currentMiningProgressTick = null;
    }

    public void submitProgress(float progress) {
        var access = PlayerInteractionAccess.of(mc.gameMode);
        if (access != null && access.getCurrentMiningPos() != null) {
            currentMiningProgressTick = Pair.of(access.getCurrentMiningPos(), progress);
        }
    }

    public void submitFailBreakProgress(float progress) {
        var access = PlayerInteractionAccess.of(mc.gameMode);
        if (access != null && access.getCurrentFailBreakPos() != null) {
            currentFailMiningProgressTick = Pair.of(access.getCurrentFailBreakPos(), progress);
        }
    }

    private void onPostUpdateMineRender() {
        mineBoxCollector.clear();
        mineFrameCollector.clear();
        if (checkNull()) return;
        if (mineRender.get()) {
            var access = PlayerInteractionAccess.of(mc.gameMode);
            Pair<BlockPos, Float> currentMine;
            Pair<BlockPos, Float> currentFailMine;
            if (currentMiningProgressTick != null
                    && Objects.equals(currentMiningProgressTick.getFirst(), access.getCurrentMiningPos())) {
                currentMine = currentMiningProgressTick;
            } else if (shouldRenderMine()) {
                BlockPos blockPos = access.getCurrentMiningPos();
                BlockState state = mc.level.getBlockState(blockPos);
                var tool = getGhostHandMiningTool(state, false);
                float progress = PlayerInteractionAccess.of(mc.gameMode)
                        .predictCurrentMiningProgressWithTool(tool.val(), access.getCurrentMiningTicks() + 1);
                currentMine = Pair.of(blockPos, progress);
            } else {
                currentMine = null;
            }
            if (currentFailMiningProgressTick != null
                    && Objects.equals(currentFailMiningProgressTick.getFirst(), access.getCurrentFailBreakPos())) {
                currentFailMine = currentFailMiningProgressTick;
            } else if (access.getCurrentFailBreakPos() != null) {
                BlockPos blockPos = access.getCurrentFailBreakPos();
                float progressFail =
                        PlayerInteractionAccess.of(mc.gameMode).getFailBreakMiningProgress(true);
                currentFailMine = Pair.of(blockPos, progressFail);
            } else {
                currentFailMine = null;
            }
            if (currentMine != null
                    && mc.player
                                    .position()
                                    .distanceToSqr(Vec3.atCenterOf(currentMine.getFirst()))
                            < 40000) {
                submitMiningRender(currentMine, frameColor);
            }
            if (currentFailMine != null
                    && mc.player
                                    .position()
                                    .distanceToSqr(
                                            Vec3.atCenterOf(currentFailMine.getFirst()))
                            < 40000
                    && !Objects.equals(
                            currentFailMine.getFirst(), currentMine != null ? currentMine.getFirst() : null)) {
                submitMiningRender(currentFailMine, doubleBreakColor);
            }
        }
    }

    private void submitMiningRender(Pair<BlockPos, Float> currentFailMine, NBTRef<WrapColor> doubleBreakColor) {
        mineFrameCollector.submit(
                new AABB(currentFailMine.getFirst()), doubleBreakColor.get().withAlpha(255));
        float progress = currentFailMine.getSecond();
        if (progress > 0.0F) {
            AABB box;
            BlockPos blockPos = currentFailMine.getFirst();
            BlockState state = mc.level.getBlockState(blockPos);
            if (state.isAir()) {
                box = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
            } else {
                VoxelShape shape = state.getShape(mc.level, blockPos);
                box = shape.isEmpty() ? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) : shape.bounds();
            }
            Vec3 vec3 = box.getMaxPosition().subtract(box.getMinPosition()).scale(0.5);

            Vec3 vec3d = Vec3.atLowerCornerOf(blockPos).add(box.getCenter());
            float clamped = Math.clamp(progress, 0.0F, 1.0F);
            mineBoxCollector.submit(
                    new AABB(vec3d.add(vec3.scale(-clamped)), vec3d.add(vec3.scale(clamped))),
                    progressColor.get().withAlpha(64));
        }
    }

    public void onRender(Event<Render3D> renderEvent) {
        if (mineRender.get()) {
            RenderUtils.startDrawVirtual(renderEvent.context.stack());
            try {
                mineFrameCollector.render3D(renderEvent.context.stack(), renderEvent.context.partialTicks());
                mineBoxCollector.render3D(renderEvent.context.stack(), (((renderEvent.context.partialTicks()))));
            } finally {
                RenderUtils.stopDrawVirtual(renderEvent.context.stack());
            }
        }
    }

    /**
     * 挖掘模式控制器。{@link #onMine} 会把每个挖掘包分发给所有控制器：控制器自己的字段始终更新，
     * 但只有当前模式的控制器（{@link #isMode()}）才更新 MineExtra 的全局状态、发包或取消事件。
     */
    public abstract static class Controller {
        protected final MineExtra module;
        protected final String mode;

        public Controller(MineExtra mineExtra, String mode) {
            this.module = mineExtra;
            this.mode = mode;
        }

        /** 该控制器对应的模式字符串，即 {@link MineExtra#getMode()} 选中它时的返回值。 */
        public String getMode() {
            return mode;
        }

        public boolean isMode() {
            return module.getController() == this;
        }

        /** 当前模式下 Grim 冷却重置相关设置是否可用。 */
        public boolean canUseGrimCooldownReset() {
            return false;
        }

        /** 当前模式下是否显示并使用 new grim strict 的绕过设置。 */
        public boolean isGrimNewStrict() {
            return false;
        }

        /**
         * 冷却优势估计：START 距上次 STOP 不足 6 tick 时累加，否则衰减。所有控制器在每个 START 都更新，
         * 切换模式后数值连续；{@link NoBypassImpl} 不使用它。
         */
        int gainedAdvantageCooldown;

        // Post START (prio = MAX_VALUE)
        public void onStartMinePost(Event<ServerboundPlayerActionPacket> event) {
            updateGainedAdvantageCooldown();
            if (isMode()) {
                module.thisTickStartBreakPackets += 1;
                beforeActiveStartMine(event);
                module.onActiveStartMine(event);
            }
        }

        /** 当前模式下，公共 START 处理（鬼手回调、挖掘起算 tick）之前执行，可在此补发包。 */
        protected void beforeActiveStartMine(Event<ServerboundPlayerActionPacket> event) {}

        // Post STOP (prio = MAX_VALUE)
        public void onStopMinePost(Event<ServerboundPlayerActionPacket> event) {
            if (isMode()) {
                module.onActiveStopMine(event, this);
            }
        }

        // Post ABORT (prio = MAX_VALUE)
        public void onAbortMinePost(Event<ServerboundPlayerActionPacket> event) {}

        /** fastbreak 发出 STOP 之后（由 mixin 经 {@link #onPostStopMiningFastBreak} 转发）。 */
        public void onStopMineFastBreak(BlockPos pos, double speed, double currentProgress) {}

        public void onPreGameTick() {}

        /** 根据当前状态修正 STOP 后的挖掘冷却：传入设定的冷却，返回实际使用的冷却。 */
        public abstract int cooldownManage(int cooldownOverride);

        /** 当前模式下 quickMine 是否可用。 */
        public boolean canUseQuickMine() {
            return module.quickMine.get();
        }

        /** 当前模式下 doubleBreak 是否可用，默认不可用。 */
        public boolean canUseDoubleBreak() {
            return module.doubleBreak.get();
        }

        public int getMiningPacketCooldown(int extra) {
            return Math.max(0, module.lastFinishBreakingCooldownTill + extra - Tasks.getTick());
        }

        public int getOptimMiningPacketCooldown(int extra) {
            return Math.max(0, module.lastOptimFinishBreakCooldownTill + extra - Tasks.getTick());
        }

        // return such like Tasks.getTick() - lastStartMineTick
        public int getMiningTime() {
            return Tasks.getTick() - module.lastStartMineTick;
        }

        protected int getLastStartCooldownTick() {
            return module.lastFinishBreakingTick;
        }

        private void updateGainedAdvantageCooldown() {
            int lastFinish = getLastStartCooldownTick();
            // escape init case
            if (lastFinish == 0 || mc.player == null) return;
            int thisCurrentTick = Tasks.getTick();
            if (!mc.player.getAbilities().instabuild) {
                if (thisCurrentTick >= lastFinish + 6) {
                    gainedAdvantageCooldown = (int) (gainedAdvantageCooldown * 0.9);
                } else {
                    gainedAdvantageCooldown += 300 - (thisCurrentTick - lastFinish) * 50;
                }
            } else {
                gainedAdvantageCooldown = Math.min(module.grimAcCooldownThreshold.get(), gainedAdvantageCooldown);
            }
            gainedAdvantageCooldown = Math.clamp(gainedAdvantageCooldown, -1000, 1000);
        }

        protected double lastStartMiningServerViewMaxSpeed = Double.POSITIVE_INFINITY;

        public double getLastStartMiningServerViewMaxSpeed() {
            return lastStartMiningServerViewMaxSpeed;
        }

        protected void updateMaxMiningSpeed(BlockState state) {
            if (state.isAir()) {
                lastStartMiningServerViewMaxSpeed = Double.POSITIVE_INFINITY;
            } else {
                lastStartMiningServerViewMaxSpeed = Math.max(
                        lastStartMiningServerViewMaxSpeed,
                        module.getServerViewSpeed(state, mc.player.getItemInHand(InteractionHand.MAIN_HAND)));
            }
        }

        protected void invalidateMaxMiningSpeed() {
            lastStartMiningServerViewMaxSpeed = Double.POSITIVE_INFINITY;
        }

        protected void startNewMaxMiningSpeed(BlockState state) {
            if (state.isAir()) {
                lastStartMiningServerViewMaxSpeed = Double.POSITIVE_INFINITY;
            } else {
                lastStartMiningServerViewMaxSpeed =
                        module.getServerViewSpeed(state, mc.player.getItemInHand(InteractionHand.MAIN_HAND));
            }
        }

        /** 发出挥手包或移动包时调用。 */
        protected void onUpdate() {
            BlockPos pos = PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos();
            if (!Objects.equals(pos, BlockPos.ZERO)) {
                BlockState state = mc.level.getBlockState(pos);
                updateMaxMiningSpeed(state);
            }
        }

        @MustBeInvokedByOverriders
        public void clear() {
            gainedAdvantageCooldown = 0;
        }
    }

    public static class NoBypassImpl extends Controller {
        public NoBypassImpl(MineExtra mineExtra) {
            super(mineExtra, Mode.NO_BYPASS.name());
        }

        @Override
        public int cooldownManage(int cooldownOverride) {
            return cooldownOverride;
        }

        protected void updateMaxMiningSpeed(BlockState state) {
            lastStartMiningServerViewMaxSpeed = Double.POSITIVE_INFINITY;
        }

        @Override
        public void onStartMinePost(Event<ServerboundPlayerActionPacket> event) {
            super.onStartMinePost(event);
            BlockState state = MineExtra.getObservedState(event.context);
            startNewMaxMiningSpeed(state);
        }
    }

    /** Grim 系模式共用：冷却优势超标时强制 5 tick 冷却，并在 START 时补发 START 重置冷却。 */
    public abstract static class GrimController extends Controller {
        public GrimController(MineExtra mineExtra, String mode) {
            super(mineExtra, mode);
        }

        @Override
        public boolean canUseGrimCooldownReset() {
            return true;
        }

        /** 冷却优势超过该值时，不足 5 tick 的冷却强制按 5 tick 处理。 */
        protected int advantageCooldownLimit() {
            // still magic numbers...
            return canUseDoubleBreak() ? 50 : 500;
        }

        @Override
        public int cooldownManage(int cooldownOverride) {
            if (cooldownOverride < 5 && gainedAdvantageCooldown > advantageCooldownLimit()) {
                // shit......
                return 5;
            }
            return cooldownOverride;
        }

        // multi break fix: 本 tick 上一个挖掘包的坐标与方向
        BlockPos lastServerPos;
        Direction lastServerDirection;

        /** 同一 tick 内重复的挖掘包（方向变化或同一方块），在发出后再补发一次。 */
        protected void applyMultiBreakFix(ServerboundPlayerActionPacket packet) {
            if (isMode()
                    && module.multiBreakFix.get()
                    && module.thisTickHasBroken
                    && (packet.getDirection() != lastServerDirection
                            || Objects.equals(lastServerPos, packet.getPos()))) {
                PacketManager.schedulePostScheduleCallback(packet, () -> {
                    Listener.sendPacketNoEvents(new ServerboundPlayerActionPacket(
                            packet.getAction(),
                            packet.getPos(),
                            packet.getDirection(),
                            NetworkUtils.generateNextSequence()));
                });
            }
            lastServerDirection = packet.getDirection();
            lastServerPos = packet.getPos();
        }

        @Override
        protected void beforeActiveStartMine(Event<ServerboundPlayerActionPacket> event) {
            tryResetStartCooldown(event);
        }

        private void tryResetStartCooldown(Event<ServerboundPlayerActionPacket> event) {
            MineExtra m = module;
            if (getLastStartCooldownTick() == 0
                    || mc.player == null
                    || mc.level == null
                    || mc.gameMode == null) {
                return;
            }
            // this means it is ok to directly mine
            boolean canResetThisTime = Tasks.getTick() >= getLastStartCooldownTick() + 6;
            // we will deal the cooldown shit of bad packets mode in the duplication count of bad packets
            if (!canResetThisTime
                    || gainedAdvantageCooldown <= 50
                    || !m.isVanillaMineCooldownComplete(1)
                    || !(m.startCooldownFix.get().isPresent() || canUseDoubleBreak())
                    || mc.player.getAbilities().instabuild) {
                return;
            }
            BlockPos pos = event.context().getPos();
            BlockState state = mc.level.getBlockState(pos);
            // vanilla instant break
            if (state.isAir()) {
                return;
            }
            // instant break, no need to bypass fastbreak
            if (WorldUtils.calcBlockBreakingDelta(state, mc.level, pos) > 1.01) {
                return;
            }
            int duplicatedMax = m.startCooldownFix.get().orElse(5);
            // send now, do not delay
            if (m.thisTickStartBreakPackets < duplicatedMax) {
                boolean isRecursive = m.recursivelySendingPackets;
                m.recursivelySendingPackets = true;
                try {
                    mc.gameMode.startPrediction(
                            mc.level,
                            sequence -> new ServerboundPlayerActionPacket(
                                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                                    pos,
                                    event.context().getDirection(),
                                    sequence));
                } finally {
                    m.recursivelySendingPackets = isRecursive;
                }
            }
        }
    }

    public static class BypassGrimLegitImpl extends GrimController {
        public BypassGrimLegitImpl(MineExtra mineExtra) {
            super(mineExtra, Mode.BYPASS_GRIM_LEGIT.name());
        }

        /** legit 模式禁止 quickMine。 */
        @Override
        public boolean canUseQuickMine() {
            return false;
        }

        @Override
        public void onStartMinePost(Event<ServerboundPlayerActionPacket> event) {
            super.onStartMinePost(event);
            BlockState state = MineExtra.getObservedState(event.context);
            startNewMaxMiningSpeed(state);
        }
    }

    public static class GrimBadPacketsImpl extends GrimController {
        /** 欺骗包的 y 坐标：发往世界外的虚假方块，不是真实的挖掘。 */
        private static final int DECEIVE_Y = 9178;
        /** y 不低于该值的挖掘包视为欺骗包。 */
        private static final int DECEIVE_Y_THRESHOLD = 1145;

        /** just for fixing grimac abort badpackets WrongBreak module */
        BlockPos lastGrimACWrongBreakCheck;
        /** 最近一次真实挖掘（非欺骗包）的方块，STOP 后清空。 */
        BlockPos currentMiningBlock;
        /** 最近一次 START 是否为欺骗包。 */
        boolean lastMineProgressDeceive = false;

        public GrimBadPacketsImpl(MineExtra mineExtra) {
            super(mineExtra, Mode.BYPASS_GRIM_BAD_PACKETS.name());
        }

        static boolean isDeceivePacket(ServerboundPlayerActionPacket packet) {
            return packet.getPos().getY() >= DECEIVE_Y_THRESHOLD;
        }

        private static void sendDeceiveStartPacket() {
            mc.gameMode.startPrediction(
                    mc.level,
                    seq -> new ServerboundPlayerActionPacket(
                            ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                            BlockPos.containing(mc.player.position()).atY(DECEIVE_Y),
                            Direction.DOWN,
                            seq));
        }

        @Override
        public void onStartMinePost(Event<ServerboundPlayerActionPacket> event) {
            ServerboundPlayerActionPacket packet = event.context();
            // filter badPackets
            if (!isDeceivePacket(packet)) {
                lastGrimACWrongBreakCheck = packet.getPos();
                currentMiningBlock = packet.getPos();
                lastMineProgressDeceive = false;
                BlockState state = MineExtra.getObservedState(event.context);
                startNewMaxMiningSpeed(state);
            } else {
                lastMineProgressDeceive = true;
                invalidateMaxMiningSpeed();
            }
            super.onStartMinePost(event);
            applyMultiBreakFix(packet);
            if (isMode()) {
                fastBreakExplode(packet);
            }
        }

        @Override
        public void onStopMinePost(Event<ServerboundPlayerActionPacket> event) {
            lastGrimACWrongBreakCheck = null;
            currentMiningBlock = null;
            super.onStopMinePost(event);
            applyMultiBreakFix(event.context());
        }

        @Override
        public void onAbortMinePost(Event<ServerboundPlayerActionPacket> event) {
            super.onAbortMinePost(event);
            if (!Objects.equals(lastGrimACWrongBreakCheck, event.context().getPos())) {
                if (isMode()) {
                    event.cancel();
                }
            } else {
                lastGrimACWrongBreakCheck = null;
            }
        }

        /** 挖掘开始后补发一个欺骗 START，绕过 fastbreak 检查。 */
        private void fastBreakExplode(ServerboundPlayerActionPacket packet) {
            MineExtra m = module;
            if (!canUseQuickMine()
                    || mc.player == null
                    || m.recursivelySendingPackets
                    || isDeceivePacket(packet)
                    || !m.isCurrentMiningPos(packet.getPos())
                    || mc.player.getAbilities().instabuild) {
                return;
            }
            BlockState state = mc.level.getBlockState(packet.getPos());
            // vanilla instant break
            if (state.isAir()) {
                return;
            }
            // hacking instant break, no need to bypass fastbreak
            if (WorldUtils.calcBlockBreakingDelta(state, mc.level, packet.getPos()) > 1.01) {
                return;
            }
            PacketManager.schedulePostScheduleCallback(packet, () -> {
                if (!lastMineProgressDeceive) {
                    sendDeceiveStartPacket();
                }
            });
        }

        @Override
        public void onPreGameTick() {
            MineExtra m = module;
            if (!isMode() || mc.player == null || mc.gameMode == null) {
                return;
            }
            // exact tick we send
            if (currentMiningBlock == null || Tasks.getTick() - getLastStartCooldownTick() < 6) {
                return;
            }
            if (mc.player.getAbilities().instabuild || !m.cooldownFix.get().isPresent()) {
                return;
            }
            int cnt = m.cooldownFix.get().getValue();
            while (gainedAdvantageCooldown > 50 && m.thisTickStartBreakPackets < cnt) {
                sendDeceiveStartPacket();
            }
        }

        @Override
        public void clear() {
            super.clear();
            lastGrimACWrongBreakCheck = null;
            currentMiningBlock = null;
            lastMineProgressDeceive = false;
            lastServerPos = null;
            lastServerDirection = null;
        }
    }

    public static class GrimNewStrictImpl extends GrimController {
        private record Target(BlockPos pos, BlockState state) {}

        private Target simulatedTarget;
        private int lastBreakNewTick;
        private int lastFinishBreakTick;
        /** 易挖方块搜索结果，不在开始搜索范围内时为 null。 */
        private EasyBreakTargets easyBreak;
        /** 仅工具变化时的异步重建结果，首轮扫描完成后替换 {@link #easyBreak}；之前继续使用旧数据。 */
        private EasyBreakTargets pendingEasyBreak;

        public GrimNewStrictImpl(MineExtra mineExtra) {
            super(mineExtra, Mode.GRIM_NEW_STRICT.name());
        }

        @Override
        public boolean isGrimNewStrict() {
            return true;
        }

        @Override
        public boolean canUseQuickMine() {
            return super.canUseQuickMine() && canApplyQuickMineAction();
        }

        @Override
        public boolean canUseDoubleBreak() {
            return super.canUseDoubleBreak() && canApplyQuickMineAction();
        }

        private boolean canApplyQuickMineAction() {
            return isTargetInvalid() || isTargetTypeInvalid();
        }

        private BlockState getTargetState() {
            BlockState breakState;
            if (mc.level.getBlockStatePredictionHandler().isPredicting()) {
                breakState = getObservedState(
                        simulatedTarget.pos(),
                        mc.level.getBlockStatePredictionHandler().currentSequence());
            } else {
                breakState = mc.level.getBlockState(simulatedTarget.pos());
            }
            return breakState;
        }

        private boolean isTargetInvalid() {
            return (simulatedTarget == null || !module.isCurrentMiningPos(simulatedTarget.pos()));
        }

        private boolean isTargetPos(BlockPos pos) {
            return simulatedTarget != null && Objects.equals(pos, simulatedTarget.pos());
        }

        private boolean isTargetNotAir() {
            return simulatedTarget != null && !getTargetState().isAir();
        }

        private boolean isTargetTypeInvalid() {
            if (simulatedTarget == null) {
                return true;
            }
            return getTargetState().getBlock() != simulatedTarget.state.getBlock();
        }

        @Override
        public void onStartMinePost(Event<ServerboundPlayerActionPacket> event) {
            ServerboundPlayerActionPacket packet = event.context();
            BlockState lastState = getObservedState(event.context);
            if (lastState.isAir()) {
                simulatedTarget = null;
                invalidateMaxMiningSpeed();
                return;
            }
            double damage = WorldUtils.calcBlockBreakingDelta(lastState, mc.level, packet.getPos());
            if (damage < 1) {
                simulatedTarget = new Target(packet.getPos().immutable(), lastState);
                lastBreakNewTick = Tasks.getTick();
                startNewMaxMiningSpeed(lastState);
            }
            super.onStartMinePost(event);
            applyMultiBreakFix(packet);
            if (isMode() && module.bypassSpeedMine.get() && damage < 1 && !isTargetInvalid()) {
                PacketManager.schedulePostScheduleCallback(event.context, this::sendDeceiveIfPresent);
            }
        }

        @Override
        public void onStopMinePost(Event<ServerboundPlayerActionPacket> event) {
            boolean finished = !isTargetInvalid() && isTargetPos(event.context().getPos()) && isTargetNotAir();
            if (finished) {
                BlockState lastState = getObservedState(event.context);
                if (isTargetTypeInvalid()) {
                    simulatedTarget = new Target(event.context().getPos(), lastState);
                } else {
                    updateMaxMiningSpeed(simulatedTarget.state);
                }
                lastBreakNewTick = Tasks.getTick();
                lastFinishBreakTick = Tasks.getTick();
            }

            super.onStopMinePost(event);
            if (finished) {
                invalidateMaxMiningSpeed();
            }
            applyMultiBreakFix(event.context);
            if (isMode() && module.bypassSameBlock.get() && !isTargetInvalid()) {
                PacketManager.schedulePostScheduleCallback(event.context, () -> {
                    mc.gameMode.startPrediction(mc.level, (seq) -> {
                        return new ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                                event.context.getPos(),
                                event.context.getDirection(),
                                seq);
                    });
                });
            }
        }

        protected int getLastStartCooldownTick() {
            return this.module.bypassCooldown.get() ? lastFinishBreakTick : super.getLastStartCooldownTick();
        }

        public double getLastStartMiningServerViewMaxSpeed() {
            return canApplyQuickMineAction() ? Double.POSITIVE_INFINITY : super.getLastStartMiningServerViewMaxSpeed();
        }

        public void invalidateMaxMiningSpeed() {
            lastStartMiningServerViewMaxSpeed = 0;
        }

        @Override
        public void onUpdate() {
            if (!canApplyQuickMineAction()) {
                updateMaxMiningSpeed(simulatedTarget.state);
            }
        }

        @Override
        public void onPreGameTick() {
            if (!isMode()) {
                resetEasyBreak();
                return;
            }
            if (module.bypassSameBlock.get() && !isTargetInvalid()) {
                BlockState pos = mc.level.getBlockState(simulatedTarget.pos());
                if (pos.isAir()) {
                    mc.gameMode.startPrediction(mc.level, (seq) -> {
                        Direction direction = Direction.getApproximateNearest(mc.player
                                .getEyePosition()
                                .subtract(Vec3.atCenterOf(simulatedTarget.pos())));
                        return new ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                                simulatedTarget.pos(),
                                direction,
                                seq);
                    });
                }
            }

            if (module.bypassSpeedMine.get()) {
                updateEasyBreak();
                sendDeceiveIfPresent();
            } else {
                resetEasyBreak();
            }
        }

        private void sendDeceiveIfPresent() {
            if (easyBreak == null || isTargetInvalid()) return;
            // 按当前是否在地面取对应集合，不在地面时几乎没有可秒挖的方块，避免空转
            Set<BlockPos> targets = easyBreak.getTargets(mc.player.onGround());
            if (targets.isEmpty()) return;
            Vec3 playerPos = mc.player.position();
            for (BlockPos pos : targets) {
                if (InteractionTasks.checkInHead(pos, playerPos)) continue;
                BlockState state = mc.level.getBlockState(pos);
                var fast = findMainInventoryTool(state, true);
                var slow = fast == null ? null : findMainInventoryTool(state, false);
                if (slow != null && trySendDeceive(pos, fast.index(), slow.index())) return;
            }
        }

        /** 在主物品栏和副手中（跳过护甲栏 36-39）找能 / 不能秒挖该方块的物品，空格子也算。 */
        private static IndexEntry<ItemStack> findMainInventoryTool(BlockState state, boolean instant) {
            return InventoryUtils.findPlayerInventory(
                    entry -> !isArmorSlot(entry.index())
                            && instant == (calcDeceiveBreakingDelta(state, entry.val()) >= 1.0F),
                    false,
                    true);
        }

        /** 与 {@link MiningToolSet} 的两种实现同口径：模拟 Grim 属性快照时读服务端已同步的属性，否则按换上该物品后的属性计算。 */
        private static float calcDeceiveBreakingDelta(BlockState state, ItemStack stack) {
            if (!MineExtra.INSTANCE.grimAttributeSwapSimulation.get()) {
                return WorldUtils.calcBlockBreakingDelta(state, mc.player, stack, false);
            }
            float speed = WorldUtils.getPlayerBlockBreakingSpeedWithCanMineMultiply(
                    PlayerStateManager.INSTANCE.lastServerAttributeContainer,
                    state,
                    stack,
                    mc.player.onGround(),
                    mc.player.isEyeInFluid(FluidTags.WATER),
                    WorldUtils.getHasteLevel(mc.player),
                    WorldUtils.getMiningFatigueLevel(mc.player));
            return WorldUtils.calcBlockBreakingDelta(state, speed);
        }

        private static boolean isArmorSlot(int index) {
            return index >= 36 && index < 40;
        }

        private boolean trySendDeceive(BlockPos pos, int fastIndex, int slowIndex) {
            int selected = InventoryUtils.getSelectedSlot();
            int fastSlot;
            int holdSlot = selected;
            if (fastIndex >= 9) {
                // 快工具在背包里：换到一个既不是当前选中、也不是慢工具所在的快捷栏
                fastSlot = lastHotbarSlotExcept(selected, slowIndex);
            } else {
                fastSlot = fastIndex;
                if (fastSlot == selected) {
                    // 正拿着快工具：改为选中慢工具所在的快捷栏，慢工具在背包里则另选一格换进来
                    holdSlot = slowIndex < 9 ? slowIndex : lastHotbarSlotExcept(fastSlot, -1);
                }
            }
            InvExtra inv = InvExtra.INSTANCE;
            // fastSlot/holdSlot 恒在 0-8；这里核验两个物品下标在当前界面里都有对应槽位，
            // 保证 swapInventoryToHand / swapInventoryHotBar / swapItemToHand 都不会返回 null
            if (!inv.canSwapItemToHand(fastIndex, false, GhostHandMode.INV_SWAP)
                    || !inv.canSwapItemToHand(slowIndex, false, GhostHandMode.INV_SWAP)) {
                return false;
            }
            Runnable restoreFast = inv.swapInventoryToHand(fastIndex, fastSlot);
            inv.swapInventoryHotBar(holdSlot);
            Runnable restoreSlow = inv.swapItemToHand(slowIndex, false);
            Direction direction = Direction.getApproximateNearest(mc.player.getEyePosition().subtract(Vec3.atCenterOf(pos)));
            boolean inverse = InteractExtra.INSTANCE.isWithinInteractRange(
                    mc.player.position(), pos, InteractExtra.INSTANCE.getBlockReachDistance() + 2.0D);
            mc.gameMode.startPrediction(
                    mc.level,
                    seq -> new ServerboundPlayerActionPacket(
                            ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                            pos,
                            inverse ? direction.getOpposite() : direction,
                            seq));
            if (slowIndex >= 9) {
                restoreSlow.run();
            }
            inv.swapInventoryHotBar(selected);
            restoreFast.run();
            return true;
        }

        /** 从 8 往 0 找第一个不等于 a、b 的快捷栏，9 格里排除两格必然存在。 */
        private static int lastHotbarSlotExcept(int a, int b) {
            for (int slot = 8; ; slot--) {
                if (slot != a && slot != b) return slot;
            }
        }

        private void updateEasyBreak() {
            BlockPos pos = mc.gameMode == null
                    ? null
                    : PlayerInteractionAccess.of(mc.gameMode).getCurrentMiningPos();
            if (mc.level == null || mc.player == null || pos == null) {
                resetEasyBreak();
                return;
            }
            double dx = pos.getX() + 0.5 - mc.player.getX();
            double dz = pos.getZ() + 0.5 - mc.player.getZ();
            if (dx * dx + dz * dz > EasyBreakTargets.START_RANGE * EasyBreakTargets.START_RANGE) {
                resetEasyBreak();
                return;
            }
            // 每刻采集一份轻量快照（工具集 + 属性 + 水下 + 急迫 + 挖掘疲劳），与当前使用的比较
            MiningToolSet toolSet = MiningToolSet.capture(mc.player, module.grimAttributeSwapSimulation.get());
            if (easyBreak == null || easyBreak.world != mc.level || easyBreak.toolSet.player != mc.player) {
                // 没有可用的旧数据（首次 / 换了世界或玩家）：直接重建
                resetEasyBreak();
                easyBreak = new EasyBreakTargets(mc.level, toolSet);
            } else if (easyBreak.toolSet.equals(toolSet)) {
                // 状态又变回旧的：放弃正在进行的重建
                setPendingEasyBreak(null);
            } else if (pendingEasyBreak == null || !pendingEasyBreak.toolSet.equals(toolSet)) {
                // 工具、挖掘状态变化或切换了 grimAttributeSwapSimulation：后台异步重建，重建完成前继续使用旧数据
                setPendingEasyBreak(new EasyBreakTargets(mc.level, toolSet));
            }
            if (pendingEasyBreak != null) {
                pendingEasyBreak.tick(true);
                if (pendingEasyBreak.isReady()) {
                    easyBreak.cancel();
                    easyBreak = pendingEasyBreak;
                    pendingEasyBreak = null;
                }
            }
            // 有重建在进行时，旧数据只做失效剔除，不再发起新的扫描
            easyBreak.tick(pendingEasyBreak == null);
        }

        private void resetEasyBreak() {
            if (easyBreak != null) easyBreak.cancel();
            easyBreak = null;
            setPendingEasyBreak(null);
        }

        private void setPendingEasyBreak(EasyBreakTargets targets) {
            if (pendingEasyBreak != null) pendingEasyBreak.cancel();
            pendingEasyBreak = targets;
        }

        public void onBlockUpdate(Event<BlockUpdate> event) {
            if (easyBreak != null) easyBreak.onBlockUpdate(event.context());
            if (pendingEasyBreak != null) pendingEasyBreak.onBlockUpdate(event.context());
        }

        @Override
        public void onAbortMinePost(Event<ServerboundPlayerActionPacket> event) {
            super.onAbortMinePost(event);
            // wtf grim you mother fucker
            if (isMode()) {
                if (!module.isCurrentMiningPos(event.context().getPos())) {
                    event.cancel();
                } else {
                    event.cancel();
                }
            }
            if (!event.isCancelled()
                    && simulatedTarget != null
                    && simulatedTarget.pos().equals(event.context.getPos())) {
                lastBreakNewTick = Tasks.getTick();
            }
        }

        @Override
        public int getMiningTime() {
            return Tasks.getTick() - getLastStartCalculateTick();
        }

        protected int getLastStartCalculateTick() {
            if (isTargetInvalid()) {
                return this.module.lastStartMineTick;
            } else {
                return lastBreakNewTick;
            }
        }

        @Override
        public void clear() {
            super.clear();
            resetEasyBreak();
            simulatedTarget = null;
            lastBreakNewTick = 0;
        }

        private static final class EasyBreakTargets {
            /** 挖掘位置距离玩家横向这么多格以内才开始搜索。 */
            static final int START_RANGE = 64;

            /** 每个集合（地面 / 空中）各自的上限。 */
            static final int MAX_TARGETS = 64;

            final ClientLevel world;
            final MiningToolSet toolSet;

            /** onGround = true 时可利用的目标。 */
            private final Set<BlockPos> groundTargets = new LinkedHashSet<>();
            /** onGround = false 时可利用的目标（通常极少）。 */
            private final Set<BlockPos> airTargets = new LinkedHashSet<>();

            private final Set<ChunkPos> scannedChunks = new HashSet<>();

            private boolean scanning;
            /** 某个集合的目标全部失效，已清空区块表、等待全量重扫（扫描进行中时延后到扫描结束）。 */
            private boolean rescanRequested;
            /** 首轮扫描已完成（结果已合并，或没有可扫区块），可以替换旧数据。 */
            private boolean ready;
            /** 已被替换或放弃：后台扫描尽快退出，避免属性频繁变化时堆积无用的扫描任务。 */
            private volatile boolean cancelled;

            EasyBreakTargets(ClientLevel world, MiningToolSet toolSet) {
                this.world = world;
                this.toolSet = toolSet;
                // 主线程上准备计算数据，之后后台扫描只读不碰玩家
                toolSet.prepare();
            }

            Set<BlockPos> getTargets(boolean onGround) {
                return Set.copyOf(targetsOf(onGround));
            }

            private Set<BlockPos> targetsOf(boolean onGround) {
                return onGround ? groundTargets : airTargets;
            }

            boolean isReady() {
                return ready;
            }

            void cancel() {
                cancelled = true;
            }

            /** @param allowScan 为 false 时只剔除失效目标，不发起新的扫描 */
            void tick(boolean allowScan) {
                scannedChunks.removeIf(chunk -> !WorldUtils.isChunkLoaded(chunk.x, chunk.z));
                boolean groundExhausted = removeInvalid(true);
                boolean airExhausted = removeInvalid(false);
                if (groundExhausted || airExhausted) {
                    // 某个集合的目标全部失效：清空区块表，全量重扫
                    scannedChunks.clear();
                    rescanRequested = true;
                }
                // 空中集合常年为空，不以它为空作为扫描条件，只在它由非空变空时重扫
                if ((groundTargets.isEmpty() || rescanRequested) && allowScan && !scanning) {
                    rescanRequested = false;
                    scanAsync();
                }
            }

            /** 剔除失效目标，返回该集合是否由非空变为空。 */
            private boolean removeInvalid(boolean onGround) {
                Set<BlockPos> targets = targetsOf(onGround);
                if (targets.isEmpty()) return false;
                targets.removeIf(pos -> !isValidTarget(pos, onGround));
                return targets.isEmpty();
            }

            void onBlockUpdate(BlockUpdate update) {
                if (update.world() != world || (isFull(true) && isFull(false))) return;
                if (!scannedChunks.contains(ChunkPos.containing(update.pos()))) return;
                BlockPos pos = update.pos().immutable();
                if (isEasyBreakState(update.newState(), true)) tryAddTarget(pos, true);
                if (isEasyBreakState(update.newState(), false)) tryAddTarget(pos, false);
            }

            private boolean isFull(boolean onGround) {
                return targetsOf(onGround).size() >= MAX_TARGETS;
            }

            /** 两个集合唯一的添加入口：已满 {@link #MAX_TARGETS} 时拒绝，保证任何路径都不会突破上限。 */
            private boolean tryAddTarget(BlockPos pos, boolean onGround) {
                if (isFull(onGround)) return false;
                return targetsOf(onGround).add(pos);
            }

            private boolean isValidTarget(BlockPos pos, boolean onGround) {
                return WorldUtils.isChunkLoaded(pos) && isEasyBreakState(world.getBlockState(pos), onGround);
            }

            /** 主线程收集未扫描的已加载区块，后台按由近到远扫描，结果回到主线程合并。 */
            private void scanAsync() {
                var chunkMap = world.getChunkSource().storage;
                List<LevelChunk> chunks = new ArrayList<>();
                int centerX = chunkMap.viewCenterX;
                int centerZ = chunkMap.viewCenterZ;
                int chunkRadius = chunkMap.chunkRadius;
                for (int x = centerX - chunkRadius; x <= centerX + chunkRadius; x++) {
                    for (int z = centerZ - chunkRadius; z <= centerZ + chunkRadius; z++) {
                        LevelChunk chunk = world.getChunkSource().getChunkNow(x, z);
                        if (chunk != null && !scannedChunks.contains(chunk.getPos())) chunks.add(chunk);
                    }
                }
                if (chunks.isEmpty()) {
                    ready = true;
                    return;
                }

                chunks.sort(Comparator.comparingInt(chunk -> {
                    int dx = chunk.getPos().x - centerX;
                    int dz = chunk.getPos().z - centerZ;
                    return dx * dx + dz * dz;
                }));
                scanning = true;
                WorldTasks.executeWorldScannTask(() -> {
                    List<ChunkPos> scanned = new ArrayList<>();
                    List<BlockPos> groundFound = new ArrayList<>();
                    List<BlockPos> airFound = new ArrayList<>();
                    try {
                        for (LevelChunk chunk : chunks) {
                            if (cancelled || isScanSaturated(groundFound, airFound)) break;
                            find(chunk, groundFound, airFound);
                            scanned.add(chunk.getPos());
                        }
                    } finally {
                        // 出错时也合并已扫完的部分，没扫到的区块留给下一次
                        if (!cancelled) mc.execute(() -> apply(scanned, groundFound, airFound));
                    }
                });
            }

            /** 早停条件：任一集合达到 {@link #MAX_TARGETS}（空中能秒挖的方块极少，基本等价于地面集合满）。 */
            private static boolean isScanSaturated(List<BlockPos> groundFound, List<BlockPos> airFound) {
                return groundFound.size() >= MAX_TARGETS || airFound.size() >= MAX_TARGETS;
            }

            private void apply(List<ChunkPos> scanned, List<BlockPos> groundFound, List<BlockPos> airFound) {
                scanning = false;
                ready = true;
                for (ChunkPos chunk : scanned) {
                    if (WorldUtils.isChunkLoaded(chunk.x, chunk.z)) scannedChunks.add(chunk);
                }
                merge(groundFound, true);
                merge(airFound, false);
            }

            private void merge(List<BlockPos> found, boolean onGround) {
                for (BlockPos pos : found) {
                    if (isFull(onGround)) break;
                    // 扫描期间方块可能已经变了
                    if (isValidTarget(pos, onGround)) tryAddTarget(pos, onGround);
                }
            }

            /** 区块内找到的方块按地面 / 空中分别追加，单区块不设上限；任一集合达到 {@link #MAX_TARGETS} 才停手。 */
            private void find(LevelChunk chunk, List<BlockPos> groundFound, List<BlockPos> airFound) {
                LevelChunkSection[] sections = chunk.getSections();
                ChunkPos chunkPos = chunk.getPos();
                for (int i = 0; i < sections.length; i++) {
                    LevelChunkSection section = sections[i];
                    if (section.hasOnlyAir()
                            || !section.maybeHas(
                                    state -> isEasyBreakState(state, true) || isEasyBreakState(state, false))) {
                        continue;
                    }
                    int baseY = (world.getMinSectionY() + i) << 4;
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                BlockState state = section.getBlockState(x, y, z);
                                boolean ground = isEasyBreakState(state, true);
                                boolean air = isEasyBreakState(state, false);
                                if (!ground && !air) continue;
                                BlockPos pos =
                                        new BlockPos(chunkPos.getMinBlockX() + x, baseY + y, chunkPos.getMinBlockZ() + z);
                                if (ground) groundFound.add(pos);
                                if (air) airFound.add(pos);
                                if (isScanSaturated(groundFound, airFound)) return;
                            }
                        }
                    }
                }
            }

            private boolean isEasyBreakState(BlockState state, boolean onGround) {
                return toolSet.isEasyBreak(state, onGround);
            }
        }

        /**
         * 工具集与挖掘状态的快照，用 equals 判断是否需要重建 {@link EasyBreakTargets}。
         * 按 grimAttributeSwapSimulation 分为两种实现，不同实现之间永不相等。
         */
        private abstract static class MiningToolSet {

            /** 只用于判断是否换了玩家，不参与 equals。 */
            final Player player;
            /** 背包里带 TOOL 组件的物品快照（保留哪些组件由子类决定，按此去重）；背包有非工具格子时另含空手。 */
            final Set<ItemStackSample> tools;
            /** 是否在水下（影响 SUBMERGED_MINING_SPEED）。是否在地面由调用方传入，分别缓存。 */
            final boolean isWater;

            final OptionalInt hasteLevel;
            final OptionalInt miningFatigueLevel;

            /** 属性快照（独立副本，后台扫描可安全读取），来源由子类决定。 */
            final AttributeMap attributes;
            /** 从 {@link #attributes} 取出的、挖掘速度计算用到的属性值，参与 equals。 */
            final double miningEfficiency;

            final double blockBreakSpeed;
            final double submergedMiningSpeed;

            /** {@link #tools} 按效率附魔从高到低排序，供判定时尽早命中；由 {@link #prepare} 生成，不参与 equals。 */
            private List<ItemStack> sortedTools;
            /** 与 {@link #sortedTools} 一一对应的属性快照；由 {@link #prepare} 生成，不参与 equals。 */
            private List<AttributeMap> sortedAttributes;

            /** onGround = true 的判定结果缓存。 */
            private final Map<BlockState, Boolean> groundCache = new ConcurrentHashMap<>();
            /** onGround = false 的判定结果缓存。 */
            private final Map<BlockState, Boolean> airCache = new ConcurrentHashMap<>();

            MiningToolSet(Player player, Set<ItemStackSample> tools, AttributeMap attributes) {
                this.player = player;
                this.tools = tools;
                this.isWater = player.isEyeInFluid(FluidTags.WATER);
                this.hasteLevel = WorldUtils.getHasteLevel(player);
                this.miningFatigueLevel = WorldUtils.getMiningFatigueLevel(player);
                this.attributes = attributes;
                this.miningEfficiency = attributes.getValue(Attributes.MINING_EFFICIENCY);
                this.blockBreakSpeed = attributes.getValue(Attributes.BLOCK_BREAK_SPEED);
                this.submergedMiningSpeed = attributes.getValue(Attributes.SUBMERGED_MINING_SPEED);
            }

            /** 每刻调用的快照：只采集参与比较的字段，不计算各工具的属性。 */
            static MiningToolSet capture(Player player, boolean attributeSwap) {
                return attributeSwap ? new ServerAttributeToolSet(player) : new PerToolAttributeToolSet(player);
            }

            /** 计算 {@code stack} 的挖掘速度时使用的属性，只在主线程的 {@link #prepare} 中调用。 */
            abstract AttributeMap attributesFor(ItemStack stack);

            /** 被采用时在主线程调用一次：排序工具并拍下各工具的属性快照，之后计算不再读取玩家。 */
            void prepare() {
                if (sortedTools != null) return;
                List<ItemStack> sorted = tools.stream()
                        .map(ItemStackSample::sample)
                        .sorted(Comparator.comparingInt((ItemStack stack) ->
                                        ItemStackUtils.getEnchantmentLevel(ItemStackUtils.getItemEnchant(stack), Enchantments.EFFICIENCY))
                                .reversed())
                        .toList();
                sortedAttributes = sorted.stream().map(this::attributesFor).toList();
                sortedTools = sorted;
            }

            /** 比较两种实现共有的字段；子类重写并先用 instanceof 限定为同一种实现。 */
            @Override
            public boolean equals(Object o) {
                return this == o
                        || o instanceof MiningToolSet other
                                && isWater == other.isWater
                                && hasteLevel.equals(other.hasteLevel)
                                && miningFatigueLevel.equals(other.miningFatigueLevel)
                                && Double.compare(miningEfficiency, other.miningEfficiency) == 0
                                && Double.compare(blockBreakSpeed, other.blockBreakSpeed) == 0
                                && Double.compare(submergedMiningSpeed, other.submergedMiningSpeed) == 0
                                && tools.equals(other.tools);
            }

            @Override
            public int hashCode() {
                return Objects.hash(
                        tools,
                        isWater,
                        hasteLevel,
                        miningFatigueLevel,
                        miningEfficiency,
                        blockBreakSpeed,
                        submergedMiningSpeed);
            }

            private float breakingDelta(BlockState state, int index, boolean onGround) {
                float speed = WorldUtils.getPlayerBlockBreakingSpeedWithCanMineMultiply(
                        sortedAttributes.get(index),
                        state,
                        sortedTools.get(index),
                        onGround,
                        isWater,
                        hasteLevel,
                        miningFatigueLevel);
                return WorldUtils.calcBlockBreakingDelta(state, speed);
            }

            /** 收集工具样本，{@code snapshot} 只保留影响挖掘速度的组件，避免挖一个方块掉一点耐久就重建工具集。 */
            static Set<ItemStackSample> collectTools(
                    Player player, Function<ItemStack, ItemStackSample> snapshot) {
                Set<ItemStackSample> tools = new HashSet<>();
                boolean hasEmpty = false;
                Inventory inventory = player.getInventory();
                // 主物品栏 + 副手，跳过护甲栏
                for (int i = 0; i < InventoryUtils.getPlayerInvSize(); i++) {
                    if (isArmorSlot(i)) continue;
                    ItemStack stack = inventory.getItem(i);
                    if (stack.get(DataComponents.TOOL) != null) {
                        tools.add(snapshot.apply(stack));
                    } else {
                        // 有非工具格子（含空格子）才可能空手挖，背包全是工具时不加空手
                        if (!hasEmpty) {
                            tools.add(ItemStackSample.EMPTY);
                            hasEmpty = true;
                        }
                    }
                }
                return tools;
            }

            boolean isEasyBreak(BlockState state, boolean onGround) {
                return onGround
                        ? groundCache.computeIfAbsent(state, s -> computeEasyBreak(s, true))
                        : airCache.computeIfAbsent(state, s -> computeEasyBreak(s, false));
            }

            private boolean computeEasyBreak(BlockState state, boolean onGround) {
                if (state.isAir() || state.liquid() || state.getBlock().defaultDestroyTime() < 0) return false;
                // 效率高的工具在前，命中即返回
                if (state.isAir() && state.getBlock().defaultDestroyTime() <= 0) {
                    return false;
                }
                boolean hasNo = false;
                boolean hasYes = false;
                int idx = 0;
                for (; idx < sortedTools.size(); ++idx) {
                    if (breakingDelta(state, idx, onGround) >= 1.0F) {
                        hasYes = true;
                        break;
                    } else {
                        hasNo = true;
                    }
                }
                if (!hasYes) {
                    return false;
                }
                if (!hasNo) {
                    for (var ii = sortedTools.size() - 1; ii > idx; --ii) {
                        if (breakingDelta(state, ii, onGround) < 1.0F) {
                            hasNo = true;
                            break;
                        }
                    }
                }
                return hasNo;
            }
        }

        /** 非 swap：每个工具按“换到主手之后”的属性计算；工具的效率附魔、属性修饰符或护甲增益变化时重建。 */
        private static final class PerToolAttributeToolSet extends MiningToolSet {
            PerToolAttributeToolSet(Player player) {
                // 空手属性快照：主副手清空，即只含护甲等其他装备的增益
                super(
                        player,
                        collectTools(player, PerToolAttributeToolSet::snapshotTool),
                        attributesWithMainHand(player, ItemStack.EMPTY));
            }

            @Override
            AttributeMap attributesFor(ItemStack stack) {
                // 与空手快照同口径：副手清空，主手换成该工具
                return attributesWithMainHand(player, stack);
            }

            @Override
            public boolean equals(Object o) {
                return o instanceof PerToolAttributeToolSet && super.equals(o);
            }

            @Override
            public int hashCode() {
                return super.hashCode();
            }

            private static AttributeMap attributesWithMainHand(Player player, ItemStack stack) {
                return AttributeUtils.getAttributeWith(
                        player, Map.of(EquipmentSlot.MAINHAND, stack, EquipmentSlot.OFFHAND, ItemStack.EMPTY));
            }

            /**
             * 生成工具快照：只继承物品类型、TOOL 组件、ATTRIBUTE_MODIFIERS 组件与效率附魔等级，
             * 避免耐久、名称、其他附魔等无关组件变动导致工具集重建。
             */
            static ItemStackSample snapshotTool(ItemStack stack) {
                ItemStack snapshot = new ItemStack(stack.getItem());
                snapshot.set(DataComponents.TOOL, stack.get(DataComponents.TOOL));
                // set(null) 等价于移除，与原物品保持一致
                snapshot.set(DataComponents.ATTRIBUTE_MODIFIERS, stack.get(DataComponents.ATTRIBUTE_MODIFIERS));
                int efficiency = ItemStackUtils.getEnchantmentLevel(
                        ItemStackUtils.getItemEnchant(stack), Enchantments.EFFICIENCY);
                if (efficiency > 0) {
                    ItemEnchantments.Mutable enchantments = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                    enchantments.set(
                            ItemStackUtils.registry()
                                    .lookupOrThrow(Registries.ENCHANTMENT)
                                    .getOrThrow(Enchantments.EFFICIENCY),
                            efficiency);
                    ItemStackUtils.setEnchantment(snapshot, enchantments.toImmutable());
                }
                return new ItemStackSample(snapshot);
            }
        }

        /**
         * swap：所有工具共用服务端最近同步的属性（与 Grim 的属性快照一致），工具自身只贡献 TOOL 组件。
         * 手持物变化并同步后属性就会变，因此重建会比较频繁。
         */
        private static final class ServerAttributeToolSet extends MiningToolSet {
            ServerAttributeToolSet(Player player) {
                super(player, collectTools(player, ServerAttributeToolSet::snapshotTool), copyServerAttributes());
            }

            @Override
            AttributeMap attributesFor(ItemStack stack) {
                return attributes;
            }

            @Override
            public boolean equals(Object o) {
                return o instanceof ServerAttributeToolSet && super.equals(o);
            }

            @Override
            public int hashCode() {
                return super.hashCode();
            }

            /** 原容器会在主线程收包时原地修改，必须复制后才能交给后台扫描。 */
            private static AttributeMap copyServerAttributes() {
                AttributeMap copy = new AttributeMap(DefaultAttributes.getSupplier(EntityTypes.PLAYER));
                copy.assignAllValues(PlayerStateManager.INSTANCE.lastServerAttributeContainer);
                return copy;
            }

            /** 效率附魔和属性修饰符在这种模式下不影响结果，只保留物品类型与 TOOL 组件。 */
            static ItemStackSample snapshotTool(ItemStack stack) {
                ItemStack snapshot = new ItemStack(stack.getItem());
                snapshot.set(DataComponents.TOOL, stack.get(DataComponents.TOOL));
                return new ItemStackSample(snapshot);
            }
        }
    }

    public static enum Mode implements ConfigEnum {
        NO_BYPASS,
        BYPASS_GRIM_LEGIT,
        BYPASS_GRIM_BAD_PACKETS,
        GRIM_NEW_STRICT;

        public boolean hasAc() {
            return this != NO_BYPASS;
        }

        @Override
        public String getConfigEnumType() {
            return "fast_break_bypass_mode";
        }
    }
}