package me.matl114.hacks.modules.render;

import static me.matl114.utils.ColorUtils.*;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.*;
import java.util.concurrent.*;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.BlockUpdate;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.WorldTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.world.BlockScanner;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.utils.ColorUtils;
import me.matl114.utils.render.RenderCollector;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

public class BlockESP extends BaseModule {
    public final ModulePath detectBlock = makePath(Configs.RENDER_CONFIG, "detect-block");
    public final ModulePath worldScanner = detectBlock.add("search");

    public BlockESP() {
        super("BlockESP");
        bindFlag(enable);
    }

    public Set<Block> currentSearchingSet = new HashSet<>();
    boolean pendingRefreshWhenInGame = true;
    /** 约定：每个区块的条目只在该区块的扫描任务链上增删；主线程只读，另外只清理已卸载区块和整体重置。 */
    public Map<ChunkPos, Map<BlockPos, BlockState>> currentSearchingResult = new ConcurrentHashMap<>();

    public FlagRef enable = flagBuilder(worldScanner.add("enable")).build();

    public NBTRef<EntrySet<Block>> typeFilter = builder(worldScanner.add("search-type"), EntrySet.<Block>parameter())
            .defaultValue(new EntrySet<>(new Regex("^(.*_portal|end_gateway|end_portal_frame)$"), BuiltInRegistries.BLOCK))
            .updateListener(this::updateBlockTypeFilter)
            .build();

    public NBTRef<EntryPrimitiveMap<Block, TextColor>> color = builder(
                    worldScanner.add("search-color"), EntryPrimitiveMap.<Block, TextColor>parameter())
            .defaultValue(new EntryPrimitiveMap<>(
                    BuiltInRegistries.BLOCK,
                    NBTTypes.COLOR_TYPE,
                    Map.of(
                            Blocks.NETHER_PORTAL, color(ChatFormatting.RED),
                            Blocks.END_PORTAL, color(ChatFormatting.YELLOW),
                            Blocks.END_PORTAL_FRAME, color(ChatFormatting.BLUE),
                            Blocks.END_GATEWAY, color(ChatFormatting.YELLOW),
                            Blocks.COMMAND_BLOCK, color(ChatFormatting.WHITE)),
                    color(ChatFormatting.GREEN)))
            .build();

    public IntRef distanceChunk = builder(worldScanner.add("search-radius"), IntRef.TYPE)
            .defaultValue(12)
            .validator(Configs.intRange(0, 36))
            .build();

    public NBTRef<TracingOption> option = builder(worldScanner.add("esp-option"), TracingOption.class)
            .defaultValue(new TracingOption(true, false))
            .build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPostTick(), this::onTick);

        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(Listener.getPreWorldScannListener(), this::onRequestScann);
        registerListener(Listener.getResetWorldScannListener(), this::onResetWorldScanner);
        registerListener(Listener.getWorldAsyncScannChunk(), this::onAsyncScannChunk);
        registerListener(Listener.getWorldAsyncScannBlock(), this::onAsyncScannBlock);
    }

    public void onRequestScann(Event<Boolean> event) {
        if (enable.get()) {
            event.context(Boolean.TRUE);
        }
    }

    public void onEnableModule() {
        super.onEnableModule();
        if (!checkNull()) {
            pendingRefreshWhenInGame = true;
        }
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
    }

    public void onResetWorldScanner() {
        currentSearchingResult.clear();
    }

    /** 在区块扫描任务链上调用：登记本次扫描的扫描器；丢弃该区块的旧结果。 */
    public void onAsyncScannChunk(Event<List<BlockScanner>> event) {
        ChunkPos chunkPos = event.getArgs(0);
        currentSearchingResult.remove(chunkPos);
        if (enable.get()) {
            Set<Block> searching = currentSearchingSet;
            event.context.add(new BlockScanner(
                    state -> searching.contains(state.getBlock()), (pos, state) -> currentSearchingResult
                            .computeIfAbsent(chunkPos, k -> new ConcurrentHashMap<>())
                            .put(pos, state)));
        }
    }

    /** 在区块扫描任务链上调用。 */
    public void onAsyncScannBlock(Event<BlockUpdate> event) {
        if (enable.get()) {
            BlockUpdate update = event.context;
            BlockPos pos = update.pos();
            ChunkPos chunkPos = ChunkPos.containing(pos);
            if (currentSearchingSet.contains(update.newState().getBlock())) {
                currentSearchingResult
                        .computeIfAbsent(chunkPos, k -> new ConcurrentHashMap<>())
                        .put(pos, update.newState());
            } else {
                Map<BlockPos, BlockState> stateMap = currentSearchingResult.get(chunkPos);
                if (stateMap != null) {
                    stateMap.remove(pos);
                    // 空条目也在任务链上清理，主线程不删空条目，避免与这里的写入交错
                    if (stateMap.isEmpty()) currentSearchingResult.remove(chunkPos);
                }
            }
        }
    }

    public void updateBlockTypeFilter(EntrySet<Block> typeFilter) {
        Set<Block> update = typeFilter.set();
        if (!Objects.equals(update, currentSearchingSet)) {
            currentSearchingSet = update;
            if (!checkNull()) {
                pendingRefreshWhenInGame = true;
            }
        }
    }

    public void validateAndClearSearchResult(boolean strict) {
        if (checkNull()) return;
        var iter = currentSearchingResult.entrySet().iterator();
        while (iter.hasNext()) {
            var key = iter.next().getKey();
            // 只清理已卸载的区块（其任务链已被取消）；空条目由任务链自己清理
            if (mc.level.getChunkSource().getChunkNow(key.x, key.z) == null) {
                iter.remove();
            }
        }
    }

    int resultUpdate = 0;
    // List<IndexEntry<AABB>> boxes = new ArrayList<>();
    final RenderCollector<AABB> boxOutlineCollector = RenderCollectors.createOutlineCollector();
    final RenderCollector<AABB> boxSolidCollector = RenderCollectors.createFaceCollector();
    final RenderCollector<Vec3> traceLineCollector = RenderCollectors.createTracerCollector();
    int lastLogTick = 0;
    final int MAX_RENDER_BLOCKS = 10_000;

    public void onTick() {
        if (!checkNull()
                && pendingRefreshWhenInGame
                && (ClientUtils.getScreen(mc) == null || ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?>)) {
            // do not refresh when config is open or when player open exit menu
            pendingRefreshWhenInGame = false;
            WorldTasks.restartWorldScanner();
        }
        boxOutlineCollector.clear();
        boxSolidCollector.clear();
        traceLineCollector.clear();
        if (enable.get()) {
            if (resultUpdate < 50) {
                resultUpdate++;
                validateAndClearSearchResult(false);
            } else {
                resultUpdate = 0;
                validateAndClearSearchResult(true);
            }

            if (!checkNull()) {
                if (!currentSearchingResult.isEmpty()) {
                    int radius = distanceChunk.get();
                    ChunkPos chunkPos = mc.player.chunkPosition();
                    Set<ChunkPos> chunkKeys = new HashSet<>(currentSearchingResult.keySet());
                    int cnt = 0;
                    TracingOption option = this.option.get();
                    for (ChunkPos chunkKey : chunkKeys) {
                        if (Math.abs(chunkPos.x - chunkKey.x) <= radius
                                && Math.abs(chunkPos.z - chunkKey.z) <= radius) {
                            Map<BlockPos, BlockState> stateMap = currentSearchingResult.get(chunkKey);
                            // 扫描线程可能刚删掉这个条目
                            if (stateMap == null) continue;
                            for (var entry : stateMap.entrySet()) {
                                BlockState state = entry.getValue();
                                TextColor color = this.color.get().getEntryValue(state.getBlock());
                                if (color != null) {
                                    VoxelShape shape = state.getShape(mc.level, entry.getKey());
                                    if (!shape.isEmpty()) {
                                        AABB box = shape.bounds();
                                        if (cnt < MAX_RENDER_BLOCKS) {
                                            if (option.box()) {
                                                boxOutlineCollector.submit(
                                                        box.move(entry.getKey()),
                                                        ColorUtils.withAlphaInt(color.getValue(), 128));
                                                boxSolidCollector.submit(
                                                        box.move(entry.getKey()),
                                                        ColorUtils.withAlphaInt(color.getValue(), 64));
                                            }
                                            if (option.line()) {
                                                traceLineCollector.submit(
                                                        box.move(entry.getKey()).getCenter(),
                                                        ColorUtils.withAlphaInt(color.getValue(), 255));
                                            }
                                        }
                                        cnt += 1;
                                    }
                                }
                            }
                        }
                    }
                    if (cnt > MAX_RENDER_BLOCKS) {
                        // 10 s one warn
                        if (lastLogTick < Tasks.getTick() - 10 * 20) {
                            lastLogTick = Tasks.getTick();
                            logI18N("message.module.world-scanner.too-many-targets", cnt, MAX_RENDER_BLOCKS);
                        }
                    }
                }
            }
        }
    }

    public void onRender(Event<Render3D> event) {
        if (checkNull()) return;
        if (enable.get()) {
            PoseStack stack = event.context().stack();
            RenderUtils.startDrawVirtual(stack);
            try {
                boxSolidCollector.render3D(stack, event.context().partialTicks());
                boxOutlineCollector.render3D(stack, event.context().partialTicks());
                traceLineCollector.render3D(stack, event.context().partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(stack);
            }
        }
    }
}
