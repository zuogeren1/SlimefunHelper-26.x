package me.matl114.hacks;

import com.mojang.serialization.JavaOps;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.events.impl.BlockUpdate;
import me.matl114.hacks.modules.survival.SeedOre;
import me.matl114.hacks.utils.world.BlockPredicate;
import me.matl114.hacks.utils.world.BlockScanner;
import me.matl114.managers.FileManager;
import me.matl114.managers.file.FileStorage;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.ThreadUtils;
import me.matl114.hacks.utils.WorldUtils;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

public class WorldTasks {
    public static void init() {}

    public static final Object2LongMap<String> seedMap = new Object2LongOpenHashMap<>();
    private static final FileStorage seedMapSave = FileManager.getInstance().getInternalStorage("seed-storage.nbt");

    private static void loadSeedMap() {
        CompoundTag nbt = seedMapSave.asReadOnly(NbtOps.INSTANCE);
        for (var entry : nbt.entrySet()) {
            if (entry.getValue() instanceof LongTag value) {
                seedMap.put(entry.getKey(), value.value());
            }
        }
    }

    private static void saveSeedMap() {
        seedMapSave.write((Map<String, Long>) seedMap, JavaOps.INSTANCE);
    }

    public static void putSeed(String key, long seed) {
        if (!seedMap.containsKey(key) || seedMap.getLong(key) != seed) {
            seedMap.put(key, seed);
            saveSeedMap();
            SeedOre.INSTANCE.onSeedChange(key);
        }
    }

    public static void removeSeed(String key) {
        if (seedMap.containsKey(key)) {
            seedMap.removeLong(key);
            saveSeedMap();
            SeedOre.INSTANCE.onSeedChange(key);
        }
    }

    public static long getSeed() {
        return seedMap.getLong(CommonUtils.getWorldName());
    }

    public static void setSeed(long seed) {
        putSeed(CommonUtils.getWorldName(), seed);
    }

    public static boolean hasSeed() {
        return seedMap.containsKey(CommonUtils.getWorldName());
    }

    /** 每个区块任务链的尾部。只在主线程上读写，调度/取消都经 mc.execute 在主线程上执行。 */
    private static final Map<ChunkPos, CompletableFuture<Void>> pendingUpdateTasks = new HashMap<>();
    private static final Minecraft mc = Minecraft.getInstance();
    // optimize, do not block main thread
    private static final ExecutorService scanExecutor = new ThreadPoolExecutor(
            Runtime.getRuntime().availableProcessors() / 2,
            Runtime.getRuntime().availableProcessors() / 2,
            60L,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(2500),
            ThreadUtils.daemonThreadFactory("sfh-chunk-scan"),
            new ThreadPoolExecutor.CallerRunsPolicy());
    static int tickCounter = 0;

    public static void onTick(Event<Void> eventUpdate) {
        if (mc.player == null || mc.level == null) {
            return;
        }
        if (++tickCounter > 5) {
            tickCounter = 0;
            Set<ChunkPos> chunkPoses = pendingUpdateTasks.keySet();
            List<ChunkPos> removal = new ArrayList<>(32);
            for (var key : chunkPoses) {
                if (!mc.level.getChunkSource().hasChunk(key.x, key.z)) {
                    removal.add(key);
                }
            }
            for (ChunkPos chunkPos : removal) {
                cancelPendingChunkTask(chunkPos);
            }
        }
    }

    /** 丢弃该区块的任务链：之后的任务开新链，已提交的任务仍会执行完。 */
    public static void cancelPendingChunkTask(ChunkPos chunkPos) {
        mc.execute(() -> pendingUpdateTasks.remove(chunkPos));
    }

    public static void cancelAllPendingChunkTasks() {
        mc.execute(pendingUpdateTasks::clear);
    }

    public static void onWorldChange(Event<Level> event) {
        cancelAllPendingChunkTasks();
    }

    public static void onGameExit(Event<Void> event) {
        cancelAllPendingChunkTasks();
    }

    /** 提交到世界扫描线程池；不保证与区块任务链的先后顺序，需要按区块有序时用 {@link #scheduleChunkTask}。 */
    public static void executeWorldScannTask(Runnable task) {
        scanExecutor.execute(task);
    }

    /**
     * 把任务接到该区块任务链的末尾，同一区块的任务按调度顺序依次执行。
     * 任务链只在主线程上修改（经 mc.execute），按在主线程上执行的顺序入链。
     */
    public static void scheduleChunkTask(ChunkPos pos, Runnable runnable, boolean async) {
        Executor executor = async ? scanExecutor : mc;
        mc.execute(() -> pendingUpdateTasks.compute(
                pos,
                (v, t) -> t == null
                        ? CompletableFuture.runAsync(runnable, executor)
                        : t.thenRunAsync(runnable, executor)));
    }

    public static boolean shouldExecuteWorldScan() {
        if (!Listener.getPreWorldScannListener().isEmpty()) {
            Event<Boolean> requestEvent = new Event<>(false, false, true);
            Listener.getPreWorldScannListener().handleValue(requestEvent);
            return requestEvent.context == Boolean.TRUE;
        }
        return false;
    }

    public static void restartWorldScanner() {
        Listener.getResetWorldScannListener().broadcast(null);
        cancelAllPendingChunkTasks();
        if (mc.player == null || mc.level == null) {
            return;
        }
        refreshAllChunks();
    }

    public static void refreshAllChunks() {
        if (shouldExecuteWorldScan()) {
            for (ChunkAccess chunk : CommonUtils.chunks(false)) {
                ChunkPos chunkPos = chunk.getPos();
                scheduleChunkTask(chunkPos, () -> onChunkReScann(chunkPos), true);
            }
        }
    }

    /** 在该区块的扫描任务链上执行：收集扫描器、扫描，并在同一线程上调用回调。 */
    private static void onChunkReScann(ChunkPos chunkPos) {
        if (mc.player == null || mc.level == null) return;
        ChunkAccess chunk = mc.level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (chunk == null) return;
        List<BlockScanner> scanners = new ArrayList<>();
        Listener.getWorldAsyncScannChunk().broadcast(scanners, chunkPos);
        if (scanners.isEmpty()) return;
        BlockPredicate predicate = BlockPredicate.or(
                scanners.stream().map(BlockScanner::blockPredicate).toList());
        WorldUtils.scannChunk(chunk, predicate, (pos, state) -> {
            // 合并谓词命中后，再分发给真正接受它的扫描器
            for (BlockScanner scanner : scanners) {
                BlockPredicate p = scanner.blockPredicate();
                if (p.isType(state) && p.test(pos, state))
                    scanner.stateCallback().accept(pos, state);
            }
        });
    }

    private static void onBlockStateUpdate(Event<BlockUpdate> event) {
        if (shouldExecuteWorldScan()) {
            BlockUpdate update = event.context;
            BlockPos pos = update.pos().immutable();
            BlockUpdate copy = new BlockUpdate(update.world(), pos, update.oldState(), update.newState());
            scheduleChunkTask(ChunkPos.containing(pos), () -> onSingleBlockValueChange(copy), true);
        }
    }

    /** 在该区块的扫描任务链上读取当前状态并直接发布事件。 */
    private static void onSingleBlockValueChange(BlockUpdate update) {
        ClientLevel world = mc.level;
        if (world == null || world != update.world()) return;
        BlockPos pos = update.pos();
        if (world.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
            BlockUpdate current = new BlockUpdate(world, pos, update.oldState(), world.getBlockState(pos));
            Listener.getWorldAsyncScannBlock().broadcast(current);
        }
    }

    public static void onChunkUpdate(Event<ChunkPos> chunkDataS2CPacketEvent) {
        if (mc.level == null || mc.player == null) return;
        if (shouldExecuteWorldScan()) {
            ChunkPos pos = chunkDataS2CPacketEvent.context;
            ChunkAccess updatedChunk = mc.level.getChunk(pos.x, pos.z, ChunkStatus.FULL, false);
            if (updatedChunk != null) {
                // because of chunk update, cancel all the last
                cancelPendingChunkTask(pos);
                scheduleChunkTask(pos, () -> onChunkReScann(pos), true);
            }
        }
    }

    private static <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler) {
        listener.registerHandler(handler);
    }

    private static <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int prio) {
        listener.registerHandler(handler, prio);
    }

    static {
        loadSeedMap();
        registerListener(Listener.getBlockUpdateListener(), WorldTasks::onBlockStateUpdate, Integer.MIN_VALUE);
        registerListener(Listener.getChunkUpdateListener(), WorldTasks::onChunkUpdate, Integer.MIN_VALUE);
        registerListener(Listener.getWorldSwitchPoint(), WorldTasks::onWorldChange);
        registerListener(Listener.getServerLeavePoint(), WorldTasks::onGameExit);
        registerListener(Listener.getPostTick(), WorldTasks::onTick);
    }
}
