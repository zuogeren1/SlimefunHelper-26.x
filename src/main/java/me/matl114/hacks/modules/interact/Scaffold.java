package me.matl114.hacks.modules.interact;

import java.util.*;
import java.util.List;
import me.matl114.accessors.moonrise.MoonriseBlockStateBaseAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.task.DisablerManager;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.PlaceOption;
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
import me.matl114.utils.CollisionUtil;
import me.matl114.hacks.utils.InteractUtils;
import me.matl114.utils.InventoryUtils;
import me.matl114.utils.collections.FlagEntry;
import me.matl114.utils.collections.IndexEntry;
import net.minecraft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class Scaffold extends BaseModule {
    public Scaffold() {
        super("Scaffold");
        bindFlag(enable);
    }

    private static final Direction[] PATH_DIRECTIONS = {
        Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };

    final ModulePath scaffold = makePath(Configs.INTERACT_CONFIG, "interact-scaffold");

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

    public final NBTRef<PlaceOption> placeOption = builder(scaffold.add("air-place"), PlaceOption.class)
            .defaultValue(new PlaceOption(false, false))
            .build();

    public final IntRef delay = intBuilder(scaffold.add("delay"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

    public final IntRef mul = intBuilder(scaffold.add("mul"))
            .defaultValue(1)
            .validator(Configs.INT_POSITIVE)
            .build();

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
    }

    private int delayTick;
    private double lastOnGroundFeetY;

    static boolean placeBlock(
            int hand,
            BlockHitResult result,
            LegalInteractMode mode,
            GhostHandMode ghostHand,
            boolean offhand,
            boolean swingHand) {
        boolean offhandOk = offhand || hand == 40;
        if (!InteractionTasks.canHandleInteract(mode, result)) {
            return false;
        }
        Runnable callback = InvExtra.INSTANCE.swapItemToHand(hand, offhandOk, ghostHand);
        if (callback == null) {
            return false;
        }
        try {
            return InteractionTasks.handlePlaceMode(mode, result, offhandOk ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, swingHand)
                    .isFinished();
        } finally {
            InteractionTasks.finishInteractGhostHand(mode, callback);
        }
    }

    private static final BlockState FULL_CUBE_STATE = Blocks.STONE.defaultBlockState();

    private static final int UNUSABLE = 0;
    private static final int PARTIAL = 1;
    private static final int FULL_CUBE = 2;
    private static final Map<Item, Integer> BLOCK_PRIORITIES = new HashMap<>();

    /** Rates an item by its default collision shape: full cubes first, then any other block that has a collision. */
    private static int getBlockPriority(Item item) {
        return BLOCK_PRIORITIES.computeIfAbsent(item, key -> {
            if (!(key instanceof BlockItem blockItem)) return UNUSABLE;
            BlockState state = blockItem.getBlock().defaultBlockState();
            if (state.isAir()) return UNUSABLE;
            if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) return FULL_CUBE;
            return state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                            .isEmpty()
                    ? UNUSABLE
                    : PARTIAL;
        });
    }

    private static IndexEntry<ItemStack> findBlock(GhostHandMode ghostHand, boolean offhand, int priority) {
        return InventoryUtils.findPlayerItem(
                item -> getBlockPriority(item.getItem()) == priority,
                ghostHand.getSearchSize(offhand),
                false,
                false,
                true,
                true);
    }

    /** The index of a full cube block, or -1 when there is none. */
    static int supplyBlock(GhostHandMode ghostHand, boolean offhand) {
        IndexEntry<ItemStack> stackEntry = findBlock(ghostHand, offhand, FULL_CUBE);
        return stackEntry == null ? -1 : stackEntry.index();
    }

    /** Any usable block in the main hand wins; otherwise full cubes are preferred over partial blocks. */
    private static IndexEntry<ItemStack> supplyAnyBlock(GhostHandMode ghostHand, boolean offhand) {
        ItemStack held = mc.player.getMainHandItem();
        if (!held.isEmpty() && getBlockPriority(held.getItem()) > UNUSABLE) {
            return new IndexEntry<>(InventoryUtils.getSelectedSlot(), held);
        }
        IndexEntry<ItemStack> full = findBlock(ghostHand, offhand, FULL_CUBE);
        return full != null ? full : findBlock(ghostHand, offhand, PARTIAL);
    }

    public void onPreInput() {
        if (checkNull()) {
            return;
        }
        if (mc.player.onGround()) {
            lastOnGroundFeetY = mc.player.getY();
        }
        if (!enable.get() || !checkInteract()) {
            delayTick = 0;
            return;
        }
        if (eatingAbort.get().isMultiTask(mc.player)) return;
        if (++delayTick >= delay.get()) {
            if (tickPlace()) {
                delayTick = 0;
            }
            return;
        }
    }

    /** The position under the feet that needs a block, or {@code null} when the player is supported or it is taken. */
    static BlockPos findTarget(boolean keepY, int lastOnGroundY) {
        return findTarget(keepY, lastOnGroundY, false);
    }

    /**
     * When the feet are in the upper half of a block, there is no target unless {@code allowUpperHalf} is set: then it is
     * the position below the feet.
     */
    static BlockPos findTarget(boolean keepY, int lastOnGroundY, boolean allowUpperHalf) {
        if (isSupported()) {
            return null;
        }
        Vec3 playerPos = mc.player.position();
        BlockPos current = BlockPos.containing(playerPos);
        BlockPos target = BlockPos.containing(playerPos.subtract(0, 0.5F, 0));
        if (keepY && target.getY() == lastOnGroundY) {
            target = target.atY(lastOnGroundY - 1);
        }
        if (Objects.equals(current, target)) {
            if (!allowUpperHalf) {
                return null;
            }
            target = current.below();
        }
        return isOccupied(target) ? null : target;
    }

    /** Whether there is a collision within half a block below the center of the feet. */
    private static boolean isSupported() {
        Vec3 playerPos = mc.player.position();
        AABB boundingBox = mc.player.getBoundingBox();
        AABB checkBox = new AABB(
                playerPos.x - 0.0001,
                boundingBox.minY - 0.5,
                playerPos.z - 0.0001,
                playerPos.x + 0.0001,
                boundingBox.maxY,
                playerPos.z + 0.0001);
        return CollisionUtil.isBoxCollided(mc.level, mc.player, checkBox);
    }

    private static boolean isOccupied(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return !state.canBeReplaced()
                || (!state.isAir() && !state.getCollisionShape(mc.level, pos).isEmpty());
    }

    /**
     * Like {@link #findTarget(boolean, int)}, for a partial block. When walking off a partial block (soul sand, slab), the
     * feet are still inside its layer: the next block belongs to that layer, not to the one below.
     */
    private static BlockPos findPartialTarget(boolean keepY, double lastOnGroundFeetY, BlockState placeState) {
        if (mc.player.onGround()) {
            BlockPos current = mc.player.blockPosition();
            if (mc.player.getY() - current.getY() >= 0.5
                    && !isSupported()
                    && !isOccupied(current)
                    && isPlaceableTarget(current, placeState)) {
                return current;
            }
        }
        // the layer above the one that was stood on, also when its blocks are not full
        return findTarget(keepY, Mth.ceil(lastOnGroundFeetY - 1.0E-5));
    }

    private boolean tickPlace() {
        IndexEntry<ItemStack> supply = supplyAnyBlock(ghostHand.get(), offhand.get());
        if (supply == null) {
            return false;
        }
        int hand = supply.index();
        Item item = supply.val().getItem();
        boolean partial = getBlockPriority(item) == PARTIAL;
        BlockState placeState = partial ? ((BlockItem) item).getBlock().defaultBlockState() : FULL_CUBE_STATE;
        BlockPos target = partial
                ? findPartialTarget(keepY.get(), lastOnGroundFeetY, placeState)
                : findTarget(keepY.get(), Mth.floor(lastOnGroundFeetY));
        if (target == null) {
            return false;
        }
        Vec3 playerPos = mc.player.position();
        List<BlockPos> path = findPlacementPath(
                playerPos, target, placeOption.get(), expandInteractRange.get(), expandYDepth.get(), placeState);
        if (path == null || path.isEmpty()) {
            return false;
        }
        int cnt = DisablerManager.INSTANCE.isMultiRotPlaceCheckDisabled(
                        legalMode.get().canMultiRotPlace())
                ? mul.get()
                : 1;
        cnt = Math.min(cnt, path.size());
        int ccc = 0;
        for (var i = 0; i < cnt; ++i) {
            if (!PlayerStateManager.INSTANCE.canSendInteractPacket()) {
                break;
            }
            BlockPos next = path.get(i);
            FlagEntry<BlockHitResult> hitResult = getPlacementResult(playerPos, next, placeOption.get(), placeState);
            if (!InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                return false;
            }
            BlockHitResult hit = hitResult.val();
            if (hit != null) {
                boolean completed = placeBlock(
                        hand,
                        hit,
                        legalMode.get(),
                        ghostHand.get(),
                        offhand.get(),
                        swingHand.get().swing());
                ccc++;
                if (!completed) break;
            }
        }
        return ccc > 0;
    }

    /**
     * Breadth-first search from {@code target} for the nearest position that can be placed now. The path starts at that
     * position and ends at {@code target}, so its size is the number of placements needed.
     */
    static List<BlockPos> findPlacementPath(
            Vec3 playerPos, BlockPos target, PlaceOption placeOption, int expandRange, int expandYDepth) {
        return findPlacementPath(playerPos, target, placeOption, expandRange, expandYDepth, FULL_CUBE_STATE);
    }

    /** {@code placeState} is the block to place, only used to check whether it fits. */
    private static List<BlockPos> findPlacementPath(
            Vec3 playerPos,
            BlockPos target,
            PlaceOption placeOption,
            int expandRange,
            int expandYDepth,
            BlockState placeState) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        Map<BlockPos, BlockPos> previous = new HashMap<>();
        Set<BlockPos> visited = new HashSet<>();
        BlockPos start = target.immutable();
        queue.add(start);
        visited.add(start);
        // air place needs no supporting block: only the target itself is tried
        boolean expandSearch = !placeOption.airPlace();
        boolean positionPlaceCheck = !placeOption.positionPlace();
        while (!queue.isEmpty()) {
            BlockPos current = queue.remove();
            FlagEntry<BlockHitResult> hitResult = getPlacementResult(playerPos, current, placeOption, placeState);
            if (InteractUtils.canInteractAndPlace(mc.player, hitResult)) {
                List<BlockPos> path = new ArrayList<>();
                for (BlockPos step = current; step != null; step = previous.get(step)) {
                    path.add(step.immutable());
                }
                return path;
            }
            if (!expandSearch) {
                return null;
            }

            for (Direction direction : PATH_DIRECTIONS) {
                BlockPos next = current.relative(direction);
                if (!isWithinSearchBounds(next, start, expandRange, expandYDepth)
                        || visited.contains(next)
                        || !isPlaceableTarget(next, placeState)) {
                    continue;
                }
                if (positionPlaceCheck) {
                    // we tend to interact nextBlock with face direction.opposite
                    Direction interactDirection = direction.getOpposite();
                    if (!InteractionTasks.checkInHead(next, mc.player.position())
                            && !InteractionTasks.checkPositionPlace(next, interactDirection, mc.player.position())) {
                        continue;
                    }
                }
                visited.add(next);
                previous.put(next, current);
                queue.add(next);
            }
        }
        return null;
    }

    static FlagEntry<BlockHitResult> getPlacementResult(Vec3 playerPos, BlockPos target, PlaceOption placeOption) {
        return getPlacementResult(playerPos, target, placeOption, FULL_CUBE_STATE);
    }

    private static FlagEntry<BlockHitResult> getPlacementResult(
            Vec3 playerPos, BlockPos target, PlaceOption placeOption, BlockState placeState) {
        if (!isPlaceableTarget(target, placeState)) {
            return null;
        }
        return InteractionTasks.getPlaceSupportingResult(playerPos, target, mc.player.getNearestViewDirection(), placeOption);
    }

    private static boolean isPlaceableTarget(BlockPos pos, BlockState placeState) {
        BlockState state = mc.level.getBlockState(pos);
        return (state.isAir() || state.liquid() || state.canBeReplaced())
                && InteractUtils.canBlockPlace(mc.player, pos, placeState);
    }

    private static boolean isWithinSearchBounds(BlockPos pos, BlockPos target, int expandRange, int expandYDepth) {
        int offsetX = pos.getX() - target.getX();
        int offsetY = pos.getY() - target.getY();
        int offsetZ = pos.getZ() - target.getZ();
        int range = expandRange + 1;
        return Math.abs(offsetX) + Math.abs(offsetZ) <= range && offsetY <= 0 && offsetY >= -expandYDepth;
    }
}
