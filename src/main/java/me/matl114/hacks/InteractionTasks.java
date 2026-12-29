package me.matl114.hacks;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.annotation.Nonnull;
import lombok.Getter;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.UseItemOnBlock;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ModuleManager;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.interact.*;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.LegacySnapRotManager;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.move.RotationManager;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.interact.InteractHandler;
import me.matl114.hacks.utils.interact.TaskAction;
import me.matl114.hacks.utils.interact.UseHandler;
import me.matl114.hacks.utils.interact.UseOnBlockHandler;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.hooks.ViaFabricPlusHooks;
import me.matl114.managers.Tasks;
import me.matl114.utils.*;
import me.matl114.utils.collections.FlagEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.FrontAndTop;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.state.properties.RotationSegment;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.InfestedRotatedPillarBlock;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BellAttachType;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import me.matl114.hacks.utils.RaycastUtils;
import me.matl114.hacks.utils.EntityUtils;
import me.matl114.hacks.utils.AttributeUtils;
import me.matl114.hacks.utils.InteractUtils;

public class InteractionTasks {
    public static void init() {}

    private static Minecraft mc = Minecraft.getInstance();
    private static final Set<Block> weirdBoxes = Set.of(Blocks.LECTERN);
    private static final Set<Block> buggyBoxes = Set.of(
            Blocks.CHEST,
            Blocks.TRAPPED_CHEST,
            Blocks.CHORUS_PLANT,
            Blocks.KELP,
            Blocks.KELP_PLANT,
            Blocks.TWISTING_VINES,
            Blocks.TWISTING_VINES_PLANT,
            Blocks.WEEPING_VINES,
            Blocks.WEEPING_VINES_PLANT,
            Blocks.REDSTONE_WIRE);
    //
    //    public static void placeBlock(int idx, BlockHitResult result){
    //
    //    }

    public static boolean interactItem(InteractionHand hand, boolean realInteract, boolean swingHand) {
        return interactItem(
                hand,
                PlayerStateManager.INSTANCE.lastServerSidePitch,
                PlayerStateManager.INSTANCE.lastServerSideYaw,
                realInteract,
                swingHand);
    }

    public static boolean interactItem(InteractionHand hand, Vec3 rot, boolean realInteract, boolean swingHand) {
        return interactItem(
                hand, EntityUtils.rotationToPitch(rot), EntityUtils.rotationToYaw(rot), realInteract, swingHand);
    }

    public static InteractionResult interactItem(InteractionHand hand, float pitch, float yaw) {
        Vec2 storePY = new Vec2(mc.player.getXRot(), mc.player.getYRot());
        EntityUtils.setEntityPitchSafe(mc.player, pitch);
        PlayerStateManager.setPlayerYawSafe(mc.player, yaw);
        var actionResult = mc.gameMode.useItem(mc.player, hand);
        mc.player.setXRot(storePY.x);
        mc.player.setYRot(storePY.y);
        return actionResult;
    }

    /**
     * Uses the item in {@code hand} while facing {@code rotation}. An empty component falls back to the
     * player's current client rotation, so {@link Rotation#EMPTY} uses the item exactly where the player looks.
     */
    public static InteractionResult interactItem(InteractionHand hand, Rotation rotation) {
        return interactItem(hand, rotation.getPitch(mc.player.getXRot()), rotation.getYaw(mc.player.getYRot()));
    }

    public static boolean interactItem(InteractionHand hand, float pitch, float yaw, boolean realInteract, boolean swingHand) {
        if (realInteract || !ViaFabricPlusHooks.isSupportDupRot()) {
            var actionResult = interactItem(hand, pitch, yaw);
            if (swingHand) {
                InteractUtils.swingHandIfSuccess(actionResult, hand);
            }
            return actionResult.consumesAction();
        } else {
            LegacySnapRotManager.INSTANCE.snapAt(pitch, yaw, true);
            return false;
        }
    }

    public static InteractionResult interactBlock(InteractionHand hand, BlockHitResult hitResult) {
        Vec2 storePY = new Vec2(mc.player.getXRot(), mc.player.getYRot());
        // use true fucking rotation .
        mc.player.setXRot(PlayerStateManager.INSTANCE.lastServerSidePitch);
        mc.player.setYRot(PlayerStateManager.INSTANCE.lastServerSideYaw);
        InteractionResult actionResult2 = mc.gameMode.useItemOn(mc.player, hand, hitResult);
        mc.player.setXRot(storePY.x);
        mc.player.setYRot(storePY.y);
        return actionResult2;
    }

    public static void interactBlock(InteractionHand hand, BlockHitResult result, boolean swing) {
        InteractionResult actionResult2 = interactBlock(hand, result);
        if (swing) {
            InteractUtils.swingHandIfSuccess(actionResult2, hand);
            return;
        }
    }

    public static void interactEntity(Player player, Entity entity, InteractionHand hand, boolean swing) {
        // 26.2: MultiPlayerGameMode 只保留 4 参数的 interact（含 EntityHitResult），
        // 原 interactAt + interact 的两段式已合并。
        InteractionResult result = mc.gameMode.interact(
                player, entity, RaycastUtils.createRealHitResult(entity, player.getEyePosition()), hand);
        if (swing) {
            InteractUtils.swingHandIfSuccess(result, InteractionHand.MAIN_HAND);
        }
    }

    public static boolean addPostRotationCorrectTask(BlockPos pos, Runnable callback) {
        return RotationManager.INSTANCE.request(
                RotationManager.ofBlock(() -> pos).applyMoveFix(true).postTickTask(callback));
    }

    public static Vec3 createBlockRayCastDirection(BlockPos pos) {
        return createBlockRayCastDirection(pos, mc.player.position());
    }

    public static Vec3 createBlockRayCastDirection(BlockPos pos, Vec3 playerPos) {
        return InteractExtra.INSTANCE.getRaycast(playerPos, pos);
    }

    public static InteractResult handlePlaceMode(LegalInteractMode mode, BlockHitResult result, InteractionHand hand) {
        return handlePlaceMode(mode, result, hand, true);
    }

    public static boolean canHandleInteract(LegalInteractMode mode, BlockHitResult result) {
        return canHandleInteract(mode, new TaskAction.UseOnBlock(UseOnBlockHandler.DEFAULT, InteractionHand.MAIN_HAND, result));
    }

    public static boolean canDirectHit(BlockHitResult result) {
        return RaycastUtils.canRaycastHit(
                mc.player,
                PlayerStateManager.INSTANCE.lastPitch,
                PlayerStateManager.INSTANCE.lastYaw,
                result.getBlockPos(),
                InteractExtra.INSTANCE.getBlockReachDistance());
    }

    /** Returns whether {@code action} can be scheduled under {@code mode} this tick. */
    public static boolean canHandleInteract(LegalInteractMode mode, TaskAction action) {
        if (action instanceof TaskAction.Status) return false;
        if (canDirectHit(action)) return true;
        return switch (mode) {
            case LEGACY_SLIENT_ROT, NONE -> true;
                // 模拟提交 handlePlaceMode 会发出的转头请求：与已有请求视角兼容（例如同视角）时也能成功
            case DELAY_MOVEMENT, MOVEMENT_POST -> RotationManager.INSTANCE.canRequest(createRaycastRequest(action));
        };
    }

    /**
     * Whether the last rotation sent to the server already matches {@code rotation}. Only the components that
     * {@code rotation} carries are compared, so {@link Rotation#EMPTY} always matches.
     */
    public static boolean canDirectUse(Rotation rotation) {
        PlayerStateManager state = PlayerStateManager.INSTANCE;
        return !state.isRotationDifferent(rotation.getPitch(state.lastPitch), rotation.getYaw(state.lastYaw));
    }

    public static InteractResult handlePlaceMode(
            LegalInteractMode mode, BlockHitResult result, InteractionHand hand, boolean swingHand) {
        return handlePlaceMode(mode, new TaskAction.UseOnBlock(UseOnBlockHandler.DEFAULT, hand, result), swingHand);
    }

    /**
     * Interacts with the block of {@code result} through {@code handler}. A {@link UseHandler} is aimed at the block
     * (the same direction {@link LegalInteractMode#LEGACY_SLIENT_ROT} rotates to for a block placement).
     */
    public static InteractResult handlePlaceMode(
            LegalInteractMode mode, BlockHitResult result, InteractionHand hand, boolean swingHand, InteractHandler handler) {
        TaskAction action =
                switch (handler) {
                    case UseOnBlockHandler useOnBlock -> new TaskAction.UseOnBlock(useOnBlock, hand, result);
                    case UseHandler use -> new TaskAction.UseItem(
                            use, hand, Rotation.from(createBlockRayCastDirection(result.getBlockPos())));
                };
        return handlePlaceMode(mode, action, swingHand);
    }

    /**
     * Performs the interaction carried by {@code action} under {@code mode}, with the hand and target it carries. Only
     * {@link #canDirectHit(TaskAction)} and the raycast ({@link #createRaycastRequest}, {@link #createRaycastRotation})
     * differ between a block interaction and an item use.
     */
    public static InteractResult handlePlaceMode(LegalInteractMode mode, TaskAction action, boolean swingHand) {
        boolean directlyHit = canDirectHit(action);
        switch (mode) {
            case DELAY_MOVEMENT -> {
                if (!directlyHit) {
                    if (!RotationManager.INSTANCE.request(createRaycastRequest(action))) {
                        return InteractResult.ROTATION_CONFLICT;
                    }
                    RotationManager.INSTANCE.startQueuePacket();
                }
                performInteract(action, swingHand);
                return InteractResult.SUCCESS;
            }
            case MOVEMENT_POST -> {
                if (!directlyHit) {
                    if (!RotationManager.INSTANCE.request(
                            createRaycastRequest(action).postTickTask(() -> performInteract(action, swingHand)))) {
                        return InteractResult.ROTATION_CONFLICT;
                    }
                    return InteractResult.PENDING_SUCCESS;
                } else {
                    performInteract(action, swingHand);
                    return InteractResult.SUCCESS;
                }
            }
            case LEGACY_SLIENT_ROT -> {
                if (!directlyHit) {
                    Rotation rotation = createRaycastRotation(action);
                    PlayerStateManager state = PlayerStateManager.INSTANCE;
                    LegacySnapRotManager.INSTANCE.snapAt(
                            rotation.getPitch(state.lastPitch), rotation.getYaw(state.lastYaw), false);
                }
                performInteract(action, swingHand);
                return InteractResult.SUCCESS;
            }
            case NONE -> {
                performInteract(action, swingHand);
                return InteractResult.SUCCESS;
            }
        }
        throw new IllegalStateException("Unhandled interaction mode: " + mode);
    }

    /**
     * Whether {@code action} can be performed with the rotation last sent to the server. A {@link TaskAction.Status}
     * has no target, so it never needs a rotation.
     */
    public static boolean canDirectHit(TaskAction action) {
        return switch (action) {
            case TaskAction.UseOnBlock useOnBlock -> canDirectHit(useOnBlock.hitResult());
            case TaskAction.UseItem useItem -> canDirectUse(useItem.rotation());
            case TaskAction.Status status -> true;
        };
    }

    /**
     * The rotation request that turns to {@code action}'s target, with move fix applied. A {@link TaskAction.Status}
     * gets an empty request.
     */
    private static RotationManager.RotationRequestImpl<?> createRaycastRequest(TaskAction action) {
        return switch (action) {
            case TaskAction.UseOnBlock useOnBlock -> RotationManager.ofBlock(useOnBlock.hitResult()::getBlockPos)
                    .applyMoveFix(true);
            case TaskAction.UseItem useItem -> RotationManager.ofDirection(useItem.rotation())
                    .applyMoveFix(true);
            case TaskAction.Status status -> new RotationManager.LookDirectionRequest();
        };
    }

    /**
     * The rotation {@link LegalInteractMode#LEGACY_SLIENT_ROT} snaps to for {@code action}. A {@link TaskAction.Status}
     * gets {@link Rotation#EMPTY}.
     */
    private static Rotation createRaycastRotation(TaskAction action) {
        return switch (action) {
            case TaskAction.UseOnBlock useOnBlock -> Rotation.from(
                    createBlockRayCastDirection(useOnBlock.hitResult().getBlockPos()));
            case TaskAction.UseItem useItem -> useItem.rotation();
            case TaskAction.Status status -> Rotation.EMPTY;
        };
    }

    /**
     * {@link LegalInteractMode#USEITEM_PACKET} predicts a use-item packet toward the block before performing the
     * carried interaction.
     */
    private static void performUseItemPacket(TaskAction action) {
        switch (action) {
            case TaskAction.UseOnBlock useOnBlock -> {
                BlockHitResult hitResult = useOnBlock.hitResult();
                Vec2 rotation = EntityUtils.rotationToPitchYaw(
                        createBlockRayCastDirection(hitResult.getBlockPos()).normalize());
                mc.gameMode.startPrediction(
                        mc.level, (i) -> new ServerboundUseItemPacket(useOnBlock.hand(), i, rotation.y, rotation.x));
            }
            case TaskAction.UseItem useItem -> {
                Rotation rotation = useItem.rotation();
                PlayerStateManager state = PlayerStateManager.INSTANCE;
                float pitch = rotation.getPitch(state.lastServerSidePitch);
                float yaw = rotation.getYaw(state.lastServerSideYaw);
                mc.gameMode.startPrediction(mc.level, (i) -> new ServerboundUseItemPacket(useItem.hand(), i, yaw, pitch));
            }
            case TaskAction.Status status -> {
            }
        }
    }

    private static void performInteract(TaskAction action, boolean swingHand) {
        InteractionResult actionResult = action.interact();
        if (swingHand) {
            InteractUtils.swingHandIfSuccess(actionResult, action.hand());
        }
    }

    public static void finishInteractGhostHand(LegalInteractMode mode, Runnable callback) {
        finishInteractGhostHand(mode.canMultiRotPlace(), callback);
    }

    /** {@code canMultiPlace} 为 true 时立即执行 {@code callback}，否则推迟到本 tick 末。 */
    public static void finishInteractGhostHand(boolean canMultiPlace, Runnable callback) {
        if (callback == null) return;
        if (!canMultiPlace) {
            InvExtra.INSTANCE.pushPostTickGhostHandCallback(callback);
        } else {
            callback.run();
        }
    }

    public static boolean checkInHead(BlockPos targetPos, Vec3 playerPos) {
        BlockState state = mc.level.getBlockState(targetPos);
        if (weirdBoxes.contains(state.getBlock()) || buggyBoxes.contains(state.getBlock())) {
            return false;
        }
        AABB boundary = getPositionPlaceBoundary(targetPos, state);
        return interactExtra.getPotentialEyeHeights(playerPos).anyMatch(boundary::contains);
    }

    public static boolean isSpecialPositionPlaceState(BlockState state) {
        return state.is(BlockTags.FENCES)
                || state.is(BlockTags.WALLS)
                || state.is(BlockTags.DOORS)
                || state.is(BlockTags.STAIRS)
                || weirdBoxes.contains(state.getBlock())
                || buggyBoxes.contains(state.getBlock());
    }

    public static AABB getPositionPlaceBoundary(BlockPos pos, BlockState state) {
        var shape = state.getShape(mc.level, pos, CollisionContext.of(mc.player));
        if (shape.isEmpty()) {
            shape = state.getCollisionShape(mc.level, pos);
        }
        if (shape.isEmpty()) {
            return new AABB(pos);
        }

        List<AABB> shapeBoxes = shape.toAabbs();
        double minX = pos.getX();
        double minY = pos.getY();
        double minZ = pos.getZ();
        double maxX = pos.getX() + 1;
        double maxY = pos.getY() + 1;
        double maxZ = pos.getZ() + 1;
        for (AABB localBox : shapeBoxes) {
            AABB box = localBox.move(pos);
            minX = Math.max(minX, box.minX);
            minY = Math.max(minY, box.minY);
            minZ = Math.max(minZ, box.minZ);
            maxX = Math.min(maxX, box.maxX);
            maxY = Math.min(maxY, box.maxY);
            maxZ = Math.min(maxZ, box.maxZ);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static boolean checkPositionPlace(BlockPos pos, Direction face, Vec3 playerPos) {
        Vec3 plateCenter = Vec3.atCenterOf(pos).relative(face, 0.5d);
        BlockState state = mc.level.getBlockState(pos);
        if (weirdBoxes.contains(state.getBlock()) || buggyBoxes.contains(state.getBlock())) {
            plateCenter = switch (face) {
                case DOWN -> new Vec3(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
                case UP -> new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                case NORTH -> new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 1);
                case SOUTH -> new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ());
                case WEST -> new Vec3(pos.getX() + 1, pos.getY() + 0.5, pos.getZ() + 0.5);
                case EAST -> new Vec3(pos.getX(), pos.getY() + 0.5, pos.getZ() + 0.5);};
        } else if (!state.isCollisionShapeFullBlock(mc.level, pos) || isSpecialPositionPlaceState(state)) {
            AABB boundary = getPositionPlaceBoundary(pos, state);
            plateCenter = switch (face) {
                case DOWN -> new Vec3(pos.getX() + 0.5, boundary.minY, pos.getZ() + 0.5);
                case UP -> new Vec3(pos.getX() + 0.5, boundary.maxY, pos.getZ() + 0.5);
                case NORTH -> new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, boundary.minZ);
                case SOUTH -> new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, boundary.maxZ);
                case WEST -> new Vec3(boundary.minX, pos.getY() + 0.5, pos.getZ() + 0.5);
                case EAST -> new Vec3(boundary.maxX, pos.getY() + 0.5, pos.getZ() + 0.5);};
        }
        Vec3 directionVec = Vec3.atLowerCornerOf(face.getUnitVec3i());
        Vec3 finalPlaceCenter = plateCenter;
        return interactExtra
                .getPotentialEyeHeights(playerPos)
                .anyMatch(eye -> eye.subtract(finalPlaceCenter).dot(directionVec) > 0);
    }

    public static boolean checkPositionPlace(BlockHitResult hitResult) {
        if (hitResult.isInside()) {
            return checkInHead(hitResult.getBlockPos(), mc.player.position());
        } else {
            return checkPositionPlace(hitResult.getBlockPos(), hitResult.getDirection(), mc.player.position());
        }
    }

    public static BlockHitResult createHitResult(BlockPos pos, Vec3 playerPos) {
        Vec3 lookVec = Vec3.atCenterOf(pos).subtract(playerPos.add(0, mc.player.getEyeHeight(), 0));
        Direction dir = Direction.getApproximateNearest(lookVec.x, lookVec.y, lookVec.z).getOpposite();
        List<Direction> list = new ArrayList<>();
        list.add(dir);
        for (var direction : new Direction[] {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
        }) {
            if (direction != dir) {
                list.add(direction);
            }
        }
        for (var direction : list) {
            boolean checkInHead = checkInHead(pos, playerPos);
            if (checkInHead || checkPositionPlace(pos, dir, playerPos)) {
                return new BlockHitResult(Vec3.atCenterOf(pos).relative(direction, 0.5), direction, pos, checkInHead);
            }
        }
        return RaycastUtils.createHitResult(pos, dir);
    }

    public static BlockHitResult createHitResult(BlockPos pos, Direction blockFace) {
        Vec3 endVec = Vec3.atCenterOf(pos).relative(blockFace, 0.5);
        return new BlockHitResult(endVec, blockFace, pos, checkInHead(pos, mc.player.position()));
    }

    public static FlagEntry<BlockHitResult> getInteractEntry(BlockHitResult result) {
        boolean mayInteract = InteractUtils.isInteractAcceptable(
                mc.level, mc.player, result.getBlockPos(), mc.level.getBlockState(result.getBlockPos()));
        return new FlagEntry<>(mayInteract, result);
    }
    public static boolean checkInteractRange(BlockPos interactBlockPos, Vec3 playerPos, double interactRange) {
        return interactExtra.isWithinInteractRange(playerPos, interactBlockPos, interactRange);
    }

    public static boolean checkInteractRange(BlockPos interactBlockPos, Vec3 playerPos) {
        return interactExtra.isWithinInteractRange(playerPos, interactBlockPos);
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(BlockPos blockPos, PlaceOption placeOption) {
        return getPlaceSupportingResult(blockPos, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            BlockPos blockPos, boolean enableAirPlace, boolean enablePositionPlace) {
        return getPlaceSupportingResult(
                mc.player.position(),
                blockPos,
                mc.player.getNearestViewDirection(),
                enableAirPlace,
                enablePositionPlace);
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            BlockPos blockPos, Direction preferredDirection, PlaceOption placeOption) {
        return getPlaceSupportingResult(
                blockPos, preferredDirection, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            BlockPos blockPos, Direction preferredDirection, boolean enableAirPlace, boolean enablePositionPlace) {
        return getPlaceSupportingResult(
                mc.player.position(), blockPos, preferredDirection, enableAirPlace, enablePositionPlace);
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, PlaceOption placeOption) {
        return getPlaceSupportingResult(playerPos, blockPos, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, boolean enableAirPlace, boolean enablePositionPlace) {
        return getPlaceSupportingResult(
                playerPos, blockPos, mc.player.getNearestViewDirection(), enableAirPlace, enablePositionPlace);
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, Direction preferredDirection, PlaceOption placeOption) {
        return getPlaceSupportingResult(
                playerPos, blockPos, preferredDirection, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos,
            BlockPos blockPos,
            Direction preferredDirection,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        return getPlaceSupportingResult(
                playerPos,
                blockPos,
                preferredDirection,
                interactExtra.getBlockReachDistance(),
                enableAirPlace,
                enablePositionPlace);
    }

    public static FlagEntry<BlockHitResult> getPlaceSupportingResult(
            Vec3 playerPos,
            BlockPos blockPos,
            Direction preferredDirection,
            double interactRange,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        Direction dir = preferredDirection;
        List<Direction> order = new ArrayList<>();
        order.add(dir);
        for (var direction : new Direction[] {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
        }) {
            if (direction != dir) {
                order.add(direction);
            }
        }
        Vec3 centerPos = Vec3.atCenterOf(blockPos);
        if (enableAirPlace) {
            if (!order.isEmpty() && checkInteractRange(blockPos, playerPos, interactRange)) {
                Direction availableDirection = order.get(0);
                Vec3 plateCenter = centerPos.relative(availableDirection, 0.5);
                return new FlagEntry<>(
                        false, new BlockHitResult(plateCenter, availableDirection.getOpposite(), blockPos, false));
            }
        }
        FlagEntry<BlockHitResult> result = null;
        BlockState currentState = mc.level.getBlockState(blockPos);
        // 开启 airPlace 时不检查可替换：当前是不可替换的方块时，按该位置是空气来模拟
        if (canInteractSelfPos(blockPos, enableAirPlace) && (enableAirPlace || currentState.canBeReplaced())) {
            if (checkInteractRange(blockPos, playerPos, interactRange)) {
                for (Direction direction : order) {
                    Vec3 plateCenter = centerPos.relative(direction, 0.5);
                    boolean mayInteract =
                            InteractUtils.isInteractAcceptable(mc.level, mc.player, blockPos, currentState);
                    if (checkInHead(blockPos, playerPos)) {
                        // ?
                        var re = new FlagEntry<>(
                                mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), blockPos, true));
                        if (!re.flag()) {
                            return re;
                        } else if (result == null) {
                            result = re;
                        }
                    } else {
                        if (enablePositionPlace || checkPositionPlace(blockPos, direction.getOpposite(), playerPos)) {
                            var re = new FlagEntry<>(
                                    mayInteract,
                                    new BlockHitResult(plateCenter, direction.getOpposite(), blockPos, false));
                            if (!re.flag()) {
                                return re;
                            } else if (result == null) {
                                result = re;
                            }
                        }
                    }
                }
            }
        }
        for (var direction : order) {
            Vec3 plateCenter = centerPos.relative(direction, 0.5);
            Vec3 interactBlockCenter = centerPos.relative(direction, 1.0D);
            BlockPos targetPos = BlockPos.containing(interactBlockCenter);
            if (!checkInteractRange(targetPos, playerPos, interactRange)) {
                continue;
            }
            BlockState interactState = mc.level.getBlockState(targetPos);
            if ((interactState.isAir() || interactState.liquid() || interactState.canBeReplaced())) {
                continue;
            }
            boolean mayInteract =
                    InteractUtils.isInteractAcceptable(mc.level, mc.player, targetPos, interactState);

            if (checkInHead(targetPos, playerPos)) {
                // ?
                var re = new FlagEntry<>(
                        mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), targetPos, true));
                if (!re.flag()) {
                    return re;
                } else if (result == null) {
                    result = re;
                }
            } else {
                if (enablePositionPlace || checkPositionPlace(targetPos, direction.getOpposite(), playerPos)) {
                    var re = new FlagEntry<>(
                            mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), targetPos, false));
                    if (!re.flag()) {
                        return re;
                    } else if (result == null) {
                        result = re;
                    }
                }
            }
        }
        return result;
    }

    /**
     * 能否点击到该位置自身：开启了 airPlace；或者该位置不是空气/液体；或者刚刚才被 ack 从其他方块更新成空气/液体
     * （需要开启 recentNonAirDetection），此时 crosshairTarget 可能是在 ack 到达之前更新的，仍然指向该位置。
     * 不判断该位置的方块是否可替换，由调用处自行判断。
     */
    public static boolean canInteractSelfPos(BlockPos pos, boolean enableAirPlace) {
        if (enableAirPlace) return true;
        BlockState currentState = mc.level.getBlockState(pos);
        if (!currentState.isAir() && !currentState.liquid()) return true;
        return interactExtra.recentNonAirDetection.get() && sequencedActionManager.isRecentNonAirLiquid(pos);
    }

    /**
     * 搜索得到的 {@code hitResult} 是否只因为 {@code target} 刚被 ack 更新成空气/液体才能点击它自身来放置
     * （见 {@link #canInteractSelfPos}）。这个机会很快就会过期，应当立刻放置。
     */
    public static boolean isRecentNonAirPlacement(BlockPos target, BlockHitResult hitResult, boolean enableAirPlace) {
        if (enableAirPlace || !hitResult.getBlockPos().equals(target)) return false;
        BlockState currentState = mc.level.getBlockState(target);
        return currentState.isAir() || currentState.liquid();
    }

    @Nonnull
    public static List<FlagEntry<BlockHitResult>> getAllPlaceSupportingResult(
            Vec3 playerPos, BlockPos blockPos, Direction preferredDirection, PlaceOption placeOption) {
        return getAllPlaceSupportingResult(
                playerPos, blockPos, preferredDirection, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static List<FlagEntry<BlockHitResult>> getAllPlaceSupportingResult(
            Vec3 playerPos,
            BlockPos blockPos,
            Direction preferredDirection,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        return getAllPlaceSupportingResult(
                playerPos,
                blockPos,
                preferredDirection,
                interactExtra.getBlockReachDistance(),
                enableAirPlace,
                enablePositionPlace);
    }

    @Nonnull
    public static List<FlagEntry<BlockHitResult>> getAllPlaceSupportingResult(
            Vec3 playerPos,
            BlockPos blockPos,
            Direction preferredDirection,
            double interactRange,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        List<FlagEntry<BlockHitResult>> result = new ArrayList<>();
        Direction dir = preferredDirection;
        List<Direction> order = new ArrayList<>();
        order.add(dir);
        for (var direction : new Direction[] {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
        }) {
            if (direction != dir) {
                order.add(direction);
            }
        }
        Vec3 centerPos = Vec3.atCenterOf(blockPos);
        BlockState currentState = mc.level.getBlockState(blockPos);
        // 开启 airPlace 时不检查可替换：当前是不可替换的方块时，按该位置是空气来模拟
        if (canInteractSelfPos(blockPos, enableAirPlace) && (enableAirPlace || currentState.canBeReplaced())) {
            if (checkInteractRange(blockPos, playerPos, interactRange)) {
                for (Direction direction : order) {
                    Vec3 plateCenter = centerPos.relative(direction, 0.5);
                    boolean mayInteract =
                            InteractUtils.isInteractAcceptable(mc.level, mc.player, blockPos, currentState);
                    if (checkInHead(blockPos, playerPos)) {
                        // ?
                        var re = new FlagEntry<>(
                                mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), blockPos, true));
                        if (!re.flag()) {
                            result.add(re);
                        }
                    } else {
                        if (enablePositionPlace || checkPositionPlace(blockPos, direction.getOpposite(), playerPos)) {
                            var re = new FlagEntry<>(
                                    mayInteract,
                                    new BlockHitResult(plateCenter, direction.getOpposite(), blockPos, false));
                            if (!re.flag()) {
                                result.add(re);
                            }
                        }
                    }
                }
            }
        }

        for (var direction : order) {
            Vec3 plateCenter = centerPos.relative(direction, 0.5);
            Vec3 interactBlockCenter = centerPos.relative(direction, 1.0D);
            BlockPos targetPos = BlockPos.containing(interactBlockCenter);
            if (!checkInteractRange(targetPos, playerPos, interactRange)) {
                continue;
            }
            BlockState interactState = mc.level.getBlockState(targetPos);
            if ((interactState.isAir() || interactState.liquid() || interactState.canBeReplaced())) {
                continue;
            }
            boolean mayInteract =
                    InteractUtils.isInteractAcceptable(mc.level, mc.player, targetPos, interactState);
            if (checkInHead(targetPos, playerPos)) {
                // ?
                result.add(new FlagEntry<>(
                        mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), targetPos, true)));
            } else {
                if (enablePositionPlace || checkPositionPlace(blockPos, direction.getOpposite(), playerPos)) {
                    result.add(new FlagEntry<>(
                            mayInteract, new BlockHitResult(plateCenter, direction.getOpposite(), targetPos, false)));
                }
            }
        }
        return result;
    }

    public static FlagEntry<BlockHitResult> createSpecificStateHitResult(
            BlockPos placeTargetBlock, BlockState targetState, PlaceOption placeOption) {
        return createSpecificStateHitResult(
                placeTargetBlock, targetState, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> createSpecificStateHitResult(
            BlockPos placeTargetBlock, BlockState targetState, boolean enableAirPlace, boolean enablePositionPlace) {
        return createSpecificStateHitResult(
                mc.player.getNearestViewDirection(), placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
    }

    public static FlagEntry<BlockHitResult> createSpecificStateHitResult(
            Direction preferredDirection, BlockPos placeTargetBlock, BlockState targetState, PlaceOption placeOption) {
        return createSpecificStateHitResult(
                preferredDirection, placeTargetBlock, targetState, placeOption.airPlace(), placeOption.positionPlace());
    }

    public static FlagEntry<BlockHitResult> createSpecificStateHitResult(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        Block block = targetState.getBlock();
        if (block instanceof BedBlock && targetState.getValue(BedBlock.PART) == BedPart.HEAD) {
            BlockPos footPos = placeTargetBlock.relative(targetState.getValue(BedBlock.FACING).getOpposite());
            return createSpecificStateHitResult(
                    preferredDirection,
                    footPos,
                    targetState.setValue(BedBlock.PART, BedPart.FOOT),
                    enableAirPlace,
                    enablePositionPlace);
        }
        if (block instanceof DoublePlantBlock && targetState.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER) {
            return createSpecificStateHitResult(
                    preferredDirection,
                    placeTargetBlock.below(),
                    targetState.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER),
                    enableAirPlace,
                    enablePositionPlace);
        }
        if (block instanceof DoorBlock && targetState.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
            return createSpecificStateHitResult(
                    preferredDirection,
                    placeTargetBlock.below(),
                    targetState.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER),
                    enableAirPlace,
                    enablePositionPlace);
        }
        if (block instanceof ScaffoldingBlock) {
            return getScaffoldingPlacement(
                    preferredDirection, placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
        }
        if (block instanceof SlabBlock) {
            return createSlabHitResult(
                    preferredDirection, placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
        }
        if (block instanceof StairBlock) {
            return createStairsHitResult(
                    preferredDirection, placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
        }
        if (block instanceof TrapDoorBlock) {
            return createTrapdoorHitResult(
                    preferredDirection, placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
        }
        return createMainHitResult(
                preferredDirection, placeTargetBlock, targetState, enableAirPlace, enablePositionPlace);
    }

    private static FlagEntry<BlockHitResult> createStairsHitResult(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {

        Function<BlockHitResult, BlockHitResult> specificStateFilter =
                hit -> filterStairsPlacementState(placeTargetBlock, targetState, hit);
        return createPlacementHitResult(
                preferredDirection, targetState, placeTargetBlock, enableAirPlace, enablePositionPlace, (val) -> {
                    var re = specificStateFilter.apply(val);
                    if (re != null) {
                        return new FlagEntry<>(false, re);
                    }
                    return null;
                });
    }

    private static FlagEntry<BlockHitResult> createTrapdoorHitResult(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {

        Function<BlockHitResult, BlockHitResult> specificStateFilter =
                hit -> filterTrapdoorPlacementState(placeTargetBlock, targetState, hit);
        return createPlacementHitResult(
                preferredDirection, targetState, placeTargetBlock, enableAirPlace, enablePositionPlace, (val) -> {
                    var re = specificStateFilter.apply(val);
                    if (re != null) {
                        return new FlagEntry<>(false, re);
                    }
                    return null;
                });
    }

    private static FlagEntry<BlockHitResult> createSlabHitResult(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {

        Function<BlockHitResult, BlockHitResult> specificStateFilter =
                hit -> filterSlabPlacementState(placeTargetBlock, targetState, hit);
        return createPlacementHitResult(
                preferredDirection, targetState, placeTargetBlock, enableAirPlace, enablePositionPlace, (val) -> {
                    var re = specificStateFilter.apply(val);
                    if (re != null) {
                        return new FlagEntry<>(false, re);
                    }
                    return null;
                });
    }

    private static Vec3 getSlabPlacementHitPos(
            BlockPos placeTargetBlock, BlockState currentState, BlockState targetState, Direction side, Vec3 hitPos) {
        if (!side.getAxis().isHorizontal()) {
            return hitPos;
        }
        SlabType placementType = targetState.getValue(SlabBlock.TYPE);
        if (currentState.is(targetState.getBlock())) {
            SlabType currentType = currentState.getValue(SlabBlock.TYPE);
            if (currentType == SlabType.DOUBLE) {
                return hitPos;
            }
            placementType = currentType == SlabType.BOTTOM ? SlabType.TOP : SlabType.BOTTOM;
        }
        double hitY = placeTargetBlock.getY() + (placementType == SlabType.TOP ? 0.75 : 0.25);
        return new Vec3(hitPos.x, hitY, hitPos.z);
    }

    private static FlagEntry<BlockHitResult> createMainHitResult(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        Block block = targetState.getBlock();

        Predicate<BlockHitResult> stateFilter = hit -> true;
        boolean forceSneak = false;
        if (block instanceof RedstoneWallTorchBlock) {
            Predicate<BlockHitResult> torchFilter = createTorchOrLeverPlacementFilter(placeTargetBlock, targetState);
            stateFilter = hit -> hit.getBlockPos().equals(placeTargetBlock)
                    ? matchesDirectionalPlacement(placeTargetBlock, targetState, hit)
                    : torchFilter.test(hit);
        } else if (block instanceof WallTorchBlock) {
            Predicate<BlockHitResult> torchFilter = createTorchOrLeverPlacementFilter(placeTargetBlock, targetState);
            stateFilter = hit -> hit.getBlockPos().equals(placeTargetBlock)
                    ? matchesDirectionalPlacement(placeTargetBlock, targetState, hit)
                    : torchFilter.test(hit);
        } else if (block instanceof BaseTorchBlock || block instanceof LeverBlock) {
            stateFilter = createTorchOrLeverPlacementFilter(placeTargetBlock, targetState);
        } else if (block instanceof FaceAttachedHorizontalDirectionalBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof WallSkullBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof WallSignBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof WallHangingSignBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof SignBlock) {
            stateFilter = hit -> hit.getBlockPos().equals(placeTargetBlock) || hit.getDirection() == Direction.UP;
        } else if (block instanceof HangingSignBlock) {
            boolean targetAttached = targetState.getValue(CeilingHangingSignBlock.ATTACHED);
            float targetYaw = Mth.wrapDegrees(
                    RotationSegment.convertToDegrees(targetState.getValue(CeilingHangingSignBlock.ROTATION)) - 180.0F);
            boolean attachedWithoutSneak = predictHangingSignAttached(placeTargetBlock, targetYaw, false);
            Predicate<BlockHitResult> sideFilter =
                    hit -> hit.getBlockPos().equals(placeTargetBlock) || hit.getDirection() == Direction.DOWN;
            if (targetAttached) {
                stateFilter = sideFilter;
                forceSneak = !attachedWithoutSneak;
            } else if (attachedWithoutSneak) {
                stateFilter = hit -> false;
            } else {
                stateFilter = hit -> !mc.player.isSecondaryUseActive() && sideFilter.test(hit);
            }
        } else if (block instanceof WallBannerBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof VineBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof TripWireHookBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof BaseCoralWallFanBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof CocoaBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof MultifaceBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof LanternBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof LadderBlock) {
            stateFilter = hit -> matchesDirectionalPlacement(placeTargetBlock, targetState, hit);
        } else if (block instanceof EndRodBlock) {
            Direction targetFacing = targetState.getValue(EndRodBlock.FACING);
            stateFilter = hit -> hit.getDirection() == targetFacing;
        } else if (block instanceof ChestBlock) {
            ChestType targetChestType = targetState.getValue(ChestBlock.TYPE);
            Direction targetFacing = targetState.getValue(ChestBlock.FACING);
            BlockPos pos = placeTargetBlock;
            if (mc.player.isSecondaryUseActive()) {
                if (targetChestType != ChestType.SINGLE) {
                    Direction left = targetFacing.getCounterClockWise();
                    Direction right = targetFacing.getClockWise();
                    boolean canForm = false;
                    for (Direction direction : new Direction[] {left, right}) {
                        BlockPos neighborPos = pos.relative(direction);
                        BlockState neighborState = mc.level.getBlockState(neighborPos);
                        if (neighborState.getBlock() instanceof ChestBlock
                                && neighborState.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                                && neighborState.getValue(ChestBlock.FACING) == targetFacing) {
                            canForm = true;
                            break;
                        }
                    }
                    if (!canForm) {
                        targetChestType = ChestType.SINGLE;
                    }
                }
                if (targetChestType == ChestType.SINGLE) {
                    stateFilter = hit -> {
                        Direction side = hit.getDirection();
                        if (!side.getAxis().isHorizontal()) return true;
                        BlockPos neighborPos = pos.relative(side.getOpposite());
                        BlockState neighborState = mc.level.getBlockState(neighborPos);
                        if (!(neighborState.getBlock() instanceof ChestBlock)) return true;
                        if (neighborState.getValue(ChestBlock.TYPE) != ChestType.SINGLE) return true;
                        Direction neighborFacing = neighborState.getValue(ChestBlock.FACING);
                        return neighborFacing.getAxis() == side.getAxis();
                    };
                } else {
                    final ChestType finalTargetChestType = targetChestType;
                    stateFilter = hit -> {
                        Direction side = hit.getDirection();
                        if (!side.getAxis().isHorizontal()) return false;
                        BlockPos neighborPos = pos.relative(side.getOpposite());
                        BlockState neighborState = mc.level.getBlockState(neighborPos);
                        if (!(neighborState.getBlock() instanceof ChestBlock)) return false;
                        if (neighborState.getValue(ChestBlock.TYPE) != ChestType.SINGLE) return false;
                        Direction neighborFacing = neighborState.getValue(ChestBlock.FACING);
                        if (neighborFacing.getAxis() == side.getAxis()) return false;
                        ChestType finalChestType = (neighborFacing.getCounterClockWise() == side.getOpposite())
                                ? ChestType.RIGHT
                                : ChestType.LEFT;
                        return neighborFacing == targetFacing && finalChestType == finalTargetChestType;
                    };
                }
            } else if (targetChestType == ChestType.SINGLE) {
                Direction left = targetFacing.getCounterClockWise();
                Direction right = targetFacing.getClockWise();
                for (BlockPos neighborPos : new BlockPos[] {pos.relative(left), pos.relative(right)}) {
                    BlockState neighborState = mc.level.getBlockState(neighborPos);
                    if (neighborState.getBlock() instanceof ChestBlock
                            && neighborState.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                            && neighborState.getValue(ChestBlock.FACING) == targetFacing) {
                        forceSneak = true;
                        break;
                    }
                }
            }
        } else if (block instanceof BellBlock) {
            Direction targetFacing = targetState.getValue(BellBlock.FACING);
            BellAttachType attachment = targetState.getValue(BellBlock.ATTACHMENT);
            stateFilter = hit -> {
                if (attachment == BellAttachType.FLOOR || attachment == BellAttachType.CEILING) {
                    if (hit.getDirection() != (attachment == BellAttachType.FLOOR ? Direction.UP : Direction.DOWN)) {
                        return false;
                    }
                } else if (!hit.getDirection().getAxis().isHorizontal()
                        || hit.getDirection() != targetFacing.getOpposite()) {
                    return false;
                }
                BlockState placed = getSpecificPlacementState(placeTargetBlock, (BlockItem) block.asItem(), hit);
                return placed != null && placed.getValue(BellBlock.ATTACHMENT) == attachment;
            };
        } else if (block instanceof LightningRodBlock) {
            Direction targetFacing = targetState.getValue(LightningRodBlock.FACING);
            stateFilter = hit -> hit.getDirection() == targetFacing;
        } else if (block instanceof ShulkerBoxBlock) {
            Direction targetFacing = targetState.getValue(ShulkerBoxBlock.FACING);
            stateFilter = hit -> hit.getDirection() == targetFacing;
        } else if (block instanceof HopperBlock) {
            Direction targetFacing = targetState.getValue(HopperBlock.FACING);
            if (targetFacing == Direction.DOWN) {
                stateFilter = hit -> hit.getDirection() == Direction.UP || hit.getDirection() == Direction.DOWN;
            } else {
                stateFilter = hit -> hit.getDirection() == targetFacing.getOpposite();
            }
        } else if (block instanceof InfestedRotatedPillarBlock) {
            Direction.Axis targetAxis = targetState.getValue(RotatedPillarBlock.AXIS);
            stateFilter = hit -> hit.getDirection().getAxis() == targetAxis;
        } else if (block instanceof RotatedPillarBlock || block instanceof CreakingHeartBlock) {
            Direction.Axis targetAxis = targetState.getValue(RotatedPillarBlock.AXIS);
            stateFilter = hit -> hit.getDirection().getAxis() == targetAxis;
        } else if (block instanceof JigsawBlock) {
            FrontAndTop orientation = targetState.getValue(JigsawBlock.ORIENTATION);
            stateFilter = hit -> hit.getDirection() == orientation.front()
                    && (hit.getDirection().getAxis() == Direction.Axis.Y || orientation.top() == Direction.UP);
        } else if (block instanceof AmethystClusterBlock) {
            Direction targetFacing = targetState.getValue(AmethystClusterBlock.FACING);
            stateFilter = hit -> hit.getDirection() == targetFacing;
        }
        Predicate<BlockHitResult> filter2 = stateFilter;
        boolean sneak2 = forceSneak;
        return createPlacementHitResult(
                preferredDirection, targetState, placeTargetBlock, enableAirPlace, enablePositionPlace, (fac) -> {
                    if (filter2.test(fac)) {
                        return new FlagEntry<>(sneak2, fac);
                    }
                    return null;
                });
    }

    private static boolean predictHangingSignAttached(BlockPos pos, float yaw, boolean sneaking) {
        BlockPos abovePos = pos.above();
        BlockState aboveState = mc.level.getBlockState(abovePos);
        Direction direction = Direction.fromYRot(yaw);
        boolean attached =
                !Block.isFaceFull(aboveState.getCollisionShape(mc.level, abovePos), Direction.DOWN) || sneaking;
        if (aboveState.is(BlockTags.ALL_HANGING_SIGNS) && !sneaking) {
            if (aboveState.hasProperty(WallHangingSignBlock.FACING)) {
                Direction facing = aboveState.getValue(WallHangingSignBlock.FACING);
                if (facing.getAxis().test(direction)) {
                    attached = false;
                }
            } else if (aboveState.hasProperty(CeilingHangingSignBlock.ROTATION)) {
                Optional<Direction> aboveDirection =
                        RotationSegment.convertToDirection(aboveState.getValue(CeilingHangingSignBlock.ROTATION));
                if (aboveDirection.isPresent() && aboveDirection.get().getAxis().test(direction)) {
                    attached = false;
                }
            }
        }
        return attached;
    }

    private static FlagEntry<BlockHitResult> createPlacementHitResult(
            Direction preferredDirection,
            BlockState targetState,
            BlockPos targetPos,
            boolean enableAirPlace,
            boolean enablePositionPlace,
            Function<BlockHitResult, FlagEntry<BlockHitResult>> blockHitResultFactory) {
        Block block = targetState.getBlock();
        BlockState currentState = mc.level.getBlockState(targetPos);
        boolean canUseAirPlace = enableAirPlace && !(block instanceof BaseTorchBlock);
        if (block instanceof RedstoneWallTorchBlock) {
            canUseAirPlace = enableAirPlace;
        } else if (block instanceof WallTorchBlock) {
            canUseAirPlace = enableAirPlace;
        }
        Vec3 centerPos = Vec3.atCenterOf(targetPos);
        Vec3 playerFeetPos = mc.player.position();
        double interactRange = interactExtra.getBlockReachDistance();
        FlagEntry<BlockHitResult> result = null;
        boolean inside = checkInHead(targetPos, playerFeetPos);
        List<Direction> order = new ArrayList<>(6);
        order.add(preferredDirection);
        for (Direction direction : new Direction[] {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
        }) {
            if (direction != preferredDirection) {
                order.add(direction);
            }
        }
        if (checkInteractRange(targetPos, playerFeetPos, interactRange)) {
            if (canInteractSelfPos(targetPos, canUseAirPlace)) {
                for (Direction direction : order) {
                    Direction side = direction.getOpposite();
                    BlockHitResult hitResult = new BlockHitResult(centerPos.relative(side, 0.5), side, targetPos, inside);
                    FlagEntry<BlockHitResult> entry = blockHitResultFactory.apply(hitResult);
                    if (entry == null) {
                        continue;
                    }
                    if (!currentState.isAir() && !currentState.liquid()) {
                        if (!currentState.canBeReplaced()) {
                            BlockPlaceContext placementContext = new BlockPlaceContext(
                                    mc.player,
                                    InteractionHand.MAIN_HAND,
                                    new ItemStack(targetState.getBlock().asItem()),
                                    entry.val());
                            if (!placementContext.replacingClickedOnBlock()) {
                                continue;
                            }
                        }
                    }
                    hitResult = entry.val();
                    if (!checkInHead(hitResult.getBlockPos(), playerFeetPos)
                            && !enablePositionPlace
                            && !checkPositionPlace(hitResult.getBlockPos(), hitResult.getDirection(), playerFeetPos)) {
                        continue;
                    }
                    boolean mayInteract = InteractUtils.isInteractOnBlockAcceptable(
                            mc.level,
                            mc.player,
                            hitResult.getBlockPos(),
                            mc.level.getBlockState(hitResult.getBlockPos()));
                    FlagEntry<BlockHitResult> candidate = new FlagEntry<>(mayInteract || entry.flag(), entry.val());
                    if (InteractUtils.canInteractAndPlace(mc.player, candidate)) {
                        return candidate;
                    }
                    if (result == null) {
                        result = candidate;
                    }
                }
            }
        }

        for (Direction direction : order) {
            Vec3 plateCenter = centerPos.relative(direction, 0.5);
            BlockPos neighbour = BlockPos.containing(centerPos.relative(direction, 1.0D));
            if (!checkInteractRange(neighbour, playerFeetPos, interactRange)) {
                continue;
            }
            BlockState interactState = mc.level.getBlockState(neighbour);
            if (interactState.isAir() || interactState.liquid() || interactState.canBeReplaced()) {
                continue;
            }
            boolean inHead = checkInHead(neighbour, playerFeetPos);
            BlockHitResult hitResult = new BlockHitResult(plateCenter, direction.getOpposite(), neighbour, inHead);
            FlagEntry<BlockHitResult> entry = blockHitResultFactory.apply(hitResult);
            if (entry == null) continue;
            hitResult = entry.val();
            if (!checkInHead(hitResult.getBlockPos(), playerFeetPos)
                    && !enablePositionPlace
                    && !checkPositionPlace(hitResult.getBlockPos(), hitResult.getDirection(), playerFeetPos)) {
                continue;
            }
            boolean mayInteract = InteractUtils.isInteractOnBlockAcceptable(
                    mc.level, mc.player, hitResult.getBlockPos(), mc.level.getBlockState(hitResult.getBlockPos()));
            FlagEntry<BlockHitResult> candidate = new FlagEntry<>(mayInteract || entry.flag(), entry.val());
            if (InteractUtils.canInteractAndPlace(mc.player, candidate)) {
                return candidate;
            }
            if (result == null) {
                result = candidate;
            }
        }
        return result;
    }

    private static BlockHitResult filterStairsPlacementState(
            BlockPos placeTargetBlock, BlockState targetState, BlockHitResult hitResult) {
        if (!(targetState.getBlock().asItem() instanceof BlockItem blockItem)) {
            return null;
        }
        BlockState currentState = mc.level.getBlockState(placeTargetBlock);
        if (hitResult.getDirection().getAxis().isHorizontal()
                && (currentState.isAir() || currentState.liquid() || currentState.canBeReplaced())) {
            boolean topHalf = targetState.getValue(StairBlock.HALF) == Half.TOP;
            double hitY = placeTargetBlock.getY() + (topHalf ? 0.75 : 0.25);
            Vec3 hitPos = hitResult.getLocation();
            hitResult = new BlockHitResult(
                    new Vec3(hitPos.x, hitY, hitPos.z),
                    hitResult.getDirection(),
                    hitResult.getBlockPos(),
                    hitResult.isInside());
        }
        BlockState placementState = getSpecificPlacementState(placeTargetBlock, blockItem, hitResult);
        return placementState != null && placementState.getValue(StairBlock.HALF) == targetState.getValue(StairBlock.HALF)
                ? hitResult
                : null;
    }

    private static BlockHitResult filterTrapdoorPlacementState(
            BlockPos placeTargetBlock, BlockState targetState, BlockHitResult hitResult) {
        if (!(targetState.getBlock().asItem() instanceof BlockItem blockItem)) {
            return null;
        }
        BlockState currentState = mc.level.getBlockState(placeTargetBlock);
        if (hitResult.getDirection().getAxis().isHorizontal()
                && (currentState.isAir() || currentState.liquid() || currentState.canBeReplaced())) {
            boolean topHalf = targetState.getValue(TrapDoorBlock.HALF) == Half.TOP;
            double hitY = placeTargetBlock.getY() + (topHalf ? 0.75 : 0.25);
            Vec3 hitPos = hitResult.getLocation();
            hitResult = new BlockHitResult(
                    new Vec3(hitPos.x, hitY, hitPos.z),
                    hitResult.getDirection(),
                    hitResult.getBlockPos(),
                    hitResult.isInside());
        }
        BlockState placementState = getSpecificPlacementState(placeTargetBlock, blockItem, hitResult);
        return placementState != null
                        && placementState.getValue(TrapDoorBlock.HALF) == targetState.getValue(TrapDoorBlock.HALF)
                        && (!hitResult.getDirection().getAxis().isHorizontal()
                                || placementState.getValue(TrapDoorBlock.FACING)
                                        == targetState.getValue(TrapDoorBlock.FACING))
                ? hitResult
                : null;
    }

    private static BlockHitResult filterSlabPlacementState(
            BlockPos placeTargetBlock, BlockState targetState, BlockHitResult hitResult) {

        if (!(targetState.getBlock().asItem() instanceof BlockItem blockItem)) {
            return null;
        }

        BlockState currentState = mc.level.getBlockState(placeTargetBlock);
        SlabType targetType = targetState.getValue(SlabBlock.TYPE);
        Direction side = hitResult.getDirection();
        Vec3 hitPos = hitResult.getLocation();

        if (side.getAxis().isHorizontal()) {
            double hitY;

            if (hitResult.getBlockPos().equals(placeTargetBlock)
                    && currentState.is(targetState.getBlock())
                    && currentState.getValue(SlabBlock.TYPE) != SlabType.DOUBLE) {

                // canBeReplaced(): BOTTOM requires y > 0.5, TOP requires y <= 0.5.
                SlabType currentType = currentState.getValue(SlabBlock.TYPE);
                hitY = placeTargetBlock.getY() + (currentType == SlabType.BOTTOM ? 0.75 : 0.25);

            } else {
                // getPlacementState(): horizontal placement uses hit Y.
                hitY = placeTargetBlock.getY() + (targetType == SlabType.TOP ? 0.75 : 0.25);
            }

            hitPos = new Vec3(hitPos.x, hitY, hitPos.z);
        }

        BlockHitResult adjusted = new BlockHitResult(hitPos, side, hitResult.getBlockPos(), hitResult.isInside());

        BlockState placementState = getSpecificPlacementState(placeTargetBlock, blockItem, adjusted);

        return placementState != null && placementState.getValue(SlabBlock.TYPE) == targetType ? adjusted : null;
    }

    private static BlockState getSpecificPlacementState(
            BlockPos placeTargetBlock, BlockItem blockItem, BlockHitResult hitResult) {
        BlockPlaceContext context =
                new BlockPlaceContext(mc.player, InteractionHand.MAIN_HAND, new ItemStack(blockItem), hitResult);
        context = blockItem.updatePlacementContext(context);
        return context != null && context.getClickedPos().equals(placeTargetBlock)
                ? blockItem.getPlacementState(context)
                : null;
    }

    private static FlagEntry<BlockHitResult> getScaffoldingPlacement(
            Direction preferredDirection,
            BlockPos placeTargetBlock,
            BlockState targetState,
            boolean enableAirPlace,
            boolean enablePositionPlace) {
        Block block = targetState.getBlock();
        // Holding scaffolding makes existing scaffolding replaceable, but the item extends it instead.
        if (mc.level.getBlockState(placeTargetBlock).is(block) || !mc.level.isInWorldBounds(placeTargetBlock)) {
            return null;
        }
        BlockItem item = (BlockItem) block.asItem();
        ItemStack stack = new ItemStack(item);
        Vec3 playerPos = mc.player.position();
        double range = interactExtra.getBlockReachDistance();
        List<Direction> order = new ArrayList<>(6);
        order.add(preferredDirection);
        for (Direction direction : Direction.values()) {
            if (direction != preferredDirection) {
                order.add(direction);
            }
        }
        // Match getPlaceSupportingResult: try every target hit before searching neighbors.
        BlockState currentState = mc.level.getBlockState(placeTargetBlock);
        Vec3 centerPos = Vec3.atCenterOf(placeTargetBlock);
        if (canInteractSelfPos(placeTargetBlock, enableAirPlace)
                && (enableAirPlace || currentState.canBeReplaced())
                && checkInteractRange(placeTargetBlock, playerPos, range)
                && (mc.player.isSecondaryUseActive()
                        || !InteractUtils.isInteractOnBlockAcceptable(
                                mc.level, mc.player, placeTargetBlock, currentState, stack))) {
            for (Direction direction : order) {
                Direction side = direction.getOpposite();
                BlockHitResult hit = new BlockHitResult(
                        centerPos.relative(direction, 0.5),
                        side,
                        placeTargetBlock,
                        checkInHead(placeTargetBlock, playerPos));
                if (!enablePositionPlace && !checkPositionPlace(hit)) {
                    continue;
                }
                BlockPlaceContext context = new BlockPlaceContext(mc.player, InteractionHand.MAIN_HAND, stack, hit);
                if (!context.replacingClickedOnBlock() || !context.canPlace()) {
                    continue;
                }
                BlockPlaceContext placement = item.updatePlacementContext(context);
                if (placement != null
                        && placement.getClickedPos().equals(placeTargetBlock)
                        && item.getPlacementState(placement) != null) {
                    return new FlagEntry<>(false, hit);
                }
            }
        }
        for (Direction direction : order) {
            BlockPos interactPos = placeTargetBlock.relative(direction);
            if (!checkInteractRange(interactPos, playerPos, range)) {
                continue;
            }
            BlockState interactState = mc.level.getBlockState(interactPos);
            if (interactState.isAir()
                    || interactState.liquid()
                    || interactState.canBeReplaced()
                    || interactState.getBlock() instanceof ScaffoldingBlock) {
                continue;
            }
            if (!mc.player.isSecondaryUseActive()
                    && InteractUtils.isInteractOnBlockAcceptable(
                            mc.level, mc.player, interactPos, interactState, stack)) {
                continue;
            }
            BlockHitResult hit = new BlockHitResult(
                    centerPos.relative(direction, 0.5),
                    direction.getOpposite(),
                    interactPos,
                    checkInHead(interactPos, playerPos));
            if (!enablePositionPlace && !checkPositionPlace(hit)) {
                continue;
            }
            BlockPlaceContext context = new BlockPlaceContext(mc.player, InteractionHand.MAIN_HAND, stack, hit);
            if (context.replacingClickedOnBlock()
                    || !context.getClickedPos().equals(placeTargetBlock)
                    || !context.canPlace()) {
                continue;
            }
            BlockPlaceContext placement = item.updatePlacementContext(context);
            if (placement != null
                    && placement.getClickedPos().equals(placeTargetBlock)
                    && item.getPlacementState(placement) != null) {
                return new FlagEntry<>(false, hit);
            }
        }
        // Expand only along the six directions, and only through continuous scaffolding.
        for (Direction direction : order) {
            BlockPos.MutableBlockPos cursor = placeTargetBlock.mutable().move(direction);
            boolean reachedInteractionRange = false;
            // Horizontal extension reaches at most seven blocks; vertical extension has no such limit.
            searchChain:
            for (int distance = 1; mc.level.isInWorldBounds(cursor); ++distance) {
                boolean withinInteractionRange = false;
                BlockState cursorState = null;
                // Try the scaffold itself, then its six neighbors with their face toward the scaffold.
                for (int hitIndex = 0; hitIndex <= order.size(); ++hitIndex) {
                    Direction neighborDirection = hitIndex == 0 ? null : order.get(hitIndex - 1);
                    BlockPos interactPos =
                            neighborDirection == null ? cursor.immutable() : cursor.relative(neighborDirection);
                    if (!checkInteractRange(interactPos, playerPos, range)) {
                        continue;
                    }
                    withinInteractionRange = true;
                    if (cursorState == null) {
                        cursorState = mc.level.getBlockState(cursor);
                        if (!cursorState.is(block)) {
                            break searchChain;
                        }
                    }
                    BlockState interactState = mc.level.getBlockState(interactPos);
                    if (neighborDirection != null) {
                        // Neighbors must be real, non-replaceable supports, never another scaffold.
                        if (interactState.isAir()
                                || interactState.liquid()
                                || interactState.canBeReplaced()
                                || interactState.getBlock() instanceof ScaffoldingBlock) {
                            continue;
                        }
                    }
                    if (!mc.player.isSecondaryUseActive()
                            && InteractUtils.isInteractOnBlockAcceptable(
                                    mc.level, mc.player, interactPos, interactState, stack)) {
                        continue;
                    }
                    boolean inside = checkInHead(interactPos, playerPos);
                    Direction side = neighborDirection == null
                            ? preferredDirection.getOpposite()
                            : neighborDirection.getOpposite();
                    if (neighborDirection == null) {
                        Direction extension = direction.getOpposite();
                        if (mc.player.isSecondaryUseActive()) {
                            side = inside ? extension.getOpposite() : extension;
                        } else if (extension == Direction.UP) {
                            // Any face except UP extends upward; choose one facing the player's eyes.
                            Vec3 view = mc.player.getEyePosition().subtract(Vec3.atCenterOf(interactPos));
                            side = Direction.getApproximateNearest(view.x, Math.min(0.0, view.y), view.z);
                        } else if (extension == mc.player.getDirection()) {
                            side = Direction.UP;
                        } else {
                            continue;
                        }
                    }
                    BlockHitResult hit =
                            new BlockHitResult(Vec3.atCenterOf(interactPos).relative(side, 0.5), side, interactPos, inside);
                    if (!enablePositionPlace && !checkPositionPlace(hit)) {
                        continue;
                    }
                    BlockPlaceContext context = new BlockPlaceContext(mc.player, InteractionHand.MAIN_HAND, stack, hit);
                    // Self hits replace the clicked block; neighbor hits must offset into the scaffold.
                    if (context.replacingClickedOnBlock() != (neighborDirection == null)) {
                        continue;
                    }
                    // Neighbor hits must resolve to the same scaffold before the item extends it.
                    if (!context.getClickedPos().equals(cursor) || !context.canPlace()) {
                        continue;
                    }
                    // Use the current sneak state; never request sneaking to change the direction.
                    BlockPlaceContext placement = item.updatePlacementContext(context);
                    if (placement == null
                            || !placement.getClickedPos().equals(placeTargetBlock)
                            || item.getPlacementState(placement) == null) {
                        continue;
                    }
                    return new FlagEntry<>(false, hit);
                }
                if (!withinInteractionRange && reachedInteractionRange) {
                    // Early-stop only after checking all seven possible interaction positions.
                    break;
                }
                reachedInteractionRange |= withinInteractionRange;
                if (direction.getAxis().isHorizontal() && distance >= ScaffoldingBlock.STABILITY_MAX_DISTANCE) {
                    break;
                }
                // Before entering range, the chain must still be continuous.
                if (cursorState == null && !mc.level.getBlockState(cursor).is(block)) {
                    break;
                }
                cursor.move(direction);
            }
        }
        return null;
    }

    private static Predicate<BlockHitResult> createTorchOrLeverPlacementFilter(
            BlockPos placeTargetBlock, BlockState targetState) {
        Block block = targetState.getBlock();
        Direction targetSide;
        if (block instanceof LeverBlock) {
            AttachFace face = targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACE);
            if (face == AttachFace.WALL) {
                targetSide = targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACING);
            } else if (face == AttachFace.FLOOR) {
                targetSide = Direction.UP;
            } else {
                targetSide = Direction.DOWN;
            }
        } else if (targetState.hasProperty(HorizontalDirectionalBlock.FACING)) {
            targetSide = targetState.getValue(HorizontalDirectionalBlock.FACING);
        } else {
            targetSide = Direction.UP;
        }
        if (!targetState.canSurvive(mc.level, placeTargetBlock)) {
            return hit -> false;
        }
        BlockState standingTorchState =
                block instanceof BaseTorchBlock && block.asItem() instanceof BlockItem torchItem
                        ? torchItem.getBlock().defaultBlockState()
                        : null;
        for (Direction side : Direction.values()) {
            if (side == targetSide) {
                continue;
            }
            boolean canPlace;
            if (block instanceof LeverBlock) {
                BlockState placementState = block.defaultBlockState();
                if (side.getAxis() == Direction.Axis.Y) {
                    placementState = placementState
                            .setValue(FaceAttachedHorizontalDirectionalBlock.FACE, side == Direction.UP ? AttachFace.FLOOR : AttachFace.CEILING)
                            .setValue(FaceAttachedHorizontalDirectionalBlock.FACING, targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACING));
                } else {
                    placementState = placementState
                            .setValue(FaceAttachedHorizontalDirectionalBlock.FACE, AttachFace.WALL)
                            .setValue(FaceAttachedHorizontalDirectionalBlock.FACING, side);
                }
                canPlace = placementState.canSurvive(mc.level, placeTargetBlock);
            } else if (side == Direction.UP) {
                canPlace = standingTorchState != null && standingTorchState.canSurvive(mc.level, placeTargetBlock);
            } else if (side.getAxis().isHorizontal()) {
                canPlace = WallTorchBlock.canSurvive(mc.level, placeTargetBlock, side);
            } else {
                canPlace = false;
            }
            if (canPlace) {
                return hit -> !hit.getBlockPos().equals(placeTargetBlock) && hit.getDirection() == targetSide;
            }
        }
        return hit -> true;
    }

    private static boolean matchesDirectionalPlacement(
            BlockPos placeTargetBlock, BlockState targetState, BlockHitResult hitResult) {
        if (hitResult.getBlockPos().equals(placeTargetBlock)) {
            return false;
        }
        Block block = targetState.getBlock();
        BlockPlaceContext context =
                new BlockPlaceContext(mc.player, InteractionHand.MAIN_HAND, new ItemStack(block.asItem()), hitResult);
        if (!context.getClickedPos().equals(placeTargetBlock) || !context.canPlace()) {
            return false;
        }
        Direction side = hitResult.getDirection();
        Direction direction = side.getOpposite();
        BlockState placementState = block.defaultBlockState();
        if (block instanceof FaceAttachedHorizontalDirectionalBlock) {
            if (direction.getAxis() == Direction.Axis.Y) {
                // BlockRotate supplies the target horizontal facing for floor/ceiling placement.
                placementState = placementState
                        .setValue(FaceAttachedHorizontalDirectionalBlock.FACE, direction == Direction.UP ? AttachFace.CEILING : AttachFace.FLOOR)
                        .setValue(FaceAttachedHorizontalDirectionalBlock.FACING, targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACING));
            } else {
                placementState = placementState
                        .setValue(FaceAttachedHorizontalDirectionalBlock.FACE, AttachFace.WALL)
                        .setValue(FaceAttachedHorizontalDirectionalBlock.FACING, direction.getOpposite());
            }
            return placementState.getValue(FaceAttachedHorizontalDirectionalBlock.FACE) == targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACE)
                    && placementState.getValue(FaceAttachedHorizontalDirectionalBlock.FACING) == targetState.getValue(FaceAttachedHorizontalDirectionalBlock.FACING)
                    && placementState.canSurvive(mc.level, placeTargetBlock);
        }
        if (block instanceof LanternBlock) {
            if (direction.getAxis() != Direction.Axis.Y) {
                return false;
            }
            placementState = placementState.setValue(LanternBlock.HANGING, direction == Direction.UP);
            return placementState.getValue(LanternBlock.HANGING).equals(targetState.getValue(LanternBlock.HANGING))
                    && placementState.canSurvive(mc.level, placeTargetBlock);
        }
        if (block instanceof VineBlock) {
            if (direction == Direction.DOWN) {
                return false;
            }
            var property = VineBlock.PROPERTY_BY_DIRECTION.get(direction);
            BlockState currentState = mc.level.getBlockState(placeTargetBlock);
            if (!targetState.getValue(property) || (currentState.is(block) && currentState.getValue(property))) {
                return false;
            }
            if (VineBlock.isAcceptableNeighbour(mc.level, placeTargetBlock.relative(direction), direction)) {
                return true;
            }
            if (direction.getAxis() == Direction.Axis.Y) {
                return false;
            }
            BlockState aboveState = mc.level.getBlockState(placeTargetBlock.above());
            return aboveState.is(block) && aboveState.getValue(property);
        }
        if (block instanceof MultifaceBlock multiface) {
            var property = MultifaceBlock.getFaceProperty(direction);
            BlockState currentState = mc.level.getBlockState(placeTargetBlock);
            return targetState.hasProperty(property)
                    && targetState.getValue(property)
                    && !(currentState.is(block) && currentState.getValue(property))
                    && multiface.getStateForPlacement(currentState, mc.level, placeTargetBlock, direction) != null;
        }
        if (block instanceof WallHangingSignBlock hangingSign) {
            // Its sign plane must be perpendicular to the clicked face's axis.
            Direction facing = targetState.getValue(WallHangingSignBlock.FACING);
            return side.getAxis().isHorizontal()
                    && facing.getAxis() != side.getAxis()
                    && hangingSign.canAttachTo(mc.level, targetState, hitResult.getBlockPos(), side);
        }
        if (!direction.getAxis().isHorizontal()) {
            return false;
        }
        Direction facing = block instanceof CocoaBlock ? direction : direction.getOpposite();
        if (facing != targetState.getValue(HorizontalDirectionalBlock.FACING)) {
            return false;
        }
        placementState = placementState.setValue(HorizontalDirectionalBlock.FACING, facing);
        if (block instanceof WallSkullBlock) {
            return !mc.level.getBlockState(placeTargetBlock.relative(direction)).canBeReplaced(context);
        }
        if (block instanceof LadderBlock && !context.replacingClickedOnBlock()) {
            BlockState supportState = mc.level.getBlockState(placeTargetBlock.relative(direction));
            if (supportState.is(block) && supportState.getValue(LadderBlock.FACING) == side) {
                return false;
            }
        }
        return placementState.canSurvive(mc.level, placeTargetBlock);
    }


    private static Vec3 getDirectReplacingHitPos(
            BlockPos placeTargetBlock, BlockState currentState, BlockState targetState, Direction side) {
        Vec3 hitPos = Vec3.atCenterOf(placeTargetBlock).relative(side, 0.5D);
        if (!(currentState.getBlock() instanceof SlabBlock)
                || !currentState.is(targetState.getBlock())
                || !side.getAxis().isHorizontal()) {
            return hitPos;
        }

        SlabType currentType = currentState.getValue(SlabBlock.TYPE);
        if (currentType == SlabType.BOTTOM) {
            return hitPos.add(0.0D, 0.25D, 0.0D);
        }
        if (currentType == SlabType.TOP) {
            return hitPos.add(0.0D, -0.25D, 0.0D);
        }
        return hitPos;
    }

    // here we use real eyePos because this idiot water-place is calculated by server
    public static FlagEntry<Vec2> createLiquidPlacementRaycast(Vec3 eyePos, BlockPos pos, BlockState targetState) {
        if (mc.level == null || mc.player == null) {
            return null;
        }

        boolean isLiquidState = targetState.liquid()
                && (targetState.getFluidState().is(FluidTags.WATER)
                        || targetState.getFluidState().is(FluidTags.LAVA));
        boolean isWaterloggedState =
                !targetState.liquid() && targetState.getFluidState().is(FluidTags.WATER);
        double interactionRange = AttributeUtils.getPlayerBlockInteractionRange(mc.player);

        Direction preferredDirection = mc.player.getNearestViewDirection().getOpposite();
        List<Direction> directions = new ArrayList<>();
        directions.add(preferredDirection);
        for (Direction direction : new Direction[] {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
        }) {
            if (direction != preferredDirection) {
                directions.add(direction);
            }
        }
        FlagEntry<Vec2> result = null;
        for (Direction direction : directions) {
            // definitely can not interact from

            BlockPos interactPos;
            Direction hitSide;
            BlockState hitState;
            boolean sneakFlag;
            if (isWaterloggedState) {
                interactPos = pos;
                hitSide = direction;
                sneakFlag = false;
                hitState = mc.level.getBlockState(interactPos);
            } else if (isLiquidState) {
                interactPos = pos.relative(direction.getOpposite());
                hitSide = direction;
                hitState = mc.level.getBlockState(interactPos);
                sneakFlag = hitState.getBlock() instanceof LiquidBlockContainer fillable
                        && fillable.canPlaceLiquid(
                                mc.player,
                                mc.level,
                                interactPos,
                                hitState,
                                //#if MC >= 260400
                                //$$ targetState.getFluidState());
                                //#else
                                targetState.getFluidState().getType());
                                //#endif
            } else {
                continue;
            }
            Vec3 facingDirection = Vec3.atCenterOf(interactPos).subtract(eyePos);

            if (new Vec3(direction.getUnitVec3i()).dot(facingDirection) > 0) {
                continue;
            }
            if (hitState.isAir() || hitState.liquid()) {
                continue;
            }

            for (Vec3 hitPoint : createLiquidPlacementFacePoints(interactPos, hitState, hitSide)) {
                Vec3 look = hitPoint.subtract(eyePos);
                if (look.lengthSqr() < 1.0E-12 || look.lengthSqr() > interactionRange * interactionRange) {
                    continue;
                }

                Vec2 rotation = EntityUtils.rotationToPitchYaw(look.normalize());
                Vec3 rotationVec = EntityUtils.pitchYawToRotation(rotation.x, rotation.y);
                BlockHitResult raycastResult = mc.level.clip(new ClipContext(
                        eyePos,
                        eyePos.add(rotationVec.scale(interactionRange)),
                        ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE,
                        mc.player));
                if (raycastResult.getType() != HitResult.Type.BLOCK) {
                    continue;
                }
                if (raycastResult.getBlockPos().equals(interactPos) && raycastResult.getDirection() == hitSide) {
                    var re = new FlagEntry<>(sneakFlag, rotation);
                    if (re.flag() == mc.player.isShiftKeyDown()) {
                        return re;
                    } else if (result == null) {
                        result = re;
                    }
                }
            }
        }
        return result;
    }

    /**
     * The (pitch, yaw) that makes an empty bucket pick up the liquid source at {@code pos}, or {@code null} when it
     * cannot be picked up or no visible point of it is in reach. The source may be a liquid block or a waterlogged
     * block; for the latter a hit on the block itself counts as well as a hit on its water, as in vanilla. Like
     * {@link #createLiquidPlacementRaycast}, it follows the server's bucket raycast, so the real eye position is
     * required.
     */
    public static Vec2 createLiquidDrainRaycast(Vec3 eyePos, BlockPos pos) {
        if (mc.level == null || mc.player == null || !canDrainLiquid(pos)) {
            return null;
        }
        double interactionRange = AttributeUtils.getPlayerBlockInteractionRange(mc.player);
        if (new AABB(pos).distanceToSqr(eyePos) > interactionRange * interactionRange) {
            return null;
        }
        List<Vec3> points = new ArrayList<>();
        AABB fluidBox = mc.level
                .getFluidState(pos)
                .getShape(mc.level, pos)
                .bounds()
                .move(pos);
        for (Direction side : Direction.values()) {
            if (isFaceTowards(fluidBox, side, eyePos) && !isLiquidFaceCovered(pos, fluidBox, side, eyePos)) {
                addLiquidPlacementFacePoints(points, fluidBox.inflate(-1.0E-7, -1.0E-7, -1.0E-7), side);
            }
        }
        // empty for a liquid block, the block itself for a waterlogged one
        BlockState state = mc.level.getBlockState(pos);
        for (AABB localBox :
                state.getShape(mc.level, pos, CollisionContext.of(mc.player)).toAabbs()) {
            AABB box = localBox.move(pos);
            for (Direction side : Direction.values()) {
                if (isFaceTowards(box, side, eyePos)) {
                    addLiquidPlacementFacePoints(points, box.inflate(-1.0E-7, -1.0E-7, -1.0E-7), side);
                }
            }
        }
        for (Vec3 hitPoint : points) {
            Vec3 look = hitPoint.subtract(eyePos);
            if (look.lengthSqr() < 1.0E-12 || look.lengthSqr() > interactionRange * interactionRange) {
                continue;
            }
            Vec2 rotation = EntityUtils.rotationToPitchYaw(look.normalize());
            Vec3 rotationVec = EntityUtils.pitchYawToRotation(rotation.x, rotation.y);
            BlockHitResult raycastResult = mc.level.clip(new ClipContext(
                    eyePos,
                    eyePos.add(rotationVec.scale(interactionRange)),
                    ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.SOURCE_ONLY,
                    mc.player));
            if (raycastResult.getType() == HitResult.Type.BLOCK
                    && raycastResult.getBlockPos().equals(pos)) {
                return rotation;
            }
        }
        return null;
    }

    /** Whether an empty bucket gets a liquid from {@code pos}, following the vanilla {@link BucketPickup} blocks. */
    private static boolean canDrainLiquid(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        // kelp and seagrass hold a source too, but are not drainable
        return state.getFluidState().isSource()
                && state.getBlock() instanceof BucketPickup
                && (!(state.getBlock() instanceof BarrierBlock) || mc.player.isCreative())
                && mc.level.getWorldBorder().isWithinBounds(pos);
    }

    /** Whether the {@code side} face of {@code box} looks at the eye. Every face does when the eye is inside. */
    private static boolean isFaceTowards(AABB box, Direction side, Vec3 eyePos) {
        return box.contains(eyePos)
                || switch (side) {
                    case DOWN -> eyePos.y < box.minY;
                    case UP -> eyePos.y > box.maxY;
                    case NORTH -> eyePos.z < box.minZ;
                    case SOUTH -> eyePos.z > box.maxZ;
                    case WEST -> eyePos.x < box.minX;
                    case EAST -> eyePos.x > box.maxX;
                };
    }

    /** Whether the source next to {@code side} hides that whole face of the source at {@code pos}. */
    private static boolean isLiquidFaceCovered(BlockPos pos, AABB fluidBox, Direction side, Vec3 eyePos) {
        // an eye inside this source hits it before any neighbour
        if (fluidBox.contains(eyePos)) return false;
        BlockPos neighbour = pos.relative(side);
        var fluid = mc.level.getFluidState(neighbour);
        if (!fluid.isSource()) return false;
        double height = fluid.getHeight(mc.level, neighbour);
        double ownHeight = fluidBox.getYsize();
        return switch (side) {
            case UP -> ownHeight >= 1.0D;
            case DOWN -> height >= 1.0D;
            default -> height >= ownHeight - 1.0E-6;
        };
    }

    private static List<Vec3> createLiquidPlacementFacePoints(BlockPos pos, BlockState state, Direction side) {
        List<Vec3> points = new ArrayList<>();
        for (AABB localBox : state.getShape(mc.level, pos).toAabbs()) {
            AABB box = localBox.move(pos).inflate(-1.0E-7, -1.0E-7, -1.0E-7);
            if (box.getXsize() <= 0 || box.getYsize() <= 0 || box.getZsize() <= 0) {
                continue;
            }
            addLiquidPlacementFacePoints(points, box, side);
        }
        return points;
    }

    private static void addLiquidPlacementFacePoints(List<Vec3> points, AABB box, Direction side) {
        double minX = box.minX;
        double midX = (box.minX + box.maxX) * 0.5D;
        double maxX = box.maxX;
        double minY = box.minY;
        double midY = (box.minY + box.maxY) * 0.5D;
        double maxY = box.maxY;
        double minZ = box.minZ;
        double midZ = (box.minZ + box.maxZ) * 0.5D;
        double maxZ = box.maxZ;

        switch (side) {
            case DOWN ->
                addLiquidPlacementGrid(points, box.minY, minX, midX, maxX, minZ, midZ, maxZ, Direction.Axis.Y, true);
            case UP ->
                addLiquidPlacementGrid(points, box.maxY, minX, midX, maxX, minZ, midZ, maxZ, Direction.Axis.Y, true);
            case NORTH ->
                addLiquidPlacementGrid(points, box.minZ, minX, midX, maxX, minY, midY, maxY, Direction.Axis.Z, false);
            case SOUTH ->
                addLiquidPlacementGrid(points, box.maxZ, minX, midX, maxX, minY, midY, maxY, Direction.Axis.Z, false);
            case WEST ->
                addLiquidPlacementGrid(points, box.minX, minY, midY, maxY, minZ, midZ, maxZ, Direction.Axis.X, false);
            case EAST ->
                addLiquidPlacementGrid(points, box.maxX, minY, midY, maxY, minZ, midZ, maxZ, Direction.Axis.X, false);
        }
    }

    private static void addLiquidPlacementGrid(
            List<Vec3> points,
            double fixed,
            double minA,
            double midA,
            double maxA,
            double minB,
            double midB,
            double maxB,
            Direction.Axis axis,
            boolean horizontalPlane) {
        if (horizontalPlane) {
            points.add(new Vec3(midA, fixed, midB));
            points.add(new Vec3(minA, fixed, midB));
            points.add(new Vec3(maxA, fixed, midB));
            points.add(new Vec3(midA, fixed, minB));
            points.add(new Vec3(midA, fixed, maxB));
            points.add(new Vec3(minA, fixed, minB));
            points.add(new Vec3(minA, fixed, maxB));
            points.add(new Vec3(maxA, fixed, minB));
            points.add(new Vec3(maxA, fixed, maxB));
            return;
        }

        switch (axis) {
            case X -> {
                points.add(new Vec3(fixed, midA, midB));
                points.add(new Vec3(fixed, minA, midB));
                points.add(new Vec3(fixed, maxA, midB));
                points.add(new Vec3(fixed, midA, minB));
                points.add(new Vec3(fixed, midA, maxB));
                points.add(new Vec3(fixed, minA, minB));
                points.add(new Vec3(fixed, minA, maxB));
                points.add(new Vec3(fixed, maxA, minB));
                points.add(new Vec3(fixed, maxA, maxB));
            }
            case Z -> {
                points.add(new Vec3(midA, midB, fixed));
                points.add(new Vec3(minA, midB, fixed));
                points.add(new Vec3(maxA, midB, fixed));
                points.add(new Vec3(midA, minB, fixed));
                points.add(new Vec3(midA, maxB, fixed));
                points.add(new Vec3(minA, minB, fixed));
                points.add(new Vec3(minA, maxB, fixed));
                points.add(new Vec3(maxA, minB, fixed));
                points.add(new Vec3(maxA, maxB, fixed));
            }
            default -> {}
        }
    }

    private static Entity lastInteractEntity = null;
    private static int lastInteractTimestamp = -1;

    private static void listenInteractEntityPacket(Event<ServerboundInteractPacket> packetEvent) {
        var packet = packetEvent.context;
        // 26.2: ServerboundInteractPacket 只剩交互语义（攻击已拆为 ServerboundAttackPacket），
        // 不再有 Action 多态，故此处无需判断 action 类型。
        lastInteractEntity = mc.level.getEntity(packet.entityId);
        lastInteractTimestamp = Tasks.getTick();
    }

    public static BlockPos predictBlockScreenFrom(Predicate<Block> targetBlock) {
        int timeStamp = Tasks.getTick();
        // 在一秒内反应的 可以考虑
        List<UseItemOnBlock> potentialHit = getSequencedActionManager()
                .getCurrentPendingBlockPlace()
                .filter(s -> {
                    var lastInteact = s.hitResult();
                    return targetBlock.test(
                            mc.level.getBlockState(lastInteact.getBlockPos()).getBlock());
                })
                .toList();
        Optional<UseItemOnBlock> lastInteract =
                potentialHit.isEmpty() ? Optional.empty() : Optional.of(potentialHit.getLast());
        return lastInteract
                .map(UseItemOnBlock::hitResult)
                .map(BlockHitResult::getBlockPos)
                .orElse(null);
    }

    public static Entity predictEntityScreenFrom(Predicate<Entity> targetBlock) {
        int timeStamp = Tasks.getTick();
        // 在一秒内反应的 可以考虑
        if (timeStamp < lastInteractTimestamp + 20
                && lastInteractEntity != null
                && lastInteractEntity.isAlive()
                && targetBlock.test(lastInteractEntity)) {
            return lastInteractEntity;
            // block Type not match,
        }
        return RaycastUtils.rayTraceSpecificEntity(targetBlock).orElse(null);
    }

    @Getter
    public static final ModuleGroup moduleManager = new ModuleGroup("Interaction");

    @Getter
    private static InteractExtra interactExtra;

    @Getter
    private static SequencedActionManager sequencedActionManager;

    @Getter
    private static GuiInteract guiInteract;

    @Getter
    private static AutoClick autoClick;

    @Getter
    private static Interact interact;

    @Getter
    private static Scaffold scaffold;

    @Getter
    private static GhostScaffold ghostScaffold;

    @Getter
    private static TpInteract tpInteract;

    @Getter
    private static Airplace airplace;

    @Getter
    private static AutoSurround autoSurround;

    @Getter
    private static SelfTrap selfTrap;

    @Getter
    private static BlockRotate blockRotate;

    @Getter
    private static PrinterRewrite printerRewrite;

    @Getter
    private static NoInteract noInteract;

    @Getter
    private static AutoPlate autoPlate;

    @Getter
    private static AutoSlab autoSlab;

    @Getter
    private static AutoDrain autoDrain;

    @Getter
    private static AutoRide autoRide;

    @Getter
    private static BlinkEat blinkEat;

    @Getter
    private static AutoEat autoEat;

    @Getter
    private static AutoUse autoUse;

    @Getter
    private static InteractTweaks interactTweaks;

    private static void initModules(ModuleManager m) {
        interactExtra = new InteractExtra().register(m);
        sequencedActionManager = new SequencedActionManager().register(m);
        guiInteract = new GuiInteract().register(m);
        autoClick = new AutoClick().register(m);
        interact = new Interact().register(m);
        scaffold = new Scaffold().register(m);
        ghostScaffold = new GhostScaffold().register(m);
        tpInteract = new TpInteract().register(m);
        airplace = new Airplace().register(m);
        autoSurround = new AutoSurround().register(m);
        selfTrap = new SelfTrap().register(m);
        blockRotate = new BlockRotate().register(m);
        printerRewrite = new PrinterRewrite().register(m);
        autoPlate = new AutoPlate().register(m);
        autoSlab = new AutoSlab().register(m);
        autoDrain = new AutoDrain().register(m);
        noInteract = new NoInteract().register(m);
        autoRide = new AutoRide().register(m);
        blinkEat = new BlinkEat().register(m);
        autoEat = new AutoEat().register(m);
        autoUse = new AutoUse().register(m);
        interactTweaks = new InteractTweaks().register(m);
    }

    static {
        moduleManager.registerFactories(InteractionTasks::initModules);
        HackModules.registerModuleGroup(moduleManager);
        Listener.getPacketPoint()
                .getChannel(ServerboundInteractPacket.class)
                .registerHandler(InteractionTasks::listenInteractEntityPacket);
    }
}
