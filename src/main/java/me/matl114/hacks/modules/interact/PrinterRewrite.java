package me.matl114.hacks.modules.interact;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.datafixers.util.Pair;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.events.Event;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.QueueMine;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.SimilarBlockUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.Holder;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.config.PrimitiveList;
import me.matl114.hacks.utils.config.PrimitiveMap;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hooks.LitematicaHooks;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.util.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.PumpkinBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec2;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.RenderUtils;

public class PrinterRewrite extends BaseModule {
    public final ModulePath blockRotate = makePath(Configs.INTERACT_CONFIG, "block-rotate");
    public final ModulePath litematicaPrinterRewrite = blockRotate.add("litematica-printer-rewrite");

    public PrinterRewrite() {
        super("Printer");
        bindFlag(enable);
    }

    public final FlagRef enable =
            flagBuilder(litematicaPrinterRewrite.add("enable")).build();

    public final KeyBindRef hotkey = moduleEntry(
                    litematicaPrinterRewrite.add("hotkey"), new MultiKeyBind(), litematicaPrinterRewrite.add("enable"))
            .build();

    public final EnumRef<LegalInteractMode> mode = builder(
                    litematicaPrinterRewrite.add("mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.DELAY_MOVEMENT)
            .build();

    public final NBTRef<PlaceOption> placeOption = builder(litematicaPrinterRewrite.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final IntRef delay = builder(litematicaPrinterRewrite.add("delay"), IntRef.TYPE)
            .defaultValue(5)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef mul = builder(litematicaPrinterRewrite.add("multiply"), IntRef.TYPE)
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef returnBlock =
            flagBuilder(litematicaPrinterRewrite.add("ghost-hand-swap-back")).build();

    public final FlagRef autoSneak = builder(litematicaPrinterRewrite.add("auto-sneak"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef supportWater = builder(litematicaPrinterRewrite.add("support-water-place"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef useIce = flagBuilder(litematicaPrinterRewrite.add("use-ice-to-form-water"))
            .show(supportWater::get)
            .build();

    public final FlagRef supportReplace = builder(litematicaPrinterRewrite.add("support-replace-block"), Boolean.class)
            .defaultValue(true)
            .build();

    public final NBTRef<AnimationOption> swingHand = builder(
                    litematicaPrinterRewrite.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();

    public final FlagRef similarPrint =
            flagBuilder(litematicaPrinterRewrite.add("similar-print")).build();

    public final FlagRef canReplaceBlock =
            flagBuilder(litematicaPrinterRewrite.add("can-replace-block")).build();

    public final NBTRef<PrimitiveMap<Holder<Block>, PrimitiveList<Holder<Block>>>> replacingBlock = builder(
                    litematicaPrinterRewrite.add("replacing-block"),
                    PrimitiveMap.<Holder<Block>, PrimitiveList<Holder<Block>>>classType())
            .defaultValue(new PrimitiveMap<>(
                    NBTTypes.HOLDER_TYPE.cast(),
                    NBTTypes.PRIMITIVE_LIST_TYPE.cast(),
                    Map.of(),
                    Holder.of(BuiltInRegistries.BLOCK, null),
                    new PrimitiveList<>(NBTTypes.HOLDER_TYPE.cast(), List.of(), Holder.of(BuiltInRegistries.BLOCK, null))))
            .show(canReplaceBlock::get)
            .build();

    public List<Vec3i> blocksSeq = new ArrayList<>();

    public void updateBlocks(double i) {
        blocksSeq = new ArrayList<>();
        List<Vec3i> list = new ArrayList<>();
        int range = (int) i;
        for (var y = -range; y <= range; ++y) {
            for (var z = -range; z <= range; ++z) {
                list.add(new Vec3i(y, 0, z));
            }
        }
        list.sort(Comparator.comparingDouble(v -> v.getX() * v.getX() + v.getZ() * v.getZ()));
        for (var x = -range; x <= range; ++x) {
            for (var p : list) {
                blocksSeq.add(new Vec3i(p.getX(), x, p.getZ()));
            }
        }
    }

    public final DoubleRef interactRangeOverride = builder(litematicaPrinterRewrite.add("range"), DoubleRef.TYPE)
            .defaultValue(5.0D)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .updateListener(this::updateBlocks)
            .build();

    public final FlagRef render = builder(litematicaPrinterRewrite.add("render"), Boolean.class)
            .defaultValue(true)
            .build();
    public final NBTRef<WrapColor> renderSuccessColor = builder(
                    litematicaPrinterRewrite.add("render-success-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.GREEN)))
            .build();

    public final NBTRef<WrapColor> renderFailColor = builder(
                    litematicaPrinterRewrite.add("render-fail-color"), WrapColor.class)
            .defaultValue(new WrapColor((Color.RED)))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onPreInputEvent);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(WidgetUtils.withCondition(
                factory.createTitle("widget.queue-mine.mine.use-argument", 0, dblank, dx, dy),
                () -> supportWater.get() && useIce.get()));
        acceptor.accept(factory.createTitle("widget.block-rotate.yaw-deceive.use-argument", 0, dblank, dx, dy));
    }

    int countDown;
    final RenderCollector<AABB> drawOutlines = RenderCollectors.createBoxCollector(true, false, false);
    boolean needSneak = false;
    boolean drainWater = false;
    Set<BlockPos> desyncWaitBlocks = new HashSet<>();
    Map<Integer, BlockPos> waterBlocks = new HashMap<>();

    public void tickDesyncWaitBlocks() {
        var actionManager = SequencedActionManager.INSTANCE;
        var blockIter = desyncWaitBlocks.iterator();
        while (blockIter.hasNext()) {
            BlockPos pos = blockIter.next();
            if (!actionManager.isWaitingBlockPlaceResponse(pos) && !actionManager.isWaitingBlockResponse(pos)) {
                blockIter.remove();
            }
        }
        var waterIter = waterBlocks.entrySet().iterator();
        while (waterIter.hasNext()) {
            var entry = waterIter.next();
            if (entry.getKey() <= actionManager.getMaxAckSeq()) {
                waterIter.remove();
            }
        }
    }

    public void onPreInputEvent() {
        if (++countDown >= delay.get() && PlayerStateManager.INSTANCE.canSendInteractPacket()) {
            countDown = 0;
        } else {
            return;
        }
        int initialHotbarSlot = InventoryUtils.getSelectedSlot();
        tickDesyncWaitBlocks();
        drawOutlines.clear();
        if (enable.get() && checkInteract() && LitematicaHooks.getInstance().isEnabled()) {
            Level litematicaWorld = LitematicaHooks.getInstance().getSchematicWorld();
            BlockPos posStanding = mc.player.getOnPos();
            BlockPos posCenter = posStanding.offset(0, 1, 0);
            int multiply = ((DisablerManager.INSTANCE.isMultiRotPlaceCheckDisabled(
                            mode.get().canMultiRotPlace())))
                    ? mul.get()
                    : 1;
            int placeCount = 0;
            for (var offset : blocksSeq) {
                if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                    break;
                }
                BlockPos checkPos = posCenter.offset(offset);
                if (LitematicaHooks.getInstance().isPositionWithinRange(checkPos)) {
                    BlockState state = litematicaWorld.getBlockState(checkPos);
                    if (!state.isAir()) {
                        BlockState clientState = mc.level.getBlockState(checkPos);
                        if (isManualReplacement(state.getBlock(), clientState.getBlock())
                                || (similarPrint.get()
                                        && SimilarBlockUtils.isSimilarBlock(
                                                clientState.getBlock(), state.getBlock()))) {
                            state = SimilarBlockUtils.copyProperties(state, clientState.getBlock());
                        }
                        if (supportReplace.get()
                                && clientState != state
                                && !clientState.isAir()
                                && !clientState.liquid()
                                && !clientState.canBeReplaced()
                                && !desyncWaitBlocks.contains(checkPos)
                                && canBeReplaceTo(clientState, state)) {
                            if (doMultiReplace(checkPos, clientState, state)) {
                                placeCount++;
                                if (placeCount >= multiply) {
                                    break;
                                }
                            }
                        }
                        if (supportWater.get()
                                && clientState != state
                                && ((clientState.isAir()
                                                && (state.liquid()
                                                        //#if MC >= 260400
                                                        //$$ || state.getFluidState().isSourceOfType(Fluids.WATER)))
                                                        //#else
                                                        || state.getFluidState().getType() == Fluids.WATER))
                                                        //#endif
                                        || (clientState.getBlock() == state.getBlock()
                                                && clientState.getFluidState() != state.getFluidState()))
                                && !desyncWaitBlocks.contains(checkPos)
                                && !isWaitingWaterBucketAt(checkPos)) {
                            // fluid state change
                            FluidState fluidState = clientState.getFluidState();
                            FluidState targetState = state.getFluidState();
                            // place only source to empty state
                            //#if MC >= 260400
                            //$$ // 26.4.1 的源/流动由 FluidState 的 SOURCE 属性区分，Fluids.WATER/LAVA 同时涵盖源与流动状态。
                            //$$ boolean fluidReplaceable = fluidState.getType() == Fluids.EMPTY
                            //$$         || ((fluidState.getType() == Fluids.WATER || fluidState.getType() == Fluids.LAVA)
                            //$$                 && !fluidState.isSource());
                            //$$ boolean targetIsSource = targetState.isSourceOfType(Fluids.WATER)
                            //$$         || targetState.isSourceOfType(Fluids.LAVA);
                            //#else
                            boolean fluidReplaceable = fluidState.getType() == Fluids.EMPTY
                                    || fluidState.getType() == Fluids.FLOWING_WATER
                                    || fluidState.getType() == Fluids.FLOWING_LAVA;
                            boolean targetIsSource = targetState.getType() == Fluids.LAVA
                                    || targetState.getType() == Fluids.WATER;
                            //#endif
                            if (fluidReplaceable && targetIsSource) {
                                if (doLiquidPlace(checkPos, state)) {
                                    placeCount += 1;
                                    if (placeCount >= multiply) {
                                        break;
                                    }
                                    continue;
                                }
                            }
                        }
                        if (!state.liquid()
                                && (clientState.isAir() || clientState.liquid() || clientState.canBeReplaced())
                                && clientState != state) {
                            // do place
                            if (doPlace(checkPos, state, placeOption.get())) {
                                placeCount += 1;
                                if (placeCount >= multiply) {
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (needSneak) {
            needSneak = false;
            if (autoSneak.get()) {
                PlayerInputManager.INSTANCE.addSneakModifier(0, true, Math.max(delay.get() - 1, 0), 1);
            }
        }
        if (drainWater) {
            tickTryDrainWater();
        }
        if (returnBlock.get() && InventoryUtils.getSelectedSlot() != initialHotbarSlot) {
            InvExtra.INSTANCE.pushHotbarRestoreAfterTick(initialHotbarSlot);
        }
    }

    public int supplyBlocks(Block needBlock) {
        Item needItem = needBlock.asItem();
        if (needItem == Items.AIR) return -1;
        var entry = InventoryUtils.findPlayerItem((item) -> item.getItem() == needItem, false, false);
        return entry == null ? -1 : entry.index();
    }

    public int supplyLiquid(Fluid fluid) {
        Item item = fluid == Fluids.WATER ? Items.WATER_BUCKET : (fluid == Fluids.LAVA ? Items.LAVA_BUCKET : null);
        if (item == null) return -1;
        var entry = InventoryUtils.findPlayerItem((itemStack) -> itemStack.getItem() == item, false, false);
        return entry == null ? -1 : entry.index();
    }

    private List<Block> getManualReplacements(Block target) {
        if (!canReplaceBlock.get()) {
            return List.of();
        }
        for (var entry : replacingBlock.get().map().entrySet()) {
            if (entry.getKey().entry() == target) {
                return entry.getValue().list().stream()
                        .map(Holder::entry)
                        .filter(block -> block != null && block != target && block != Blocks.AIR)
                        .toList();
            }
        }
        return List.of();
    }

    private boolean isManualReplacement(Block target, Block placed) {
        return canReplaceBlock.get()
                && target != placed
                && getManualReplacements(target).contains(placed);
    }

    public void putCanNotPlace(BlockPos pos) {
        //        placeFailureBlocks.add(pos);
        drawOutlines.submit(MathUtils.getBlockBox(pos), renderFailColor.get().withAlpha(255));
    }

    public void putSuccessPlace(BlockPos pos) {
        //        placeSuccessBlocks.add(pos);
        drawOutlines.submit(MathUtils.getBlockBox(pos), renderSuccessColor.get().withAlpha(255));
    }

    public boolean doPlace(BlockPos pos, BlockState targetState, PlaceOption placeOption) {
        Block needBlock = targetState.getBlock();
        if (needBlock instanceof CandleCakeBlock) {
            needBlock = Blocks.CAKE;
        } else if (needBlock instanceof FlowerPotBlock flowerPotBlock && flowerPotBlock.getPotted() != Blocks.AIR) {
            needBlock = Blocks.FLOWER_POT;
        }
        int idx = supplyBlocks(needBlock);
        if (idx == -1) {
            Block originalBlock = needBlock;
            for (Block variant : getManualReplacements(originalBlock)) {
                int variantIdx = supplyBlocks(variant);
                if (variantIdx != -1) {
                    needBlock = variant;
                    targetState = SimilarBlockUtils.copyProperties(targetState, variant);
                    idx = variantIdx;
                    break;
                }
            }
            if (idx == -1 && similarPrint.get()) {
                for (Block variant : SimilarBlockUtils.getSimilarBlocks(originalBlock)) {
                    int variantIdx = supplyBlocks(variant);
                    if (variantIdx != -1) {
                        needBlock = variant;
                        targetState = SimilarBlockUtils.copyProperties(targetState, variant);
                        idx = variantIdx;
                        break;
                    }
                }
            }
            if (idx == -1) {
                putCanNotPlace(pos);
                return false;
            }
        }
        var result =
                InteractionTasks.createSpecificStateHitResult(mc.player.getNearestViewDirection(), pos, targetState, placeOption);

        // add placement collision check
        if (result != null
                && InteractExtra.INSTANCE.isWithinInteractRange(
                        mc.player.position(), result.val().getBlockPos())
                && InteractUtils.getBlockPlacement(needBlock, mc.player, mc.level, result.val()) != null) {
            // 上一次放置仍在等服务器回应时，重复点同一个位置只会白丢一次放置
            BlockPos placementPos = needBlock.asItem() instanceof BlockItem blockItem
                    ? InteractUtils.getCurrentPlacePos(blockItem, mc.player, result.val())
                    : null;
            if (placementPos != null && desyncWaitBlocks.contains(placementPos)) {
                return false;
            }
            if (result.flag()) {
                needSneak = true;

                if (!InteractUtils.canInteractAndPlace(mc.player, result)) {
                    putCanNotPlace(pos);
                    return false;
                }
            }
            if (!InteractionTasks.canHandleInteract(mode.get(), result.val())) {
                putCanNotPlace(pos);
                return false;
            }
            if (InvExtra.INSTANCE.swapItemToHotbarCache(idx) == null) {
                putCanNotPlace(pos);
                return false;
            }
            if (!BlockRotate.INSTANCE
                    .handleYawDeceivePlace(
                            mode.get(),
                            result.val(),
                            InteractionHand.MAIN_HAND,
                            targetState,
                            swingHand.get().swing())
                    .isSuccess()) {
                putCanNotPlace(pos);
                return false;
            }
            putSuccessPlace(pos);
            return true;
        } else {
            putCanNotPlace(pos);
            return false;
        }
    }

    public boolean doLiquidPlace(BlockPos pos, BlockState targetState) {
        FluidState fluidState = targetState.getFluidState();
        //#if MC >= 260400
        //$$ boolean isSourceWater = fluidState.isSourceOfType(Fluids.WATER);
        //$$ boolean isSourceLava = fluidState.isSourceOfType(Fluids.LAVA);
        //#else
        boolean isSourceWater = fluidState.getType() == Fluids.WATER;
        boolean isSourceLava = fluidState.getType() == Fluids.LAVA;
        //#endif
        // fill source
        BlockState clientState = mc.level.getBlockState(pos);
        if (useIce.get()
                && isSourceWater
                && (clientState.isAir() || clientState.liquid() || clientState.canBeReplaced())) {
            var actionManager = SequencedActionManager.INSTANCE;
            int previousSequence = actionManager.lastBlockPlace == null ? -1 : actionManager.lastBlockPlace.index();
            if (doPlace(pos, Blocks.ICE.defaultBlockState(), placeOption.get())) {
                if (DisablerManager.INSTANCE.flushACPlaceBreakQueue()) {
                    QueueMine.INSTANCE.sumitMine(pos);
                } else {
                    Tasks.scheduleDelayedPre(
                            () -> {
                                QueueMine.INSTANCE.sumitMine(pos);
                            },
                            0);
                }

                desyncWaitBlocks.add(pos);
                return true;
            }
        }
        if (isSourceWater || isSourceLava) {
            int item = supplyLiquid(fluidState.getType());
            if (item == -1) {
                putCanNotPlace(pos);
                if (isSourceWater) {
                    drainWater = true;
                }
                return false;
            }
            boolean suc = false;
            FlagEntry<Vec2> rotation =
                    InteractionTasks.createLiquidPlacementRaycast(mc.player.getEyePosition(), pos, targetState);
            if (rotation == null) {
                putCanNotPlace(pos);
                return false;
            }
            if (rotation.flag() == mc.player.isShiftKeyDown()) {
                var rot = rotation.val();

                if (InvExtra.INSTANCE.swapItemToHotbarCache(item) != null) {
                    InteractionTasks.interactItem(
                            InteractionHand.MAIN_HAND, rot.x, rot.y, true, swingHand.get().swing());
                    suc = true;
                    waterBlocks.put(mc.level.getBlockStatePredictionHandler().currentSequenceNr, pos);
                }
            }
            if (suc) {
                putSuccessPlace(pos);
            } else {
                putCanNotPlace(pos);
            }
            if (rotation.flag()) {
                needSneak = true;
            }
            return suc;
        }
        return false;
    }

    public boolean canBeReplaceTo(BlockState fromState, BlockState toState) {
        return InteractUtils.canBeReplaceTo(fromState, toState);
    }

    private boolean isWaitingWaterBucketAt(BlockPos pos) {
        var actionManager = SequencedActionManager.INSTANCE;
        return waterBlocks.entrySet().stream()
                .anyMatch(entry ->
                        entry.getValue().equals(pos) && actionManager.isWaitingItemUseResponse(entry.getKey()));
    }

    private boolean isDesyncStateInteractTransition(BlockState currentState, BlockState targetState) {
        if (currentState == null || targetState == null) return false;
        Block currentBlock = currentState.getBlock();
        Block targetBlock = targetState.getBlock();
        if (currentBlock instanceof NoteBlock) {
            return true;
        }
        if (currentBlock instanceof LeverBlock) {
            return true;
        }
        if (currentBlock instanceof ButtonBlock) {
            return true;
        }
        if (currentBlock instanceof CandleBlock
                && targetBlock instanceof CandleBlock
                && currentState.getValue(CandleBlock.LIT)
                && targetState.equals(currentState.setValue(CandleBlock.LIT, false))) {
            return true;
        }
        if (currentBlock instanceof CandleBlock
                && targetBlock instanceof CandleBlock
                && !currentState.getValue(CandleBlock.LIT)
                && !currentState.getValue(CandleBlock.WATERLOGGED)
                && targetState.equals(currentState.setValue(CandleBlock.LIT, true))) {
            return true;
        }
        if (currentBlock instanceof CakeBlock && targetBlock instanceof CakeBlock) {
            return true;
        }
        if (currentBlock instanceof CakeBlock && targetBlock instanceof CandleCakeBlock) {
            return true;
        }
        if (currentBlock instanceof CandleCakeBlock && targetBlock instanceof CakeBlock) {
            return true;
        }
        return false;
    }

    private boolean isStackedPlacementTransition(BlockState currentState, BlockState targetState) {
        if (currentState == null || targetState == null) return false;
        if (!currentState.is(targetState.getBlock())) return false;
        Block block = currentState.getBlock();
        if (block instanceof SlabBlock) {
            return currentState.getValue(SlabBlock.TYPE) != SlabType.DOUBLE
                    && targetState.getValue(SlabBlock.TYPE) == SlabType.DOUBLE;
        }
        if (block instanceof SnowLayerBlock) {
            return currentState.getValue(SnowLayerBlock.LAYERS) < targetState.getValue(SnowLayerBlock.LAYERS);
        }
        if (block instanceof CandleBlock) {
            return currentState.getValue(CandleBlock.CANDLES) < targetState.getValue(CandleBlock.CANDLES);
        }
        if (block instanceof SeaPickleBlock) {
            return currentState.getValue(SeaPickleBlock.PICKLES) < targetState.getValue(SeaPickleBlock.PICKLES);
        }
        if (block instanceof FlowerBedBlock) {
            return currentState.getValue(FlowerBedBlock.AMOUNT) < targetState.getValue(FlowerBedBlock.AMOUNT);
        }
        if (block instanceof LeafLitterBlock) {
            return currentState.getValue(LeafLitterBlock.AMOUNT) < targetState.getValue(LeafLitterBlock.AMOUNT);
        }
        return false;
    }

    private BlockHitResult createStateInteractHitResult(BlockPos pos) {
        Vec2 rot = EntityUtils.rotationToPitchYaw(
                Vec3.atCenterOf(pos).subtract(mc.player.getEyePosition()).normalize());
        Direction side = EntityUtils.pitchYawToDirection(rot).getOpposite();
        return new BlockHitResult(Vec3.atCenterOf(pos), side, pos, false);
    }

    private int supplyInteractionItem(BlockState currentState, BlockState targetState) {
        if (currentState == null || targetState == null) return -2;
        Block currentBlock = currentState.getBlock();
        Block targetBlock = targetState.getBlock();

        if (currentBlock instanceof RespawnAnchorBlock
                && targetBlock instanceof RespawnAnchorBlock
                && currentState.getValue(RespawnAnchorBlock.CHARGE) < targetState.getValue(RespawnAnchorBlock.CHARGE)) {
            var entry = InventoryUtils.findPlayerItem(stack -> stack.is(Items.GLOWSTONE), false, false);
            return entry == null ? -1 : entry.index();
        }
        if (currentBlock instanceof CandleBlock
                && targetBlock instanceof CandleBlock
                && !currentState.getValue(CandleBlock.LIT)
                && targetState.getValue(CandleBlock.LIT)) {
            var entry = InventoryUtils.findPlayerItem(
                    stack -> stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.FIRE_CHARGE), false, false);
            return entry == null ? -1 : entry.index();
        }
        if (currentBlock instanceof PumpkinBlock && targetBlock == Blocks.CARVED_PUMPKIN) {
            var entry = InventoryUtils.findPlayerItem(stack -> stack.is(Items.SHEARS), false, false);
            return entry == null ? -1 : entry.index();
        }
        if (currentBlock instanceof FlowerPotBlock fromPot && targetBlock instanceof FlowerPotBlock targetPot) {
            if (fromPot.getPotted() == Blocks.AIR && targetPot.getPotted() != Blocks.AIR) {
                Item item = targetPot.getPotted().asItem();
                if (item == Items.AIR) return -1;
                var entry = InventoryUtils.findPlayerItem(stack -> stack.is(item), false, false);
                return entry == null ? -1 : entry.index();
            }
            return -2;
        }
        if (currentBlock instanceof CakeBlock && targetBlock instanceof CandleCakeBlock) {
            Item item = targetBlock.asItem();
            if (item == Items.AIR) return -1;
            var entry = InventoryUtils.findPlayerItem(stack -> stack.is(item), false, false);
            return entry == null ? -1 : entry.index();
        }
        return -2;
    }

    public boolean doMultiReplace(BlockPos pos, BlockState currentState, BlockState targetState) {
        Pair<BlockState, Predicate<ItemStack>> nextStepState =
                InteractUtils.getNextInteractionStep(currentState, targetState).stream()
                        .findAny()
                        .orElse(null);
        if (nextStepState != null) {
            BlockState nextBlockState = nextStepState.getFirst();
            Predicate<ItemStack> needStack = nextStepState.getSecond();
            // self replacement
            var re = InventoryUtils.findPlayerItem(needStack, false, true);
            if (re != null) {
                FlagEntry<BlockHitResult> hitResult;
                if (nextBlockState.getBlock() == currentState.getBlock() && !needStack.test(ItemStack.EMPTY)) {
                    hitResult = InteractionTasks.createSpecificStateHitResult(pos, targetState, placeOption.get());
                } else {
                    hitResult = new FlagEntry<>(false, InteractionTasks.createHitResult(pos, mc.player.position()));
                }
                if (InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                    if (!InteractionTasks.canHandleInteract(mode.get(), hitResult.val())) {
                        putCanNotPlace(pos);
                        return false;
                    }
                    if (InvExtra.INSTANCE.swapItemToHotbarCache(re.index()) != null) {
                        InteractResult result = BlockRotate.INSTANCE.handleYawDeceivePlace(
                                mode.get(),
                                hitResult.val(),
                                InteractionHand.MAIN_HAND,
                                targetState,
                                swingHand.get().swing());
                        if (!result.isSuccess()) {
                            putCanNotPlace(pos);
                            return false;
                        }
                        putSuccessPlace(pos);
                        if (isDesyncStateInteractTransition(currentState, targetState)) {
                            desyncWaitBlocks.add(pos);
                        }
                        return true;
                    }
                    putCanNotPlace(pos);
                } else {
                    putCanNotPlace(pos);
                }
            } else {
                putCanNotPlace(pos);
            }
        }
        return false;
    }

    public void tickTryDrainWater() {}

    public void onRender(Event<Render3D> event) {
        PoseStack stack = event.context().stack();
        if (enable.get() && render.get()) {
            RenderUtils.startDrawVirtual(stack);
            try {
                drawOutlines.render3D(stack, event.context().partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(stack);
            }
        }
    }
}
