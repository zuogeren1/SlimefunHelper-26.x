package me.matl114.hacks.modules.task;

import java.util.*;
import java.util.function.Consumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.EventContainer;
import me.matl114.gui.Constants;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.DisplayWidget;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicListWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.basic.TooltipHandler;
import me.matl114.gui.elements.IconElement;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ModulePreset;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.enums.LegalTargetingMode;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.config.AttrKeyValue;

/**
 * 配置预设：提供 {@code preset} 指令及其各子指令，并在配置界面中以「选项 + 执行按钮」的形式手动执行预设。
 *
 * <p>ac 与布尔类预设走 {@link ModulePreset} 的事件通道；枚举类预设直接把所有模块中同类型的 {@link EnumRef} 设为指定值。
 */
public class ConfigPreset extends BaseModule {
    public static ConfigPreset INSTANCE;

    private static final String KEY_PREFIX = "config-preset.";

    /** 一项预设：指令名、界面中的取值以及执行方式。 */
    private record PresetEntry<T>(String name, AttrKeyValue<T> value, Consumer<T> apply) {
        void run() {
            apply.accept(value.get());
        }
    }

    private final List<PresetEntry<?>> entries = new ArrayList<>();

    public ConfigPreset() {
        super("ConfigPreset");
        INSTANCE = this;
        entries.add(new PresetEntry<>(
                "ac",
                AttrKeyValue.enumMap(KEY_PREFIX + "ac", ModulePreset.HACKING, acPresetMap()),
                this::applyACPreset));
        addBooleanEntry("airplace", ModulePreset.ENABLE_AIRPLACE, ModulePreset.DISABLE_AIRPLACE);
        addBooleanEntry("noswingplace", ModulePreset.ENABLE_NOSWINGPLACE, ModulePreset.DISABLE_NOSWINGPLACE);
        addBooleanEntry("multitask", ModulePreset.ENABLE_MULTITASK, ModulePreset.DISABLE_MULTITASK);
        addBooleanEntry("noswingmine", ModulePreset.ENABLE_NOSWINGMINE, ModulePreset.DISABLE_NOSWINGMINE);
        addEnumEntry("ghosthand", GhostHandMode.class);
        addEnumEntry("attackrotation", LegalTargetingMode.class);
        addEnumEntry("placerotation", LegalInteractMode.class);
        addEnumEntry("minerotation", LegalMiningMode.class);
    }

    private static Map<String, ModulePreset> acPresetMap() {
        Map<String, ModulePreset> map = new LinkedHashMap<>();
        for (ModulePreset preset : ModulePreset.values()) {
            if (preset.isACPreset()) {
                map.put(preset.name(), preset);
            }
        }
        return map;
    }

    /** true/false 两态的单项预设，映射到 ModulePreset 的启用/禁用值，走原事件通道。 */
    private void addBooleanEntry(String name, ModulePreset enablePreset, ModulePreset disablePreset) {
        entries.add(new PresetEntry<>(
                name,
                AttrKeyValue.bool(KEY_PREFIX + name, true),
                value -> applyModulePreset(value ? enablePreset : disablePreset)));
    }

    /** 枚举预设：把所有模块中该枚举类型的 EnumRef 统一设为给定值。 */
    private <T extends Enum<T> & ConfigEnum> void addEnumEntry(String name, Class<T> type) {
        entries.add(new PresetEntry<>(
                name,
                AttrKeyValue.enumMap(KEY_PREFIX + name, type.getEnumConstants()[0], ConfigEnum.getMap(type)),
                value -> applyEnumPreset(name, value)));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerCommandBootstrap(this::registerPresetCommand);
    }

    private void registerPresetCommand(MainCommand command) {
        TreeSubCommand root = command.mainBuilder().name("").build();
        root.subBuilder(SubCommand.treeBuilder())
                .name("preset")
                .helper("message.command.sfh.preset.help")
                .post(this::registerPresetSubCommands)
                .complete();
    }

    private void registerPresetSubCommands(TreeSubCommand preset) {
        preset.subBuilder(SubCommand.taskBuilder())
                .name("ac")
                .helper("message.command.sfh.preset.ac.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("preset")
                        .tabSupplier(() -> acPresetMap().keySet().stream().map(s -> s.toLowerCase(Locale.ROOT)))
                        .build())
                .post(e -> e.executor(CommandContext.run(
                        (Consumer<ArgumentInputStream>) re -> applyACPreset(re.nextEnum(ModulePreset.class)))))
                .complete();
        registerBooleanPreset(preset, "airplace", ModulePreset.ENABLE_AIRPLACE, ModulePreset.DISABLE_AIRPLACE);
        registerBooleanPreset(
                preset, "noswingplace", ModulePreset.ENABLE_NOSWINGPLACE, ModulePreset.DISABLE_NOSWINGPLACE);
        registerBooleanPreset(preset, "multitask", ModulePreset.ENABLE_MULTITASK, ModulePreset.DISABLE_MULTITASK);
        registerBooleanPreset(preset, "noswingmine", ModulePreset.ENABLE_NOSWINGMINE, ModulePreset.DISABLE_NOSWINGMINE);
        registerEnumPreset(preset, "ghosthand", GhostHandMode.class);
        registerEnumPreset(preset, "attackrotation", LegalTargetingMode.class);
        registerEnumPreset(preset, "placerotation", LegalInteractMode.class);
        registerEnumPreset(preset, "minerotation", LegalMiningMode.class);
    }

    private void registerBooleanPreset(
            TreeSubCommand preset, String name, ModulePreset enablePreset, ModulePreset disablePreset) {
        preset.subBuilder(SubCommand.taskBuilder())
                .name(name)
                .helper("message.command.sfh.preset." + name + ".help")
                .arg(SimpleCommandArgs.argumentBuilder().name("value").bool().build())
                .post(e -> e.executor(CommandContext.run((Consumer<ArgumentInputStream>)
                        re -> applyModulePreset(re.nextBoolean() ? enablePreset : disablePreset))))
                .complete();
    }

    private <T extends Enum<T> & ConfigEnum> void registerEnumPreset(
            TreeSubCommand preset, String name, Class<T> type) {
        preset.subBuilder(SubCommand.taskBuilder())
                .name(name)
                .helper("message.command.sfh.preset." + name + ".help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("mode")
                        .enumValue(type)
                        .build())
                .post(e -> e.executor(CommandContext.run(
                        (Consumer<ArgumentInputStream>) re -> applyEnumPreset(name, re.nextEnum(type)))))
                .complete();
    }

    public void applyACPreset(ModulePreset preset) {
        if (!preset.isACPreset()) {
            Debug.info("预设", preset.name(), "不是反作弊预设");
            return;
        }
        applyModulePreset(preset);
    }

    public void applyModulePreset(ModulePreset preset) {
        Listener.getCustomListener()
                .handleValue(new Event<>(new EventContainer<>(ModulePreset.class, preset), false, false));
        Debug.info("已经加载", preset.name(), "配置预设");
        Config.launchSaveTasks();
    }

    public <T extends Enum<T> & ConfigEnum> void applyEnumPreset(String name, T value) {
        String enumType = value.getConfigEnumType();
        int count = 0;
        for (ModuleGroup group : HackModules.getModuleGroups()) {
            for (BaseModule module : group.getModules()) {
                for (WrapperConfigRef<?> wrapper : module.getRegisteredConfigRefs()) {
                    if (wrapper.ref() instanceof EnumRef<?> enumRef && Objects.equals(enumRef.enumType, enumType)) {
                        ((EnumRef<T>) enumRef).set(value);
                        count++;
                    }
                }
            }
        }
        Debug.info("已将", count, "个", name, "选项设为", value.name());
        Config.launchSaveTasks();
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.config-preset.manual", 0, dblank, dx, dy));
        var layout = WidgetUtils.DEFAULT_CONFIG_SCREEN_LAYOUT.forWidth(dx);
        int width = layout.totalWidth();
        int buttonSize = layout.buttonHeight();
        int rowHeight = buttonSize + layout.buttonBlank();
        // 标签与选项之间让出一个按钮宽度，执行按钮放在编辑组件左侧
        int runButtonX = layout.indexWidth() + layout.blankWidth();
        var valueLayout = new WidgetUtils.ConfigScreenLayout(
                layout.indexWidth(),
                layout.blankWidth() + buttonSize,
                Math.max(1, layout.buttonWidth() - buttonSize),
                buttonSize,
                layout.buttonBlank());
        DynamicListWidget rows = new DynamicListWidget(0, 0, width);
        for (PresetEntry<?> entry : entries) {
            SubScreenWidget row = new SubScreenWidget(0, 0, width, rowHeight);
            row.addDrawableChild(DisplayWidget.instance(0, 0, width, rowHeight));
            row.addDrawableChild(
                    WidgetUtils.createKeyValueWidget(Optional.empty(), entry.value(), valueLayout, CONFIG_FACTORY));
            IconElement runSprite = IconElement.fixedGui(Constants.RUN_SPRITE, ButtonAction.run(entry::run))
                    .setGuiTextureInset(2);
            CONFIG_FACTORY
                    .createElement(
                            runSprite,
                            TooltipHandler.of(
                                    ChatUtils.parseTooltipsTranslation("widget.config-preset.run.tooltips", "")),
                            null,
                            runButtonX,
                            layout.buttonBlank(),
                            buttonSize,
                            buttonSize)
                    .addToSub(row);
            rows.addDrawableChild(row);
        }
        acceptor.accept(rows);
    }
}
