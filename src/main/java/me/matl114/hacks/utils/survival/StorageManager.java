package me.matl114.hacks.utils.survival;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.matl114.hacks.modules.interact.Interact;
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.modules.inv.InvExtra;
import me.matl114.hacks.modules.move.PlayerInputManager;
import me.matl114.hacks.utils.player.InteractResult;
import me.matl114.managers.Tasks;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** 管理一个调用方发现的容器位置、探索请求以及 ChestHistory 缓存的可信状态。 */
public final class StorageManager {
    private static final Minecraft mc = Minecraft.getInstance();

    private final Map<ContainerPosition, Block> storages = new LinkedHashMap<>();
    private final Set<ContainerPosition> invalidated = new HashSet<>();
    private final Map<ContainerPosition, Integer> pendingExplore = new HashMap<>();
    private final Set<ContainerPosition> pendingPreExplore = new LinkedHashSet<>();
    /** 已确认打开过界面的容器；用于避免没有历史记录的容器被反复探索。 */
    private final Set<ContainerPosition> explored = new HashSet<>();
    /** 每个容器已发起的探索次数；打开失败过多（被遮挡、服务端拒绝）的容器不再探索，避免调用方无限重试。 */
    private final Map<ContainerPosition, Integer> exploreAttempts = new HashMap<>();

    private static final int MAX_EXPLORE_ATTEMPTS = 3;
    /** 走不到交互距离内的容器（悬空、被围住、寻路失败）及其放弃时刻；冷却期内不再探索，地形可能之后改变。 */
    private final Map<ContainerPosition, Integer> unreachable = new HashMap<>();

    private static final int UNREACHABLE_RETRY_TICKS = 1200;

    /** 查询命中的物品，以及它所在的容器位置和槽位。 */
    public record StorageEntry(ContainerPosition position, int slot, ItemStack stack) {}

    /** 检查位置当前是否仍是支持的容器（箱、桶、潜影盒、发射器、投掷器或漏斗）；双箱还要求另一半存在。 */
    public static boolean isContainer(ContainerPosition pos) {
        if (mc.level == null || pos == null) {
            return false;
        }
        if (ChestHistory.INSTANCE != null) {
            Block cached = ChestHistory.INSTANCE.getCachedBlock(pos);
            if (cached != null
                    && mc.level.getBlockState(pos.getFirst().getPos()).is(cached)) {
                return true;
            }
        }
        return isVanillaContainer(pos);
    }

    /** 只按原版方块实体判断是否为支持的容器，不参考历史记录。 */
    public static boolean isVanillaContainer(ContainerPosition pos) {
        if (mc.level == null || pos == null) return false;
        BlockEntity first = mc.level.getBlockEntity(pos.getFirst().getPos());
        if (!(first instanceof ChestBlockEntity
                || first instanceof BarrelBlockEntity
                || first instanceof ShulkerBoxBlockEntity
                || first instanceof DispenserBlockEntity
                || first instanceof HopperBlockEntity)) {
            return false;
        }
        return !pos.isDouble() || mc.level.getBlockEntity(pos.getSecond().getPos()) instanceof ChestBlockEntity;
    }

    /** 检查箱子是否被遮挡、潜影盒是否有展开空间；其他支持的容器直接视为可打开。 */
    public static boolean canOpen(ContainerPosition pos) {
        Level world = mc.level;
        if (world == null) {
            return false;
        }
        BlockPos firstPos = pos.getFirst().getPos();
        Block block = world.getBlockState(firstPos).getBlock();
        if (block instanceof ChestBlock) {
            if (ChestBlock.isChestBlockedAt(world, firstPos)) {
                return false;
            }
            return !pos.isDouble()
                    || !ChestBlock.isChestBlockedAt(world, pos.getSecond().getPos());
        }
        if (block instanceof ShulkerBoxBlock) {
            if (!(world.getBlockEntity(firstPos) instanceof ShulkerBoxBlockEntity entity)) {
                return false;
            }
            if (entity.getAnimationStatus() != ShulkerBoxBlockEntity.AnimationStatus.CLOSED) {
                return true;
            }
            AABB box = Shulker.getProgressDeltaAabb(
                            1.0F,
                            world.getBlockState(firstPos).getValue(ShulkerBoxBlock.FACING),
                            0.0F,
                            0.5F,
                            Vec3.atBottomCenterOf(firstPos))
                    .deflate(1.0E-6);
            return world.noCollision(box);
        }
        return true;
    }

    /** 登记有效且可打开的容器。不会自动标记缓存失效；需要重新探索时由调用方执行 {@link #invalidate(ContainerPosition)}。 */
    public boolean addStorage(ContainerPosition pos) {
        if (mc.level == null || pos == null || storages.containsKey(pos) || !isContainer(pos) || !canOpen(pos)) {
            return false;
        }
        BlockPos firstPos = pos.getFirst().getPos();
        storages.put(pos, mc.level.getBlockState(firstPos).getBlock());
        return true;
    }

    /** 逐个尝试登记给定位置，跳过无效、不可打开或已登记的位置。 */
    public void addStorages(Iterable<ContainerPosition> positions) {
        for (ContainerPosition pos : positions) {
            addStorage(pos);
        }
    }

    /** 移除位置，同时清理待刷新、交互等待和已探索标记。 */
    public boolean removeStorage(ContainerPosition pos) {
        boolean wasManaged = storages.remove(pos) != null;
        invalidated.remove(pos);
        pendingExplore.remove(pos);
        pendingPreExplore.remove(pos);
        explored.remove(pos);
        unreachable.remove(pos);
        return wasManaged;
    }

    /** 标记容器暂时走不到：UNREACHABLE_RETRY_TICKS 内不再出现在 {@link #exploreStream()} 中。 */
    public void markUnreachable(ContainerPosition pos) {
        if (storages.containsKey(pos)) {
            unreachable.put(pos, Tasks.getTick());
        }
    }

    /** 判断容器是否处于走不到的冷却期内。 */
    public boolean isUnreachable(ContainerPosition pos) {
        Integer since = unreachable.get(pos);
        if (since == null) {
            return false;
        }
        if (Tasks.getTick() - since >= UNREACHABLE_RETRY_TICKS) {
            unreachable.remove(pos);
            return false;
        }
        return true;
    }

    /** 返回已登记位置的只读视图；内容会随管理器变化。 */
    public Set<ContainerPosition> getStorages() {
        return Collections.unmodifiableSet(storages.keySet());
    }

    /** 判断位置是否已登记，不代表其缓存当前可信。 */
    public boolean contains(ContainerPosition pos) {
        return storages.containsKey(pos);
    }

    /** 将所有已登记容器标记为待刷新，并允许重新探索。 */
    public void invalidateAll() {
        invalidated.addAll(storages.keySet());
        explored.removeAll(storages.keySet());
        exploreAttempts.clear();
    }

    /** 将指定容器标记为待刷新；在确认打开该容器前，不再信任旧的 ChestHistory 记录。 */
    public void invalidate(ContainerPosition pos) {
        if (storages.containsKey(pos)) {
            invalidated.add(pos);
            explored.remove(pos);
        }
    }

    /** 判断指定容器是否带有待刷新标记。 */
    public boolean isInvalidated(ContainerPosition pos) {
        return invalidated.contains(pos);
    }

    /** 清空全部位置及其待刷新、交互等待和已探索状态，适合切换世界时调用。 */
    public void clear() {
        storages.clear();
        invalidated.clear();
        pendingExplore.clear();
        pendingPreExplore.clear();
        explored.clear();
        exploreAttempts.clear();
        unreachable.clear();
    }

    /** 每刻核对方块与容器位置变化，并在交互响应完成后结束对应容器的探索。 */
    public void tick() {
        Level world = mc.level;
        if (world == null) {
            clear();
            return;
        }

        for (ContainerPosition pos : new HashSet<>(storages.keySet())) {
            BlockPos firstPos = pos.getFirst().getPos();
            if (!world.getChunkSource().hasChunk(firstPos.getX() >> 4, firstPos.getZ() >> 4)) {
                continue;
            }
            Block block = world.getBlockState(firstPos).getBlock();
            ContainerPosition resolved = ContainerPosition.resolve(world, firstPos);
            if (block != storages.get(pos) || !Objects.equals(resolved, pos) || !isContainer(pos)) {
                removeStorage(pos);
                if (isContainer(resolved) && canOpen(resolved)) {
                    addStorage(resolved);
                }
            }
        }

        if (pendingExplore.isEmpty() && !pendingPreExplore.isEmpty()) {
            ContainerPosition pos = pendingPreExplore.iterator().next();
            if (!storages.containsKey(pos) || !canOpen(pos)) {
                pendingPreExplore.remove(pos);
            } else if (mc.player != null && mc.player.isShiftKeyDown()) {
                if (PlayerInputManager.INSTANCE != null) {
                    PlayerInputManager.INSTANCE.addSneakModifier(Integer.MAX_VALUE, false, 1);
                }
            } else if (Interact.INSTANCE != null
                    && SequencedActionManager.INSTANCE != null
                    && InvExtra.INSTANCE.getInventoryPacketDelay() <= 0
                    && !isWaitingBlockResponse(pos)) {
                pendingPreExplore.remove(pos);
                InteractResult result =
                        Interact.INSTANCE.interactBlock(pos.getFirst().getPos());
                if (result.isSuccess()) {
                    InvExtra.INSTANCE.markInventory();
                    pendingExplore.put(pos, Tasks.getTick());
                }
            }
        }

        Iterator<Map.Entry<ContainerPosition, Integer>> iterator =
                pendingExplore.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ContainerPosition, Integer> entry = iterator.next();
            ContainerPosition pos = entry.getKey();
            if (!storages.containsKey(pos)) {
                iterator.remove();
            } else if (Tasks.getTick() > entry.getValue() && !isWaitingBlockResponse(pos)) {
                iterator.remove();
                invalidated.remove(pos);
                explored.add(pos);
                exploreAttempts.remove(pos);
            }
        }
    }

    private static boolean isWaitingBlockResponse(ContainerPosition pos) {
        return SequencedActionManager.INSTANCE != null
                && (SequencedActionManager.INSTANCE.isWaitingBlockResponse(
                                pos.getFirst().getPos())
                        || SequencedActionManager.INSTANCE.isWaitingBlockResponse(
                                pos.getSecond().getPos()));
    }

    /** 将容器加入待探索队列；tick 会逐个解除潜行后发起交互。 */
    public boolean explore(ContainerPosition pos) {
        if (!storages.containsKey(pos)
                || pendingExplore.containsKey(pos)
                || pendingPreExplore.contains(pos)
                || mc.player == null) {
            return false;
        }
        exploreAttempts.merge(pos, 1, Integer::sum);
        return pendingPreExplore.add(pos);
    }

    /** 判断指定位置是否有尚未处理完的探索交互。 */
    public boolean isExploring(ContainerPosition pos) {
        return pendingExplore.containsKey(pos) || pendingPreExplore.contains(pos);
    }

    /** 判断是否存在任意尚未处理完的探索交互。 */
    public boolean isExploring() {
        return !pendingExplore.isEmpty() || !pendingPreExplore.isEmpty();
    }

    /** 与无参 {@link #isExploring()} 等价，供现有调用方查询是否有待处理探索。 */
    public boolean hasPendingExplore() {
        return isExploring();
    }

    /** 仅当位置已登记、未标记待刷新且 ChestHistory 有记录时，缓存才可用于查询。 */
    public boolean isAccessible(ContainerPosition pos) {
        return storages.containsKey(pos)
                && !invalidated.contains(pos)
                && ChestHistory.INSTANCE != null
                && ChestHistory.INSTANCE.getEntry(pos) != null;
    }

    /** 返回可信的 ChestHistory 库存；位置未知、待刷新或没有记录时返回 null。 */
    @Nullable
    public Container getCachedInventory(ContainerPosition pos) {
        if (!isAccessible(pos)) {
            return null;
        }
        ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
        return entry == null ? null : entry.getInventory();
    }

    /** 枚举当前可直接使用缓存库存的位置。 */
    public Stream<ContainerPosition> accessibleStream() {
        return storages.keySet().stream().filter(this::isAccessible);
    }

    /** 枚举需要打开以取得或刷新库存、且尚未发起交互的位置。 */
    public Stream<ContainerPosition> exploreStream() {
        return storages.keySet().stream()
                .filter(pos -> !isAccessible(pos)
                        && !pendingPreExplore.contains(pos)
                        && !pendingExplore.containsKey(pos)
                        && !(explored.contains(pos) && !invalidated.contains(pos))
                        // a container that cannot be opened (blocked chest / shulker box) or keeps failing to
                        // open would otherwise be offered forever
                        && canOpen(pos)
                        && exploreAttempts.getOrDefault(pos, 0) < MAX_EXPLORE_ATTEMPTS
                        && !isUnreachable(pos));
    }

    /** 在可信缓存中逐槽查找匹配物品；不会主动打开容器。 */
    public Stream<StorageEntry> querySlots(Predicate<ItemStack> predicate) {
        return accessibleStream().flatMap(pos -> {
            Container inventory = getCachedInventory(pos);
            if (inventory == null) {
                return Stream.empty();
            }
            return IntStream.range(0, inventory.getContainerSize())
                    .mapToObj(slot -> new StorageEntry(pos, slot, inventory.getItem(slot)))
                    .filter(storageSlot -> predicate.test(storageSlot.stack()));
        });
    }

    /** 返回可信缓存中含匹配物品的容器位置，并去重。 */
    public Stream<ContainerPosition> queryContainers(Predicate<ItemStack> predicate) {
        return querySlots(predicate).map(StorageEntry::position).distinct();
    }

    /** 从候选位置中选择距离玩家最近的容器；无玩家或无候选时返回 null。 */
    @Nullable
    public ContainerPosition nearest(Stream<ContainerPosition> candidates) {
        if (mc.player == null) {
            return null;
        }
        return candidates
                .min((first, second) -> Double.compare(
                        first.getCenterPosition().distanceToSqr(mc.player.position()),
                        second.getCenterPosition().distanceToSqr(mc.player.position())))
                .orElse(null);
    }
}
