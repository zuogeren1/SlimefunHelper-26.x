package me.matl114.hacks.modules.task;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
//#if MC >= 260300
//$$ import com.mojang.blaze3d.Blaze3D;
//#endif
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.complex.file.FileSaveWidget;
import me.matl114.gui.complex.file.FileSelectWidget;
import me.matl114.gui.complex.file.FileTreeWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.gui.presets.single.CenterScreen;
import me.matl114.hacks.MainTasks;
import me.matl114.managers.command.MainCommand;
import me.matl114.hacks.ChatTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.HackModules;
import me.matl114.managers.FileManager;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.*;
import me.matl114.managers.file.FileStorage;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.CommandUtils;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.TabResult;
import me.matl114.utils.config.AttrKeyValue;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

public class ConfigManager extends BaseModule {
    public ConfigManager() {
        super("Config");
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createExecuteButton(
                "widget.config-manager.save",
                ButtonAction.run(() -> openSnapshotScreen(factory, true)),
                0,
                dblank,
                dx,
                dy));
        acceptor.accept(factory.createExecuteButton(
                "widget.config-manager.load",
                ButtonAction.run(() -> openSnapshotScreen(factory, false)),
                0,
                dblank,
                dx,
                dy));
    }

    private static boolean isSnapshotFileName(String name) {
        return name.endsWith(".nbt") || name.endsWith(".dat") || name.endsWith(".json");
    }

    /** 打开快照保存/读取的文件选择界面；插件的新界面从这里接同一套入口。 */
    public void openSnapshotScreen(ElementFactory factory, boolean saving) {
        int width = Math.max(120, Math.min(440, mc.getWindow().getGuiScaledWidth() - 20));
        int height = Math.max(150, Math.min(320, mc.getWindow().getGuiScaledHeight() - 30));
        DrawableWidget widget = saving
                ? factory.createFileSaver(
                        FileManager.CONFIG_SAVE_FOLDER,
                        "snapshot.nbt",
                        ConfigManager::isSnapshotFileName,
                        this::saveSelectedSnapshot,
                        0,
                        0,
                        width,
                        height)
                : factory.createFileSelector(
                        FileManager.CONFIG_SAVE_FOLDER,
                        file -> isSnapshotFileName(file.getName()),
                        this::loadSelectedSnapshot,
                        0,
                        0,
                        width,
                        height);
        FileTreeWidget tree;
        if (widget instanceof FileSelectWidget selector) {
            // Use cached entry metadata to reject directories without stat calls during rendering.
            // The confirmation handler additionally rechecks the file on disk.
            selector.setSelectionPredicate(
                    file -> !selector.getTree().isDirectorySelected() && isSnapshotFileName(file.getName()));
            tree = selector.getTree();
        } else {
            tree = ((FileSaveWidget) widget).getTree();
        }
        SubScreenWidget content = new SubScreenWidget(0, 0, width, height);
        content.addDrawableChild(widget);
        content.addDrawableChild(tree.createShortcutWidget());
        new CenterScreen(content).access().openFromCurrent();
    }

    private String snapshotRelativePath(File file) {
        Path root = FileManager.CONFIG_SAVE_FOLDER.toPath().toAbsolutePath().normalize();
        Path path = file.toPath().toAbsolutePath().normalize();
        if (!path.startsWith(root)) throw new IllegalArgumentException("Snapshot is outside the snapshot folder");
        return root.relativize(path).toString();
    }

    private void saveSelectedSnapshot(File file) {
        Map<Identifier, MapRef> snapshotMap = new LinkedHashMap<>();
        for (Config config : Config.REGISTRY) {
            if (config.getRegistryKey() != null) {
                snapshotMap.put(config.getRegistryKey().identifier(), filterSnapshotByPathPrefix(config, ""));
            }
        }
        save(snapshotRelativePath(file), new ConfigSnapshot(snapshotMap));
    }

    private void loadSelectedSnapshot(File file) {
        if (!file.isFile()) return;
        String fileName = snapshotRelativePath(file);
        ConfigSnapshot snapshot = load(fileName);
        if (snapshot == null) return;
        applySnapshot(snapshot, null, "");
        Debug.chat(Component.translatable("message.command.config.snapshot.load-success", fileName)
                .withStyle(ChatFormatting.GREEN));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerCommandBootstrap(this::bootStrapConfigCommand);
    }

    public void bootStrapConfigCommand(MainCommand mainCommand) {
        TreeSubCommand main = mainCommand.subMainBuilder().name("config").build();
        SimpleCommandArgs.Argument configNameArgument = SimpleCommandArgs.argumentBuilder()
                .name("config_name")
                .tabCompletor(TabResult.ofStreamSupplier(() -> Config.REGISTRY.stream()
                        .map(Config::getRegistryKey)
                        .filter(Objects::nonNull)
                        .map(registryKey -> registryKey.identifier().toString())))
                .build();

        SimpleCommandArgs.Argument configOrAllNameArgument = SimpleCommandArgs.argumentBuilder()
                .name("config_name")
                .defaultValue("all")
                .select("all")
                .tabCompletor(TabResult.ofStreamSupplier(() -> Config.REGISTRY.stream()
                        .map(Config::getRegistryKey)
                        .filter(Objects::nonNull)
                        .map(registryKey -> registryKey.identifier().toString())))
                .build();
        SimpleCommandArgs.Argument pathArgument = SimpleCommandArgs.argumentBuilder()
                .name("path")
                .tabCompletor(TabResult.ofDispatcher((sender, configName) -> {
                    Config config = Config.REGISTRY.getValue(Identifier.tryParse(configName));
                    if (config == null) {
                        return Stream.empty();
                    }
                    return config.getVisiblePaths().stream().distinct().sorted();
                }))
                .build();
        SimpleCommandArgs.Argument manualPathArgument = SimpleCommandArgs.argumentBuilder()
                .name("path")
                .tabCompletor(TabResult.ofStreamSupplier(() -> Stream.of("<填写路径>")))
                .build();
        SimpleCommandArgs.Argument pathPrefixArgument = SimpleCommandArgs.argumentBuilder()
                .name("path_prefix")
                .defaultValue("")
                .tabCompletor(TabResult.ofDispatcher((sender, configName) -> getPathPrefixSuggestions(configName)))
                .build();
        SimpleCommandArgs.Argument fileLoadArgument = SimpleCommandArgs.argumentBuilder()
                .name("path")
                .tabCompletor(TabResult.ofStreamSupplier(() -> Stream.of("<填写路径>")))
                .tabCompletor(
                        TabResult.ofStreamSupplier(CommandUtils.fileSupplier(FileManager.CONFIG_SAVE_FOLDER, (sx) -> {
                            return sx.endsWith(".nbt") || sx.endsWith(".dat") || sx.endsWith(".json");
                        })))
                .build();
        SimpleCommandArgs.Argument optionalFileArgument = SimpleCommandArgs.argumentBuilder()
                .name("path")
                .defaultValue("")
                .tabCompletor(TabResult.ofStreamSupplier(
                        () -> Stream.of(Component.translatable("message.command.config.file-name.placeholder")
                                .getString())))
                .tabCompletor(TabResult.ofStreamSupplier(
                        CommandUtils.fileSupplier(FileManager.CONFIG_SAVE_FOLDER, ConfigManager::isSnapshotFileName)))
                .build();
        main.subBuilder(SubCommand.taskBuilder())
                .name("open")
                .helper("message.command.config.open.help")
                .post(e -> e.executor(CommandContext.run(this::onOpen)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("reload")
                .helper("message.command.config.reload.help")
                .post(e -> e.executor(CommandContext.run(this::onReload)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("openfolder")
                .helper("message.command.config.openfolder.help")
                .post(s -> s.executor(CommandContext.run(this::onOpenFolder)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("save")
                .helper("message.command.config.save.help")
                .arg(manualPathArgument)
                .arg(configOrAllNameArgument)
                .arg(pathPrefixArgument)
                .post(e -> e.executor(CommandContext.run(this::onSave)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("savehotkey")
                .helper("message.command.config.savehotkey.help")
                .arg(manualPathArgument)
                .post(e -> e.executor(CommandContext.run(this::onSaveHotkey)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("savemodule")
                .helper("message.command.config.savemodule.help")
                .arg(manualPathArgument)
                .post(e -> e.executor(new CommandContext() {
                    @Override
                    public boolean execute(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        onSaveModule(streamArgs, argsReader);
                        return true;
                    }

                    @Override
                    public List<String> supplyTab(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        String[] remainingArgs = argsReader.getRemainingArgs();
                        ;
                        String lastArg = remainingArgs.length > 0 ? remainingArgs[remainingArgs.length - 1] : "";
                        return getModuleNameSuggestions()
                                .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lastArg.toLowerCase(Locale.ROOT)))
                                .toList();
                    }
                }))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("load")
                .helper("message.command.config.load.help")
                .arg(fileLoadArgument)
                .arg(configOrAllNameArgument)
                .arg(pathPrefixArgument)
                .post(e -> e.executor(CommandContext.run(this::onLoad)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("loadhotkey")
                .helper("message.command.config.loadhotkey.help")
                .arg(fileLoadArgument)
                .post(e -> e.executor(CommandContext.run(this::onLoadHotkey)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("diff")
                .helper("message.command.config.diff.help")
                .arg(fileLoadArgument)
                .arg(fileLoadArgument)
                .arg(optionalFileArgument)
                .post(e -> e.executor(CommandContext.run(this::onDiff)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("loadmodule")
                .helper("message.command.config.loadmodule.help")
                .arg(fileLoadArgument)
                .post(e -> e.executor(new CommandContext() {
                    @Override
                    public boolean execute(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        onLoadModule(streamArgs, argsReader);
                        return true;
                    }

                    @Override
                    public List<String> supplyTab(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        String[] remainingArgs = argsReader.getRemainingArgs();
                        ;
                        String lastArg = remainingArgs.length > 0 ? remainingArgs[remainingArgs.length - 1] : "";
                        return getModuleNameSuggestions()
                                .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lastArg.toLowerCase(Locale.ROOT)))
                                .toList();
                    }
                }))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("set")
                .helper("message.command.config.set.help")
                .arg(configNameArgument)
                .arg(pathArgument)
                .arg(SimpleCommandArgs.argumentBuilder().name("string").build())
                .post(e -> e.executor(CommandContext.run(this::onSet)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("reset")
                .helper("message.command.config.reset.help")
                .arg(configNameArgument)
                .arg(pathArgument)
                .post(e -> e.executor(CommandContext.run(this::onReset)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("resetall")
                .helper("message.command.config.resetall.help")
                .arg(configOrAllNameArgument)
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("confirm")
                        .defaultValue("")
                        .select("--confirm")
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onResetAll)))
                .complete()
                .subBuilder(SubCommand.taskBuilder())
                .name("resetmodule")
                .helper("message.command.config.resetmodule.help")
                .post(e -> e.executor(new CommandContext() {
                    @Override
                    public boolean execute(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        onResetModule(streamArgs, argsReader);
                        return true;
                    }

                    @Override
                    public List<String> supplyTab(
                            me.matl114.utils.commands.params.api.CommandExecution sender,
                            ArgumentInputStream streamArgs,
                            me.matl114.utils.commands.params.ArgumentReader argsReader) {
                        String[] remainingArgs = argsReader.getRemainingArgs();
                        ;
                        String lastArg = remainingArgs.length > 0 ? remainingArgs[remainingArgs.length - 1] : "";
                        return getModuleNameSuggestions()
                                .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lastArg.toLowerCase(Locale.ROOT)))
                                .toList();
                    }
                }))
                .complete();
    }

    public void onOpen() {
        Tasks.scheduleDelayed(ClickGui.INSTANCE::openConfigScreen, 1);
        Debug.chat(Component.literal("成功打开配置文件界面").withStyle(ChatFormatting.GREEN));
    }

    public void onReload() {
        Tasks.scheduleDelayed(Config::reloadAll, 1);
        Debug.chat(Component.literal("成功重载配置文件").withStyle(ChatFormatting.GREEN));
    }

    public void onOpenFolder() {
        //#if MC >= 260300
        //$$ Blaze3D.openPath(FileManager.CONFIG_SAVE_FOLDER.toPath());
        //#else
        Util.getPlatform().openFile(FileManager.CONFIG_SAVE_FOLDER);
        //#endif
        Debug.chat(Component.literal("成功打开配置保存与导入文件夹").withStyle(ChatFormatting.GREEN));
    }

    public void onSet(ArgumentInputStream args) {
        String configName = args.nextNonnullString();
        String rawPath = args.nextNonnullString();
        String value = args.nextNonnullString();

        Config config = Config.REGISTRY.getValue(Identifier.tryParse(configName));
        if (config == null) {
            Debug.chat(Component.literal("未找到配置文件: " + configName).withStyle(ChatFormatting.RED));
            return;
        }

        Ref<?> ref = config.get(rawPath.split("\\."));
        if (ref == null) {
            Debug.chat(
                    Component.literal("未找到配置项: " + configName + "." + rawPath).withStyle(ChatFormatting.RED));
            return;
        }

        AttrKeyValue<?> keyValue = ref.createKeyValue(rawPath);
        keyValue.setInput(value);
        if (!keyValue.isValidate()) {
            Debug.chat(
                    Component.literal("配置项格式不正确: " + configName + "." + rawPath).withStyle(ChatFormatting.RED));
            return;
        }
        Debug.chat(Component.literal("成功设置配置项: " + configName + "." + rawPath).withStyle(ChatFormatting.GREEN));
    }

    public void onReset(ArgumentInputStream args) {
        String configName = args.nextNonnullString();
        String rawPath = args.nextNonnullString();

        Config config = Config.REGISTRY.getValue(Identifier.tryParse(configName));
        if (config == null) {
            Debug.chat(Component.literal("未找到配置文件: " + configName).withStyle(ChatFormatting.RED));
            return;
        }

        Ref<?> ref = config.get(rawPath.split("\\."));
        if (ref == null) {
            Debug.chat(
                    Component.literal("未找到配置项: " + configName + "." + rawPath).withStyle(ChatFormatting.RED));
            return;
        }
        if (!ref.hasDefaultValue()) {
            Debug.chat(
                    Component.literal("配置项没有默认值: " + configName + "." + rawPath).withStyle(ChatFormatting.RED));
            return;
        }

        ref.resetValue();
        Debug.chat(Component.literal("成功重置配置项: " + configName + "." + rawPath).withStyle(ChatFormatting.GREEN));
    }

    public void onResetModule(ArgumentInputStream args, ArgumentReader reader) {
        List<BaseModule> baseModules = readModuleArguments(reader);
        if (baseModules.isEmpty()) {
            return;
        }
        for (var re : baseModules) {
            for (var ref : re.getEditableConfig()) {
                ref.ref().resetValue();
            }
            Debug.chat(Component.literal("成功重置模块配置项: " + re.getName()).withStyle(ChatFormatting.GREEN));
        }
    }

    public void onResetAll(ArgumentInputStream args) {
        String configName = args.nextNonnullString();
        String confirm = args.nextNonnullString();
        if ("--confirm".equals(confirm)) {
            if ("all".equalsIgnoreCase(configName)) {
                resetAll();
            } else {
                var config = Config.REGISTRY.getValue(Identifier.tryParse(configName));
                if (config == null) {
                    Debug.chat(Component.literal("未找到配置文件: " + configName).withStyle(ChatFormatting.RED));
                    return;
                }
                for (var path : config.getVisiblePaths()) {
                    var ref = config.get(Config.cutToPath(path));
                    if (ref != null && ref.hasDefaultValue()) {
                        ref.resetValue();
                    }
                }
            }
        } else {
            Debug.chat(
                    ChatUtils.stringToText("&c该指令将会重置部分配置文件,是否确认? "),
                    Component.literal("[确认]")
                            .withStyle(ChatFormatting.RED)
                            .withStyle(ChatFormatting.BOLD)
                            .withStyle(style -> style.withClickEvent(ChatUtils.getSuggestCommand(
                                    MainCommand.MAIN_PREFIX + "config resetall " + configName + " --confirm"))));
        }
    }

    public void resetAll() {
        for (var config : Config.REGISTRY) {
            for (var path : config.getVisiblePaths()) {
                var ref = config.get(Config.cutToPath(path));
                if (ref != null && ref.hasDefaultValue()) {
                    ref.resetValue();
                }
            }
        }
    }

    public static final Codec<MapRef> CONFIG_CODEC = Codec.PASSTHROUGH.comapFlatMap(
            dynamic -> {
                Object value = dynamic.convert(ConfigOp.INSTANCE).getValue();
                if (value instanceof MapRef mapRef) {
                    return DataResult.success(mapRef);
                }
                return DataResult.error(() -> "Config payload is not a MapRef: " + value);
            },
            mapRef -> new Dynamic<>(ConfigOp.INSTANCE, mapRef));

    public static record ConfigSnapshot(Map<Identifier, MapRef> snapSnot) {
        public static final Codec<ConfigSnapshot> CODEC =
                Codec.unboundedMap(Identifier.CODEC, CONFIG_CODEC).xmap(ConfigSnapshot::new, ConfigSnapshot::snapSnot);
    }

    public void onSave(ArgumentInputStream args) {
        String rawPath = args.nextNonnullString();
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            return;
        }
        String allName = args.nextNonnullString();
        String pathPrefix = args.nextNonnullString().trim();
        ConfigSnapshot snapshot;
        if ("all".equalsIgnoreCase(allName)) {
            Map<Identifier, MapRef> snapshotMap = new LinkedHashMap<>();
            for (Config config : Config.REGISTRY) {
                if (config.getRegistryKey() == null) {
                    continue;
                }
                Identifier identifier = config.getRegistryKey().identifier();
                snapshotMap.put(identifier, filterSnapshotByPathPrefix(config, pathPrefix));
            }

            snapshot = new ConfigSnapshot(snapshotMap);
        } else {
            Config config = Config.REGISTRY.getValue(Identifier.tryParse(allName));
            if (config == null) {
                Debug.chat(Component.literal("未找到配置文件: " + allName).withStyle(ChatFormatting.RED));
                return;
            }
            Map<Identifier, MapRef> snapshotMap = new LinkedHashMap<>();
            Identifier identifier = config.getRegistryKey().identifier();
            snapshotMap.put(identifier, filterSnapshotByPathPrefix(config, pathPrefix));
            snapshot = new ConfigSnapshot(snapshotMap);
        }

        save(fileName, snapshot);
    }

    public void onSaveHotkey(ArgumentInputStream args) {
        String rawPath = args.nextNonnullString();
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            return;
        }
        Map<Identifier, MapRef> snapshotMap = new LinkedHashMap<>();
        for (Config config : Config.REGISTRY) {
            if (config.getRegistryKey() == null) {
                continue;
            }
            Identifier identifier = config.getRegistryKey().identifier();
            MapRef hotkeySnapshot = new MapRef();
            for (LeafEntry leaf : flattenConfig(config)) {
                if (leaf.value() instanceof KeyBindRef) {
                    hotkeySnapshot.setValue(leaf.value(), leaf.path());
                }
            }
            if (!hotkeySnapshot.getValue().isEmpty()) {
                snapshotMap.put(identifier, hotkeySnapshot);
            }
        }
        save(fileName, new ConfigSnapshot(snapshotMap));
    }

    public void onSaveModule(ArgumentInputStream args, me.matl114.utils.commands.params.ArgumentReader argsReader) {
        String rawPath = args.nextNonnullString();
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            return;
        }
        List<BaseModule> baseModules = readModuleArguments(argsReader);
        if (baseModules.isEmpty()) {
            return;
        }
        Map<Identifier, MapRef> snapshotMap = new LinkedHashMap<>();
        for (BaseModule baseModule : baseModules) {
            for (var entry : baseModule.getEditableConfig()) {
                var config = entry.config();
                var path = entry.path();
                var ff = entry.ref();
                snapshotMap
                        .computeIfAbsent(config.getRegistryKey().identifier(), k -> new MapRef())
                        .setValue(ff, path);
            }
        }

        ConfigSnapshot snapshot = new ConfigSnapshot(snapshotMap);
        save(fileName, snapshot);
    }

    public void save(String fileName, ConfigSnapshot snapshot) {
        // Materialize values before confirmation so later config edits do not change this save.
        DataResult<JsonElement> encoded = ConfigSnapshot.CODEC.encodeStart(JsonOps.INSTANCE, snapshot);
        if (encoded.isError()) {
            String message = encoded.error().map(DataResult.Error::message).orElse("未知编码错误");
            Debug.chat(Component.translatable("message.command.config.save.error", message)
                    .withStyle(ChatFormatting.RED));
            return;
        }

        JsonElement data = encoded.getOrThrow();
        if (FileManager.getInstance().hasConfigStorage(fileName)) {
            Debug.chat(Component.translatable("message.command.config.save.replace", fileName)
                    .withStyle(ChatFormatting.YELLOW)
                    .append(ChatTasks.createCallbackText(() -> writeSnapshot(fileName, data))
                            .withStyle(ChatFormatting.BOLD)));
            return;
        }
        writeSnapshot(fileName, data);
    }

    private void writeSnapshot(String fileName, JsonElement data) {
        try (FileStorage storage =
                FileManager.getInstance().getConfigStorage(fileName).asAutoSave()) {
            storage.write(data, JsonOps.INSTANCE);
            Debug.chat(Component.translatable("message.command.config.save.success", fileName)
                    .withStyle(ChatFormatting.GREEN)
                    .withStyle(style -> style.withClickEvent(
                            ChatUtils.getOpenFile(storage.getFile().getParentFile()))));
        }
    }

    public void onLoad(ArgumentInputStream args) {
        String rawPath = args.nextArg();
        if (rawPath == null) {
            promptSnapshotFolderImport();
            return;
        }
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            promptSnapshotFolderImport();
            return;
        }
        String name = args.nextNonnullString();
        String prefix = args.nextNonnullString();
        Config config = null;
        if (!"all".equalsIgnoreCase(name)) {
            config = Config.REGISTRY.getValue(Identifier.tryParse(name));
            if (config == null) {
                Debug.chat(Component.literal("未找到配置文件: " + name).withStyle(ChatFormatting.RED));
                return;
            }
        }
        var snapshot = load(fileName);
        if (snapshot == null) return;
        applySnapshot(snapshot, config, prefix);

        Debug.chat(Component.literal("成功加载配置快照" + fileName).withStyle(ChatFormatting.GREEN));
    }

    private void applySnapshot(ConfigSnapshot snapshot, Config config, String prefix) {
        if (config == null) {
            for (Map.Entry<Identifier, MapRef> entry : snapshot.snapSnot().entrySet()) {
                Config config2 = Config.REGISTRY.getValue(entry.getKey());
                if (config2 == null) {
                    Debug.chat(Component.literal("跳过未注册配置: " + entry.getKey()).withStyle(ChatFormatting.YELLOW));
                    continue;
                }
                for (LeafEntry leaf : flattenMapRef(entry.getValue())) {
                    String pathStr = String.join(".", leaf.path());
                    if (pathStr.startsWith(prefix)) {
                        Ref<?> currentRef = config2.get(leaf.path());
                        if (currentRef == null) {
                            continue;
                        }
                        currentRef.copyValueFrom(leaf.value());
                    }
                }
            }
        } else {
            MapRef mapRef2 = snapshot.snapSnot().get(config.getRegistryKey().identifier());
            if (mapRef2 != null) {
                for (LeafEntry leaf : flattenMapRef(mapRef2)) {
                    String pathStr = String.join(".", leaf.path());
                    if (pathStr.startsWith(prefix)) {
                        Ref<?> currentRef = config.get(leaf.path());
                        if (currentRef == null) {
                            continue;
                        }
                        currentRef.copyValueFrom(leaf.value());
                    }
                }
            }
        }
    }

    public void onLoadHotkey(ArgumentInputStream args) {
        String rawPath = args.nextArg();
        if (rawPath == null) {
            promptSnapshotFolderImport();
            return;
        }
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            promptSnapshotFolderImport();
            return;
        }

        ConfigSnapshot snapshot = load(fileName);
        if (snapshot == null) return;
        for (Map.Entry<Identifier, MapRef> entry : snapshot.snapSnot().entrySet()) {
            Config config = Config.REGISTRY.getValue(entry.getKey());
            if (config == null) {
                continue;
            }
            for (LeafEntry leaf : flattenMapRef(entry.getValue())) {
                if (!(leaf.value() instanceof KeyBindRef)) {
                    continue;
                }
                Ref<?> currentRef = config.get(leaf.path());
                if (currentRef instanceof KeyBindRef) {
                    currentRef.copyValueFrom(leaf.value());
                }
            }
        }
        Debug.chat(Component.translatable("message.command.config.hotkey.load-success", fileName)
                .withStyle(ChatFormatting.GREEN));
    }

    /**
     * {@code diff <relative> <output>}: the current config against the snapshot {@code relative};
     * {@code diff <main> <relative> <output>}: the snapshot {@code main} against the snapshot {@code relative}.
     * Saves to {@code output} the main side's values at every path whose value differs in, or is missing from,
     * {@code relative}.
     */
    public void onDiff(ArgumentInputStream args) {
        String first = args.nextArg();
        String second = args.nextArg();
        String third = args.nextNonnullString().trim();
        if (first == null || second == null) {
            Debug.chat(Component.translatable("message.command.config.diff.help").withStyle(ChatFormatting.RED));
            return;
        }
        boolean fromCurrent = third.isEmpty();
        String mainFile;
        String relativeFile;
        String outputFile;
        try {
            mainFile = fromCurrent ? null : normalizeSnapshotFileName(first);
            relativeFile = normalizeSnapshotFileName(fromCurrent ? first : second);
            outputFile = normalizeSnapshotFileName(fromCurrent ? second : third);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            return;
        }

        Map<Identifier, List<LeafEntry>> mainLeaves = new LinkedHashMap<>();
        if (fromCurrent) {
            for (Config config : Config.REGISTRY) {
                if (config.getRegistryKey() != null) {
                    mainLeaves.put(config.getRegistryKey().identifier(), flattenConfig(config));
                }
            }
        } else {
            ConfigSnapshot mainSnapshot = load(mainFile);
            if (mainSnapshot == null) return;
            for (Map.Entry<Identifier, MapRef> entry : mainSnapshot.snapSnot().entrySet()) {
                mainLeaves.put(entry.getKey(), flattenMapRef(entry.getValue()));
            }
        }
        ConfigSnapshot relative = load(relativeFile);
        if (relative == null) return;

        Map<Identifier, MapRef> diffMap = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<Identifier, List<LeafEntry>> entry : mainLeaves.entrySet()) {
            MapRef relativeMap = relative.snapSnot().get(entry.getKey());
            for (LeafEntry leaf : entry.getValue()) {
                Ref<?> relativeValue = relativeMap == null ? null : relativeMap.get(leaf.path());
                if (!isSameValue(leaf.value(), relativeValue)) {
                    diffMap.computeIfAbsent(entry.getKey(), k -> new MapRef()).setValue(leaf.value(), leaf.path());
                    count++;
                }
            }
        }
        if (count == 0) {
            Debug.chat(Component.translatable("message.command.config.diff.no-difference")
                    .withStyle(ChatFormatting.YELLOW));
            return;
        }
        Debug.chat(
                Component.translatable("message.command.config.diff.result", count).withStyle(ChatFormatting.GREEN));
        save(outputFile, new ConfigSnapshot(diffMap));
    }

    /**
     * Compares two config values by their encoded form; numbers compare by value and a boolean equals 1 / 0, since a
     * snapshot read back from nbt keeps booleans as bytes.
     */
    private static boolean isSameValue(Ref<?> value, Ref<?> other) {
        if (value == null || other == null) return value == other;
        try {
            JsonElement a = new Dynamic<>(ConfigOp.INSTANCE, (Ref<?>) value)
                    .convert(JsonOps.INSTANCE)
                    .getValue();
            JsonElement b = new Dynamic<>(ConfigOp.INSTANCE, (Ref<?>) other)
                    .convert(JsonOps.INSTANCE)
                    .getValue();
            return isSameJson(a, b);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isSameJson(JsonElement a, JsonElement b) {
        if (a == null || b == null) return a == b;
        if (a instanceof JsonPrimitive pa && b instanceof JsonPrimitive pb) {
            if (pa.isString() || pb.isString()) {
                return pa.isString() && pb.isString() && pa.getAsString().equals(pb.getAsString());
            }
            return toDecimal(pa).compareTo(toDecimal(pb)) == 0;
        }
        if (a instanceof JsonArray aa && b instanceof JsonArray ab) {
            if (aa.size() != ab.size()) return false;
            for (int i = 0; i < aa.size(); i++) {
                if (!isSameJson(aa.get(i), ab.get(i))) return false;
            }
            return true;
        }
        if (a instanceof JsonObject oa && b instanceof JsonObject ob) {
            if (!oa.keySet().equals(ob.keySet())) return false;
            for (String key : oa.keySet()) {
                if (!isSameJson(oa.get(key), ob.get(key))) return false;
            }
            return true;
        }
        return a.equals(b);
    }

    private static BigDecimal toDecimal(JsonPrimitive primitive) {
        if (primitive.isBoolean()) return primitive.getAsBoolean() ? BigDecimal.ONE : BigDecimal.ZERO;
        return new BigDecimal(primitive.getAsNumber().toString());
    }

    public ConfigSnapshot load(String fileName) {
        try (FileStorage storage = FileManager.getInstance().getConfigStorage(fileName, true, false)) {
            if (storage == null) {
                Debug.chat(Component.literal("配置快照不存在: " + fileName).withStyle(ChatFormatting.RED));
                promptSnapshotFolderImport();
                return null;
            }
            storage.read();
            Ref<?> rawSnapshot = storage.asReadOnly(ConfigOp.INSTANCE);
            DataResult<ConfigSnapshot> decoded = ConfigSnapshot.CODEC.parse(ConfigOp.INSTANCE, rawSnapshot);
            if (decoded.isError()) {
                String message = decoded.error().map(DataResult.Error::message).orElse("未知解码错误");
                Debug.chat(Component.literal("加载配置快照失败: " + message).withStyle(ChatFormatting.RED));
                return null;
            }

            ConfigSnapshot snapshot = decoded.result().get();
            snapshot = portConfigs(snapshot);
            return snapshot;
        }
    }

    public void onLoadModule(ArgumentInputStream args, me.matl114.utils.commands.params.ArgumentReader argsReader) {
        String rawPath = args.nextArg();
        if (rawPath == null) {
            promptSnapshotFolderImport();
            return;
        }
        String fileName;
        try {
            fileName = normalizeSnapshotFileName(rawPath);
        } catch (IllegalArgumentException e) {
            Debug.chat(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
            promptSnapshotFolderImport();
            return;
        }
        List<BaseModule> baseModules = readModuleArguments(argsReader);
        if (baseModules.isEmpty()) {
            return;
        }

        var snapshot = load(fileName);
        if (snapshot == null) return;
        for (BaseModule baseModule : baseModules) {
            for (var entry : baseModule.getEditableConfig()) {
                var config = entry.config();
                var path = entry.path();
                var ff = entry.ref();
                var refMap = snapshot.snapSnot.get(config.getRegistryKey().identifier());
                if (refMap != null) {
                    var ref = refMap.get(path);
                    if (ref != null) {
                        ff.copyValueFrom(ref);
                    }
                }
            }
        }
        Debug.chat(Component.literal("成功加载配置快照" + fileName).withStyle(ChatFormatting.GREEN));
    }

    private List<BaseModule> readModuleArguments(me.matl114.utils.commands.params.ArgumentReader argsReader) {
        Map<String, BaseModule> moduleMap = HackModules.getModuleGroups().stream()
                .flatMap(s -> s.getModules().stream())
                .collect(Collectors.toMap(s -> s.getName().toLowerCase(Locale.ROOT), b -> b, (a1, a2) -> a1));
        List<BaseModule> result = new ArrayList<>();
        for (String moduleName : argsReader.getRemainingArgs()) {
            if (moduleName != null && !moduleName.isBlank()) {
                addModuleArgument(result, moduleMap, moduleName);
            }
        }
        return result;
    }

    private void addModuleArgument(List<BaseModule> result, Map<String, BaseModule> moduleMap, String moduleName) {
        BaseModule baseModule = moduleMap.get(moduleName.toLowerCase(Locale.ROOT));
        if (baseModule == null) {
            Debug.chat(Component.literal("未找到模块: " + moduleName).withStyle(ChatFormatting.RED));
            return;
        }
        if (!result.contains(baseModule)) {
            result.add(baseModule);
        }
    }

    private Stream<String> getModuleNameSuggestions() {
        return HackModules.getModuleGroups().stream()
                .flatMap(s -> s.getModules().stream().map(BaseModule::getName))
                .distinct()
                .sorted();
    }

    private Stream<String> getPathPrefixSuggestions(String configName) {
        if ("all".equalsIgnoreCase(configName)) {
            return Config.REGISTRY.stream()
                    .flatMap(config -> config.getVisiblePaths().stream())
                    .filter(Objects::nonNull)
                    .distinct()
                    .sorted();
        }
        Config config = Config.REGISTRY.getValue(Identifier.tryParse(configName));
        if (config == null) {
            return Stream.empty();
        }
        return config.getVisiblePaths().stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted();
    }

    private MapRef filterSnapshotByPathPrefix(Config config, String pathPrefix) {
        if (pathPrefix.isEmpty()) {
            MapRef filteredSnapshot = new MapRef();
            for (LeafEntry leaf : flattenConfig(config)) {
                filteredSnapshot.setValue(leaf.value(), leaf.path());
            }
            return filteredSnapshot;
        }
        String normalizedPathPrefix =
                pathPrefix.endsWith(".") ? pathPrefix.substring(0, pathPrefix.length() - 1) : pathPrefix;
        MapRef filteredSnapshot = new MapRef();
        for (LeafEntry leaf : flattenConfig(config)) {
            String leafPath = String.join(".", leaf.path());
            if ((leafPath.equals(normalizedPathPrefix) || leafPath.startsWith(normalizedPathPrefix + "."))) {
                filteredSnapshot.setValue(leaf.value(), leaf.path());
            }
        }
        return filteredSnapshot;
    }

    private void promptSnapshotFolderImport() {
        Debug.chat(Component.literal("请将保存的 config 文件拖到配置快照目录中，点击本文本打开文件夹")
                .withStyle(ChatFormatting.YELLOW)
                .withStyle(style -> style.withClickEvent(ChatUtils.getOpenFile(FileManager.CONFIG_SAVE_FOLDER))));
    }

    private static List<LeafEntry> flattenMapRef(MapRef mapRef) {
        List<LeafEntry> result = new ArrayList<>();
        flattenMapRef(result, new ArrayList<>(), mapRef);
        return result;
    }

    /** 只保留在配置界面里可见的路径，避免把内部/隐藏节点写进快照。 */
    private static List<LeafEntry> flattenConfig(Config config) {
        List<LeafEntry> result = flattenMapRef(config.asRef());
        var set = config.getVisiblePaths();
        return result.stream()
                .filter(s -> set.contains(String.join(".", s.path())))
                .toList();
    }

    private static void flattenMapRef(List<LeafEntry> result, List<String> path, MapRef mapRef) {
        for (Map.Entry<String, Ref<?>> entry : mapRef.getValue().entrySet()) {
            path.add(entry.getKey());
            Ref<?> value = entry.getValue();
            if (value instanceof MapRef child) {
                flattenMapRef(result, path, child);
            } else {
                result.add(new LeafEntry(path.toArray(String[]::new), value));
            }
            path.remove(path.size() - 1);
        }
    }

    private record LeafEntry(String[] path, Ref<?> value) {}

    private static String normalizeSnapshotFileName(String rawPath) {
        String path = rawPath == null ? "" : rawPath.trim();
        if (path.isEmpty()) {
            throw new IllegalArgumentException("配置快照名称不能为空");
        }
        if (path.contains("/") || path.contains("\\")) {
            throw new IllegalArgumentException("配置快照名称不能包含路径分隔符");
        }

        int suffixIndex = path.lastIndexOf('.');
        String baseName = suffixIndex > 0 ? path.substring(0, suffixIndex) : path;
        String suffix = path.endsWith(".json") ? ".json" : ".nbt";
        if (baseName.isEmpty() || ".".equals(baseName) || "..".equals(baseName)) {
            throw new IllegalArgumentException("配置快照名称不是合法文件名");
        }

        for (int i = 0; i < baseName.length(); i++) {
            char ch = baseName.charAt(i);
            if (ch < 32 || "<>:\"/\\|?*".indexOf(ch) >= 0) {
                throw new IllegalArgumentException("配置快照名称不是合法文件名: " + rawPath);
            }
        }
        return baseName + suffix;
    }

    private static ConfigSnapshot portConfigs(ConfigSnapshot snapshot) {
        if (portPaths.isEmpty()) return snapshot;
        Map<Identifier, MapRef> copyMap = new LinkedHashMap<>(snapshot.snapSnot());
        boolean modify = false;
        for (var re : portPaths.entrySet()) {
            ModulePath from = re.getKey();
            ModulePath to = re.getValue();
            Identifier fromId = from.getConfig().getRegistryKey().identifier();
            Identifier toId = to.getConfig().getRegistryKey().identifier();
            if (copyMap.containsKey(fromId)) {
                MapRef ref = copyMap.get(fromId);
                var section = ref.get(from.toPath());
                if (section != null) {
                    modify = true;
                    MapRef toRef = copyMap.computeIfAbsent(toId, (vvv) -> new MapRef());
                    ref.setValue(null, from.toPath());
                    toRef.setValue(section, to.toPath());
                }
            }
        }
        if (modify) {
            return new ConfigSnapshot(copyMap);
        } else {
            return snapshot;
        }
    }
}
