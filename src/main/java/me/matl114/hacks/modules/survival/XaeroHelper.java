package me.matl114.hacks.modules.survival;

import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.function.Consumer;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.channels.EventChannel;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.hacks.ChatTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.chat.InGuiChatBox;
import me.matl114.hacks.modules.move.TravelManager;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.move.travel.TravelInfo;
import me.matl114.hooks.XaeroHooks;
import me.matl114.hooks.interfaces.xaeroplus.IMapDrawFeature;
import me.matl114.hooks.interfaces.xaeroplus.wrapper.LineWrapper;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypoint;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypointAccess;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypointFactory;
import me.matl114.hooks.interfaces.xaeroworldmap.MapClickContext;
import me.matl114.managers.Configs;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.utils.ChatUtils;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.MathUtils;
import me.matl114.utils.ScreenUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public class XaeroHelper extends BaseModule {
    public static XaeroHelper INSTANCE;

    @Broadcast
    private static final EventChannel<Level> worldSwitchPoint = new EventChannel<>();

    public static EventChannel<Level> getWorldSwitchPoint() {
        return worldSwitchPoint;
    }

    public XaeroHelper() {
        super("XaeroHelper");
        INSTANCE = this;
    }

    public final ModulePath root = makePath(Configs.SURVIVAL_CONFIG, "xaero-map-extra.xaero-helper");

    public final FlagRef loadedChunkRender = flagBuilder(root.add("loaded-chunk-render"))
            .updateListener(this::toggleLoadedChunk)
            .build();

    public final NBTRef<WrapColor> loadedChunkColor = builder(root.add("loaded-chunk-render-color"), WrapColor.class)
            .defaultValue(new WrapColor((ChatFormatting.RED)))
            .build();

    public final FlagRef xplusBaritonePathFix =
            flagBuilder(root.add("xplus-baritone-elytra-path-fix")).build();

    public final FlagRef xaeroCommandInsert =
            flagBuilder(root.add("enable-xaero-right-click-command")).build();
    private static final List<String> LIST_FORMATS = List.of("world", "pos", "pos_str", "x", "y", "z");
    public final NBTRef<PrimitiveList<StringFormat>> xaeroRightClickCommand = builder(
                    root.add("xaero-right-click-command-list"), PrimitiveList.type(StringFormat.class))
            .defaultValue(new PrimitiveList<>(
                    NBTTypes.STRING_FORMAT_TYPE,
                    List.of(
                            new StringFormat(LIST_FORMATS, "/tp {pos}"),
                            new StringFormat(LIST_FORMATS, "/!!travel to {pos}")),
                    new StringFormat(LIST_FORMATS, "")))
            .build();

    public final NBTRef<PrimitiveList<StringFormat>> xaeroRightClickSuggest = builder(
                    root.add("xaero-right-click-suggest-list"), PrimitiveList.type(StringFormat.class))
            .defaultValue(
                    new PrimitiveList<>(NBTTypes.STRING_FORMAT_TYPE, List.of(), new StringFormat(LIST_FORMATS, "")))
            .build();

    public final FlagRef travelGoalSync =
            flagBuilder(root.add("travel-goal-sync")).build();

    public final FlagRef transparentGuiMapFix =
            flagBuilder(root.add("transparent-gui-map-fix")).build();

    public final FlagRef addChatInGuiMap =
            flagBuilder(root.add("add-chat-input-in-gui-map")).build();

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getWorldSwitchPoint(), this::onWorldSwitch, Integer.MIN_VALUE);
        registerListener(Listener.getPostTick(), this::onTickMapRender);
        registerListener(XaeroHooks.getWorldMapRightClickOption(), this::onXaeroWorldMapClick);
        registerListener(Listener.getPostTick(), this::onXaeroTempWaypointSync);
        registerListener(Listener.getPostInitializeScreen(), this::onGuiSetup);
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        toggleLoadedChunk(false);
        clearWaypoints();
    }

    public static final String LOADED_CHUNK_RENDER_ID = "slimefun_xaerohelper_loaded_chunk_render";
    public IMapDrawFeature loadedChunkFeature;

    public void toggleLoadedChunk(boolean bl) {
        if (XaeroHooks.getInstance().isXaeroPlusEnable()) {
            if (bl) {
                loadedChunkFeature = XaeroHooks.getInstance()
                        .getMapDrawFactory()
                        .lines(
                                LOADED_CHUNK_RENDER_ID,
                                this::supplyLoadedChunkLines,
                                () -> this.loadedChunkColor.get().withAlpha(255),
                                () -> 0.1F,
                                100);
                loadedChunkFeature.register();
            } else {
                if (loadedChunkFeature != null) {
                    loadedChunkFeature.unregister();
                    loadedChunkFeature = null;
                } else {
                    XaeroHooks.getInstance().getMapDrawFactory().unregisterId(LOADED_CHUNK_RENDER_ID);
                }
            }
        }
    }

    final List<LineWrapper<?>> loadedChunkLines = new ArrayList<>();

    public List<LineWrapper<?>> supplyLoadedChunkLines(int x, int y, int w, ResourceKey<Level> dimension) {
        if (mc.level != null && Objects.equals(mc.level.dimension(), dimension)) {
            return loadedChunkLines;
        } else {
            return List.of();
        }
    }

    Set<ChunkPos> lastLoadedChunks = new HashSet<>();
    public static final int[] dx = {0, -1, 0, 1};
    public static final int[] dz = {1, 0, -1, 0};

    public void updateLoadedChunks(Set<ChunkPos> chunkPos) {
        if (!Objects.equals(chunkPos, lastLoadedChunks)) {
            lastLoadedChunks = chunkPos;
            LongSet longs = new LongOpenHashSet(chunkPos.size());
            for (var re : chunkPos) {
                for (var i = 0; i < 4; ++i) {
                    long lv = packEdge(re.x, re.z, dx[i], dz[i]);
                    if (longs.contains(lv)) {
                        longs.remove(lv);
                    } else {
                        longs.add(lv);
                    }
                }
            }
            loadedChunkLines.clear();
            longs.longStream().mapToObj(this::unpackEdge).forEach(loadedChunkLines::add);
        }
    }

    private long packEdge(int chunkX, int chunkZ, int dx, int dz) {
        int packChunkX = 2 * chunkX + dx;
        int packChunkZ = 2 * chunkZ + dz;
        return MathUtils.packInt(packChunkX, packChunkZ);
    }

    public LineWrapper<?> unpackEdge(long offset) {
        int unpackChunk2X = MathUtils.unpackFirst(offset);
        int unpackChunk2Z = MathUtils.unpackSecond(offset);
        int chunkX = unpackChunk2X >> 1;
        int chunkZ = unpackChunk2Z >> 1;
        int nextChunkX = unpackChunk2X - chunkX;
        int nextChunkZ = unpackChunk2Z - chunkZ;
        if (chunkX == nextChunkX) {
            int lowZ = Math.min(nextChunkZ, chunkZ);
            return new LineWrapper<>(chunkX << 4, (lowZ + 1) << 4, (chunkX + 1) << 4, (lowZ + 1) << 4);
        } else {
            int lowX = Math.min(nextChunkX, chunkX);
            return new LineWrapper<>((lowX + 1) << 4, chunkZ << 4, (lowX + 1) << 4, (chunkZ + 1) << 4);
        }
    }

    public void onTickMapRender() {
        if (checkNull()) return;
        if (loadedChunkRender.get() && loadedChunkFeature != null) {
            Set<ChunkPos> chunkPoses = new HashSet<>(100);
            for (var chunk : CommonUtils.chunks(false)) {
                chunkPoses.add(chunk.getPos());
            }
            updateLoadedChunks(chunkPoses);
        }
    }

    private static final Map<String, Object> formatMap = ImmutableMap.<String, Object>builder()
            .put("pos", Component.translatable("message.module.xaero-helper.right-click-command.pos"))
            .put("pos_str", Component.translatable("message.module.xaero-helper.right-click-command.pos_str"))
            .put("x", Component.translatable("message.module.xaero-helper.right-click-command.pos_x"))
            .put("y", Component.translatable("message.module.xaero-helper.right-click-command.pos_y"))
            .put("z", Component.translatable("message.module.xaero-helper.right-click-command.pos_z"))
            .build();

    public void onXaeroWorldMapClick(Event<ArrayList<MapClickContext>> event) {
        if (xaeroCommandInsert.get()) {
            ResourceKey<Level> worldKey = event.getArgs(0);
            BlockPos pos = event.getArgs(1);
            Map<String, String> map = ImmutableMap.<String, String>builder()
                    .put("world", worldKey.identifier().getPath())
                    .put("pos", "%d %d %d".formatted(pos.getX(), pos.getY(), pos.getZ()))
                    .put("pos_str", "%d,%d,%d".formatted(pos.getX(), pos.getY(), pos.getZ()))
                    .put("x", String.valueOf(pos.getX()))
                    .put("y", String.valueOf(pos.getY()))
                    .put("z", String.valueOf(pos.getZ()))
                    .build();
            for (var format : xaeroRightClickCommand.get().list()) {
                String name = ChatUtils.textToPlainString(Component.translatable(
                        "message.module.xaero-helper.right-click-command.command", format.formatText(formatMap)));
                event.context.add(new MapClickContext(name, (world, position) -> {
                    String formatted = format.format(map);
                    ChatTasks.sayMessage(formatted, false);
                }));
            }
            for (var format : xaeroRightClickSuggest.get().list()) {
                String name = ChatUtils.textToPlainString(Component.translatable(
                        "message.module.xaero-helper.right-click-command.suggest", format.formatText(formatMap)));
                event.context.add(new MapClickContext(name, (world, position) -> {
                    String formatted = format.format(map);
                    ScreenUtils.openChatScreen(formatted);
                }));
            }
        }
    }

    public record WaypointBinding(WeakReference<Object> owner, IXWaypoint waypoint) {}

    private IXWaypointAccess access;
    private final List<WaypointBinding> submittedWaypoints = new ArrayList<>();
    IXWaypoint travelPoint;

    private void clearWaypoints() {
        detachWaypoints();
        submittedWaypoints.clear();
        travelPoint = null;
    }

    private void detachWaypoints() {
        if (access != null && !submittedWaypoints.isEmpty()) {
            access.removeAll(
                    submittedWaypoints.stream().map(WaypointBinding::waypoint).toList());
            access.requestRefresh();
        }
        access = null;
    }

    private void onWorldSwitch(Event<Level> event) {
        clearWaypoints();
        worldSwitchPoint.broadcast(event.context);
    }

    private void attachWaypoints() {
        if (access != null && !submittedWaypoints.isEmpty()) {
            access.addAll(
                    submittedWaypoints.stream().map(WaypointBinding::waypoint).toList());
            access.requestRefresh();
        }
    }

    private void cleanupCollectedWaypoints() {
        if (submittedWaypoints.isEmpty()) {
            return;
        }
        List<IXWaypoint> removed = new ArrayList<>();
        submittedWaypoints.removeIf(binding -> {
            if (binding.owner().get() == null) {
                removed.add(binding.waypoint());
                return true;
            }
            return false;
        });
        if (access != null && !removed.isEmpty()) {
            access.removeAll(removed);
            access.requestRefresh();
        }
    }

    private void syncWaypointAccess() {
        IXWaypointFactory factory = XaeroHooks.getInstance().getWaypointFactory();
        ResourceKey<Level> currentWorld = factory == null ? null : factory.getCurrentWorld();
        IXWaypointAccess currentAccess = factory == null || !Objects.equals(currentWorld, mc.level.dimension())
                ? null
                : factory.getCurrentWaypointSet();
        if (!Objects.equals(currentAccess, access)) {
            detachWaypoints();
            access = currentAccess;
            attachWaypoints();
        }
    }

    public IXWaypoint createWaypoint(
            int x, int y, int z, String name, String initials, int color, int type, boolean temp, boolean yIncluded) {
        IXWaypointFactory factory = XaeroHooks.getInstance().getWaypointFactory();
        if (factory == null) {
            return null;
        }
        return factory.createWaypoint(x, y, z, name, initials, color, type, temp, yIncluded);
    }

    public IXWaypoint submitWaypoint(
            Object owner,
            int x,
            int y,
            int z,
            String name,
            String initials,
            int color,
            int type,
            boolean temp,
            boolean yIncluded) {
        IXWaypoint waypoint = createWaypoint(x, y, z, name, initials, color, type, temp, yIncluded);
        return waypoint == null ? null : submitWaypoint(owner, waypoint);
    }

    public IXWaypoint submitWaypoint(Object owner, IXWaypoint waypoint) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(waypoint, "waypoint");
        cleanupCollectedWaypoints();
        if (submittedWaypoints.stream().anyMatch(binding -> Objects.equals(binding.waypoint(), waypoint))) {
            return waypoint;
        }
        submittedWaypoints.add(new WaypointBinding(new WeakReference<>(owner), waypoint));
        if (access != null) {
            access.add(waypoint);
            access.requestRefresh();
        }
        return waypoint;
    }

    public void updateWaypoint(IXWaypoint waypoint, Consumer<IXWaypoint> updater) {
        cleanupCollectedWaypoints();
        if (submittedWaypoints.stream().noneMatch(binding -> Objects.equals(binding.waypoint(), waypoint))) {
            return;
        }
        if (access == null) {
            updater.accept(waypoint);
        } else {
            access.update(waypoint, updater);
            access.requestRefresh();
        }
    }

    public void removeWaypoint(IXWaypoint waypoint) {
        if (waypoint == null) {
            return;
        }
        cleanupCollectedWaypoints();
        boolean removed = submittedWaypoints.removeIf(binding -> Objects.equals(binding.waypoint(), waypoint));
        if (access != null && removed) {
            access.remove(waypoint);
            access.requestRefresh();
        }
    }

    public void removeWaypoint(Object owner, BlockPos pos) {
        cleanupCollectedWaypoints();
        double scale = mc.level == null ? 1 : mc.level.dimensionType().coordinateScale();
        int x = (int) (pos.getX() * scale);
        int y = pos.getY();
        int z = (int) (pos.getZ() * scale);
        List<IXWaypoint> removed = new ArrayList<>();
        submittedWaypoints.removeIf(binding -> {
            IXWaypoint waypoint = binding.waypoint();
            if (binding.owner().get() == owner
                    && waypoint.getX() == x
                    && waypoint.getY() == y
                    && waypoint.getZ() == z) {
                removed.add(waypoint);
                return true;
            }
            return false;
        });
        if (access != null && !removed.isEmpty()) {
            access.removeAll(removed);
            access.requestRefresh();
        }
    }

    public void removeSub(Object owner) {
        Objects.requireNonNull(owner, "owner");
        List<IXWaypoint> removed = new ArrayList<>();
        submittedWaypoints.removeIf(binding -> {
            if (binding.owner().get() == owner) {
                removed.add(binding.waypoint());
                return true;
            }
            return false;
        });
        if (access != null && !removed.isEmpty()) {
            access.removeAll(removed);
            access.requestRefresh();
        }
    }

    public void onXaeroTempWaypointSync() {
        if (checkNull()) return;
        cleanupCollectedWaypoints();
        // 这里要的是「点有没有地方放」，不是「玩家装没装 Xaero」：
        // 路径点探针接管时前者为真、后者为假，两者不能共用一个判断
        if (!XaeroHooks.getInstance().isXaeroWaypointSinkAvailable()) {
            return;
        }
        syncWaypointAccess();
        if (travelGoalSync.get()) {
            TravelInfo travelInfo = TravelManager.INSTANCE.getCurrentInfo();
            if (travelInfo == null) {
                removeWaypoint(travelPoint);
                travelPoint = null;
            } else {
                Vec3 target = travelInfo.getCurrentFlyingTarget();
                BlockPos pos = new BlockPos((int) target.x, (int) Math.clamp(target.y, -512, 512), (int) target.z);
                if (travelPoint == null) {
                    travelPoint = submitWaypoint(
                            this,
                            pos.getX(),
                            pos.getY(),
                            pos.getZ(),
                            "[SFH] Travel",
                            "T",
                            ChatFormatting.GREEN.ordinal(),
                            0,
                            true,
                            true);
                }
                if (travelPoint != null
                        && (travelPoint.getX() != pos.getX()
                                || travelPoint.getY() != pos.getY()
                                || travelPoint.getZ() != pos.getZ())) {
                    updateWaypoint(travelPoint, acc -> {
                        acc.setX(pos.getX());
                        acc.setY(pos.getY());
                        acc.setZ(pos.getZ());
                    });
                }
            }
        } else {
            removeWaypoint(travelPoint);
            travelPoint = null;
        }
    }

    public void onGuiSetup(Event<Screen> screenEvent) {
        if (XaeroHooks.getInstance().isGuiMap(screenEvent.context)
                && addChatInGuiMap.get()
                && !InGuiChatBox.INSTANCE.enableOther.get()) {
            ScreenAccess.of(screenEvent.context).addDrawableChildTo(InGuiChatBox.INSTANCE.createDefaultInputWidget());
        }
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle(
                XaeroHooks.getInstance().isXaeroWorldMapEnable()
                        ? "widget.xaero-helper.xaero-worldmap-enable"
                        : "widget.xaero-helper.xaero-worldmap-not-support",
                0,
                dblank,
                dx,
                dy));
        acceptor.accept(factory.createTitle(
                XaeroHooks.getInstance().isXaeroMiniMapEnable()
                        ? "widget.xaero-helper.xaero-minimap-enable"
                        : "widget.xaero-helper.xaero-minimap-not-support",
                0,
                dblank,
                dx,
                dy));
        acceptor.accept(factory.createTitle(
                XaeroHooks.getInstance().isXaeroPlusEnable()
                        ? "widget.xaero-helper.xaero-plus-enable"
                        : "widget.xaero-helper.xaero-plus-not-support",
                0,
                dblank,
                dx,
                dy));
    }
}
