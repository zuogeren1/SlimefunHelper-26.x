package me.matl114.hacks.modules.combat;

import java.util.*;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.BlockBreak;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.mine.PacketMine;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.utils.*;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.hacks.utils.tasks.TimerExecutor;
import me.matl114.managers.Configs;
import me.matl114.managers.config.*;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.DamageUtils;
import me.matl114.hacks.utils.ExplosionUtils;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.RaycastUtils;

public class AnchorAura extends BaseModule {
    private static final float ANCHOR_POWER = 5.0F;
    private static final int ANCHOR_SEARCH_RADIUS = 5;
    private static final double NEARBY_TARGET_SEARCH_RADIUS = 1.0D;
    private static final double PREDICT_POSITION_SWITCH_DISTANCE = 0.5D;

    public AnchorAura() {
        super("AnchorAura");
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.COMBAT_CONFIG, "combat-utils.anchor-aura");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final EnumRef<LegalInteractMode> mode = builder(root.add("mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.NONE)
            .build();

    public final NBTRef<PlaceOption> placeOption = builder(root.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final FlagRef usePredictor = builder(root.add("damage-use-predictor"), Boolean.class)
            .defaultValue(true)
            .build();

    private List<Vec3i> interactRangeBlocks = new ArrayList<>();
    public final DoubleRef interactRange = doubleBuilder(root.add("interact-range"))
            .defaultValue(4.5)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .updateListener(s -> interactRangeBlocks = MathUtils.create3DPointListAroundPlayer(s))
            .build();

    public final IntRef range = intBuilder(root.add("range"))
            .defaultValue(10)
            .validator(Configs.intRange(0, 100))
            .build();

    public final IntRef delay = intBuilder(root.add("delay"))
            .defaultValue(3)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef mul = intBuilder(root.add("multiply"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef place0TickSupply =
            flagBuilder(root.add("zero-tick-place-supply")).build();

    public final FlagRef use0TickSupply = flagBuilder(root.add("zero-tick-use")).build();

    public final EnumRef<MultiTaskMode> eatingAbort = builder(root.add("using-item-abort"), MultiTaskMode.class)
            .defaultValue(MultiTaskMode.REJECT_MULTITASK)
            .build();

    public final DoubleRef selfFinalDamageThreshold = doubleBuilder(root.add("self-final-damage-threshold"))
            .defaultValue(4.0D)
            .validator(Configs.doubleRange(0.0D, 1000.0D))
            .build();

    public final DoubleRef targetDamageThreshold = doubleBuilder(root.add("target-damage-threshold"))
            .defaultValue(16.0D)
            .validator(Configs.doubleRange(0.0D, 1000.0D))
            .build();

    public final EnumRef<GhostHandMode> ghostHand = builder(root.add("ghost-hand-mode"), GhostHandMode.class)
            .defaultValue(GhostHandMode.INV_SWAP)
            .build();

    public final FlagRef logSupply = flagBuilder(root.add("notify-supply")).build();

    public final NBTRef<AnimationOption> swingHand = builder(root.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();

    public final ModulePath packetMine = root.add("bridge-packet-mine");

    public final FlagRef packetMineBridge = flagBuilder(packetMine.addEnable()).build();

    public final KeyBindRef packetMineBridgeHotkey = toggleHotkey(
                    packetMine.addHotkey(), new MultiKeyBind(), packetMine.addEnable())
            .build();

    public final ModulePath blocking = root.add("auto-block");

    public final FlagRef autoBlock = flagBuilder(blocking.addEnable()).build();

    public final NBTRef<EntrySet<Item>> blockingBlock = builder(
                    blocking.add("blocking-block"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, List.of(Items.OBSIDIAN)))
            .build();

    public final DoubleRef blockReduce = doubleBuilder(blocking.add("block-reduce"))
            .defaultValue(0.9D)
            .validator(Configs.doubleRange(0.0D, 1.0D))
            .build();

    public final FlagRef zeroTickBlock = flagBuilder(blocking.add("zero-tick")).build();

    public final ModulePath invulnerability = root.add("invulnerability-frame");

    public final FlagRef considerInvulnerability = builder(invulnerability.add("consider"), Boolean.class)
            .defaultValue(false)
            .build();

    public final DoubleRef invulnerabilityDamageMultiplier = doubleBuilder(invulnerability.add("damage-multiplier"))
            .defaultValue(1.0D)
            .validator(Configs.doubleRange(0.0D, 100.0D))
            .build();

    public final IntRef invulnerabilityConsiderTicks = intBuilder(invulnerability.add("consider-ticks"))
            .defaultValue(7)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final FlagRef considerExistingDamage = builder(
                    invulnerability.add("consider-existing-damage"), Boolean.class)
            .defaultValue(true)
            .build();

    final TimerExecutor noSupplyExecutor = new TimerExecutor();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPlayerRespawnPoint(), this::onSwitchWorld);
        registerListener(Listener.getPostHandleInputEvents(), this::onPostInputEvents);
        registerListener(PacketMine.getPacketMineAction(), this::onPacketMine);
        registerListener(PacketMine.getPacketMineAction().getChannel(BlockBreak.Stage.PRE), this::onPrePacketMine);
    }

    public Map<BlockPos, AnchorCache> trackedAnchorPositions = new LinkedHashMap<>();
    public List<Player> targetEntity = List.of();
    private AnchorPlan pendingPlace;
    private double maxExistingDamageValue = Double.NEGATIVE_INFINITY;

    public void onSwitchWorld() {
        trackedAnchorPositions.clear();
        targetEntity = List.of();
        pendingPlace = null;
    }

    public void refreshTarget() {
        targetEntity = TargetSelector.INSTANCE.getAttackableEntities(range.get()).stream()
                .filter(Player.class::isInstance)
                .map(Player.class::cast)
                .filter(EntityUtils::isEntityValid)
                .filter(player -> player != mc.player)
                .toList();
    }

    public boolean checkSupplies() {
        boolean hasAnchor = supplyItem(Items.RESPAWN_ANCHOR) != null;
        boolean hasGlowStone = supplyItem(Items.GLOWSTONE) != null;
        if (!hasAnchor || !hasGlowStone) {
            if (logSupply.get()) {
                noSupplyExecutor.run(100, () -> {
                    if (!hasAnchor && !hasGlowStone) {
                        logI18N(
                                "message.module.anchor-arua.no-item.double",
                                ChatUtils.getDisplayedItem(Items.RESPAWN_ANCHOR),
                                ChatUtils.getDisplayedItem(Items.GLOWSTONE));
                    } else if (!hasAnchor) {
                        logI18N(
                                "message.module.anchor-arua.no-item",
                                ChatUtils.getDisplayedItem(Items.RESPAWN_ANCHOR));
                    } else {
                        logI18N(
                                "message.module.anchor-arua.no-item",
                                ChatUtils.getDisplayedItem(Items.GLOWSTONE));
                    }
                });
            }

            return false;
        }
        return true;
    }

    public Map<Player, Double> calculateAnchorDamage(BlockPos pos) {
        return calculateAnchorDamage(pos, null, true);
    }

    private Map<Player, Double> calculateAnchorDamage(
            BlockPos pos, Map<Player, AABB> predictedBoxes, boolean usePredict) {
        return calculateAnchorDamage(pos, predictedBoxes, usePredict, Map.of());
    }

    private Map<Player, Double> calculateAnchorDamage(
            BlockPos pos,
            Map<Player, AABB> predictedBoxes,
            boolean usePredict,
            Map<BlockPos, BlockState> overrides) {
        Map<Player, Double> damageMap = new LinkedHashMap<>();
        if (mc.level == null || mc.player == null) {
            return damageMap;
        }
        Vec3 explosionPos = Vec3.atCenterOf(pos);
        overrides = new HashMap<>(overrides);
        overrides.put(pos, Blocks.AIR.defaultBlockState());
        ExplosionUtils.BlockStateAccess access = ExplosionUtils.fromWorldWithOverrides(mc.level, overrides);
        damageMap.put(mc.player, (double) ExplosionUtils.calculateExplosionRawDamage(
                ANCHOR_POWER, explosionPos, mc.player.getBoundingBox(), access, ExplosionUtils.ALL_TERRAIN));
        for (Player target : targetEntity) {
            if (!EntityUtils.isEntityValid(target) || target == mc.player) {
                continue;
            }
            AABB targetBox = getTargetDamageBox(target, predictedBoxes, usePredict);
            damageMap.put(target, (double) ExplosionUtils.calculateExplosionRawDamage(
                    ANCHOR_POWER, explosionPos, targetBox, access, ExplosionUtils.EXPLOSION_RESISTENCE));
        }
        return damageMap;
    }

    public void tickAnchorPosition() {
        Map<Player, AABB> predictedBoxes = new HashMap<>();

        var iter = trackedAnchorPositions.entrySet().iterator();
        while (iter.hasNext()) {
            var entry = iter.next();
            BlockPos pos = entry.getKey();
            BlockState blockState = mc.level.getBlockState(pos);
            if (blockState.getBlock() instanceof RespawnAnchorBlock
                    && InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), pos)) {
                Map<Player, Double> damageMap = calculateAnchorDamage(pos, predictedBoxes, true);
                if (isSuitableExplodePos(pos, damageMap)) {
                    entry.getValue().damageCache = damageMap;
                    // do not override this
                    if (entry.getValue().powerLevel == 0) {
                        entry.getValue().powerLevel = blockState.getValue(RespawnAnchorBlock.CHARGE);
                    }
                } else {
                    iter.remove();
                }
            } else {
                iter.remove();
            }
        }
        BlockPos playerPos = mc.player.blockPosition();
        for (var blocks : interactRangeBlocks) {
            BlockPos testPos = playerPos.offset(blocks);
            BlockState state = mc.level.getBlockState(testPos);

            if (InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), testPos)
                    && (state = mc.level.getBlockState(testPos)).getBlock() instanceof RespawnAnchorBlock
                    && !trackedAnchorPositions.containsKey(testPos)) {
                Map<Player, Double> damageMap = calculateAnchorDamage(testPos, predictedBoxes, true);
                if (isSuitableExplodePos(testPos, damageMap)) {
                    trackedAnchorPositions.put(
                            testPos, new AnchorCache(state.getValue(RespawnAnchorBlock.CHARGE), damageMap));
                }
            }
        }
    }

    private boolean isSuitableExplodePos(BlockPos pos, Map<Player, Double> damageMap) {
        if (damageMap == null || damageMap.isEmpty()) {
            return false;
        }
        if (!isSelfDamageAcceptable(damageMap)) {
            return false;
        }
        return isTargetDamageAcceptable(damageMap);
    }

    private boolean isSelfDamageAcceptable(Map<Player, Double> damageMap) {
        double selfDamage = damageMap.getOrDefault(mc.player, Double.POSITIVE_INFINITY);
        float finalDamage = DamageUtils.getFinalDamage(
                mc.player,
                (float) selfDamage,
                DamageUtils.createDamageSource(DamageTypes.PLAYER_EXPLOSION, null, null));
        return finalDamage <= selfFinalDamageThreshold.get();
    }

    private boolean isTargetDamageAcceptable(Map<Player, Double> damageMap) {
        return getBestEnemyDamage(damageMap) >= targetDamageThreshold.get();
    }

    //    private boolean isSuitablePacketMineBridgePos(BlockPos pos, Map<Player, Double> damageMap) {
    //        return damageMap != null
    //                && !damageMap.isEmpty()
    //                && getBestEnemyDamage(damageMap) > Double.NEGATIVE_INFINITY
    //                && hasNearbyMiningTarget(pos, damageMap);
    //    }

    public boolean isSuitablePosition(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return (state.isAir() || state.liquid() || state.canBeReplaced())
                && CombatManager.INSTANCE.canBlockPlace(mc.player, pos, Blocks.RESPAWN_ANCHOR.defaultBlockState());
    }

    int timer = 0;

    public void onPostInputEvents() {
        if (!checkInteract()) return;
        if (enable.get()) {
            if (!InteractUtils.canRespawnAnchorExplode(mc.level)) {
                logI18N(
                        "message.module.anchor-arua.invalid-dimension",
                        mc.level.dimension().identifier());
                enable.set(false);
                return;
            }
            refreshTarget();
            if (eatingAbort.get().isMultiTask(mc.player)) {
                return;
            }
            ++timer;
            if (placePendingBlock()) {
                return;
            }
            tickAnchorPosition();
            if (timer >= delay.get() && !targetEntity.isEmpty()) {
                if (!checkSupplies()) return;
                if (!tickAnchorExplode()) {
                    if (tickAnchorPlace()) {
                        timer = 0;
                    }
                } else {
                    timer = 0;
                }
            }
        } else {
            trackedAnchorPositions.clear();
            targetEntity = List.of();
            pendingPlace = null;
        }
    }

    private boolean placePendingBlock() {
        if (pendingPlace == null) {
            return false;
        }
        AnchorPlan option = pendingPlace;
        pendingPlace = null;
        return placeBlockingBlock(option);
    }

    public boolean tickAnchorExplode() {
        maxExistingDamageValue = Double.NEGATIVE_INFINITY;
        List<Map.Entry<BlockPos, AnchorCache>> entries = new ArrayList<>(trackedAnchorPositions.entrySet());
        entries.sort(Map.Entry.comparingByValue(this::compareAnchorEntries));
        int multiply = mul.get();
        int success = 0;
        for (var i = 0; i < entries.size() && success < multiply; ++i) {
            BlockPos targetPos = entries.get(i).getKey();
            if (InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), targetPos)) {
                AnchorCache cache = entries.get(i).getValue();
                Map<Player, Double> damageMap = cache.damageCache;
                if (considerInvulnerability.get()) {
                    Map<Player, Double> adjustedDamageMap = calculateInvulnerabilityDamageMap(damageMap);
                    double rawDamage = getBestEnemyDamage(damageMap);
                    if (getBestEnemyDamage(adjustedDamageMap) < targetDamageThreshold.get()) {
                        maxExistingDamageValue = Math.max(maxExistingDamageValue, rawDamage);
                        continue;
                    }
                }
                if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                    break;
                }
                success += litBlockPos(targetPos, cache);
            }
        }
        return success >= multiply;
    }

    public IndexEntry<ItemStack> supplyItem(Item item) {
        return InventoryUtils.findPlayerItem(s -> s.is(item), ghostHand.get().getSearchSize(false), false, false);
    }

    public IndexEntry<ItemStack> supplyNoItem(Item item) {
        var re = InventoryUtils.findPlayerItem(
                s -> !s.is(item), ghostHand.get().getSearchSize(false), false, true);
        return re == null ? InventoryUtils.getSelectedItem() : re;
    }

    public int litBlockPos(BlockPos targetPos, AnchorCache cache) {
        BlockState state = mc.level.getBlockState(targetPos);
        int interactCount = 0;
        if (state.getBlock() instanceof RespawnAnchorBlock) {
            int level = cache.powerLevel;
            BlockHitResult hitResult = RaycastUtils.createRealHitResult(targetPos);
            if (level == 0) {
                var glowstone = supplyItem(Items.GLOWSTONE);
                if (glowstone == null) {
                    return interactCount;
                }
                if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)) {
                    return interactCount;
                }
                var callback = InvExtra.INSTANCE.swapItemToHand(glowstone.index(), false, ghostHand.get());
                if (callback == null) {
                    return interactCount;
                }
                boolean completed = InteractionTasks.handlePlaceMode(
                                mode.get(),
                                hitResult,
                                InteractionHand.MAIN_HAND,
                                swingHand.get().swing())
                        .isFinished();
                interactCount++;
                level = 1;
                cache.powerLevel = level;
                InteractionTasks.finishInteractGhostHand(mode.get(), callback);
                if (!completed || !use0TickSupply.get()) {
                    return interactCount;
                }
            }
            // a charged anchor stays tracked and is exploded once packets are available again
            if (level > 0 && PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                var noGlowStone = supplyNoItem(Items.GLOWSTONE);
                if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)) {
                    return interactCount;
                }
                var callback = InvExtra.INSTANCE.swapItemToHand(noGlowStone.index(), false, ghostHand.get());
                if (callback == null) {
                    return interactCount;
                }
                boolean completed = InteractionTasks.handlePlaceMode(
                                mode.get(),
                                hitResult,
                                InteractionHand.MAIN_HAND,
                                swingHand.get().swing())
                        .isFinished();
                interactCount++;
                level = 0;
                cache.powerLevel = level;
                InteractionTasks.finishInteractGhostHand(mode.get(), callback);
                if (completed && place0TickSupply.get() && PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                    var anchor = supplyItem(Items.RESPAWN_ANCHOR);
                    if (anchor == null) {
                        return interactCount;
                    }
                    if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)) {
                        return interactCount;
                    }
                    var callback2 = InvExtra.INSTANCE.swapItemToHand(anchor.index(), false, ghostHand.get());
                    if (callback2 == null) {
                        return interactCount;
                    }
                    mc.level.setBlock(targetPos, Blocks.AIR.defaultBlockState(), 3);
                    boolean anchorCompleted = InteractionTasks.handlePlaceMode(
                                    mode.get(),
                                    hitResult,
                                    InteractionHand.MAIN_HAND,
                                    swingHand.get().swing())
                            .isFinished();
                    interactCount++;
                    InteractionTasks.finishInteractGhostHand(mode.get(), callback2);
                    if (!anchorCompleted) {
                        return interactCount;
                    }
                } else if (completed) {
                    trackedAnchorPositions.remove(targetPos);
                }
            }
        }
        return interactCount;
    }

    public boolean tickAnchorPlace() {
        if (targetEntity.isEmpty() || !PlayerStateManager.INSTANCE.canSendInteractPacket()) {
            return false;
        }
        Map<Player, AABB> predictedBoxes = new HashMap<>();

        AnchorPlan bestOption = null;
        double bestOptionValue = (considerInvulnerability.get() && considerExistingDamage.get())
                ? Math.max(maxExistingDamageValue, Double.NEGATIVE_INFINITY)
                : Double.NEGATIVE_INFINITY;
        BlockPos currentPos = mc.player.blockPosition();
        for (Vec3i delta : interactRangeBlocks) {
            BlockPos pos = currentPos.offset(delta);
            if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), pos)) {
                continue;
            }
            if (!isSuitablePosition(pos)) {
                continue;
            }
            FlagEntry<BlockHitResult> hitResult = InteractionTasks.getPlaceSupportingResult(pos, placeOption.get());
            if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                continue;
            }
            if (!InteractExtra.INSTANCE.isWithinInteractRange(
                    mc.player.position(), hitResult.val().getBlockPos())) {
                continue;
            }
            Map<Player, Double> damageMap = calculateAnchorDamage(pos, predictedBoxes, true);
            AnchorPlan option;
            if (!isTargetDamageAcceptable(damageMap)) {
                continue;
            }
            double bestMayOptionValue = getMaxPlanValue(damageMap);
            // pass
            if (bestMayOptionValue < bestOptionValue) {
                continue;
            }
            if (isSelfDamageAcceptable(damageMap)) {
                option = new AnchorPlan(pos, hitResult.val(), damageMap, Optional.empty());
            } else {
                if (!autoBlock.get()) {
                    continue;
                }
                option = findBlockingOption(pos, hitResult.val(), predictedBoxes);
                if (option == null) {
                    continue;
                }
            }

            double optionValue = getOptionValue(option);
            if (optionValue > bestOptionValue) {
                bestOption = option;
                bestOptionValue = optionValue;
            }
        }
        if (bestOption == null) return false;
        completeAnchorPlan(bestOption);
        return true;
    }

    private void completeAnchorPlan(AnchorPlan bestOption) {
        if (bestOption != null && placeAnchor(bestOption.anchorHitResult)) {
            updateAnchor(bestOption.anchorPos, bestOption.damageMap);
            if (bestOption.blockingPos.isPresent()) {
                if (zeroTickBlock.get()) {
                    placeBlockingBlock(bestOption);
                } else {
                    pendingPlace = bestOption;
                }
            }
        }
    }

    private AnchorPlan findBlockingOption(
            BlockPos anchorPos, BlockHitResult anchorHitResult, Map<Player, AABB> predictedBoxes) {
        IndexEntry<ItemStack> blockingItem = supplyBlockingBlock();
        if (blockingItem == null) {
            return null;
        }
        if (!InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), anchorPos)) {
            return null;
        }

        AnchorPlan bestOption = null;
        double bestOptionValue = Double.NEGATIVE_INFINITY;
        for (Direction direction : Direction.values()) {
            BlockPos blockingPos = anchorPos.relative(direction);
            // when it is in head, it's too late
            if (InteractionTasks.checkInHead(anchorPos, mc.player.position())
                    || !InteractionTasks.checkPositionPlace(anchorPos, direction, mc.player.position())) {
                continue;
            }

            BlockState blockingState = mc.level.getBlockState(blockingPos);
            if (!blockingState.isAir() && !blockingState.liquid() && !blockingState.canBeReplaced()) {
                continue;
            }
            if (!CombatManager.INSTANCE.canCubePlace(mc.player, blockingPos)) {
                continue;
            }
            var newDamageMap = calculateAnchorDamage(
                    anchorPos, predictedBoxes, true, Map.of(blockingPos, Blocks.OBSIDIAN.defaultBlockState()));
            if (!isSuitableExplodePos(anchorPos, newDamageMap)) {
                continue;
            }
            AnchorPlan option = new AnchorPlan(anchorPos, anchorHitResult, newDamageMap, Optional.of(blockingPos));

            double optionValue = getOptionValue(option);
            if (optionValue > bestOptionValue) {
                bestOption = option;
                bestOptionValue = optionValue;
            }
        }
        return bestOption;
    }

    private double getMaxPlanValue(Map<Player, Double> damageMap) {
        double value = getBestEnemyDamage(damageMap);
        return Math.max(value, value * blockReduce.get());
    }

    private double getOptionValue(AnchorPlan option) {
        double value = getBestEnemyDamage(option.damageMap);
        return option.blockingPos.isEmpty() ? value : value * blockReduce.get();
    }

    public boolean placeAnchor(BlockPos pos) {
        FlagEntry<BlockHitResult> hitResult = InteractionTasks.getPlaceSupportingResult(pos, placeOption.get());
        if (InteractUtils.canInteractAndPlace(mc.player, hitResult)
                && InteractExtra.INSTANCE.isWithinInteractRange(
                        mc.player.position(), hitResult.val().getBlockPos())) {
            return placeAnchor(hitResult.val());
        }
        return false;
    }

    public boolean placeAnchor(BlockHitResult hitResult) {
        var entry = supplyItem(Items.RESPAWN_ANCHOR);
        if (entry == null) return false;
        if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)) return false;
        var runnable = InvExtra.INSTANCE.swapItemToHand(entry.index(), false, ghostHand.get());
        if (runnable == null) return false;
        boolean finished = InteractionTasks.handlePlaceMode(
                        mode.get(), hitResult, InteractionHand.MAIN_HAND, swingHand.get().swing())
                .isFinished();
        InteractionTasks.finishInteractGhostHand(mode.get(), runnable);
        return finished;
    }

    private IndexEntry<ItemStack> supplyBlockingBlock() {
        EntrySet<Item> allowedBlocks = blockingBlock.get();
        if (allowedBlocks == null) {
            return null;
        }
        return InventoryUtils.findPlayerItem(
                stack -> stack.getItem() instanceof BlockItem
                        && !stack.is(Items.GLOWSTONE)
                        && allowedBlocks.test(stack.getItem()),
                ghostHand.get().getSearchSize(false),
                false,
                false);
    }

    private boolean placeBlockingBlock(AnchorPlan option) {
        if (option.blockingPos().isEmpty()) return false;
        BlockState anchorPos = mc.level.getBlockState(option.anchorPos());
        if (anchorPos.isAir() || anchorPos.liquid() || anchorPos.canBeReplaced()) {
            return false;
        }
        BlockPos blockingPos = option.blockingPos().get();
        BlockState blockingState = mc.level.getBlockState(blockingPos);
        if (!blockingState.isAir() && !blockingState.liquid() && !blockingState.canBeReplaced()) {
            return false;
        }
        Vec3 directionVec = Vec3.atLowerCornerOf(blockingPos.subtract(option.anchorPos()));
        Direction direction = Direction.getApproximateNearest(directionVec);
        BlockHitResult hitResult = InteractionTasks.createHitResult(option.anchorPos(), direction);
        if (!InteractionTasks.checkPositionPlace(hitResult)) {
            return false;
        }
        IndexEntry<ItemStack> entry = supplyBlockingBlock();
        if (entry == null) {
            return false;
        }
        if (!InteractionTasks.canHandleInteract(mode.get(), hitResult)) {
            return false;
        }
        Runnable runnable = InvExtra.INSTANCE.swapItemToHand(entry.index(), false, ghostHand.get());
        if (runnable == null) {
            return false;
        }
        boolean completed = InteractionTasks.handlePlaceMode(
                        mode.get(), hitResult, InteractionHand.MAIN_HAND, swingHand.get().swing())
                .isFinished();
        InteractionTasks.finishInteractGhostHand(mode.get(), runnable);
        return completed;
    }

    public void updateAnchor(BlockPos pos, Map<Player, Double> damageMap) {
        Map<Player, Double> safeDamageMap =
                damageMap == null ? calculateAnchorDamage(pos) : new LinkedHashMap<>(damageMap);
        trackedAnchorPositions.put(pos, new AnchorCache(0, safeDamageMap));
    }

    private AABB getTargetDamageBox(Player target, Map<Player, AABB> predictedBoxes, boolean usePredict) {
        if (!usePredict) {
            return target.getBoundingBox();
        }
        if (predictedBoxes == null) {
            return createTargetDamageBox(target);
        }
        return predictedBoxes.computeIfAbsent(target, this::createTargetDamageBox);
    }

    private AABB createTargetDamageBox(Player target) {
        AABB currentBox = target.getBoundingBox();
        Vec3 currentPos = target.position();
        Vec3 syncedPos = PositionPredict.INSTANCE.getPredictor(target).getCurrentSyncedPos();
        if (syncedPos == null) {
            return currentBox;
        }
        Vec3 syncMovement = syncedPos.subtract(currentPos);
        if (!usePredictor.get()) {
            return currentBox.move(syncMovement);
        }
        Vec3 predictedPos =
                PositionPredict.INSTANCE.attackPredictArgument.get().predict(target);
        if (predictedPos == null
                || predictedPos.distanceToSqr(syncedPos) <= MathUtils.s2(PREDICT_POSITION_SWITCH_DISTANCE)) {
            return currentBox.move(syncMovement);
        }
        Vec3 predictedMovement = MovTasks.simulateMovement(target, syncedPos, predictedPos.subtract(syncedPos), false);
        return currentBox.move(syncMovement.add(predictedMovement));
    }

    private double getBestEnemyDamage(Map<Player, Double> damageMap) {
        double best = Double.NEGATIVE_INFINITY;
        for (Player target : targetEntity) {
            if (!EntityUtils.isEntityValid(target) || target == mc.player) {
                continue;
            }
            Double damage = damageMap.get(target);
            if (damage != null && damage > best) {
                best = damage;
            }
        }
        return best;
    }

    private Map<Player, Double> calculateInvulnerabilityDamageMap(Map<Player, Double> damageMap) {
        if (!considerInvulnerability.get()) return damageMap;
        Map<Player, Double> adjustedDamageMap = new LinkedHashMap<>(damageMap);
        for (var entry : adjustedDamageMap.entrySet()) {
            CombatManager.DamageTracker tracker = CombatManager.INSTANCE.getDamageTracker(entry.getKey());
            if (tracker == null
                    || tracker.getInvulnerabilityTicks() <= 0
                    || tracker.getInvulnerabilityTicks() <= 10 - invulnerabilityConsiderTicks.get()) {
                continue;
            }
            Double damage = entry.getValue();
            if (damage == null) continue;
            // only the damage exceeding the last hit is dealt during invulnerability
            // not positive when the new damage does not exceed the last one
            double adjustedDamage = Math.min(
                    (damage.floatValue() - DamageUtils.getRawDamageByDifficulty(mc.level, tracker.lastDamage))
                            * invulnerabilityDamageMultiplier.get(),
                    damage);
            entry.setValue(adjustedDamage);
        }
        return adjustedDamageMap;
    }

    public void onPrePacketMine(Event<BlockBreak> eventPreMine) {
        if (enable.get()
                && !eventPreMine.isCancelled()
                && eventPreMine.canCancel()
                && eventPreMine.context().stage() == BlockBreak.Stage.PRE) {
            BlockPos pos = eventPreMine.context().blockPos();
            if (trackedAnchorPositions.containsKey(pos)
                    && mc.level.getBlockState(pos).getBlock() instanceof RespawnAnchorBlock) {
                eventPreMine.cancel();
            }
        }
    }

    public void onPacketMine(Event<BlockBreak> eventPostMine) {
        if (enable.get()
                && packetMineBridge.get()
                && !targetEntity.isEmpty()
                && eventPostMine.context().stage() == BlockBreak.Stage.POST
                && !eatingAbort.get().isMultiTask(mc.player)) {
            // bridge
            float floatValue = eventPostMine.context().progress();
            if (floatValue > 0.7f) {
                BlockPos pos = eventPostMine.context().blockPos();
                mc.level.setServerVerifiedBlockState(pos, Blocks.AIR.defaultBlockState(), 3);
                Map<Player, Double> damageMap = calculateAnchorDamage(pos, null, false);

                if (isTargetDamageAcceptable(damageMap)) {
                    FlagEntry<BlockHitResult> hitResult =
                            InteractionTasks.getPlaceSupportingResult(pos, placeOption.get());
                    if (InteractUtils.canInteractAndPlace(mc.player, hitResult)
                            && InteractExtra.INSTANCE.isWithinInteractRange(
                                    mc.player.position(), hitResult.val().getBlockPos())) {
                        BlockHitResult hit = hitResult.val();
                        AnchorPlan plan;

                        if (isSelfDamageAcceptable(damageMap)) {
                            plan = new AnchorPlan(pos, hit, damageMap, Optional.empty());
                        } else {
                            plan = findBlockingOption(pos, hit, null);
                        }
                        if (plan != null) {
                            completeAnchorPlan(plan);
                        }
                    }
                }
            }
        }
    }

    private int compareAnchorEntries(AnchorCache first, AnchorCache second) {
        double firstEnemy = getBestEnemyDamage(first.damageCache);
        double secondEnemy = getBestEnemyDamage(second.damageCache);
        int enemyCompare = Double.compare(secondEnemy, firstEnemy);
        if (enemyCompare != 0) {
            return enemyCompare;
        }
        double firstSelf = first.damageCache.getOrDefault(mc.player, 0.0D);
        double secondSelf = second.damageCache.getOrDefault(mc.player, 0.0D);
        int selfCompare = Double.compare(firstSelf, secondSelf);
        if (selfCompare != 0) {
            return selfCompare;
        }
        return Integer.compare(first.powerLevel, second.powerLevel);
    }

    @AllArgsConstructor
    @NoArgsConstructor
    public static class AnchorCache {
        int powerLevel;
        Map<Player, Double> damageCache;
    }

    public static record AnchorPlan(
            BlockPos anchorPos,
            BlockHitResult anchorHitResult,
            Map<Player, Double> damageMap,
            Optional<BlockPos> blockingPos) {}
}
