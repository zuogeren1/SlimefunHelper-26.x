package me.matl114.hacks.modules.extra;

import com.mojang.serialization.JavaOps;
import java.util.*;
import java.util.stream.Stream;
import javax.annotation.Nonnull;
import me.matl114.managers.command.MainCommand;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.EventContainer;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.survival.XaeroHelper;
import me.matl114.managers.FileManager;
import me.matl114.managers.file.FileStorage;
import me.matl114.utils.ChatUtils;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.ArgumentType;
import me.matl114.utils.commands.params.api.CommandExecution;
import me.matl114.utils.commands.params.api.TabResult;
import me.matl114.utils.commands.params.types.ExecutePos;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableObject;
import org.joml.Vector3d;

public class Warps extends BaseModule {
    private static final String SPLITTER = "|";
    private static final String SPLITTER_REGEX = "\\|";
    private static final String SAVE_KEY = "warp-entries";
    private final FileStorage saveMap = FileManager.getInstance().getInternalStorage("warp-saves.nbt");
    private ResourceKey<Level> loadedWaypointWorld;

    // todo: add render settings, add auto create settings
    public final List<String> cachedString = new ArrayList<>();
    public final Map<String, Map<String, Map<String, Vec3>>> parseVec3ds = new LinkedHashMap<>();

    {
        cachedString.clear();
        parseVec3ds.clear();
        Map<String, List<String>> mp = saveMap.asReadOnly(JavaOps.INSTANCE);
        // copy to avoid cmd
        for (String path : List.copyOf(mp.getOrDefault(SAVE_KEY, List.of()))) {
            String[] splits = path.split(SPLITTER_REGEX);
            Vec3 pos;
            String serverName;
            String worldName;
            String warpName;
            try {
                String posStr = splits[splits.length - 1];
                long longValue = Long.parseLong(posStr);
                BlockPos blockPos = BlockPos.of(longValue);
                pos = new Vec3(blockPos.getX(), blockPos.getY(), blockPos.getZ());
                serverName = splits[0];
                worldName = splits[1];
                String[] remainName = new String[splits.length - 3];
                System.arraycopy(splits, 2, remainName, 0, remainName.length);
                warpName = String.join("|", remainName);
            } catch (Throwable e) {
                continue;
            }
            // build index
            putInternal(serverName, worldName, warpName, pos);
        }
    }

    private void onCacheUpdate() {
        Map<String, List<String>> map = Map.of(SAVE_KEY, cachedString);
        this.saveMap.write(map, JavaOps.INSTANCE);
    }

    private boolean putInternal(String serverName, String worldName, String warpName, Vec3 pos) {
        if (isInRange(pos)) {
            removeInternal(serverName, worldName, warpName);
            parseVec3ds
                    .computeIfAbsent(serverName, k -> new LinkedHashMap<>())
                    .computeIfAbsent(worldName, k -> new LinkedHashMap<>())
                    .put(warpName, pos);
            cachedString.add(String.join(SPLITTER, serverName, worldName, warpName, Long.toString(toRangedVec(pos))));
            onCacheUpdate();
            return true;
        }
        return false;
    }

    private boolean removeInternal(String serverName, String worldName, String warpName) {
        Object val = computeEmpty(parseVec3ds, new String[] {serverName, worldName, warpName}, 0);
        if (val != null) {
            String name = String.join(SPLITTER, serverName, worldName, warpName) + SPLITTER;
            if (val instanceof Vec3 vc3d) {
                name += Long.toString(toRangedVec(vc3d));
            }
            boolean var = cachedString.remove(name);
            onCacheUpdate();
            return var;
        }
        return false;
    }

    private Object computeEmpty(Map map, String[] k, int idx) {
        if (idx == k.length - 1) {
            return map.remove(k[idx]);
        } else {
            MutableObject ref = new MutableObject();
            map.compute(k[idx], (ks, v) -> {
                if (v instanceof Map mp && !mp.isEmpty()) {
                    ref.setValue(computeEmpty(mp, k, idx + 1));
                    if (!mp.isEmpty()) {
                        return mp;
                    }
                }
                return null;
            });
            return ref.get();
        }
    }

    public Warps() {
        super("Warps");
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(XaeroHelper.getWorldSwitchPoint(), this::onGameJoin);
        registerListener(Listener.getGameJoinPoint(), this::onGameJoin);
        registerListener(Listener.getPostTick(), this::onPostGameTick);
        registerListener(Listener.getCustomListener().getChannel(MovTasks.TpaCommandEvent.class), this::onTpaToWarp);
        registerCommandBootstrap(this::warpCommandBootStrap);
        if (!checkNull()) {
            loadCurrentWaypoints();
        }
    }

    @Override
    public <W> void unregisterAll() {
        unloadCurrentWaypoints();
        super.unregisterAll();
    }

    public boolean isValidWarpName(String name) {
        return !name.contains(" ") && !name.contains(SPLITTER);
    }

    public static Optional<String> getCurrentWorldName() {
        if (mc.level != null) {
            return Optional.of(mc.level.dimension().identifier().toString());
        }
        return Optional.empty();
    }

    public boolean registerWarp(String world, String name, Vec3 pos) {
        if (isValidWarpName(name)) {
            String serverName = CommonUtils.getServerName();
            Vec3 oldPos = getWorldWarps(world).get(name);
            if (putInternal(serverName, world, name, pos)) {
                updateCurrentWaypoint(serverName, world, name, oldPos, pos);
                return true;
            }
        }
        return false;
    }

    public boolean unregisterWarp(String world, String name) {
        String serverName = CommonUtils.getServerName();
        Vec3 oldPos = getWorldWarps(world).get(name);
        if (removeInternal(serverName, world, name)) {
            removeCurrentWaypoint(serverName, world, oldPos);
            return true;
        }
        return false;
    }

    @Nonnull
    public Map<String, Vec3> getWorldWarps(String world) {
        String serverName = CommonUtils.getServerName();
        return parseVec3ds.getOrDefault(serverName, Map.of()).getOrDefault(world, Map.of());
    }

    @Nonnull
    public Map<String, Map<String, Vec3>> getServerWarps(String serverName) {
        return parseVec3ds.getOrDefault(serverName, Map.of());
    }

    public Optional<Map<String, Vec3>> getCurrentWorldWarps() {
        return getCurrentWorldName().map(this::getWorldWarps);
    }

    public Stream<String> getCurrentWorldWarpName() {
        return getCurrentWorldWarps().map(Map::keySet).stream().flatMap(Collection::stream);
    }

    public boolean isInRange(Vec3 pos) {
        BlockPos blockpos = BlockPos.containing(pos);
        return Math.abs(blockpos.getX()) < (1 << 25)
                && Math.abs(blockpos.getY()) < (1 << 11)
                && Math.abs(blockpos.getZ()) < (1 << 25);
    }

    public long toRangedVec(Vec3 vec3d) {
        BlockPos pos = BlockPos.containing(vec3d);
        return BlockPos.asLong(pos.getX(), pos.getY(), pos.getZ());
    }

    private void loadCurrentWaypoints() {
        unloadCurrentWaypoints();
        if (checkNull() || XaeroHelper.INSTANCE == null) {
            loadedWaypointWorld = null;
            return;
        }
        var warps = getCurrentWorldWarps().orElse(Map.of());
        boolean loaded = true;
        for (var entry : warps.entrySet()) {
            loaded &= addCurrentWaypoint(entry.getKey(), entry.getValue());
        }
        loadedWaypointWorld = loaded ? mc.level.dimension() : null;
    }

    private void unloadCurrentWaypoints() {
        if (XaeroHelper.INSTANCE != null) {
            XaeroHelper.INSTANCE.removeSub(this);
        }
    }

    private boolean addCurrentWaypoint(String name, Vec3 pos) {
        if (XaeroHelper.INSTANCE == null || mc.level == null) {
            return false;
        }
        BlockPos blockPos = BlockPos.containing(pos);
        double scale = mc.level.dimensionType().coordinateScale();
        return XaeroHelper.INSTANCE.submitWaypoint(
                        this,
                        (int) (blockPos.getX() * scale),
                        blockPos.getY(),
                        (int) (blockPos.getZ() * scale),
                        PREFIX_WARP + name,
                        "W",
                        ChatFormatting.YELLOW.ordinal(),
                        0,
                        true,
                        true)
                != null;
    }

    private void removeCurrentWaypoint(String serverName, String worldName, Vec3 pos) {
        if (!isCurrentWorld(serverName, worldName)) {
            return;
        }
        if (pos != null && XaeroHelper.INSTANCE != null) {
            XaeroHelper.INSTANCE.removeWaypoint(this, BlockPos.containing(pos));
        }
        loadedWaypointWorld = null;
    }

    private void updateCurrentWaypoint(String serverName, String worldName, String name, Vec3 oldPos, Vec3 pos) {
        if (!isCurrentWorld(serverName, worldName)) {
            return;
        }
        if (oldPos != null && XaeroHelper.INSTANCE != null) {
            XaeroHelper.INSTANCE.removeWaypoint(this, BlockPos.containing(oldPos));
        }
        if (addCurrentWaypoint(name, pos)) {
            loadedWaypointWorld = mc.level.dimension();
        } else {
            loadedWaypointWorld = null;
        }
    }

    private boolean isCurrentWorld(String serverName, String worldName) {
        return !checkNull()
                && Objects.equals(serverName, CommonUtils.getServerName())
                && Objects.equals(
                        worldName, mc.level.dimension().identifier().toString());
    }

    private void onGameJoin() {
        loadedWaypointWorld = null;
        loadCurrentWaypoints();
    }

    private void onPostGameTick() {
        if (checkNull()) return;
        if (!Objects.equals(loadedWaypointWorld, mc.level.dimension())) {
            loadCurrentWaypoints();
        }
    }

    // all display and used name should be append a $
    public static final String PREFIX_WARP = "$";

    private final ArgumentType<String> warpArgumentType = SimpleCommandArgs.argumentBuilder()
            .name("warp_name")
            .tabSupplier(() -> getCurrentWorldWarps().map(Map::keySet).stream()
                    .flatMap(Collection::stream)
                    .map(s -> PREFIX_WARP + s))
            .build();

    public void onTpaToWarp(Event<EventContainer<MovTasks.TpaCommandEvent>> tpaRequest) {
        MovTasks.TpaCommandEvent event = tpaRequest.context.getValue();
        switch (event.mode) {
            case TAB -> {
                var tabResult = warpArgumentType.getTab(event.player, event.inputs);
                if (tabResult != null) {
                    tabResult.forEach(((MovTasks.TpaTabCompletor) event).tab::add);
                }
            }
            case RESOLVE -> {
                MovTasks.TpaPositionResolver resolver = (MovTasks.TpaPositionResolver) event;
                if (resolver.hasResolved()) return;
                ArgumentReader reader = resolver.arguments;
                if (reader.hasNext()) {
                    String type = reader.peek();
                    if (type.startsWith(PREFIX_WARP)) {
                        // consume this argument
                        reader.step();
                        String val = type.substring(1);
                        Vec3 lookup = getCurrentWorldWarps().get().get(val);
                        if (lookup != null) {
                            resolver.errMsg.accept(Component.translatable(
                                    "message.module.warps.use-warp", type, ChatUtils.getDisplayedLocation(lookup)));
                            resolver.resolve = Optional.of(lookup);
                        } else {
                            resolver.errMsg.accept(Component.translatable("message.module.warps.not-found", type)
                                    .withStyle(ChatFormatting.RED));
                            resolver.resolve = Optional.empty();
                        }
                    }
                }
            }
        }
    }

    public void warpCommandBootStrap(MainCommand mainCommand) {
        TreeSubCommand main = mainCommand.mainBuilder().name("warp_command").build();
        {
            main.subBuilder(SubCommand.treeBuilder())
                    .name("warp")
                    .post(m -> m.subBuilder(SubCommand.taskBuilder())
                            .name("list")
                            .helper("message.command.warp_command.warp.list.help")
                            .arg(me.matl114.utils.commands.params.SimpleCommandArgs.argumentBuilder()
                                    .name("world")
                                    // 26.2: getWorldKeys() -> levels()（返回 Set<ResourceKey<Level>>）
                                    .tabSupplier(() -> mc.getConnection().levels().stream()
                                            .map(net.minecraft.resources.ResourceKey::identifier)
                                            .map(Identifier::toString))
                                    .build())
                            .post(e -> e.executor(CommandContext.run(this::onList)))
                            .complete()
                            .subBuilder(SubCommand.taskBuilder())
                            .name("listall")
                            .helper("message.command.warp_command.warp.listall.help")
                            .arg(me.matl114.utils.commands.params.SimpleCommandArgs.argumentBuilder()
                                    .name("server")
                                    .tabSupplier(() -> parseVec3ds.keySet().stream())
                                    .build())
                            .post(e -> e.executor(CommandContext.run(this::onListAll)))
                            .complete())
                    .complete();
        }
        {
            main.subBuilder(SubCommand.taskBuilder())
                    .name("setwarp")
                    .helper("message.command.warp_command.setwarp.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("warpname")
                            .select("<输入自定义名称>")
                            .build())
                    .arg(SimpleCommandArgs.argumentBuilder(MovTasks.TpaAndPosArgumentType::new)
                            .name("warppos")
                            .build())
                    .post(e -> e.executor(this::onSet))
                    .complete();
        }
        {
            main.subBuilder(SubCommand.taskBuilder())
                    .name("delwarp")
                    .helper("message.command.warp_command.delwarp.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("warpname")
                            .tabCompletor(TabResult.ofStreamSupplier(this::getCurrentWorldWarpName))
                            .build())
                    .post(e -> e.executor(this::onRemove))
                    .complete();
        }
    }

    private boolean onSet(CommandExecution context, ArgumentInputStream re, ArgumentReader rest) {
        String warpName = re.nextNonnull();
        ExecutePos warpPos = re.nextArg();
        Vector3d vector3d;
        if (warpPos == null) {
            vector3d = context.getExecutePos();
        } else {
            vector3d = warpPos.getPosition(context);
        }
        Vec3 vec3d = new Vec3(vector3d.x, vector3d.y, vector3d.z);

        if (mc.level != null && registerWarp(getCurrentWorldName().get(), warpName, vec3d)) {
            context.sendMessage(Component.translatable("message.module.warps.register.success", warpName)
                    .withStyle(ChatFormatting.GREEN));
            context.sendMessage(
                    Component.translatable("message.module.warps.position", ChatUtils.getDisplayedLocation(vec3d))
                            .withStyle(ChatFormatting.GREEN));
        } else {
            context.sendMessage(
                    Component.translatable("message.module.warps.register.failure").withStyle(ChatFormatting.RED));
        }

        return true;
    }

    private boolean onRemove(CommandExecution context, ArgumentInputStream re, ArgumentReader rest) {
        String warpName = re.nextNonnull();
        if (mc.level != null && unregisterWarp(getCurrentWorldName().get(), warpName)) {
            context.sendMessage(Component.translatable("message.module.warps.remove.success", warpName)
                    .withStyle(ChatFormatting.GREEN));
        } else {
            context.sendMessage(
                    Component.translatable("message.module.warps.remove.failure").withStyle(ChatFormatting.RED));
        }
        return true;
    }

    private void onList(ArgumentInputStream re) {
        String worldName = re.nextArgOrDefault(getCurrentWorldName()::get);
        Debug.chat(Component.translatable("message.module.warps.list.separator").withStyle(ChatFormatting.GREEN));
        Debug.chat(Component.translatable("message.module.warps.list.world-title", worldName)
                .withStyle(ChatFormatting.GREEN));
        var s = getWorldWarps(worldName);
        int i = 0;
        for (var entry : s.entrySet()) {
            ++i;
            Debug.chat(Component.translatable(
                    "message.module.warps.list.entry",
                    Component.translatable("message.module.warps.list.index", i).withStyle(ChatFormatting.YELLOW),
                    ChatUtils.stringToText(PREFIX_WARP + entry.getKey()),
                    ChatUtils.getDisplayedLocation(entry.getValue())));
        }
        Debug.chat();
        Debug.chat(Component.translatable("message.module.warps.list.separator").withStyle(ChatFormatting.GREEN));
    }

    private void onListAll(ArgumentInputStream re) {
        String serverName = re.nextArgOrDefault(CommonUtils::getServerName);
        Debug.chat(Component.translatable("message.module.warps.list.separator").withStyle(ChatFormatting.GREEN));
        Debug.chat(Component.translatable("message.module.warps.list.server-title", serverName)
                .withStyle(ChatFormatting.GREEN));
        var s = getServerWarps(serverName);
        int i = 0;
        for (var entry : s.entrySet()) {
            for (var entry2 : entry.getValue().entrySet()) {
                ++i;
                Debug.chat(Component.translatable(
                        "message.module.warps.list.server-entry",
                        Component.translatable("message.module.warps.list.index", i).withStyle(ChatFormatting.YELLOW),
                        entry.getKey(),
                        ChatUtils.stringToText(PREFIX_WARP + entry2.getKey()),
                        ChatUtils.getDisplayedLocation(entry2.getValue())));
            }
        }
        Debug.chat();
        Debug.chat(Component.translatable("message.module.warps.list.separator").withStyle(ChatFormatting.GREEN));
    }
}
