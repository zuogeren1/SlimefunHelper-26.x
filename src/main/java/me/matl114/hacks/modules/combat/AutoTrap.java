package me.matl114.hacks.modules.combat;

import java.util.*;
import me.matl114.events.Listener;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.entity.Predictor;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.MathUtils;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class AutoTrap extends BaseModule {
    public AutoTrap() {
        super("AutoTrap");
        bindFlag(enable);
    }

    private int tryChargeCrawlGate(BlockPos headPos, BlockPos feetPos) {
        for (Direction direction : Direction.values()) {
            BlockPos neighborPos = headPos.relative(direction);
            BlockState neighborState = mc.level.getBlockState(neighborPos);
            if (neighborState.is(Blocks.REDSTONE_BLOCK)
                    || neighborState.is(Blocks.REDSTONE_TORCH)
                    || neighborState.is(Blocks.REDSTONE_WALL_TORCH)
                    || mc.level.getSignal(neighborPos, direction.getOpposite()) > 0) {
                return 0;
            }
        }
        int searchSize = ghostHand.get().getSearchSize(offhand.get());
        if (autoCrawlTorchCharge.get()) {
            IndexEntry<ItemStack> torch =
                    InventoryUtils.findPlayerItem(stack -> stack.is(Items.REDSTONE_TORCH), searchSize, true, false);
            BlockPos supportPos = feetPos.below();
            if (torch != null
                    && mc.level.getBlockState(feetPos).canBeReplaced()
                    && InteractUtils.canBlockPlace(mc.player, feetPos, Blocks.REDSTONE_TORCH.defaultBlockState())
                    && (placeOption.get().positionPlace()
                            || InteractionTasks.checkPositionPlace(supportPos, Direction.UP, mc.player.position()))) {
                BlockHitResult hitResult =
                        new BlockHitResult(Vec3.atCenterOf(feetPos).add(0, -0.5, 0), Direction.UP, supportPos, false);
                if (InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), supportPos)
                        && InteractionTasks.canHandleInteract(mode.get(), hitResult)) {
                    return placeCrawlCharge(torch, hitResult);
                }
            }
        }
        if (autoCrawlRedstoneBlockCharge.get()) {
            IndexEntry<ItemStack> redstoneBlock =
                    InventoryUtils.findPlayerItem(stack -> stack.is(Items.REDSTONE_BLOCK), searchSize, true, false);
            if (redstoneBlock == null) {
                return 0;
            }
            for (Direction direction : Direction.values()) {
                BlockPos placePos = headPos.relative(direction);
                if (!mc.level.getBlockState(placePos).canBeReplaced()
                        || !InteractUtils.canBlockPlace(mc.player, placePos, Blocks.REDSTONE_BLOCK.defaultBlockState())) {
                    continue;
                }
                FlagEntry<BlockHitResult> hitResult =
                        InteractionTasks.getPlaceSupportingResult(placePos, placeOption.get());
                if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)
                        || !InteractExtra.INSTANCE.isWithinInteractRange(
                                mc.player.position(), hitResult.val().getBlockPos())
                        || !InteractionTasks.canHandleInteract(mode.get(), hitResult.val())) {
                    continue;
                }
                return placeCrawlCharge(redstoneBlock, hitResult.val());
            }
        }
        return 0;
    }

    private int placeCrawlCharge(IndexEntry<ItemStack> supply, BlockHitResult hitResult) {
        boolean handIsOffhand = offhand.get() || supply.index() == 40;
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(supply.index(), handIsOffhand, ghostHand.get());
        if (callback == null) {
            return 0;
        }
        boolean completed = InteractionTasks.handlePlaceMode(
                        mode.get(),
                        hitResult,
                        handIsOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND,
                        swingHand.get().swing())
                .isFinished();
        InteractionTasks.finishInteractGhostHand(mode.get(), callback);
        return completed ? 1 : 0;
    }

    public final ModulePath root = makePath(Configs.COMBAT_CONFIG, "combat-utils.auto-trap");
    public final FlagRef enable = flagBuilder(root.addEnable()).build();
    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();
    public final DoubleRef interactRange = doubleBuilder(root.add("interact-range"))
            .defaultValue(4.5D)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .build();
    public final DoubleRef targetRange = doubleBuilder(root.add("target-range"))
            .defaultValue(10.0D)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .build();
    public final IntRef delay = intBuilder(root.add("delay"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();
    public final IntRef multiply = intBuilder(root.add("multiply"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();
    public final EnumRef<LegalInteractMode> mode = builder(root.add("mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.DELAY_MOVEMENT)
            .build();
    public final NBTRef<PlaceOption> placeOption = builder(root.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();
    public final FlagRef offhand = flagBuilder(root.add("offhand-enable")).build();
    public final FlagRef footPlate = flagBuilder(root.add("foot-plate")).build();
    public final FlagRef foot = flagBuilder(root.add("foot")).build();
    public final FlagRef ceiling = flagBuilder(root.add("ceiling")).build();
    public final FlagRef headAroundStanding =
            flagBuilder(root.add("head-around-standing")).build();
    public final FlagRef headAroundCrawling =
            flagBuilder(root.add("head-around-crawling")).build();
    public final FlagRef scaffold = flagBuilder(root.add("scaffold")).build();

    public final FlagRef useWhiteList = flagBuilder(root.add("use-white-list")).build();
    public final NBTRef<EntrySet<Item>> whiteList = builder(root.add("white-list"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, List.of(Items.OBSIDIAN)))
            .build();
    public final FlagRef onlyBlastResistance = builder(root.add("only-blast-resistance"), Boolean.class)
            .defaultValue(true)
            .build();
    public final EnumRef<MultiTaskMode> eatingAbort = builder(root.add("using-item-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();
    public final EnumRef<GhostHandMode> ghostHand = builder(root.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();
    public final NBTRef<AnimationOption> swingHand = builder(root.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();
    public final ModulePath autoCrawlConfig = root.add("auto-crawl");
    public final FlagRef autoCrawl = flagBuilder(autoCrawlConfig.addEnable()).build();
    public final KeyBindRef hotkey2 = moduleEntry(
                    autoCrawlConfig.addHotkey(), new MultiKeyBind(), autoCrawlConfig.addEnable())
            .build();
    public final FlagRef autoCrawlZeroTickInteract =
            flagBuilder(autoCrawlConfig.add("zero-tick-interact")).build();
    public final FlagRef autoCrawlTorchCharge =
            flagBuilder(autoCrawlConfig.add("torch-charge")).build();
    public final FlagRef autoCrawlRedstoneBlockCharge =
            flagBuilder(autoCrawlConfig.add("redstone-block-charge")).build();
    private int delayTicks;

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreHandleInputEvents(), this::onInput);
    }

    private void onInput() {
        if (!checkInteract()) {
            return;
        }

        if (eatingAbort.get().isMultiTask(mc.player)) {
            return;
        }
        if (++delayTicks >= delay.get()) {
            int interactions = 0;
            int maxInteractions = multiply.get();

            if (autoCrawl.get()) {
                List<Player> targets = getTargets();
                if (targets.isEmpty()) {
                    return;
                }
                for (Player target : targets) {
                    if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                        break;
                    }
                    Vec3 predictedPos =
                            PositionPredict.INSTANCE.attackPredictArgument.get().predict(target);
                    interactions += tryAutoCrawl(predictedPos);
                    if (interactions >= maxInteractions) {
                        delayTicks = 0;
                        return;
                    }
                }
            }
            if (enable.get()) {
                List<Player> targets = getTargets();
                if (targets.isEmpty()) {
                    return;
                }
                for (Player target : targets) {
                    interactions += placeTrap(target, maxInteractions - interactions);
                    if (interactions >= maxInteractions) {
                        delayTicks = 0;
                        return;
                    }
                }
            }

            if (interactions > 0) {
                delayTicks = 0;
            }
        }
    }

    private List<Player> getTargets() {
        if (TargetSelector.INSTANCE == null) {
            return List.of();
        }
        return TargetSelector.INSTANCE.getAttackableEntities(targetRange.get()).stream()
                .filter(Player.class::isInstance)
                .map(Player.class::cast)
                .filter(EntityUtils::isEntityValid)
                .filter(target -> target != mc.player)
                .sorted(Comparator.comparingDouble(mc.player::distanceToSqr))
                .toList();
    }

    private int placeTrap(Player target, int remainingInteractions) {
        if (remainingInteractions <= 0) {
            return 0;
        }
        Predictor predictor = PositionPredict.INSTANCE.getPredictor(target);
        Vec3 predictedPos =
                PositionPredict.INSTANCE.attackPredictArgument.get().predict(target);
        Vec3 knownMovement = predictor.getKnownDeltaMovement();
        AABB predictedBox = target.getBoundingBox().move(predictedPos.subtract(target.position()));
        boolean collision =
                mc.player.getBoundingBox().contains(target.getBoundingBox().getCenter());
        int maxY = (int) Math.ceil(predictedBox.maxY);
        int minY = (int) Math.floor(predictedBox.minY);
        Set<BlockPos> candidates = new LinkedHashSet<>();

        boolean crawling = target.getPose() == Pose.SWIMMING;

        Set<BlockPos> ceilings = new LinkedHashSet<>();
        if (ceiling.get()) {
            var headOccupied = MathUtils.getOccupiedHorizontalBlockPositions(predictedBox, maxY);
            ceilings.addAll(headOccupied);
        }

        if (footPlate.get()) {
            var headOccupied = MathUtils.getOccupiedHorizontalBlockPositions(predictedBox, minY - 1);
            ceilings.addAll(headOccupied);
        }
        candidates.addAll(ceilings);
        Direction[] footDirections = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

        Set<BlockPos> footCandidates = new LinkedHashSet<>();
        var footOccupied = MathUtils.getOccupiedHorizontalBlockPositions(predictedBox, minY);
        Set<BlockPos> footAroundCandidates = getSurroundCandidates(footOccupied, footDirections);
        if (crawling ? headAroundCrawling.get() : headAroundStanding.get()) {
            Direction[] headDirections = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
            Arrays.sort(headDirections, Comparator.comparingDouble(direction -> -(Vec3.atLowerCornerOf(direction.getUnitVec3i())
                    .dot(knownMovement))));
            for (int y = (crawling ? minY : minY + 1); y < maxY; y++) {
                var headOccupied = MathUtils.getOccupiedHorizontalBlockPositions(predictedBox, y);
                footCandidates.addAll(getSurroundCandidates(headOccupied, headDirections));
            }
        }
        for (var bp : footAroundCandidates) {
            BlockState stateUp = mc.level.getBlockState(bp.above());
            if (foot.get() || (footCandidates.contains(bp.above()) && (stateUp.isAir() || stateUp.liquid()))) {
                footCandidates.add(bp);
            }
        }

        candidates.addAll(footCandidates);
        Set<BlockPos> scaffoldCandidates = new LinkedHashSet<>();
        if (scaffold.get()) {
            for (var y : new int[] {minY - 1, maxY}) {
                for (var bp0 : footAroundCandidates) {
                    BlockPos scaffold1 = bp0.atY(y);
                    BlockPos scaffoldAgaint = y == minY - 1 ? scaffold1.above() : scaffold1.below();
                    BlockState state1 = mc.level.getBlockState(scaffoldAgaint);
                    if (candidates.contains(scaffoldAgaint) && (state1.isAir() || state1.liquid())) {
                        scaffoldCandidates.add(scaffold1);
                    } else {
                        for (var dir : footDirections) {
                            BlockPos bp2 = scaffold1.relative(dir);
                            if (ceilings.contains(bp2)) {
                                BlockState state2 = mc.level.getBlockState(bp2);
                                if (state2.isAir() || state2.liquid()) {
                                    if (InteractionTasks.checkPositionPlace(scaffold1, dir, mc.player.position())) {
                                        scaffoldCandidates.add(scaffold1);
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        candidates.addAll(scaffoldCandidates);
        if (collision) {
            candidates.removeAll(footCandidates);
        }
        List<BlockPos> ordered = new ArrayList<>(candidates);
        IndexEntry<ItemStack> supply = supplyBlocks();
        if (supply == null) {
            return 0;
        }

        boolean handIsOffhand = offhand.get() || supply.index() == 40;
        int maxPlaces = Math.min(remainingInteractions, supply.val().getCount());
        int placed = 0;
        Runnable callback = null;
        for (BlockPos pos : ordered) {
            if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                break;
            }
            BlockState state = mc.level.getBlockState(pos);
            if (!state.isAir() && !state.liquid() && !state.canBeReplaced()) {
                continue;
            }
            FlagEntry<BlockHitResult> hitResult = InteractionTasks.getPlaceSupportingResult(pos, placeOption.get());
            if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                continue;
            }
            if (!InteractExtra.INSTANCE.isWithinInteractRange(
                            mc.player.position(), hitResult.val().getBlockPos())
                    || !InteractionTasks.canHandleInteract(mode.get(), hitResult.val())) {
                continue;
            }
            if (placed == 0) {
                callback = InvExtra.INSTANCE.swapItemToHand(supply.index(), handIsOffhand, ghostHand.get());
                if (callback == null) {
                    return 0;
                }
            }
            boolean completed = InteractionTasks.handlePlaceMode(
                            mode.get(),
                            hitResult.val(),
                            handIsOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND,
                            swingHand.get().swing())
                    .isFinished();
            placed++;
            if (!completed || placed >= maxPlaces) {
                break;
            }
        }
        if (callback != null) {
            InteractionTasks.finishInteractGhostHand(mode.get(), callback);
        }
        return placed;
    }

    private Set<BlockPos> getSurroundCandidates(Collection<BlockPos> occupied, Direction[] directions) {
        Set<BlockPos> result = new LinkedHashSet<>();
        for (Direction direction : directions) {
            for (BlockPos occupiedPos : occupied) {
                BlockPos candidate = occupiedPos.relative(direction);
                if (occupied.contains(candidate)) {
                    continue;
                }
                result.add(candidate);
            }
        }
        return result;
    }

    private int tryAutoCrawl(Vec3 predictedPos) {
        BlockPos feetPos = BlockPos.containing(predictedPos);
        BlockPos supportPos = feetPos.below();
        BlockState supportState = mc.level.getBlockState(supportPos);
        if (supportState.getCollisionShape(mc.level, supportPos).isEmpty()) {
            return 0;
        }

        BlockPos headPos = feetPos.above();
        BlockState headState = mc.level.getBlockState(headPos);
        if (headState.getBlock() instanceof FenceGateBlock) {
            if (!mc.level.hasNeighborSignal(headPos)) {
                int charged = tryChargeCrawlGate(headPos, feetPos);
                if (charged > 0) {
                    return charged;
                }
            }
            return headState.getValue(FenceGateBlock.OPEN) ? interactWithCrawlBlock(headPos) : 0;
        }
        if (headState.getBlock() instanceof TrapDoorBlock) {
            if (headState.getValue(TrapDoorBlock.OPEN)) {
                BlockState closedState = headState.setValue(TrapDoorBlock.OPEN, false);
                return isLowTrapdoor(closedState, headPos) ? interactWithCrawlBlock(headPos) : 0;
            }
            return 0;
        }
        if (!headState.isAir() && !headState.liquid()) {
            return 0;
        }

        IndexEntry<ItemStack> supply = supplyCrawlBlock();
        if (supply == null) {
            return 0;
        }
        boolean trapdoor = ((BlockItem) supply.val().getItem()).getBlock() instanceof TrapDoorBlock;
        Half trapdoorHalf = trapdoor
                ? findLowTrapdoorHalf(
                        ((BlockItem) supply.val().getItem()).getBlock().defaultBlockState(), headPos)
                : null;
        if (trapdoor && trapdoorHalf == null) {
            return 0;
        }
        if (!trapdoor && !mc.level.hasNeighborSignal(headPos)) {
            int charged = tryChargeCrawlGate(headPos, feetPos);
            if (charged > 0) {
                return charged;
            }
        }
        BlockState crawlState = ((BlockItem) supply.val().getItem()).getBlock().defaultBlockState();
        if (trapdoor) {
            crawlState = crawlState.setValue(TrapDoorBlock.HALF, trapdoorHalf).setValue(TrapDoorBlock.OPEN, false);
        } else if (mc.level.hasNeighborSignal(headPos)) {
            crawlState = crawlState.setValue(FenceGateBlock.OPEN, true);
        }
        FlagEntry<BlockHitResult> hitResult = null;
        for (Direction direction :
                new Direction[] {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            BlockState candidateState = trapdoor && direction.getAxis().isHorizontal()
                    ? crawlState.setValue(TrapDoorBlock.FACING, direction.getOpposite())
                    : crawlState;
            FlagEntry<BlockHitResult> candidate = InteractionTasks.createSpecificStateHitResult(
                    direction, headPos, candidateState, placeOption.get());
            if (candidate == null) {
                continue;
            }
            Direction expectedSide = direction.getOpposite();
            if (candidate.val().getDirection() == expectedSide && InteractUtils.canInteractAndPlace(mc.player, candidate)) {
                hitResult = candidate;
                break;
            }
        }
        if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)
                || !InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), headPos)
                || !InteractionTasks.canHandleInteract(mode.get(), hitResult.val())) {
            return 0;
        }

        boolean handIsOffhand = offhand.get() || supply.index() == 40;
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(supply.index(), handIsOffhand, ghostHand.get());
        if (callback == null) {
            return 0;
        }
        InteractionHand hand = handIsOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        boolean completed = InteractionTasks.handlePlaceMode(
                        mode.get(), hitResult.val(), hand, swingHand.get().swing())
                .isFinished();
        InteractionTasks.finishInteractGhostHand(mode.get(), callback);
        return completed || (trapdoor && autoCrawlZeroTickInteract.get()) ? 1 : 0;
    }

    private int interactWithCrawlBlock(BlockPos pos) {
        BlockHitResult hitResult = InteractionTasks.createHitResult(pos, mc.player.position());
        if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)
                || !InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), pos)) {
            return 0;
        }
        return InteractionTasks.handlePlaceMode(
                                mode.get(),
                                hitResult,
                                offhand.get() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND,
                                swingHand.get().swing())
                        .isFinished()
                ? 1
                : 0;
    }

    private IndexEntry<ItemStack> supplyCrawlBlock() {
        int searchSize = ghostHand.get().getSearchSize(offhand.get());
        IndexEntry<ItemStack> trapdoor = InventoryUtils.findPlayerItem(
                stack ->
                        stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof TrapDoorBlock,
                searchSize,
                false,
                false);
        return trapdoor != null
                ? trapdoor
                : InventoryUtils.findPlayerItem(
                        stack -> stack.getItem() instanceof BlockItem blockItem
                                && blockItem.getBlock() instanceof FenceGateBlock,
                        searchSize,
                        false,
                        false);
    }

    private Half findLowTrapdoorHalf(BlockState baseState, BlockPos pos) {
        for (Half half : Half.values()) {
            BlockState state = baseState.setValue(TrapDoorBlock.HALF, half).setValue(TrapDoorBlock.OPEN, false);
            if (isLowTrapdoor(state, pos)) {
                return half;
            }
        }
        return null;
    }

    private boolean isLowTrapdoor(BlockState state, BlockPos pos) {
        return !state.getValue(TrapDoorBlock.OPEN)
                && state.getCollisionShape(mc.level, pos).bounds().maxY <= 0.25D;
    }

    private IndexEntry<ItemStack> supplyBlocks() {
        return InventoryUtils.findBestPlayerItem(
                stack -> {
                    if (!(stack.getItem() instanceof BlockItem blockItem)) {
                        return null;
                    }
                    if (useWhiteList.get() && !whiteList.get().test(blockItem)) {
                        return null;
                    }
                    if (onlyBlastResistance.get() && blockItem.getBlock().getExplosionResistance() < 600) {
                        return null;
                    }
                    return (double) blockItem.getBlock().getExplosionResistance()
                            + (blockItem == Items.OBSIDIAN ? 1E8 : 0)
                            + (blockItem.getBlock() instanceof BaseEntityBlock ? -1E8 : 0);
                },
                ghostHand.get().getSearchSize(offhand.get()),
                false,
                false);
    }
}
