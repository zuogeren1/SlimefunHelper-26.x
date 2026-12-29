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
import me.matl114.hacks.modules.move.ElytraExtra;
import me.matl114.hacks.utils.config.AnimationOption;
import me.matl114.hacks.utils.config.PlaceOption;
import me.matl114.hacks.utils.enums.BypassMode;
import me.matl114.hacks.utils.enums.GhostHandMode;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.enums.LegalMiningMode;
import me.matl114.hacks.utils.enums.LegalTargetingMode;
import me.matl114.hacks.utils.enums.MultiTaskMode;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.NBTRef;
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
 * <p>ac 预设走 {@link ModulePreset} 的事件通道；枚举类预设直接把所有模块中同类型的 {@link EnumRef} 设为指定值；
 * airplace 预设直接把所有模块中的 {@link PlaceOption} 设为指定值。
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
        entries.add(new PresetEntry<>(
                "airplace",
                PlaceOption.TYPE.createAttrKeyValue(KEY_PREFIX + "airplace", new PlaceOption(false, false)),
                this::applyPlaceOptionPreset));
        addNoSwingEntry("noswingplace", AnimationOption.Type.PLACE);
        addEnumEntry("multitask", MultiTaskMode.class);
        addNoSwingEntry("noswingmine", AnimationOption.Type.MINE);
        addEnumEntry("ghosthand", GhostHandMode.class);
        addEnumEntry("attackrotation", LegalTargetingMode.class);
        addEnumEntry("placerotation", LegalInteractMode.class);
        addEnumEntry("minerotation", LegalMiningMode.class);
        addEnumEntry("fireworkal", ElytraExtra.Al.class);
    }

    private static Map<String, ModulePreset> acPresetMap() {
        Map<String, ModulePreset> map = new LinkedHashMap<>();
        for (ModulePreset preset : ModulePreset.values()) {
            map.put(preset.name(), preset);
        }
        return map;
    }

    /** 不挥手预设：把所有来源为 {@code source} 的 {@link AnimationOption} 设为挥手 = !值。 */
    private void addNoSwingEntry(String name, AnimationOption.Type source) {
        entries.add(new PresetEntry<>(
                name, AttrKeyValue.bool(KEY_PREFIX + name, true), value -> applyNoSwingPreset(name, source, value)));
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
        registerListener(Listener.getCustomListener().getChannel(ModulePreset.class), this::onModulePreset);
    }

    private void onModulePreset(Event<EventContainer<ModulePreset>> event) {
        switch (event.context.getValue()) {
            case HACKING, VANILLA -> setAllEnumRefs(BypassMode.NO_BYPASS);
            case AC_GRIM, AC_GRIM_LEGACY -> setAllEnumRefs(BypassMode.BYPASS_GRIM);
            default -> {}
        }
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
        preset.subBuilder(SubCommand.taskBuilder())
                .name("airplace")
                .helper("message.command.sfh.preset.airplace.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("air_place")
                        .bool()
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("position_place")
                        .bool()
                        .build())
                .post(e -> e.executor(CommandContext.run((Consumer<ArgumentInputStream>)
                        re -> applyPlaceOptionPreset(new PlaceOption(re.nextBoolean(), re.nextBoolean())))))
                .complete();
        registerNoSwingPreset(preset, "noswingplace", AnimationOption.Type.PLACE);
        registerEnumPreset(preset, "multitask", MultiTaskMode.class);
        registerNoSwingPreset(preset, "noswingmine", AnimationOption.Type.MINE);
        registerEnumPreset(preset, "ghosthand", GhostHandMode.class);
        registerEnumPreset(preset, "attackrotation", LegalTargetingMode.class);
        registerEnumPreset(preset, "placerotation", LegalInteractMode.class);
        registerEnumPreset(preset, "minerotation", LegalMiningMode.class);
        registerEnumPreset(preset, "fireworkal", ElytraExtra.Al.class);
    }

    private void registerNoSwingPreset(TreeSubCommand preset, String name, AnimationOption.Type source) {
        preset.subBuilder(SubCommand.taskBuilder())
                .name(name)
                .helper("message.command.sfh.preset." + name + ".help")
                .arg(SimpleCommandArgs.argumentBuilder().name("value").bool().build())
                .post(e -> e.executor(CommandContext.run(
                        (Consumer<ArgumentInputStream>) re -> applyNoSwingPreset(name, source, re.nextBoolean()))))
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
        applyModulePreset(preset);
    }

    public void applyModulePreset(ModulePreset preset) {
        Listener.getCustomListener()
                .handleValue(new Event<>(new EventContainer<>(ModulePreset.class, preset), false, false));
        Debug.info("已经加载", preset.name(), "配置预设");
        Config.launchSaveTasks();
    }

    public <T extends Enum<T> & ConfigEnum> void applyEnumPreset(String name, T value) {
        int count = setAllEnumRefs(value);
        Debug.info("已将", count, "个", name, "选项设为", value.name());
        Config.launchSaveTasks();
    }

    /** 把所有模块中与 {@code value} 同一枚举类型的 {@link EnumRef} 设为 {@code value}，返回修改的数量。 */
    private <T extends ConfigEnum> int setAllEnumRefs(T value) {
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
        return count;
    }

    /** 把所有模块中 {@link PlaceOption} 类型的配置统一设为 {@code value}，与枚举预设相同的遍历方式。 */
    public void applyPlaceOptionPreset(PlaceOption value) {
        String typeName = PlaceOption.TYPE.typeName();
        int count = 0;
        for (ModuleGroup group : HackModules.getModuleGroups()) {
            for (BaseModule module : group.getModules()) {
                for (WrapperConfigRef<?> wrapper : module.getRegisteredConfigRefs()) {
                    if (wrapper.ref() instanceof NBTRef<?> nbtRef && Objects.equals(nbtRef.enumType, typeName)) {
                        ((NBTRef<PlaceOption>) nbtRef).set(value);
                        count++;
                    }
                }
            }
        }
        Debug.info("已将", count, "个", "airplace", "选项设为", value);
        Config.launchSaveTasks();
    }

    /**
     * 把所有模块中来源（{@link AnimationOption#source()}）为 {@code source} 的 {@link AnimationOption} 设为
     * 挥手 = {@code !noSwing}。
     */
    public void applyNoSwingPreset(String name, AnimationOption.Type source, boolean noSwing) {
        String typeName = AnimationOption.TYPE.typeName();
        int count = 0;
        for (ModuleGroup group : HackModules.getModuleGroups()) {
            for (BaseModule module : group.getModules()) {
                for (WrapperConfigRef<?> wrapper : module.getRegisteredConfigRefs()) {
                    if (wrapper.ref() instanceof NBTRef<?> nbtRef && Objects.equals(nbtRef.enumType, typeName)) {
                        NBTRef<AnimationOption> animation = (NBTRef<AnimationOption>) nbtRef;
                        if (animation.get().source() == source) {
                            animation.set(animation.get().withSwingHand(!noSwing));
                            count++;
                        }
                    }
                }
            }
        }
        Debug.info("已将", count, "个", name, "选项设为", noSwing);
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
