package me.matl114.hacks.modules.task;

import com.google.common.base.Predicates;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.datafixers.util.Pair;
import java.security.SecureRandom;
import java.util.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.EventContainer;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.ChatTasks;
import me.matl114.hacks.ExtraTasks;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.MainTasks;
import me.matl114.hacks.SlimefunTasks;
import me.matl114.hacks.WorldTasks;
import me.matl114.hacks.api.*;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.chat.*;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.modules.move.PlayerStateManager;
import me.matl114.hacks.modules.survival.SeedOre;
import me.matl114.hacks.utils.*;
import me.matl114.hacks.utils.gui.InventoryViewScreen;
import me.matl114.managers.Tasks;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.*;
import me.matl114.utils.*;
import me.matl114.utils.commands.commandGroup.*;
import me.matl114.utils.commands.commandGroup.BridgeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.CommandExecution;
import me.matl114.utils.inventory.ItemStackSample;
import me.matl114.versioned.api.VEntity;
import me.matl114.versioned.api.VRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.nbt.TextComponentTagVisitor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import org.apache.commons.lang3.mutable.MutableInt;

public class BuiltInCommand extends BaseModule {
    private static final int CALLBACK_SESSION_TTL_TICKS = 1200;
    private static final SecureRandom CALLBACK_SESSION_RANDOM = new SecureRandom();
    private static final Map<Integer, Pair<Integer, Runnable>> callbackSessions = new HashMap<>();
    private static final Set<Integer> issuedCallbackSessionIds = new HashSet<>();

    public BuiltInCommand() {
        super("Commands");
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPostTick(), BuiltInCommand::onCallbackPostTick);
        registerCommandBootstrap(this::registerBuiltInCommand);
    }

    public static int createCallbackSession(Runnable callback) {
        Objects.requireNonNull(callback);
        expireCallbackSessions();
        synchronized (callbackSessions) {
            int sessionId;
            do {
                sessionId = -1 - CALLBACK_SESSION_RANDOM.nextInt(Integer.MAX_VALUE);
            } while (!issuedCallbackSessionIds.add(sessionId));
            callbackSessions.put(sessionId, Pair.of(Tasks.getTick(), callback));
            return sessionId;
        }
    }

    private static Runnable consumeCallbackSession(int sessionId) {
        synchronized (callbackSessions) {
            Pair<Integer, Runnable> session = callbackSessions.remove(sessionId);
            if (session == null || Tasks.getTick() - session.getFirst() >= CALLBACK_SESSION_TTL_TICKS) {
                return null;
            }
            return session.getSecond();
        }
    }

    private static void expireCallbackSessions() {
        int currentTick = Tasks.getTick();
        synchronized (callbackSessions) {
            callbackSessions
                    .entrySet()
                    .removeIf(entry -> currentTick - entry.getValue().getFirst() >= CALLBACK_SESSION_TTL_TICKS);
        }
    }

    private static void onCallbackPostTick(Event<Void> event) {
        expireCallbackSessions();
    }

    private static void onSeedSet(ArgumentInputStream args) {
        String value = args.nextNonnull();
        long seed = WorldTasks.seedMap.containsKey(value) ? WorldTasks.seedMap.getLong(value) : Long.parseLong(value);
        WorldTasks.setSeed(seed);
        Debug.chat(Component.translatable("message.command.seed.set.success", CommonUtils.getWorldName(), seed));
    }

    private static void onSeedRemove(ArgumentInputStream args) {
        WorldTasks.removeSeed(args.nextNonnull());
    }

    private static void onSeedList() {
        Debug.chat(Component.translatable("message.command.seed.list.title"));
        for (var entry : WorldTasks.seedMap.object2LongEntrySet()) {
            Debug.chat(Component.translatable(
                    "message.command.seed.list.entry",
                    entry.getKey(),
                    ChatUtils.getDisplayedLong(entry.getLongValue())));
        }
    }

    private static void validateCurrentSeed() {
        SeedOre seedOre = SeedOre.INSTANCE;
        if (!seedOre.checkCurrentSeedExistence()) return;
        long seed = WorldTasks.getSeed();
        Debug.chat(
                Component.translatable("message.command.seed.validate.current-world").withStyle(ChatFormatting.GREEN));
        Debug.chat(Component.translatable("message.command.seed.validate.input-seed", ChatUtils.getDisplayedLong(seed))
                .withStyle(ChatFormatting.GREEN));
        long hashed = mc.level.getBiomeManager().biomeZoomSeed;
        Debug.chat(Component.translatable(
                "message.command.seed.validate.server-hashed-seed", ChatUtils.getDisplayedLong(hashed)));
        if (SeedOre.isSeedValid(seed)) {
            Debug.chat(
                    Component.translatable("message.command.seed.validate.success").withStyle(ChatFormatting.GREEN));
        } else {
            Debug.chat(
                    Component.translatable("message.command.seed.validate.failure").withStyle(ChatFormatting.RED));
        }
    }

    private void registerBuiltInCommand(MainCommand command) {
        TreeSubCommand sfh = command.mainBuilder().name("").build();
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("reload")
                    .helper("message.command.sfh.reload.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("what")
                            .select(List.of("command", "module", "all"), "command")
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onReload)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("reset")
                    .helper("message.command.sfh.reset.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("what")
                            .select(List.of("clickgui", "config"))
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onReset)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("openmenu")
                    .helper("message.command.sfh.openmenu.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("page")
                            .select(pageType, "guide")
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onOpenMenu)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("specialtask")
                    .helper("message.command.sfh.task.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("taskid")
                            .tabSupplier(() -> MainTasks.getSpecialTaskName().stream())
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onTask)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("asyncspecialtask")
                    .helper("message.command.sfh.asynctask.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("taskid")
                            .tabSupplier(() -> MainTasks.getSpecialTaskName().stream())
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onAsyncTask)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("registry")
                    .helper("message.command.sfh.registry.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("id")
                            .tabSupplier(() -> ItemStackUtils.registry()
                                    .registries()
                                    .map(entry -> entry.key().identifier())
                                    .map(i -> "minecraft".equals(i.getNamespace()) ? i.getPath() : i.toString()))
                            .build())
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("filter")
                            .select("<namespace_filter>:<path_filter>")
                            .defaultValue("")
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onListRegistry)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("resource")
                    .helper("message.command.sfh.resource.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("id")
                            .select(resourceTypes)
                            .build())
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("filter")
                            .select("<namespace_filter>:<path_filter>")
                            .defaultValue("")
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onResource)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("info")
                    .helper("message.command.sfh.info.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("information")
                            .select(infoTypes)
                            .build())
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("user")
                            .dispatchLast(this::onInfoTab)
                            .select("#me")
                            .defaultValue("#me")
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onInfo)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("preset")
                    .helper("message.command.sfh.preset.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("preset")
                            .enumValue(ModulePreset.class)
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onPreset)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("runtask")
                    .helper("message.command.sfh.runtask.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("delay")
                            .intValue()
                            .build())
                    .post(e -> e.executor(new CommandContext() {
                        @Override
                        public boolean execute(
                                CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
                            int delay = streamArgs.nextInt();
                            String[] args = argsReader.getRemainingArgs();
                            Tasks.scheduleDelayed(
                                    () -> {
                                        MainCommand.dispatchCommand(args);
                                    },
                                    delay);
                            return true;
                        }

                        @Override
                        public List<String> supplyTab(
                                CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
                            ArgumentReader reader = new ArgumentReader(argsReader.getRemainingArgs());
                            reader.stepAll();
                            return command.onCustomTabComplete(var1, argsReader);
                        }
                    }))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("runrepeat")
                    .helper("message.command.sfh.runrepeat.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("period")
                            .intValue()
                            .build())
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("time")
                            .intValue()
                            .build())
                    .post(e -> e.executor(new CommandContext() {
                        @Override
                        public boolean execute(
                                CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
                            int delay = streamArgs.nextInt();
                            int time = streamArgs.nextInt();
                            String[] args = argsReader.getRemainingArgs();
                            MutableInt counter = new MutableInt(0);
                            Tasks.scheduleRepeatedPre(
                                    () -> {
                                        if (mc.level == null || mc.player == null) return true;
                                        MainCommand.dispatchCommand(args);
                                        if (counter.incrementAndGet() >= time) {
                                            return true;
                                        }
                                        return false;
                                    },
                                    0,
                                    delay);
                            return true;
                        }

                        @Override
                        public List<String> supplyTab(
                                CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
                            ArgumentReader reader = new ArgumentReader(argsReader.getRemainingArgs());
                            reader.stepAll();
                            return command.onCustomTabComplete(var1, argsReader);
                        }
                    }))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("say")
                    .helper("message.command.sfh.say.help")
                    .post(e -> e.executor((a, b, c) -> {
                        ChatTasks.sayMessage(c.getRemainingArgStr(), false);
                        return true;
                    }))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("show")
                    .helper("message.command.sfh.show.help")
                    .post(e -> e.executor((a, b, c) -> {
                        Debug.chat(ChatUtils.stringToText(c.getRemainingArgStr()));
                        return true;
                    }))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("logout")
                    .helper("message.command.sfh.exit.help")
                    .post(e -> e.executor(CommandContext.run(MainTasks::scheduleDisconnect)))
                    .complete();
        }
        {
            sfh.subBuilder(SubCommand.taskBuilder())
                    .name("toggle")
                    .helper("message.command.sfh.toggle.help")
                    .arg(SimpleCommandArgs.argumentBuilder()
                            .name("module")
                            .tabSupplier(this::supplyModule)
                            .build())
                    .post(e -> e.executor(CommandContext.run(this::onToggle)))
                    .complete();
        }
        TreeSubCommand seed = command.subMainBuilder().name("seed").build();
        seed.subBuilder(SubCommand.taskBuilder())
                .name("set")
                .helper("message.command.seed.set.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("seed")
                        .intValue()
                        .tabSupplier(() -> WorldTasks.seedMap.keySet().stream())
                        .build())
                .post(e -> e.executor(CommandContext.run(BuiltInCommand::onSeedSet)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("remove")
                .helper("message.command.seed.remove.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("world")
                        .tabSupplier(() -> WorldTasks.seedMap.keySet().stream())
                        .build())
                .post(e -> e.executor(CommandContext.run(BuiltInCommand::onSeedRemove)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("list")
                .helper("message.command.seed.list.help")
                .post(e -> e.executor(CommandContext.run(BuiltInCommand::onSeedList)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("validate")
                .helper("message.command.seed.validate.help")
                .post(e -> e.executor(CommandContext.run(BuiltInCommand::validateCurrentSeed)))
                .complete();

        command.registerSub(new BridgeSubCommand(
                "callback",
                SubCommand.taskBuilder()
                        .name("callback")
                        .arg(SimpleCommandArgs.argumentBuilder()
                                .name("sessionid")
                                .build())
                        .post(builder -> builder.executor((sender, streamArgs, argsReader) -> {
                            String rawSessionId = streamArgs.nextArgOrDefault(() -> null);
                            if (rawSessionId == null || argsReader.hasNext()) {
                                return true;
                            }
                            try {
                                Runnable callback = consumeCallbackSession(Integer.parseInt(rawSessionId));
                                if (callback != null) {
                                    callback.run();
                                }
                            } catch (NumberFormatException ignored) {
                                // Invalid or expired local callback IDs are ignored.
                            }
                            return true;
                        }))
                        .build()));
    }

    public void onReload(ArgumentInputStream args) {
        var re = args.nextNonnullString();
        switch (re) {
            case "command" -> Tasks.scheduleDelayed(MainCommand::reloadCommand, 1);
                // case "vanilla" -> Tasks.scheduleDelayed(ChatTasks::reloadVanillaClientCommand, 1);
            case "module" -> {
                mc.execute(HackModules::reloadModuleGroups);
            }
            case "all" -> {
                mc.execute(() -> {
                    HackModules.reloadModuleGroups();
                    MainCommand.reloadCommand();
                });
            }
            default -> Debug.chat(Component.translatable("message.command.sfh.reload.unsupported-parameter", re));
        }
    }

    public void onReset(ArgumentInputStream args) {
        var re = args.nextNonnullString();
        switch (re) {
            case "clickgui" -> Tasks.scheduleDelayed(MainTasks.getClickGui()::resetGui, 1);
            case "config" -> Tasks.scheduleDelayed(MainTasks.getConfigManager()::resetAll, 1);
        }
    }

    List<String> pageType =
            List.of("guide", "rtype", "vanilla", "saved", "itemedit", "invcache", "config", "scanner", "clickgui");

    public void onOpenMenu(ArgumentInputStream s) {
        switch (s.nextSelect(pageType)) {
            case "rtype" -> Tasks.scheduleDelayed(SlimefunTasks.getSlimefunGuide()::openCraftTypeMenu, 1);
            case "vanilla" -> Tasks.scheduleDelayed(SlimefunTasks.getSlimefunGuide()::openVanillaRecipesMenu, 1);
            case "saved" -> Tasks.scheduleDelayed(SlimefunTasks.getSlimefunGuide()::openSaveItemMenu, 1);
            case "itemedit" -> Tasks.scheduleDelayed(InvTasks::openEditorForPlayer, 1);
            case "invcache" -> Tasks.scheduleDelayed(InvTasks::openInventoryCacheScreen, 1);
            case "config" -> Tasks.scheduleDelayed(ClickGui.INSTANCE::openConfigScreen, 1);
            case "scanner" -> Tasks.scheduleDelayed(ExtraTasks.getServerScanner()::openScannerScreen, 1);
            case "clickgui" -> Tasks.scheduleDelayed(MainTasks.getClickGui()::openClickGui, 1);
            default -> Tasks.scheduleDelayed(SlimefunTasks.getSlimefunGuide()::openMainGuideMenu, 1);
        }
        Debug.chat(Component.translatable("message.command.sfh.openmenu.success").withStyle(ChatFormatting.GREEN));
    }

    public boolean onTask(Player player, ArgumentInputStream s, ArgumentReader reader) {

        String val = s.nextNonnull();
        String[] extraArg = reader.getRemainingArgs();

        try {
            MainTasks.runSpecialTask(val, extraArg);
        } catch (Throwable e) {
            Debug.chat(Component.translatable("message.command.sfh.task.error", e.getMessage()));
            Debug.info(e);
        }
        return true;
    }

    public boolean onAsyncTask(Player player, ArgumentInputStream s, ArgumentReader reader) {
        String val = s.nextNonnull();
        String[] extraArg = reader.getRemainingArgs();
        CompletableFuture.runAsync(() -> {
            try {
                MainTasks.runSpecialTask(val, extraArg);
            } catch (Throwable e) {
                Debug.chat(Component.translatable("message.command.sfh.task.error", e.getMessage()));
                Debug.info(e);
            }
        });
        return true;
    }

    public void onListRegistry(ArgumentInputStream re) {
        Identifier identifier = Identifier.tryParse(re.nextNonnull());
        ResourceKey registryKey = ResourceKey.createRegistryKey(identifier);
        Registry result =
                (Registry) ItemStackUtils.registry().lookup(registryKey).orElse(null);
        if (result != null) {
            String filter = re.nextNonnull();
            Debug.chat(Component.translatable("message.command.sfh.registry.entries", identifier)
                    .withStyle(ChatFormatting.GREEN));
            Identifier filterId = Identifier.tryParse(filter);
            boolean namespace = filter.contains(":");
            for (var id : result.registryKeySet()) {
                Identifier identifier1 = ((ResourceKey) id).identifier();
                String val = identifier1.getPath();
                if (filterId == null
                        || (val.contains(filterId.getPath())
                                && (!namespace || identifier1.getNamespace().contains(filterId.getNamespace())))) {
                    Debug.chat(identifier1);
                }
            }
        } else {
            Debug.chat(Component.translatable("message.command.sfh.registry.not-found", identifier)
                    .withStyle(ChatFormatting.RED));
        }
    }

    List<String> resourceTypes = List.of("world", "command", "seed", "plugins", "version");

    public void onResource(ArgumentInputStream re) {
        String val = re.nextSelect(resourceTypes);
        String filter = re.nextNonnull();
        Identifier filterId = Identifier.tryParse(filter);
        boolean namespace = filter.contains(":");
        List datas = new ArrayList<>();
        switch (val) {
            case "world" -> {
                datas = mc.getConnection().levels().stream()
                        .map(ResourceKey::identifier)
                        .filter(u -> filterId == null
                                || (u.getPath().contains(filterId.getPath())
                                        && (!namespace || u.getNamespace().contains(filterId.getNamespace()))))
                        .toList();
                onResource0(val, datas);
            }
            case "command" -> {
                datas = mc.getConnection().getCommands().getRoot().getChildren().stream()
                        .map(CommandNode::getName)
                        .filter(u -> u.contains(filter))
                        .sorted(String::compareTo)
                        .toList();
                onResource0(val, datas);
            }
            case "seed" -> {
                datas = List.of(
                        Component.translatable(
                                "message.command.sfh.resource.seed.server-hash",
                                ChatUtils.getDisplayedLong(mc.level.getBiomeManager().biomeZoomSeed)),
                        Component.translatable(
                                "message.command.sfh.resource.seed.bound",
                                WorldTasks.hasSeed()
                                        ? ChatUtils.getDisplayedLong(WorldTasks.getSeed())
                                        : Component.translatable("message.command.sfh.resource.seed.not-set")));
                onResource0(val, datas);
            }
            case "plugins" -> {
                Debug.chat(Component.translatable("message.command.sfh.resource.plugins.command-namespaces")
                        .withStyle(ChatFormatting.GREEN));
                datas = ClientUtils.getServerCommands().stream()
                        .map(n -> {
                            var sp = n.split(":");
                            return sp.length >= 2 ? sp[0] : null;
                        })
                        .filter(Objects::<String>nonNull)
                        .filter(u -> ((String) u).contains(filter))
                        .distinct()
                        .sorted(String::compareTo)
                        .toList();
                onResource0(val, datas);
                Debug.chat(Component.translatable("message.command.sfh.resource.plugins.version-tab")
                        .withStyle(ChatFormatting.GREEN));
                ClientUtils.getServerPluginResources().thenAccept((list) -> {
                    onResource0(
                            val,
                            list.stream()
                                    .map(str -> str.toLowerCase(Locale.ROOT))
                                    .filter(u -> u.contains(filter))
                                    .distinct()
                                    .sorted(String::compareTo)
                                    .toList());
                });
            }
                //                    case "gamerule"->{
                //                        datas = mc.level.getGameRules().toNbt().entries.entrySet().stream()
                //                            .map(entry-> entry.getKey()+ ":" + entry.getValue().asString())
                //                            .filter(u-> u.contains(filter))
                //                            .toList();
                //                    }
            default -> {
                Debug.chat(Component.translatable("message.command.sfh.resource.unsupported", val)
                        .withStyle(ChatFormatting.RED));
            }
        }
    }

    private void onResource0(String name, List datas) {
        Debug.chat(
                Component.translatable("message.command.sfh.resource.entries", name).withStyle(ChatFormatting.GREEN));
        for (var identifier1 : datas) {
            Debug.chat(identifier1);
        }
    }

    List<String> infoTypes = List.of(
            "death",
            "spawn",
            "nbt",
            "inventory",
            "ender",
            "trackinventory",
            "plist",
            "team",
            "pentry",
            "waypoint",
            "server");

    public Stream<String> onInfoTab(String string) {
        return switch (string) {
            case "nbt", "inventory", "trackinventory", "ender" -> EntityUtils.getWorldPlayerNames(true);
            case "pentry", "team" -> WorldUtils.getPlayerListNames();
            case "waypoint" -> WorldUtils.getWaypointNames();
            default -> Stream.empty();
        };
    }

    private Component createInfoDetailsHover(List<Component> details) {
        return Component.translatable("message.command.sfh.info.details-hover")
                .withStyle(style -> style.withHoverEvent(ChatUtils.getHoverShowText(details)));
    }

    public void onInfo(ArgumentInputStream re) {
        String info = re.nextSelect(infoTypes);
        Player entity;
        String user = re.nextNonnull();
        entity = Objects.equals("#me", user) ? mc.player : EntityUtils.getPlayerByName(user);
        if (entity != null) {
            Debug.chat("Information about player : ", entity.getScoreboardName());
        }
        switch (info) {
            case "death" -> {
                if (entity != null) {
                    var death = entity.getLastDeathLocation();
                    if (death.isPresent()) {
                        var deathpoint = death.get();
                        var world = deathpoint.dimension();
                        Debug.chat(
                                "Last Death Point [World:",
                                world.identifier(),
                                ",Pos:",
                                ChatUtils.getDisplayedLocationDouble(Vec3.atLowerCornerOf(deathpoint.pos())),
                                "]");
                    } else {
                        Debug.chat("Last Death Point Not Present");
                    }
                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "spawn" -> {
                Debug.chat("当前世界的出生点:");
                BlockPos pos = mc.level.getRespawnData().globalPos().pos();
                ResourceKey<Level> key = mc.level.getRespawnData().globalPos().dimension();
                Debug.chat(
                        "World Spawn Point [World:",
                        key.identifier(),
                        ",Pos:",
                        ChatUtils.getDisplayedLocationDouble(Vec3.atLowerCornerOf(pos)),
                        "]");
                //                        if(entity != null){
                //                           // mc.player.spawn
                //                        }else{
                //                            Debug.chat("找不到玩家", user);
                //                        }
            }
            case "nbt" -> {
                if (entity != null) {
                    var comp = VEntity.saveEntityNbt(entity);
                    comp.remove("Inventory");
                    comp.remove("EnderItems");
                    Debug.chat(new TextComponentTagVisitor("").visit(comp));
                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "inventory" -> {
                if (entity != null) {
                    Inventory enderInventory = entity.getInventory();
                    Tasks.scheduleDelayed(
                            () -> {
                                ScreenAccess.of(new InventoryViewScreen(
                                                enderInventory,
                                                Component.translatable(
                                                        "message.command.sfh.info.inventory.title",
                                                        entity.getScoreboardName()),
                                                new ItemStack(Items.CHEST)))
                                        .openFromCurrent();
                            },
                            2);

                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "trackinventory" -> {
                if (entity != null) {
                    PlayerStateManager.PlayerStatus status = PlayerStateManager.INSTANCE.getPlayerStatus(entity);
                    List<ItemStack> stacks;
                    if (status != null) {
                        stacks = status.trackedInventoryItems.stream()
                                .map(ItemStackSample::sample)
                                .toList();
                    } else {
                        stacks = List.of();
                    }
                    Tasks.scheduleDelayed(
                            () -> {
                                ScreenAccess.of(new InventoryViewScreen(
                                                InventoryUtils.createInventory(stacks),
                                                Component.translatable(
                                                        "message.command.sfh.info.track-inventory.title",
                                                        entity.getScoreboardName()),
                                                new ItemStack(Items.BARRIER)))
                                        .openFromCurrent();
                            },
                            2);
                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "ender" -> {
                if (entity != null) {
                    Container enderInventory = entity == mc.player
                            ? ChestHistory.INSTANCE.getTrackedEnderChestInventory()
                            : entity.getEnderChestInventory();
                    Tasks.scheduleDelayed(
                            () -> {
                                ScreenAccess.of(new InventoryViewScreen(
                                                enderInventory,
                                                Component.translatable(
                                                        "message.command.sfh.info.ender-chest.title",
                                                        entity.getScoreboardName()),
                                                new ItemStack(Items.ENDER_CHEST)))
                                        .openFromCurrent();
                            },
                            2);

                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "plist" -> {
                Debug.chat(Component.translatable("message.command.sfh.info.player-list.title")
                        .withStyle(ChatFormatting.GREEN));
                mc.getConnection().getOnlinePlayers().stream()
                        .sorted(Comparator.comparing(e -> VRecord.getName(e.getProfile())))
                        .map(entry -> {
                            var val = Component.translatable(
                                    "message.command.sfh.info.player-list.entry",
                                    VRecord.getName(entry.getProfile()),
                                    entry.getTabListDisplayName() == null
                                            ? Component.translatable("message.command.sfh.info.null")
                                            : entry.getTabListDisplayName(),
                                    entry.getGameMode().name());
                            Debug.info(val);
                            return val;
                        })
                        .forEach(Debug::chat);
            }
            case "team" -> {
                String user0 = Objects.equals(user, "#me") ? mc.player.getScoreboardName() : user;
                PlayerInfo entry =
                        Minecraft.getInstance().getConnection().getPlayerInfo(user0);
                if (entry != null) {
                    PlayerTeam team = entry.getTeam();
                    if (team != null) {
                        Debug.chat("该玩家所在Team: ", team.getName());
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.display-name",
                                        team.getDisplayName() == null ? "" : team.getDisplayName())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.prefix",
                                        team.getPlayerPrefix() == null ? "" : team.getPlayerPrefix())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.suffix",
                                        team.getPlayerSuffix() == null ? "" : team.getPlayerSuffix())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.color",
                                        team.getColor() == null ? "" : team.getColor())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.friendly-fire", team.isAllowFriendlyFire())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable(
                                        "message.command.sfh.info.team.show-invisible",
                                        team.canSeeFriendlyInvisibles())
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable("message.command.sfh.info.team.members")
                                .withStyle(ChatFormatting.GRAY));
                        Debug.chat(Component.translatable("message.command.sfh.info.separator")
                                .withStyle(ChatFormatting.GREEN));
                        for (var str : team.getPlayers()) {
                            Debug.chat(str);
                        }
                    } else {
                        Debug.chat("该玩家没有Team");
                    }
                } else {
                    Debug.chat("找不到玩家", user);
                }
            }
            case "pentry" -> {
                String user0 = Objects.equals(user, "#me") ? mc.player.getScoreboardName() : user;
                PlayerInfo entry =
                        Minecraft.getInstance().getConnection().getPlayerInfo(user0);
                if (entry != null) {
                    Debug.chat("查询到PlayerEntry");
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.name", VRecord.getName(entry.getProfile()))
                            .withStyle(ChatFormatting.GRAY));
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.uuid",
                                    ChatUtils.getClickCopyTargetText(VRecord.getId(entry.getProfile())
                                                    .toString())
                                            .withStyle(ChatFormatting.GREEN))
                            .withStyle(ChatFormatting.GRAY));
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.property",
                                    createInfoDetailsHover(List.of(Component.translatable(
                                            "message.command.sfh.info.player-entry.property.value",
                                            VRecord.getProperties(entry.getProfile())
                                                    .toString()))))
                            .withStyle(ChatFormatting.GRAY));
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.game-mode",
                                    entry.getGameMode().name())
                            .withStyle(ChatFormatting.GRAY));
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.display-name",
                                    entry.getTabListDisplayName() == null
                                            ? Component.translatable("message.command.sfh.info.null")
                                            : entry.getTabListDisplayName())
                            .withStyle(ChatFormatting.GRAY));
                    List<Component> texts = new ArrayList<>();
                    texts.add(Component.translatable("message.command.sfh.info.player-entry.latency", entry.getLatency()));
                    texts.add(Component.translatable(
                            "message.command.sfh.info.player-entry.message-verifier", entry.getMessageValidator()));
                    texts.add(Component.translatable(
                            "message.command.sfh.info.player-entry.skin-textures", entry.getSkin()));
                    texts.add(Component.translatable("message.command.sfh.info.player-entry.session", entry.getChatSession()));
                    Debug.chat(Component.translatable(
                                    "message.command.sfh.info.player-entry.more", createInfoDetailsHover(texts))
                            .withStyle(ChatFormatting.GRAY));
                } else {
                    Debug.chat("该玩家没有PlayerEntry");
                }
            }
            case "server" -> {
                Debug.chat("当前服务器:");
                String ip = CommonUtils.getServerName();
                Debug.chat(
                        ChatUtils.getClickCopyTargetText(ip).withStyle(ChatFormatting.GREEN),
                        "|",
                        mc.level.dimension().identifier());
            }
            case "waypoint" -> {
                Debug.chat("查询中");
                PlayerInfo entry;
                Predicate<WorldUtils.Waypoint> filter;
                if ((entry = mc.getConnection().getPlayerInfo(user)) != null) {
                    final String lookup;
                    lookup = VRecord.getId(entry.getProfile()).toString();
                    filter = s -> lookup.equalsIgnoreCase(s.getSource().map(UUID::toString, Function.identity()));
                } else {
                    filter = Predicates.alwaysTrue();
                }
                WorldUtils.getWaypoints().filter(filter).forEach(s -> {
                    Debug.chat("Information about waypoint:", s.getSource().map(UUID::toString, Function.identity()));
                    Optional<PlayerInfo> optionalEntry = s.getSource()
                            .map(
                                    t -> Optional.ofNullable(
                                            mc.getConnection().getPlayerInfo(t)),
                                    t -> Optional.ofNullable(
                                            mc.getConnection().getPlayerInfo(t)));
                    optionalEntry.ifPresent(playerListEntry -> Debug.chat(Component.translatable(
                            "message.command.sfh.info.waypoint.owner", VRecord.getName(playerListEntry.getProfile()))));

                    Debug.chat("config: ");

                    Debug.chat(new TextComponentTagVisitor("").visit(s.getConfig()));

                    Debug.chat(Component.translatable(
                            "message.command.sfh.info.waypoint.type",
                            s.getData().getTypeName()));
                    switch (s.getData().getTypeName()) {
                        case "Pos" -> {
                            Vec3 vec3d = ((WorldUtils.WaypointData.Pos) s.getData()).pos();
                            Debug.chat("Pos :", vec3d.x, vec3d.y, vec3d.z);
                        }
                        case "Chunk" -> {
                            ChunkPos vec3d = ((WorldUtils.WaypointData.Chunk) s.getData()).pos();
                            Debug.chat("Chunk :", vec3d.x, vec3d.z);
                        }
                        case "Direction" -> {
                            float dr = ((WorldUtils.WaypointData.Direction) s.getData()).azimuth();
                            Debug.chat("Azimuth :", dr);
                        }
                    }
                });
            }
        }
    }

    public void onPreset(ArgumentInputStream re) {
        ModulePreset preset1 = re.nextEnum(ModulePreset.class);
        Listener.getCustomListener()
                .handleValue(new Event<>(new EventContainer<>(ModulePreset.class, preset1), false, false));
        //
        Debug.info("已经加载", preset1.name(), "配置预设");
        Config.launchSaveTasks();
    }

    public Stream<String> supplyModule() {
        return HackModules.getModuleGroups().stream()
                .flatMap(s -> s.getModules().stream())
                .flatMap(b -> {
                    return b.getModuleEntries()
                            .map(ModuleEntry::getTranslationKey)
                            .map((ChatUtils::parseTranslation));
                });
    }

    public void onToggle(ArgumentInputStream re) {
        String moduleName = re.nextNonnullString();
        for (var moduleGroup : HackModules.getModuleGroups()) {
            for (var module : moduleGroup.getModules()) {
                for (var moduleEntry : module.getModuleEntries().toList()) {
                    String translation = ChatUtils.parseTranslation(moduleEntry.getTranslationKey());
                    if (Objects.equals(moduleName, translation)) {
                        HotKeyUtils.wrapFlagAsToggle(moduleEntry.getPath(), moduleEntry.getFlagRef())
                                .run();
                        return;
                    }
                }
            }
        }
        Debug.chat(Component.translatable("message.command.sfh.toggle.module-not-found", moduleName)
                .withStyle(ChatFormatting.YELLOW));
    }

    // todo not complete

    // todo more command
    // todo add facing/ targeting command
    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.reload", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.reset", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.openmenu", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.specialtask", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.asyncspecialtask", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.registry", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.resource", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.info", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.preset", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.runtask", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.runrepeat", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.say", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.show", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.logout", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.sfh.toggle", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.seed", 0, dblank, dx, dy));
        acceptor.accept(factory.createTitle("widget.built-in-command.callback", 0, dblank, dx, dy));
    }
}
