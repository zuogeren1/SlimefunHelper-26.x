package me.matl114.hacks.modules.render;

import java.util.*;
import lombok.AllArgsConstructor;
import me.matl114.hacks.modules.survival.XaeroHelper;
import me.matl114.hooks.interfaces.xaerowaypoints.IXWaypoint;
import me.matl114.managers.command.MainCommand;
import me.matl114.events.Event;
import me.matl114.events.impl.Render2D;
import me.matl114.events.impl.Render3D;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.hacks.ChatTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.config.*;
import me.matl114.hacks.utils.render.RenderCollectors;
import me.matl114.hacks.utils.render.RenderElements;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.*;
import me.matl114.utils.render.RenderCollector;
import me.matl114.versioned.api.VRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import me.matl114.hacks.utils.RenderUtils;

public class EntityLog extends BaseModule {
    public final ModulePath entityLog = makePath(Configs.RENDER_CONFIG, "detect-entity.entity-log");
    public Map<UUID, Entry> offLinePos = new LinkedHashMap<>();
    private final Map<UUID, Entry> logSpotEntries = new LinkedHashMap<>();
    private final Map<UUID, List<IXWaypoint>> xaeroLogPoints = new HashMap<>();
    private final Map<UUID, List<TemporaryXaeroWaypoint>> xaeroFarawayPoints = new HashMap<>();
    private final Object xaeroFarawayWaypointOwner = new Object();
    private boolean worldDirty;

    public EntityLog() {
        super("EntityLog");
        bindFlag(enable);
    }

    public final FlagRef enable = flagBuilder(entityLog.add("enable")).build();
    public final KeyBindRef hotkeyToggle = toggleHotkey(
                    entityLog.add("hotkey"), new MultiKeyBind(), entityLog.add("enable"))
            .build();

    public final NBTRef<EntrySet<EntityType<?>>> whiteList = builder(
                    entityLog.add("whitelist"), EntrySet.<EntityType<?>>parameter())
            .defaultValue(new EntrySet<>(new Regex("player"), BuiltInRegistries.ENTITY_TYPE))
            .build();

    public final FlagRef chatLog = builder(entityLog.add("log-entity-to-chat"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef logLog =
            flagBuilder(entityLog.add("log-log-player-to-chat")).build();

    public final FlagRef renderLogPosition =
            flagBuilder(entityLog.add("render-log-players")).build();

    public final FlagRef addLogPointToXaero = flagBuilder(entityLog.add("add-log-point-to-xaero-map"))
            .updateListener(this::onXaeroLogPointSettingChanged)
            .build();

    public final NBTRef<OptionalPrimitive<Integer>> farawayPointToXaero = builder(
                    entityLog.add("add-faraway-point-to-xaero-map"), OptionalPrimitive.INT_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.INT_TYPE, 100))
            .validator(ticks -> ticks.getValue() > 0)
            .build();

    public final NBTRef<TracingOption> option = builder(entityLog.add("render-options"), TracingOption.class)
            .defaultValue(new TracingOption(true, false))
            .build();

    public final NBTRef<WrapColor> color = builder(entityLog.add("render-color"), WrapColor.class)
            .defaultValue(new WrapColor(ChatFormatting.LIGHT_PURPLE))
            .build();

    public final FlagRef renderLog = builder(entityLog.add("render-reason-log"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef renderTp = builder(entityLog.add("render-reason-teleport"), Boolean.class)
            .defaultValue(true)
            .build();

    public final FlagRef renderFaraway =
            flagBuilder(entityLog.add("render-reason-faraway")).build();

    public final NBTRef<StringFormat> renderTextFormat = builder(
                    entityLog.add("render-text-format"), StringFormat.class)
            .defaultValue(
                    new StringFormat(List.of("name", "reason", "position"), "{name}&l {reason} at {position}", true))
            .build();

    public final FlagRef logLogReconnect =
            flagBuilder(entityLog.add("log-log-reconnect")).build();

    public final NBTRef<StringFormat> logSpawnFormat = builder(entityLog.add("log-spawn-format"), StringFormat.class)
            .defaultValue(new StringFormat(
                    List.of("type", "name", "position", "distance"),
                    "{type} {name} spawn at position {position}, distance: {distance}",
                    true))
            .build();

    public final NBTRef<StringFormat> logDisappearFormat = builder(
                    entityLog.add("log-disappear-format"), StringFormat.class)
            .defaultValue(new StringFormat(
                    List.of("type", "name", "position", "distance"),
                    "{type} {name} disappear at position {position}, distance: {distance}",
                    true))
            .build();

    public final NBTRef<StringFormat> logPlayerLogoutFormat = builder(
                    entityLog.add("log-player-logout-format"), StringFormat.class)
            .defaultValue(new StringFormat(
                    List.of("name", "action", "position"), "Player {name} {action} at {position}", true))
            .build();

    public final NBTRef<StringFormat> logPlayerJoinQueueFormat = builder(
                    entityLog.add("log-player-join-queue-format"), StringFormat.class)
            .defaultValue(new StringFormat(
                    List.of("name", "position", "queue_count"),
                    "Player {name} join queue, last position: {position}, current queue: {queue_count}",
                    true))
            .build();

    public final NBTRef<StringFormat> logPlayerReloginFormat = builder(
                    entityLog.add("log-player-relogin-format"), StringFormat.class)
            .defaultValue(new StringFormat(
                    List.of("name", "position", "track_button"),
                    "Player {name} reLogin, last position: {position} {track_button}",
                    true))
            .build();

    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundAddEntityPacket.class), this::onEntitySpawn);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundRemoveEntitiesPacket.class),
                this::onEntityRemove);
        registerListener(Listener.getServerDisconnectPoint(), this::onServerExit);
        registerListener(Listener.getPostTick(), this::onUpdate);
        registerListener(Listener.getPostTick(), this::onPostGameTick);
        registerListener(XaeroHelper.getWorldSwitchPoint(), this::onXaeroWorldSwitch);
        registerListener(RenderListener.getRender3DEvent(), this::onRender);
        registerListener(Listener.getOtherPlayerJoinPoint(), this::onPlayerListEntryAdd);
        registerListener(Listener.getOtherPlayerEntryUpdate(), this::onPlayerListEntryModify);
        registerListener(Listener.getOtherPlayerExitPoint(), this::onPlayerListEntryRemove);
        registerListener(RenderListener.getRender2DEvent(), this::onRender2D);
    }

    public void onEntitySpawn(Event<ClientboundAddEntityPacket> packetEvent) {
        // Debug.info("check entity", packet.getType());
        if (checkNull()) return;
        var packet = packetEvent.context();
        if (packet.getType() == EntityTypes.PLAYER) onPlayerAppear(packet.getUUID());
        if (loginServerCheck()) return;
        if (enable.get()) {
            if (whiteList.get().test(packet.getType())) {
                EntityType<?> type = packet.getType();
                if (type == EntityTypes.PLAYER) {
                    if (chatLog.get()) {
                        String name = null;
                        if (Minecraft.getInstance().level != null) {
                            PlayerInfo entry =
                                    Minecraft.getInstance().getConnection().getPlayerInfo(packet.getUUID());
                            if (entry != null) {
                                name = VRecord.getName(entry.getProfile());
                            }
                        }
                        logSub(
                                "Entity",
                                logSpawnFormat
                                        .get()
                                        .formatText(
                                                "Player",
                                                name == null ? "" : name,
                                                ChatUtils.getDisplayedLocation(
                                                        packet.getX(), packet.getY(), packet.getZ()),
                                                formatDistance(packet.getX(), packet.getY(), packet.getZ())));
                    }
                } else {
                    // if(LivingEntity.class.isAssignableFrom( packet.getType().getBaseClass())){
                    // only log the living Entity; the common Entities are mostly functional and are noisy
                    if (chatLog.get()) {
                        logSub(
                                "Entity",
                                logSpawnFormat
                                        .get()
                                        .formatText(
                                                "Entity",
                                                packet.getType().getDescriptionId(),
                                                ChatUtils.getDisplayedLocation(
                                                        packet.getX(), packet.getY(), packet.getZ()),
                                                formatDistance(packet.getX(), packet.getY(), packet.getZ())));
                    }
                }
            }
        }
    }

    private static double calculateDistance(double x1, double y1, double z1) {
        if (Minecraft.getInstance().player != null) {
            LocalPlayer player = Minecraft.getInstance().player;
            return Math.sqrt(player.position().distanceToSqr(x1, y1, z1));
        }
        return -1.0f;
    }

    private static String formatDistance(double x1, double y1, double z1) {
        return "%.2f".formatted(calculateDistance(x1, y1, z1));
    }

    public void onEntityRemove(Event<ClientboundRemoveEntitiesPacket> packetEvent) {
        if (checkNull()) return;
        if (loginServerCheck()) return;
        if (enable.get()) {
            var packet = packetEvent.context();
            if (mc.level != null) {
                Set<Entity> removing = new LinkedHashSet<>();
                //#if MC >= 260300
                //$$ for (int i : packet.entityIds()) {
                //#else
                for (int i : packet.getEntityIds()) {
                //#endif
                    Entity entity = mc.level.getEntity(i);
                    if (entity == null) continue;
                    if (whiteList.get().test(entity.getType())) {
                        removing.add(entity);
                    }
                }

                for (var entity : removing) {
                    if (entity instanceof Player pl) {
                        if (chatLog.get()) {
                            logSub(
                                    "Entity",
                                    logDisappearFormat
                                            .get()
                                            .formatText(
                                                    "Player",
                                                    pl.getDisplayName(),
                                                    ChatUtils.getDisplayedLocation(
                                                            entity.getX(), entity.getY(), entity.getZ()),
                                                    formatDistance(entity.getX(), entity.getY(), entity.getZ())));
                        }
                        onPlayerDisappear(pl);
                    } else {
                        if (chatLog.get()) {
                            logSub(
                                    "Entity",
                                    logDisappearFormat
                                            .get()
                                            .formatText(
                                                    "Entity",
                                                    createEntityDisplayName(entity),
                                                    ChatUtils.getDisplayedLocation(
                                                            entity.getX(), entity.getY(), entity.getZ()),
                                                    formatDistance(entity.getX(), entity.getY(), entity.getZ())));
                        }
                    }
                }
            }
        }
    }

    public void onPlayerAppear(UUID playerUUID) {
        Entry entry = offLinePos.remove(playerUUID);
        if (entry != null) entry.logoutCheckActive = false;
        clearXaeroPointsFromXaero(playerUUID);
    }

    public void onPlayerDisappear(Player player) {
        UUID playerUUID = player.getUUID();
        if (player.isDeadOrDying() || player.getHealth() <= 1E-6) {
            offLinePos.remove(playerUUID);
            return;
        }
        ChunkPos playerLeaveChunk = player.chunkPosition();
        Entry entry = new Entry(
                playerUUID,
                player.getBoundingBox(),
                player.position(),
                playerLeaveChunk,
                player.getPose(),
                player.getDisplayName(),
                player.getScoreboardName(),
                mc.level.dimension(),
                0,
                false,
                player);
        if (mc.player.position().subtract(player.position()).horizontalDistanceSqr() > MathUtils.s2(48)) {
            entry.exitCode = 1;
        } else {
            entry.exitCode = 2;
        }
        // both faraway and teleport turn into log if the tab entry is removed within 1 second
        entry.logoutCheckActive = true;
        Tasks.scheduleRepeated(
                () -> {
                    if (checkNull()) return true;
                    if (offLinePos.get(playerUUID) != entry || !entry.logoutCheckActive) return true;
                    var pe = mc.getConnection().getPlayerInfo(playerUUID);
                    if (pe == null) {
                        entry.logoutCheckActive = false;
                        entry.exitCode = 0;
                        // the temporary faraway point is replaced by the log point
                        clearXaeroPointsFromXaero(playerUUID);
                        markAsLogPoint(entry);
                        if (logLog.get()) {
                            logSub(
                                    "Entity",
                                    logPlayerLogoutFormat
                                            .get()
                                            .formatText(
                                                    entry.displayName,
                                                    "logout",
                                                    ChatUtils.getDisplayedLocation(
                                                            entry.leavePos.x, entry.leavePos.y, entry.leavePos.z),
                                                    createTracking(entry.scoreboardName)));
                        }
                        return true;
                    } else if (pe.getGameMode() == GameType.SPECTATOR) {
                        entry.logoutCheckActive = false;
                        entry.exitCode = 0;
                        if (logLog.get()) {
                            logSub(
                                    "Entity",
                                    logPlayerLogoutFormat
                                            .get()
                                            .formatText(
                                                    entry.displayName,
                                                    "got kicked",
                                                    ChatUtils.getDisplayedLocation(
                                                            entry.leavePos.x, entry.leavePos.y, entry.leavePos.z),
                                                    createTracking(entry.scoreboardName)));
                        }
                        handleJoinServer(VRecord.getId(pe.getProfile()));
                        return true;
                    } else {
                        return false;
                    }
                },
                1,
                1,
                20);
        clearXaeroPointsFromXaero(playerUUID);
        offLinePos.put(playerUUID, entry);
        if (entry.exitCode == 1) {
            OptionalPrimitive<Integer> farawayTicks = farawayPointToXaero.get();
            if (farawayTicks.isPresent()) addFarawayPointToXaero(entry, farawayTicks.getValue());
        }
    }

    private void onXaeroLogPointSettingChanged(boolean enabled) {
        XaeroHelper xaeroHelper = XaeroHelper.INSTANCE;
        if (xaeroHelper == null) return;
        if (enabled) {
            xaeroHelper.removeSub(this);
            xaeroLogPoints.clear();
            for (Entry entry : logSpotEntries.values()) addLogPointToXaero(entry);
        } else {
            xaeroHelper.removeSub(this);
            xaeroLogPoints.clear();
        }
    }

    private void addLogPointToXaero(Entry entry) {
        XaeroHelper xaeroHelper = XaeroHelper.INSTANCE;
        if (xaeroHelper == null || mc.level == null || !Objects.equals(entry.leaveWorld, mc.level.dimension()))
            return;
        boolean relogin = entry.exitCode == 4;
        IXWaypoint waypoint = xaeroHelper.submitWaypoint(
                this,
                (int) Math.floor(entry.leavePos.x),
                (int) Math.floor(entry.leavePos.y),
                (int) Math.floor(entry.leavePos.z),
                "[SFH] " + (relogin ? "ReLogin: " : "Log: ") + ChatUtils.textToPlainString(entry.displayName),
                relogin ? "R" : "L",
                (relogin ? ChatFormatting.GREEN : ChatFormatting.LIGHT_PURPLE).ordinal(),
                0,
                true,
                true);
        if (waypoint != null) {
            xaeroLogPoints
                    .computeIfAbsent(entry.uuid, uuid -> new ArrayList<>())
                    .add(waypoint);
        }
    }

    private void clearXaeroPointsFromXaero(UUID uuid) {
        logSpotEntries.remove(uuid);
        removeXaeroLogPoint(uuid);
        List<TemporaryXaeroWaypoint> farawayPoints = xaeroFarawayPoints.remove(uuid);
        if (farawayPoints != null) {
            for (TemporaryXaeroWaypoint point : farawayPoints) {
                point.xaeroHelper.removeWaypoint(point.waypoint);
            }
        }
    }

    private void removeXaeroLogPoint(UUID uuid) {
        List<IXWaypoint> waypoints = xaeroLogPoints.remove(uuid);
        if (waypoints != null && XaeroHelper.INSTANCE != null) {
            for (IXWaypoint waypoint : waypoints) {
                XaeroHelper.INSTANCE.removeWaypoint(waypoint);
            }
        }
    }

    private void markAsLogPoint(Entry entry) {
        if (logSpotEntries.get(entry.uuid) == entry) return;
        logSpotEntries.put(entry.uuid, entry);
        if (addLogPointToXaero.get()) addLogPointToXaero(entry);
    }

    private void addFarawayPointToXaero(Entry entry, int ticks) {
        XaeroHelper xaeroHelper = XaeroHelper.INSTANCE;
        if (xaeroHelper == null) return;
        IXWaypoint waypoint = xaeroHelper.submitWaypoint(
                xaeroFarawayWaypointOwner,
                (int) Math.floor(entry.leavePos.x),
                (int) Math.floor(entry.leavePos.y),
                (int) Math.floor(entry.leavePos.z),
                "[SFH] Faraway: " + ChatUtils.textToPlainString(entry.displayName),
                "F",
                ChatFormatting.GRAY.ordinal(),
                0,
                true,
                true);
        if (waypoint != null) {
            xaeroFarawayPoints
                    .computeIfAbsent(entry.uuid, uuid -> new ArrayList<>())
                    .add(new TemporaryXaeroWaypoint(xaeroHelper, waypoint, ticks));
        }
    }

    public void onPostGameTick() {
        if (checkNull()) return;
        if (worldDirty) {
            XaeroHelper xaeroHelper = XaeroHelper.INSTANCE;
            if (xaeroHelper != null) {
                xaeroHelper.removeSub(this);
                xaeroLogPoints.clear();
                if (addLogPointToXaero.get()) {
                    ResourceKey<Level> currentWorld = mc.level.dimension();
                    for (Entry entry : logSpotEntries.values()) {
                        if (Objects.equals(entry.leaveWorld, currentWorld)) addLogPointToXaero(entry);
                    }
                }
                worldDirty = false;
            }
        }
        for (Iterator<Map.Entry<UUID, List<TemporaryXaeroWaypoint>>> entries =
                        xaeroFarawayPoints.entrySet().iterator();
                entries.hasNext(); ) {
            List<TemporaryXaeroWaypoint> points = entries.next().getValue();
            for (Iterator<TemporaryXaeroWaypoint> pointIterator = points.iterator(); pointIterator.hasNext(); ) {
                TemporaryXaeroWaypoint point = pointIterator.next();
                if (--point.ticksRemaining <= 0) {
                    point.xaeroHelper.removeWaypoint(point.waypoint);
                    pointIterator.remove();
                }
            }
            if (points.isEmpty()) entries.remove();
        }
    }

    private void onXaeroWorldSwitch() {
        worldDirty = true;
    }

    public void onServerExit() {
        offLinePos.clear();
    }

    static final String[] LEAVE_REASON = {"Log", "Faraway", "Teleport", "Queuing", "ReLogin"};

    RenderCollector<Entity> entityFace = RenderCollectors.createEntityFaceCollector();
    RenderCollector<Vec3> tracing = RenderCollectors.createTracerCollector();
    RenderCollector<RenderElements.Text> texting = RenderCollectors.createTextCollector();

    public void onUpdate() {
        entityFace.clear();
        tracing.clear();
        texting.clear();
        if (checkNull()) return;
        if (enable.get() && renderLogPosition.get()) {
            var worldKey = mc.level.dimension();
            var color = this.color.get();
            for (var re : offLinePos.values()) {
                switch (re.exitCode) {
                    case 0, 3 -> {
                        if (!renderLog.get()) continue;
                    }
                    case 1 -> {
                        if (!renderFaraway.get()) continue;
                    }
                    case 2 -> {
                        if (!renderTp.get()) continue;
                    }
                }
                if (!Objects.equals(re.leaveWorld, worldKey)) {
                    continue;
                }
                ChunkPos leaveChunk = re.leaveChunk;
                if (mc.level.getChunkSource().hasChunk(leaveChunk.x, leaveChunk.z)) {
                    AABB box = re.leaveBox;
                    TracingOption op = option.get();
                    if (op.line()) {
                        tracing.submit(box.getCenter(), color.withAlpha(255));
                    }
                    if (op.box() && re.leaveEntity != null) {
                        entityFace.submit(re.leaveEntity, color.withAlpha(64));
                    }
                    texting.submit(
                            new RenderElements.Text(
                                    renderTextFormat
                                            .get()
                                            .formatText(
                                                    re.displayName.copy().withStyle(style -> style.withBold(true)),
                                                    LEAVE_REASON[re.exitCode],
                                                    ChatUtils.getDisplayedLocation(re.leavePos)
                                                            .copy()
                                                            .withStyle(style -> style.withBold(true))),
                                    re.leavePos.add(0, 2, 0),
                                    0.66F),
                            color.withAlpha(255));
                }
            }
        }
    }

    public void onRender(Event<Render3D> eventMatrixStack) {
        if (enable.get() && renderLogPosition.get()) {
            RenderUtils.startDrawVirtual(eventMatrixStack.context.stack());
            try {
                entityFace.render3D(eventMatrixStack.context.stack(), 0.0F);
                tracing.render3D(eventMatrixStack.context.stack(), eventMatrixStack.context.partialTicks());
            } finally {
                RenderUtils.stopDrawVirtual(eventMatrixStack.context.stack());
            }
        }
    }

    public void onRender2D(Event<Render2D> eventVDraw) {
        if (enable.get() && renderLogPosition.get()) {
            texting.render2D(eventVDraw.context.drawContext(), eventVDraw.context.partialTicks());
        }
    }

    public void onPlayerListEntryAdd(Event<PlayerInfo> event) {
        UUID uid = VRecord.getId(event.context.getProfile());
        GameType gameMode = event.context.getGameMode();
        if (gameMode != GameType.SPECTATOR) {
            Tasks.scheduleDelayed(
                    () -> {
                        if (checkNull()) return;
                        var entry = mc.getConnection().getPlayerInfo(uid);
                        if (entry == null) {
                            return;
                        } else if (entry.getGameMode() == GameType.SPECTATOR) {
                            handleJoinServer(uid);
                        } else {
                            handleReLogin(uid);
                        }
                    },
                    5);
        }
    }

    public void onPlayerListEntryModify(Event<PlayerInfo> event) {
        if (event.getArgs(0) == ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE) {
            UUID uid = VRecord.getId(event.context.getProfile());
            GameType gameMode = event.context.getGameMode();
            if (gameMode != GameType.SPECTATOR) {
                handleReLogin(uid);
            } else {
                handleKickToQueue(uid);
            }
        }
    }

    public void onPlayerListEntryRemove(Event<PlayerInfo> event) {
        UUID uid = VRecord.getId(event.context.getProfile());
        handleExit(uid);
    }

    public void handleKickToQueue(UUID uid) {}

    public void handleJoinServer(UUID uuid) {
        var entry = offLinePos.get(uuid);
        if (entry != null && entry.exitCode == 0) {
            entry.exitCode = 3;
            if (logLogReconnect.get()) {
                int count = (int) mc.getConnection().getOnlinePlayers().stream()
                        .filter(s -> s.getGameMode() == GameType.SPECTATOR)
                        .count();
                logSub(
                        "Entity",
                        logPlayerJoinQueueFormat
                                .get()
                                .formatText(
                                        entry.displayName,
                                        ChatUtils.getDisplayedLocation(
                                                entry.leavePos.x, entry.leavePos.y, entry.leavePos.z),
                                        count,
                                        createTracking(entry.scoreboardName)));
            }
        }
    }

    private Component createTracking(String name) {
        return ChatTasks.createCallbackText(
                        ChatUtils.stringToText("&a&l[&aTrack&a&l]"),
                        () -> MainCommand.dispatchClientCommand("pqueue add " + name))
                .withStyle(s -> s.withHoverEvent(
                        ChatUtils.getHoverShowText(List.of(Component.literal("Click to track player in queue")))));
    }

    public void handleReLogin(UUID uuid) {
        var entry = offLinePos.get(uuid);
        // only players confirmed as logged out (log, or queuing after log) can relogin
        if (entry != null && (entry.exitCode == 0 || entry.exitCode == 3)) {
            boolean hasLogSpot = logSpotEntries.get(uuid) == entry;
            if (hasLogSpot) removeXaeroLogPoint(uuid);
            entry.exitCode = 4;
            entry.logoutCheckActive = false;
            if (hasLogSpot && addLogPointToXaero.get()) addLogPointToXaero(entry);
            if (logLogReconnect.get()) {
                logSub(
                        "Entity",
                        logPlayerReloginFormat
                                .get()
                                .formatText(
                                        entry.displayName,
                                        ChatUtils.getDisplayedLocation(
                                                entry.leavePos.x, entry.leavePos.y, entry.leavePos.z)));
            }
        }
    }

    public void handleExit(UUID uuid) {
        var entry = offLinePos.get(uuid);
        if (entry != null) {
            if (entry.exitCode == 3) {
                entry.exitCode = 0;
                markAsLogPoint(entry);
            }
        }
    }

    public boolean loginServerCheck() {
        return mc.level.getWorldBorder().getSize() < 100;
    }

    private Component createEntityDisplayName(Entity entity) {
        var text = Component.empty().append(entity.getType().getDescription().copy());
        if (entity.hasCustomName() && entity.getCustomName() != null) {
            text.append(Component.literal(" ")).append(entity.getCustomName().copy());
        }
        return text;
    }

    @AllArgsConstructor
    public static class Entry {
        UUID uuid;
        AABB leaveBox;
        Vec3 leavePos;
        ChunkPos leaveChunk;
        Pose leavePose;
        Component displayName;
        String scoreboardName;
        ResourceKey<Level> leaveWorld;
        int exitCode;
        boolean logoutCheckActive;
        Player leaveEntity;
    }

    private static class TemporaryXaeroWaypoint {
        final XaeroHelper xaeroHelper;
        final IXWaypoint waypoint;
        int ticksRemaining;

        TemporaryXaeroWaypoint(XaeroHelper xaeroHelper, IXWaypoint waypoint, int ticksRemaining) {
            this.xaeroHelper = xaeroHelper;
            this.waypoint = waypoint;
            this.ticksRemaining = ticksRemaining;
        }
    }
}
