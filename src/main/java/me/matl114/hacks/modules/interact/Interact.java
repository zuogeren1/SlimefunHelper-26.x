package me.matl114.hacks.modules.interact;

import com.google.common.base.Preconditions;
import com.google.common.collect.Streams;
import java.util.*;
import javax.annotation.Nullable;
import me.matl114.accessors.hacks.PlayerNoFallStatusAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.EventContainer;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.hacks.*;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.combat.CombatExtra;
import me.matl114.hacks.modules.combat.PositionPredict;
import me.matl114.hacks.modules.combat.TargetSelector;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.LegalTargetingMode;
import me.matl114.hacks.utils.interact.InteractionQueue;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.ChatFormatting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.RenderUtils;

public class Interact extends BaseModule {
    public static Interact INSTANCE;

    public Interact() {
        super("Interact");
        bindFlag(enable);
        INSTANCE = this;
    }

    public InteractionQueue createInteractQueue(InteractionHand hand, GhostHandMode ghostHandMode) {
        return new InteractionQueue(
                hand,
                ghostHandMode,
                blockPlaceOption.get(),
                blockMode.get(),
                swingHandBlock.get().swing());
    }

    public final ModulePath root = makePath(Configs.INTERACT_CONFIG, "interact-arua.interact");

    public final EnumRef<LegalTargetingMode> entityMode = builder(root.add("entity-mode"), LegalTargetingMode.class)
            .defaultValue(LegalTargetingMode.NONE)
            .build();

    public final EnumRef<LegalInteractMode> blockMode = builder(
                    root.add("block-mode"), LegalInteractMode.class)
            .defaultValue(LegalInteractMode.NONE)
            .build();

    public final NBTRef<PlaceOption> blockPlaceOption = builder(root.add("block-air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final NBTRef<OptionalPrimitive<Double>> tpInteract = builder(
                    root.add("tp-interact-range"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 10.0D))
            .build();

    public final NBTRef<AnimationOption> swingHandBlock = builder(root.add("swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.place(true))
            .build();
    public final NBTRef<AnimationOption> swingHandEntity = builder(root.add("entity-swing-hand"), AnimationOption.class)
            .defaultValue(AnimationOption.interactEntity(true))
            .build();

    public final ModulePath base = root.add("interact-redirect");
    public final FlagRef enable = flagBuilder(base.addEnable()).build();
    public final KeyBindRef hotkey =
            moduleEntry(base.addHotkey(), new MultiKeyBind(), base.addEnable()).build();

    public final FlagRef enableEntity =
            builder(base.add("enable-entity"), Boolean.class).defaultValue(true).build();

    public final FlagRef enableBlock =
            builder(base.add("enable-block"), Boolean.class).defaultValue(false).build();

    public final NBTRef<EntityTypeEntrySet> interactWhiteList = builder(
                    base.add("entity-whitelist"), EntityTypeEntrySet.class)
            .defaultValue(new EntityTypeEntrySet(new Regex("^(villager|chest_minecart)$")))
            .build();

    public final FlagRef ignoreBlockPlace =
            flagBuilder(base.add("ignore-block-place")).build();

    public final FlagRef ignoreUseItem =
            flagBuilder(base.add("ignore-use-item")).build();

    public final NBTRef<EntrySet<Item>> useItemBlackList = builder(
                    base.add("use-item-black-list"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(new Regex("^()$"), BuiltInRegistries.ITEM))
            .build();

    public final FlagRef entityPriority = builder(base.add("entity-priority"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef entityOnlyInteractable = builder(base.add("only-interact-interactable-entity"), Boolean.class)
            .defaultValue(true)
            .build();

    public final NBTRef<EntrySet<Block>> blockWhiteList = builder(
                    base.add("block-whitelist"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(new Regex("^(.*chest|shulker.*)$"), BuiltInRegistries.BLOCK))
            .build();

    public final FlagRef blockOnlyHandNotPlace = builder(
                    base.add("interact-block-only-when-hand-not-block"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef blockOnlyInteractable = builder(base.add("only-interact-interactable-block"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef renderAttackTarget =
            flagBuilder(base.add("render-target")).build();

    public final NBTRef<WrapColor> renderAttackColor = builder(base.add("render-target-color"), WrapColor.class)
            .defaultValue(new WrapColor((ChatFormatting.RED)))
            .build();

    HitResult currentInteractTarget = null;

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreGameTick(), this::onPreTick);
        registerListener(Listener.getPostTick(), this::updateRenderCollector);
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
        registerListener(Listener.getItemUseAction(), this::onInteract);
    }

    public boolean canUseTp() {
        return tpInteract.get().test(s -> s > 1E-6);
    }

    public boolean canInteract(Entity entity, double range) {
        if (!TargetSelector.INSTANCE.isTargetInRange(entity, range)) {
            return false;
        }
        if (entity.isAlive() && !entity.isSpectator() && interactWhiteList.get().test(entity.getType())) {
            if (entityOnlyInteractable.get()
                    && !InteractUtils.isInteractAcceptable(
                            mc.level, mc.player, entity, mc.player.getItemInHand(InteractionHand.MAIN_HAND))) {
                return false;
            }
            return true;
        } else return false;
    }

    public Entity searchInteractableEntity() {
        double search = CombatExtra.INSTANCE.getAttackRange();
        if (canUseTp()) {
            search += tpInteract.get().getValue();
        }
        if (mc.hitResult.getType() == HitResult.Type.ENTITY) {
            Entity entity = ((EntityHitResult) mc.hitResult).getEntity();
            if (canInteract(entity, search)) {
                return entity;
            }
        }

        final double searchRange = search;
        return TargetSelector.INSTANCE.searchAttack(search, true, 0, (entity) -> {
            return canInteract(entity, searchRange);
        });
    }

    private boolean canInteract(BlockPos bp, double extra) {
        if (!(extra > 0
                ? InteractExtra.INSTANCE.isWithinInteractRange(
                        mc.player.position(), bp, InteractExtra.INSTANCE.getBlockReachDistance() + extra)
                : InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), bp))) {
            return false;
        }
        BlockState state = mc.level.getBlockState(bp);
        if (state.isAir() || state.liquid() || !blockWhiteList.get().test(state.getBlock())) {
            return false;
        }
        if (blockOnlyInteractable.get()
                && !InteractUtils.isInteractOnBlockAcceptable(
                        mc.level, mc.player, bp, state, mc.player.getItemInHand(InteractionHand.MAIN_HAND))) {
            return false;
        }
        if (blockOnlyHandNotPlace.get()
                && mc.player.getItemInHand(InteractionHand.MAIN_HAND).getItem() instanceof BlockItem) {
            return false;
        }
        return true;
    }

    public BlockPos searchInteractableBlock() {
        double searchExtra = canUseTp() ? tpInteract.get().getValue() : 0.0D;
        Vec3 playerEye = mc.player.getEyePosition();
        Vec3 rot = mc.player.getLookAngle();
        Vec3 endPos =
                playerEye.add(rot.normalize().scale(InteractExtra.INSTANCE.getBlockReachDistance() + searchExtra));
        for (var bp : RaycastUtils.createRaycastBlockPoses(playerEye, endPos)) {
            if (canInteract(bp, searchExtra)) {
                return bp;
            }
        }
        BlockPos playerPos = mc.player.getOnPos().offset(0, 1, 0);
        for (var bd : InteractExtra.INSTANCE.getBlocksAround()) {
            BlockPos testPos = playerPos.offset(bd);
            if (canInteract(testPos, searchExtra)) {
                return testPos;
            }
        }
        return null;
    }

    public void onPreTick() {
        currentInteractTarget = null;
        if (enable.get() && checkUse()) {
            HitResult currentCrosshairTarget = mc.hitResult;
            // hold use
            if (!ignoreUseItem.get()) {
                ItemStack stack = mc.player.getItemInHand(InteractionHand.MAIN_HAND);
                if (!useItemBlackList.get().test(stack.getItem())
                        && InteractUtils.isInteractAcceptable(mc.level, mc.player, stack)) {
                    currentInteractTarget = null;
                    return;
                }
            }
            if (currentCrosshairTarget.getType() == HitResult.Type.BLOCK) {
                if (!ignoreBlockPlace.get()
                        && mc.player.getItemInHand(InteractionHand.MAIN_HAND).getItem() instanceof BlockItem bl) {
                    currentInteractTarget = currentCrosshairTarget;
                } else {
                    BlockPos pos = ((BlockHitResult) currentCrosshairTarget).getBlockPos();
                    BlockState state = mc.level.getBlockState(pos);
                    if (InteractUtils.isInteractAcceptable(
                            mc.level, mc.player, pos, state, mc.player.getItemInHand(InteractionHand.MAIN_HAND))) {
                        currentInteractTarget = currentCrosshairTarget;
                    }
                }
            } else if (currentCrosshairTarget.getType() == HitResult.Type.ENTITY) {
                Entity target = ((EntityHitResult) currentCrosshairTarget).getEntity();
                if (InteractUtils.isInteractAcceptable(
                        mc.level, mc.player, target, mc.player.getItemInHand(InteractionHand.MAIN_HAND))) {
                    currentInteractTarget = currentCrosshairTarget;
                }
            }
            if (currentInteractTarget != null) {
                return;
            }
            if (entityPriority.get()) {
                Entity targetEntity = enableEntity.get() ? searchInteractableEntity() : null;
                if (targetEntity != null) {
                    currentInteractTarget = new EntityHitResult(targetEntity);
                } else {
                    BlockPos pos = enableBlock.get() ? searchInteractableBlock() : null;
                    if (pos != null) {
                        currentInteractTarget = InteractionTasks.createHitResult(pos, mc.player.position());
                    }
                }
            } else {
                BlockPos pos = enableBlock.get() ? searchInteractableBlock() : null;
                if (pos != null) {
                    currentInteractTarget = InteractionTasks.createHitResult(pos, mc.player.position());
                } else {
                    Entity targetEntity = enableEntity.get() ? searchInteractableEntity() : null;
                    if (targetEntity != null) {
                        currentInteractTarget = new EntityHitResult(targetEntity);
                    }
                }
            }
        }
    }

    public void onInteract(Event<HitResult> hitResult) {
        if (hitResult.isCancelled()) return;
        if (enable.get()) {
            InteractionHand hand = hitResult.getArgs(0);
            if (hand == InteractionHand.MAIN_HAND) {
                Player player = mc.player;
                if (player != null && mc.level != null) {
                    if (currentInteractTarget != null && currentInteractTarget != mc.hitResult) {
                        if (currentInteractTarget instanceof EntityHitResult entity
                                && entity.getType() == HitResult.Type.ENTITY) {
                            interactEntity(entity.getEntity());
                            hitResult.cancel();
                        } else if (currentInteractTarget instanceof BlockHitResult hit
                                && hit.getType() == HitResult.Type.BLOCK
                                && interactBlock(hit).isFinished()) {
                            hitResult.cancel();
                        }
                    }
                }
            }
        }
    }

    /** @return false only when RotationManager accepted a deferred entity interaction. */
    public boolean interactEntity(Entity target) {
        if (entityMode.get().isLegal()) {
            return processLegalInteract(target);
        } else {
            return processIllegalInteract(target);
        }
    }

    public void finishEntityGhostHand(boolean completed, Runnable callback) {
        if (callback == null) return;
        if (!completed) {
            InvExtra.INSTANCE.pushPostTickGhostHandCallback(callback);
        } else {
            callback.run();
        }
    }

    private boolean processLegalInteract(Entity target) {
        var player = mc.player;
        if (player == null) return false;
        return switch (entityMode.get()) {
            case DELAY_MOVEMENT -> processDelayMovementInteract(target, true);
            case MOVEMENT_POST -> processDelayMovementInteract(target, false);
            case LEGACY_SLIENT_ROT -> processLegacySnapInteract(target);
            case NONE -> {
                InteractionTasks.interactEntity(
                        mc.player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
                yield true;
            }
        };
    }

    private boolean processDelayMovementInteract(Entity target, boolean interactBeforeMovement) {
        final double interactRange = CombatExtra.INSTANCE.getAttackAtTargetRange(target);
        boolean canDirectlyHit = RaycastUtils.canRaycastHit(
                mc.player,
                PlayerStateManager.INSTANCE.lastPitch,
                PlayerStateManager.INSTANCE.lastYaw,
                target,
                interactRange);
        if (canDirectlyHit) {
            InteractionTasks.interactEntity(
                    mc.player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
            return true;
        }

        Vec3 playerPosition = mc.player.position();
        Vec3 teleportTarget = null;
        if (!TargetSelector.INSTANCE.isWithinAttackRange(playerPosition, target, interactRange)) {
            if (!canUseTp()) return true;
            teleportTarget =
                    MovTasks.tpAttackSearch(playerPosition, target.getBoundingBox(), interactRange, 9.9, 1).stream()
                            .findFirst()
                            .orElse(null);
            if (teleportTarget == null
                    || !TargetSelector.INSTANCE.isWithinAttackRange(teleportTarget, target, interactRange)) {
                return true;
            }
        }

        if (interactBeforeMovement) {
            InteractionTasks.interactEntity(
                    mc.player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
        }

        Vec3 precomputedTeleportTarget = teleportTarget;
        Vec3[] teleportedPosition = {null};
        boolean[] distancePassInteract = {true};
        return !RotationManager.INSTANCE.request(RotationManager.ofEntity(() -> distancePassInteract[0] ? target : null)
                .preTickTask(() -> {
                    LocalPlayer player = mc.player;
                    Vec3 originalPosition = player.position();
                    if (!TargetSelector.INSTANCE.isWithinAttackRange(originalPosition, target, interactRange)
                            && precomputedTeleportTarget != null
                            && originalPosition.distanceToSqr(playerPosition) <= 1E-7
                            && precomputedTeleportTarget.distanceToSqr(originalPosition) > 1E-7) {
                        teleportedPosition[0] = precomputedTeleportTarget;
                        player.setPos(precomputedTeleportTarget.add(0, 9E-8, 0));
                    }
                    if (!TargetSelector.INSTANCE.isWithinAttackRange(player.position(), target, interactRange)) {
                        distancePassInteract[0] = false;
                        player.setPos(originalPosition);
                        teleportedPosition[0] = null;
                    }
                })
                .postTickTask(() -> {
                    LocalPlayer player = mc.player;
                    if (distancePassInteract[0] && !interactBeforeMovement) {
                        InteractionTasks.interactEntity(
                                player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
                    }
                    if (teleportedPosition[0] != null) {
                        Vec3 movementDelta = player.position().subtract(teleportedPosition[0]);
                        player.setPos(playerPosition);
                        player.move(MoverType.PLAYER, movementDelta);
                        teleportedPosition[0] = null;
                    }
                }));
    }

    private final Random attackOffsetRand = new Random();

    private boolean processLegacySnapInteract(Entity target) {

        double attackRange = CombatTasks.getCombatExtra().getAttackAtTargetRange(target);
        boolean canDirectlyHit = RaycastUtils.canRaycastHit(
                mc.player,
                PlayerStateManager.INSTANCE.lastPitch,
                PlayerStateManager.INSTANCE.lastYaw,
                target,
                attackRange);
        if (canDirectlyHit) {
            // already actioned in caller
            // may not actioned in caller, fix it
            InteractionTasks.interactEntity(
                    mc.player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
            return true;
        }
        Vec3 vec3d = mc.player.position();
        Vec3 predictedEyePos = TargetSelector.INSTANCE.getBestAttackEyePos(vec3d, target.getBoundingBox());
        boolean distancePassAttack = TargetSelector.INSTANCE.isWithinAttackRange(vec3d, mc.player, attackRange);
        if (tpInteract.get().positive() && !distancePassAttack) {

            Vec3 vec3d1 = MovTasks.tpAttackSearch(vec3d, target.getBoundingBox(), attackRange, 9.9, 1).stream()
                    .findFirst()
                    .orElse(null);
            // calculateBestReachPos(vec3d, target.getBoundingBox());
            if (vec3d1 != null && vec3d1.distanceToSqr(vec3d) > 1E-7) {
                mc.player.setPos(vec3d1.add(0, 9E-8, 0));
                predictedEyePos = TargetSelector.INSTANCE.getBestAttackEyePos(vec3d, target.getBoundingBox());
            }
            // backoff
            if (!TargetSelector.INSTANCE.isWithinAttackRange(vec3d, mc.player, attackRange)) {
                distancePassAttack = false;
                mc.player.setPos(vec3d);
                // skip attack
            }
        }
        // after move player, do target
        if (distancePassAttack) {

            if (mc.player.isUsingItem()) {
                mc.player.releaseUsingItem();
                mc.getConnection()
                        .send(new ServerboundPlayerActionPacket(
                                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
            }
            Vec3 eyePos = target.getEyePosition();
            Vec3 targetPos = target.position();
            double percentage = attackOffsetRand.nextDouble(0.8d, 1.00d);
            Vec3 attackOffsetted = targetPos.add(eyePos.subtract(targetPos).scale(percentage));
            attackOffsetted.add(
                    attackOffsetRand.nextDouble(-0.05d, 0.05d),
                    attackOffsetRand.nextDouble(-0.05d, 0.05d),
                    attackOffsetRand.nextDouble(-0.05d, 0.05d));
            Vec3 cacheDirection = attackOffsetted.subtract(predictedEyePos).normalize();
            // mace
            LegacySnapRotManager.INSTANCE.snapAt(cacheDirection, false);
            InteractionTasks.interactEntity(
                    mc.player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
        }
        return true;
    }
    // shit mountains copied from Attack
    private boolean processIllegalInteract(Entity target) {
        var player = mc.player;
        if (player == null) return true;
        final double attackRange = CombatTasks.getCombatExtra().getAttackRange();
        boolean alreadyAtTarget = RaycastUtils.canRaycastHit(
                mc.player, PlayerStateManager.INSTANCE.lastPitch, PlayerStateManager.INSTANCE.lastYaw, target);
        // rewrite tp system
        Deque<MovTasks.MovInfo> movementStack = new ArrayDeque<>();
        Deque<MovTasks.MovInfo> shouldMoveBackStack = new ArrayDeque<>();
        Vec3 currentStartPos = mc.player.position();
        movementStack.addLast(MovTasks.MovInfo.createNoUpdate(mc.player.position()));
        shouldMoveBackStack.addFirst(MovTasks.MovInfo.createNoUpdate(mc.player.position()));
        boolean alreadyInRange = alreadyAtTarget
                || TargetSelector.INSTANCE.isWithinAttackRange(
                        player.position(),
                        target,
                        attackRange); // target.getBoundingBox().squaredMagnitude(player.getEyePosition()) <
        // MathUtils.s2(attackRange);
        // mace hack、
        boolean useTp = canUseTp();
        boolean useExactAttack = useTp && (!alreadyInRange);
        boolean currentSuccessful = true;
        boolean vanillaSuccessful = false;
        Vec3 top = movementStack.peekLast().vec3d();
        if (alreadyAtTarget) {
            vanillaSuccessful = true;
        } else if (target.getBoundingBox().distanceToSqr(top.add(0, mc.player.getEyeHeight(), 0))
                <= MathUtils.s2(CombatTasks.getCombatExtra().getAttackRange())) {
            vanillaSuccessful = true;
        }
        // exact attack
        if (useExactAttack) {
            if (processExactInteract(player, target, movementStack, shouldMoveBackStack, vanillaSuccessful, useTp)) {
                currentSuccessful = true;
            } else {
                currentSuccessful = false;
            }
        } else {
            currentSuccessful = vanillaSuccessful;
        }

        if (currentSuccessful) {
            // start execute
            var iter = movementStack.iterator();
            Preconditions.checkArgument(iter.hasNext());
            Vec3 vec3d1 = iter.next().vec3d();
            MovTasks.MovingContext movingContext = MovTasks.MovingContext.create(vec3d1);
            List<MovTasks.MovInfo> moveInfos = new ArrayList<>();
            iter.forEachRemaining(moveInfos::add);
            shouldMoveBackStack.removeFirst();
            int movingToBundleCnt = moveInfos.size();
            moveInfos.addAll(shouldMoveBackStack);
            //                MovTasks.scheduleFarawayMoveInternal(moveInfos, false, movingContext, false);
            // attack
            List<MovTasks.StepActionBundle> actionBundles =
                    MovTasks.createMovingPacketsForMovSequence(movingContext, moveInfos, true, false);
            for (int i = 0; i < movingToBundleCnt; ++i) {
                actionBundles.get(i).run();
            }
            // processDuplicateAttack(player, target, moveInfos, movingContext, maceAttack);
            InteractionTasks.interactEntity(
                    player, target, InteractionHand.MAIN_HAND, swingHandEntity.get().swing());
            for (int i = movingToBundleCnt; i < actionBundles.size(); ++i) {
                if (actionBundles.get(i).success) {
                    actionBundles.get(i).run();

                } else {
                    List<MovTasks.MovInfo> leftTasks = moveInfos.subList(i, moveInfos.size());
                    Tasks.scheduleDelayed(
                            () -> {
                                MovTasks.scheduleFarawayMoveInternal(leftTasks, false, movingContext.resetTick(), true);
                            },
                            1);
                    break;
                }
            }

            // force resync position to origin
            if (useTp && (!shouldMoveBackStack.isEmpty() || !movementStack.isEmpty())) {
                mc.player.setPos(currentStartPos);
                // feature
                MovTasks.setupAutoResync();
            }
            // check fall damage
            List<MovTasks.MovInfo> movementList = Streams.concat(movementStack.stream(), shouldMoveBackStack.stream())
                    .toList();

            int size = movementList.size();

            if (size > 1) {
                double maxY = Integer.MIN_VALUE;
                double minY = Integer.MAX_VALUE;
                for (var i = 0; i < size - 1; ++i) {
                    maxY = Math.max(maxY, movementList.get(i).vec3d().y);
                    minY = Math.min(minY, movementList.get(i).vec3d().y);
                }
                // calculate max deltaY
                if (Math.abs(maxY - minY) > player.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) - 1) {
                    PlayerNoFallStatusAccess.of((LocalPlayer) player).setForceNoFall(true);
                    // in case that resync packet cause OnGround falldamage
                    player.setOnGround(false);
                }
            }
            return true;
        }
        // next, can continue
        return true;
    }

    private boolean processExactInteract(
            Player player,
            Entity target,
            Deque<MovTasks.MovInfo> movementStack,
            Deque<MovTasks.MovInfo> shouldMoveBackStack,
            boolean vanillaSuccess,
            boolean useTp) {
        // how to manage exact attack and mace hack
        // fixed : can not tp to shulker insidef
        // should teleport the player to the pos of target entity
        PositionPredict positionPredict = CombatTasks.getPositionPredict();
        if (vanillaSuccess) {
            if (!positionPredict.considerAntiShield(target)) {
                return true;
            }
        }
        if (!useTp) {
            return false;
        }
        double range = CombatExtra.INSTANCE.getAttackAtTargetRange(player)
                + tpInteract.get().getValue();
        Vec3 current = player.position();
        // feat : teleporting position should met the need of antishield
        Vec3 targetPos = positionPredict.getExactAttackPosition(target);

        if (targetPos != null) {
            // common atttack?
            List<Vec3> tpSequence = MovTasks.generateTpSequence(current, targetPos, false, 1.5 * range, true);
            List<Vec3> tpSequenceBack = MovTasks.generateTpSequence(targetPos, current, false, 1.5 * range, true);
            if ((tpSequence.size() == 2 || tpSequence.size() == 4)
                    && (tpSequenceBack.size() == 2 || tpSequenceBack.size() == 4)) {
                // correct tp sequence
                // try compact mace hack

                if (tpSequence.size() == 2) {
                    // can directly tp
                    movementStack.addLast(MovTasks.MovInfo.createNotOnGround(tpSequence.get(1)));

                } else {
                    movementStack.addLast(MovTasks.MovInfo.createNotOnGround(tpSequence.get(1)));
                    movementStack.addLast(MovTasks.MovInfo.createNotOnGround(tpSequence.get(2)));
                    movementStack.addLast(MovTasks.MovInfo.createNotOnGround(tpSequence.get(3)));
                }
                //  Debug.info(movementStack);
                int size = tpSequenceBack.size();

                for (int i = size - 2; i >= 0; --i) {
                    shouldMoveBackStack.addFirst(MovTasks.MovInfo.create(tpSequenceBack.get(i)));
                }
                return true;
            }
        }
        return vanillaSuccess;
    }

    public boolean placeBlock(BlockPos pos) {
        return placeBlock(pos, InteractionHand.MAIN_HAND);
    }

    public boolean placeBlock(BlockPos pos, InteractionHand hand) {
        FlagEntry<BlockHitResult> hitResult = InteractionTasks.getPlaceSupportingResult(pos, blockPlaceOption.get());
        if (InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
            return interactBlock(hitResult.val(), hand).isFinished();
        } else return false;
    }

    public InteractResult placeBlockStrict(BlockPos pos, BlockState state) {
        return placeBlockStrict(pos, state, InteractionHand.MAIN_HAND);
    }

    public InteractResult placeBlockStrict(BlockPos pos, BlockState state, InteractionHand hand) {
        FlagEntry<BlockHitResult> hitResult = InteractionTasks.getPlaceSupportingResult(pos, blockPlaceOption.get());
        if (InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
            return interactBlockResult(hitResult.val(), state, hand);
        } else return InteractResult.UNREACHABLE_STATE;
    }

    public FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, Direction preferredDirection) {
        return InteractionTasks.getPlaceSupportingResult(
                playerPos, blockPos, preferredDirection, blockPlaceOption.get());
    }

    public List<FlagEntry<BlockHitResult>> getAllPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, Direction preferredDirection) {
        return InteractionTasks.getAllPlaceSupportingResult(
                playerPos, blockPos, preferredDirection, blockPlaceOption.get());
    }

    public InteractResult interactBlock(BlockPos pos) {
        return interactBlock(pos, InteractionHand.MAIN_HAND);
    }

    public InteractResult interactBlock(BlockPos pos, InteractionHand hand) {
        return interactBlock(InteractionTasks.createHitResult(pos, mc.player.position()), hand);
    }

    public InteractResult interactBlock(BlockHitResult hitResult) {
        return interactBlock(hitResult, InteractionHand.MAIN_HAND);
    }

    public InteractResult interactBlock(BlockHitResult hitResult, InteractionHand hand) {
        return interactBlockResult(hitResult, null, hand);
    }

    /**
     * Interact with a placing hit result, allowing yaw deceive placement for {@code targetState}.
     * The held item must already be the item to place.
     */
    public InteractResult interactPlaceBlock(BlockHitResult hitResult, @Nullable BlockState targetState) {
        return interactPlaceBlock(hitResult, targetState, InteractionHand.MAIN_HAND);
    }

    public InteractResult interactPlaceBlock(BlockHitResult hitResult, @Nullable BlockState targetState, InteractionHand hand) {
        return interactBlockResult(hitResult, targetState, hand);
    }

    private InteractResult interactBlockResult(BlockHitResult hitResult, @Nullable BlockState targetState, InteractionHand hand) {
        boolean isWithinDistance =
                InteractExtra.INSTANCE.isWithinInteractRange(mc.player.position(), hitResult.getBlockPos());
        boolean canDirectlyHit = RaycastUtils.canRaycastHit(
                mc.player,
                PlayerStateManager.INSTANCE.lastPitch,
                PlayerStateManager.INSTANCE.lastYaw,
                hitResult.getBlockPos(),
                InteractExtra.INSTANCE.getBlockReachDistance());
        // 目标状态需要旋转欺骗时不能直接走 handlePlaceMode：它可能先发旋转再放方块，
        // 而欺骗用的 pitch/yaw 是按「当前」视角算出来的
        boolean deceive = targetState != null && BlockRotate.INSTANCE.hasPlaceYawDeceive(hitResult, targetState);
        if (deceive) {
            if (!canDirectlyHit && blockMode.get() == LegalInteractMode.NONE && canUseTp() && !isWithinDistance) {
                return TpInteract.INSTANCE.tpAndInteractBlock(
                                hitResult, hand, swingHandBlock.get().swing(), () -> BlockRotate.INSTANCE
                                        .handleYawDeceivePlace(
                                                blockMode.get(),
                                                hitResult,
                                                hand,
                                                targetState,
                                                swingHandBlock.get().swing())
                                        .isFinished())
                        ? InteractResult.SUCCESS
                        : InteractResult.OUT_OF_RANGE;
            }
            if (!canDirectlyHit && !isWithinDistance && blockMode.get() != LegalInteractMode.NONE)
                return InteractResult.OUT_OF_RANGE;
            return BlockRotate.INSTANCE.handleYawDeceivePlace(
                    blockMode.get(),
                    hitResult,
                    hand,
                    targetState,
                    swingHandBlock.get().swing());
        }
        if (canDirectlyHit) {
            InteractionTasks.interactBlock(hand, hitResult, swingHandBlock.get().swing());
            return InteractResult.SUCCESS;
        }
        switch (blockMode.get()) {
            case NONE -> {
                if (canUseTp() && !isWithinDistance) {
                    return TpInteract.INSTANCE.tpAndInteractBlock(
                                    hitResult, hand, swingHandBlock.get().swing())
                            ? InteractResult.SUCCESS
                            : InteractResult.OUT_OF_RANGE;
                }
                InteractionTasks.interactBlock(
                        hand, hitResult, swingHandBlock.get().swing());
                return InteractResult.SUCCESS;
            }
            default -> {
                if (isWithinDistance) {
                    return InteractionTasks.handlePlaceMode(
                            blockMode.get(),
                            hitResult,
                            hand,
                            swingHandBlock.get().swing());
                }
                return InteractResult.OUT_OF_RANGE;
            }
        }
    }

    public void onRender3D(Event<Render3D> event) {
        if (!renderAttackTarget.get() || mc.player == null) return;
        RenderUtils.startDrawVirtual(event.context.stack());
        try {
            entityTargetCollector.render3D(event.context.stack(), event.context.partialTicks());
            blockTargetCollector.render3D(event.context.stack(), event.context.partialTicks());
        } finally {
            RenderUtils.stopDrawVirtual(event.context.stack());
        }
    }

    private final RenderCollector<Entity> entityTargetCollector =
            RenderCollectors.createEntityBoxCollector(false, true, false);
    private final RenderCollector<AABB> blockTargetCollector = RenderCollectors.createBoxCollector(false, true, false);

    private void updateRenderCollector() {
        entityTargetCollector.clear();
        blockTargetCollector.clear();
        if (checkNull() || !renderAttackTarget.get() || currentInteractTarget == null) return;

        if (currentInteractTarget instanceof BlockHitResult hitResult && hitResult.getType() == HitResult.Type.BLOCK) {
            BlockPos hitPos = hitResult.getBlockPos();
            VoxelShape shape = mc.level.getBlockState(hitPos).getShape(mc.level, hitPos);
            if (shape.isEmpty()) return;
            var box = shape.bounds().move(hitPos);
            float dist = (float) box.getCenter().subtract(mc.player.getEyePosition()).length();
            float opacity = Math.min(0.6F, 0.20F + dist * 0.02F);
            blockTargetCollector.submit(
                    box,
                    ColorUtils.withAlpha(renderAttackColor.get().color(), opacity)
                            .getRGB());
        } else if (currentInteractTarget instanceof EntityHitResult hitResult
                && hitResult.getType() == HitResult.Type.ENTITY) {
            Entity entity = hitResult.getEntity();
            float dist = (float) entity.position()
                    .add(0, entity.getBbHeight() * 0.5, 0)
                    .subtract(mc.player.getEyePosition())
                    .length();
            float opacity = Math.min(0.6F, 0.20F + dist * 0.02F);
            entityTargetCollector.submit(
                    entity,
                    ColorUtils.withAlpha(renderAttackColor.get().color(), opacity)
                            .getRGB());
        }
    }
}
