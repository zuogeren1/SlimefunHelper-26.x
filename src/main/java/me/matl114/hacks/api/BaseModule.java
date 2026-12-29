package me.matl114.hacks.api;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.Getter;
import me.matl114.events.channels.ListenerPoint;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.*;
import me.matl114.gui.complex.config.DefaultedKeyValueInputWidget;
import me.matl114.gui.interfaces.CustomElementFactory;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.StringFormat;
import me.matl114.hacks.utils.widgets.CustomGuiConfig;
import me.matl114.managers.Configs;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.*;
import me.matl114.managers.input.IHotKey;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.managers.input.SimpleInputManager;
import me.matl114.utils.Debug;
import me.matl114.utils.config.AttrKeyValue;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;
import org.jetbrains.annotations.MustBeInvokedByOverriders;
import org.jetbrains.annotations.Nullable;

public abstract class BaseModule
        implements ModuleListProvider,
                ConfigRefListProvider,
                EventSubscriber,
                CommandSubscriber,
                HotkeySubscriber,
                ConfigRefSubscriber {
    protected static final Minecraft mc = Minecraft.getInstance();

    @Getter
    protected String name;

    protected final EventSubscriber eventSubscriber;
    protected final CommandSubscriber commandSubscriber;
    protected final HotkeySubscriber hotkeySubscriber;
    protected final ConfigRefSubscriber configRefSubscriber;

    public BaseModule(String name) {
        this.name = name;
        this.eventSubscriber = new EventSubscriberImpl();
        this.commandSubscriber = new CommandSubscriberImpl();
        this.hotkeySubscriber = new HotkeySubscriberImpl();
        this.configRefSubscriber = new ConfigRefSubscriberImpl();
        ensureInstanceSet();
    }

    private void ensureInstanceSet() {
        try {
            Field field = getClass().getField("INSTANCE");
            if (Modifier.isStatic(field.getModifiers())
                    && !Modifier.isFinal(field.getModifiers())
                    && field.getType() == getClass()) {
                field.setAccessible(true);
                field.set(null, this);
            }
        } catch (Throwable e) {
        }
    }

    protected boolean lastActiveFlag = false;
    protected boolean removed = false;

    public final boolean hasBindFlag() {
        return bindedFlag != null;
    }

    @Nullable
    public final FlagRef getBindFlag() {
        return bindedFlag;
    }

    public boolean isActive() {
        return lastActiveFlag;
    }

    public boolean isRemoved() {
        return removed;
    }

    private FlagRef bindedFlag = null;
    private Consumer<Boolean> bindListener;

    public static ModulePath makePath(Config config, String c) {
        return new ModulePath(config, c.split("\\."));
    }

    public static String[] makePath(String c) {
        return c.split("\\.");
    }

    // bind the Module's status to the Flag
    public final void bindFlag(FlagRef flagRef) {
        if (bindedFlag != null) {
            removeBindFlag();
        }
        bindedFlag = flagRef;
        if (flagRef != null) {
            // removed by identity in removeBindFlag
            bindListener = this::updateActiveStatus;
            flagRef.addUpdateListenerWithUpdate(bindListener);
        }
    }

    private void removeBindFlag() {
        if (bindedFlag != null) {
            bindedFlag.removeUpdateListener(s -> {
                return bindListener == s;
            });
            bindedFlag = null;
        }
    }

    protected static StringFormat logFormat =
            new StringFormat(List.of("module_name", "message"), "&c[{module_name}] &f{message}", true);

    public void logI18N(String translationKey, Object... objects) {
        log(Component.translatable(translationKey, objects));
    }

    public void logI18NSub(String subModule, String translationKey, Object... objects) {
        logSub(subModule, Component.translatable(translationKey, objects));
    }

    public void log(String string) {
        Debug.chat(logFormat.formatText(getName(), string));
    }

    public void log(Component text) {
        Debug.chat(logFormat.formatText(getName(), text));
    }

    public void logSub(String subModule, String string) {
        Debug.chat(logFormat.formatText(subModule, string));
    }

    public void logSub(String subModule, Component text) {
        Debug.chat(logFormat.formatText(subModule, text));
    }

    private void removeBindHotkey() {
        registeredModuleEntry.clear();
    }

    // this is called via the bindedFlag
    protected final void updateActiveStatus(boolean active) {
        if (lastActiveFlag != active) {
            lastActiveFlag = active;
            if (active) {
                onEnableModule();
            } else {
                onDisableModule();
            }
        }
    }

    protected static Map<ModulePath, ModulePath> portPaths = new ConcurrentHashMap<>();

    public static void portConfigs(ModulePath oldPath, ModulePath newPath) {
        portPaths.put(oldPath, newPath);
        String[] oldSegments = oldPath.toPath();
        String[] newSegments = newPath.toPath();
        var unknown = oldPath.getConfig().get(oldSegments);
        if (unknown != null) {
            // 当旧键已作为父分组存在（oldPath 是 newPath 的前缀）时，MapRef 表示已是分组结构，避免误删分组并嵌套写入子键
            if (oldPath.getConfig() == newPath.getConfig()
                    && unknown instanceof MapRef
                    && isPathPrefix(oldSegments, newSegments)) {
                return;
            }
            oldPath.getConfig().setValue(null, oldSegments);
            newPath.getConfig().setValue(unknown, newSegments);
        }
    }

    private static boolean isPathPrefix(String[] prefix, String[] full) {
        if (prefix.length == 0 || prefix.length > full.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (!Objects.equals(prefix[i], full[i])) {
                return false;
            }
        }
        return true;
    }

    public static void portConfigs(ModulePath oldPath, ModulePath newPath, String key) {
        portConfigs(oldPath.add(key), newPath.add(key));
    }

    public static boolean checkNull() {
        return mc.player == null || mc.level == null;
    }

    /** True when the player exists and may use items or entities: not in spectator mode. */
    public static boolean checkUse() {
        if (checkNull() || mc.gameMode == null) return false;
        return mc.gameMode.getPlayerMode() != GameType.SPECTATOR;
    }

    /**
     * True when the player exists and may attack entities: not in spectator mode, where an attack makes the player
     * spectate its target instead.
     */
    public static boolean checkAttack() {
        return checkUse();
    }

    /** True when the player exists and may place or break blocks: neither spectator nor adventure mode. */
    public static boolean checkInteract() {
        if (checkNull() || mc.gameMode == null) return false;
        GameType mode = mc.gameMode.getPlayerMode();
        return mode != GameType.SPECTATOR && mode != GameType.ADVENTURE;
    }
    // module enable and disable
    // note that it might be called outside the game, so you have check basic vars
    @MustBeInvokedByOverriders
    public void onEnableModule() {}

    @MustBeInvokedByOverriders
    public void onDisableModule() {}

    // this is managed by ModuleManager
    @MustBeInvokedByOverriders
    public void onCreate() {
        if (removed) {
            throw new IllegalStateException("Created after removed");
        }
        registerAll();
    }

    @MustBeInvokedByOverriders
    public void onRemove() {
        if (removed) {
            throw new IllegalStateException("Removed twice");
        }
        removeBindFlag();
        removeBindHotkey();
        unregisterAll();
        manager = null;
        removed = true;
    }

    private ModuleManager manager;

    public ModuleManager getModuleManager() {
        return manager;
    }

    // this is for convenience
    @MustBeInvokedByOverriders
    public final <T extends BaseModule> T register(ModuleManager manager) {
        this.manager = manager;
        manager.registerModule(this);
        return (T) this;
    }
    // this is invoke when sb tries to remove this BaseModule out of the specific ModuleGroup
    @MustBeInvokedByOverriders
    public final void unregister(ModuleManager manager) {
        manager.unregisterModule(this);
    }
    // this is also for convenience
    private final List<ModuleEntry> registeredModuleEntry = new ArrayList<>();

    public Stream<ModuleEntry> getModuleEntries() {
        return registeredModuleEntry.stream();
    }

    public <W> void registerListener(ListenerPoint<W> listener, Consumer<W> handler, int p) {
        eventSubscriber.registerListener(listener, handler, p);
    }

    public <W> void registerListener(ListenerPoint<W> listener, Predicate<W> handler) {
        registerListener(listener, handler, 0);
    }

    public <W> void registerListener(ListenerPoint<W> listener, Predicate<W> handler, int p) {
        eventSubscriber.registerListener(listener, handler, p);
    }

    public void registerCommandBootstrap(Consumer<MainCommand> handler) {
        commandSubscriber.registerCommandBootstrap(handler);
    }

    public void registerHotkey(SimpleHotKey register) {
        hotkeySubscriber.registerHotkey(register);
    }

    // you should put listeners here
    @MustBeInvokedByOverriders
    public void registerAll() {
        eventSubscriber.registerAll();
    }

    // listeners will be automatically unregistered in onRemove
    public void unregisterAll() {
        eventSubscriber.unregisterAll();
        commandSubscriber.unregisterAll();
        hotkeySubscriber.unregisterAll();
        configRefSubscriber.unregisterAll();
    }

    @Override
    public List<WrapperConfigRef<?>> getRegisteredConfigRefs() {
        return configRefSubscriber.getRegisteredConfigRefs();
    }

    @Override
    public final List<WrapperConfigRef<?>> getEditableConfig() {
        return configRefSubscriber.getRegisteredConfigRefs();
    }

    @Override
    public boolean hasEditableConfig() {
        return !configRefSubscriber.getRegisteredConfigRefs().isEmpty();
    }

    Boolean showInGui;

    @Override
    public boolean shouldShowInGui() {
        if (showInGui == null) {
            if (hasEditableConfig()) {
                showInGui = true;
                return true;
            }
            Class<?> clazz = this.getClass();
            try {
                Method method = clazz.getMethod(
                        "addCustomWidgets", Consumer.class, int.class, int.class, int.class, ElementFactory.class);
                if (method.getDeclaringClass() != BaseModule.class) {
                    showInGui = true;
                    return true;
                }
            } catch (Throwable e) {
            }
            showInGui = false;
        }
        return showInGui;
    }

    @Override
    public <T> WrapperSettingBuilder<T> builder(Config config, Class<T> type) {
        return new WrapperSettingBuilder<>(configRefSubscriber.builder(config, type), this);
    }

    // builder shortcuts of a module: they take ModulePath and return the module's WrapperSettingBuilder

    public <T> WrapperSettingBuilder<T> builder(ModulePath path, Class<T> type) {
        return builder(path.getConfig(), type).path(path.toPath());
    }

    public WrapperSettingBuilder<Boolean> flagBuilder(ModulePath path) {
        return flagBuilder(path, false);
    }

    public WrapperSettingBuilder<Boolean> flagBuilder(ModulePath path, boolean defaultVal) {
        return builder(path, Boolean.class).defaultValue(defaultVal);
    }

    public WrapperSettingBuilder<Integer> intBuilder(ModulePath path) {
        return builder(path, IntRef.TYPE);
    }

    public WrapperSettingBuilder<Double> doubleBuilder(ModulePath path) {
        return builder(path, DoubleRef.TYPE);
    }

    public WrapperSettingBuilder<MultiKeyBind> hotkey(ModulePath path) {
        return builder(path, MultiKeyBind.class);
    }

    public WrapperSettingBuilder<MultiKeyBind> hotkey(ModulePath path, MultiKeyBind defaultValue) {
        return hotkey(path).defaultValue(defaultValue);
    }

    /** A hotkey that toggles the flag at {@code togglePath}. */
    public WrapperSettingBuilder<MultiKeyBind> toggleHotkey(
            ModulePath path, MultiKeyBind defaultValue, ModulePath togglePath) {
        // the toggle path is resolved in the hotkey's config
        return hotkey(path, defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(path.getConfig(), togglePath.toPath()));
    }

    /** A hotkey that toggles the flag at {@code togglePath}, listed as a module entry. */
    public WrapperSettingBuilder<MultiKeyBind> moduleEntry(
            ModulePath hotkeyPath, MultiKeyBind defaultValue, ModulePath togglePath) {
        return moduleEntry(
                hotkeyPath,
                defaultValue,
                togglePath,
                new ModuleEntry(hotkeyPath.getConfig(), togglePath.toPath(), hotkeyPath.toPath()));
    }

    public WrapperSettingBuilder<MultiKeyBind> moduleEntry(
            ModulePath hotkeyPath, MultiKeyBind defaultValue, ModulePath togglePath, Supplier<Component> descriptor) {
        return moduleEntry(
                hotkeyPath,
                defaultValue,
                togglePath,
                new MetaDataModuleEntry(hotkeyPath.getConfig(), togglePath.toPath(), hotkeyPath.toPath(), descriptor));
    }

    private WrapperSettingBuilder<MultiKeyBind> moduleEntry(
            ModulePath hotkeyPath, MultiKeyBind defaultValue, ModulePath togglePath, ModuleEntry entry) {
        return new WrapperModuleSettingBuilder(hotkeyPath.getConfig(), this, entry)
                .defaultValue(defaultValue)
                // the toggle path is resolved in the hotkey's config
                .registerHotkey(HotKeyUtils.getToggleHandler(hotkeyPath.getConfig(), togglePath.toPath()))
                .registerModuleEntry();
    }

    // 本地调用仍会传 Config / String[] 形式的热键设置，保留它们的快捷入口。
    public WrapperSettingBuilder<Boolean> flagBuilder(Config config, String... path) {
        return builder(config, Boolean.class).path(path).defaultValue(false);
    }

    public WrapperSettingBuilder<MultiKeyBind> hotkey(Config config, String... path) {
        return builder(config, MultiKeyBind.class).path(path);
    }

    public WrapperSettingBuilder<MultiKeyBind> hotkey(Config config, String[] path, MultiKeyBind defaultValue) {
        return builder(config, MultiKeyBind.class).path(path).defaultValue(defaultValue);
    }

    public WrapperSettingBuilder<MultiKeyBind> toggleConfigHotkey(
            Config config, String[] path, MultiKeyBind defaultValue) {
        return builder(config, MultiKeyBind.class)
                .path(path)
                .defaultValue(defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(Configs.TOGGLE_CONFIG, path));
    }

    public WrapperSettingBuilder<MultiKeyBind> toggleHotkey(
            Config config, String[] path, MultiKeyBind defaultValue, String[] togglePath) {
        return new WrapperSettingBuilder<>(configRefSubscriber.builder(config, KeyBindRef.TYPE), this)
                .path(path)
                .defaultValue(defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(config, togglePath));
    }

    public WrapperSettingBuilder<MultiKeyBind> moduleEntry(
            Config config, String[] hotkeyPath, MultiKeyBind defaultValue, String[] togglePath) {
        return new WrapperModuleSettingBuilder(config, this, new ModuleEntry(config, togglePath, hotkeyPath))
                .defaultValue(defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(config, togglePath))
                .registerModuleEntry();
    }

    public WrapperSettingBuilder<MultiKeyBind> moduleEntry(
            Config config,
            String[] hotkeyPath,
            MultiKeyBind defaultValue,
            String[] togglePath,
            Supplier<Component> descriptor) {
        return new WrapperModuleSettingBuilder(
                        config, this, new MetaDataModuleEntry(config, togglePath, hotkeyPath, descriptor))
                .defaultValue(defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(config, togglePath))
                .registerModuleEntry();
    }

    public IHotKey getHotkey(String... path) {
        return SimpleInputManager.getInstance().getHotkey(String.join(".", path));
    }

    //    public <T extends Ref<?>> T registerConfig(T ref, String[] path) {
    //        registerConfigWrapper(new WrapperConfigRef(ref, path));
    //        return ref;
    //    }

    // todo: remake config screen

    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {}

    protected static final int indexWidth = 140;
    protected static final int blankWidth = 10;
    protected static ElementFactory ELEMENT_FACTORY = new CustomElementFactory(() -> CustomGuiConfig.DEFAULT);
    protected static ElementFactory CONFIG_FACTORY = new CustomElementFactory(() -> CustomGuiConfig.DEFAULT);

    /**
     * Splits the width given to {@link #addCustomWidgets} into label, gap and editor. Use this instead of
     * {@link #indexWidth}: a ClickGui style may show the settings in a panel much narrower than the default one.
     */
    protected static WidgetUtils.ConfigScreenLayout customWidgetLayout(int dx) {
        return WidgetUtils.DEFAULT_CONFIG_SCREEN_LAYOUT.forWidth(dx);
    }

    /** A label and editor row for {@link #addCustomWidgets}, {@code dx} wide. */
    protected static DrawableWidget createCustomKeyValueInput(
            AttrKeyValue<?> keyValue, int x, int y, int dx, int dy, ElementFactory factory) {
        var layout = customWidgetLayout(dx);
        return keyValue.generateKeyValueInput(
                factory, x, y, layout.indexWidth(), layout.blankWidth(), layout.buttonWidth(), dy);
    }

    // 宿主插件/模块仍以继承方式直接调用 createTitle / createElement，故保留这两个工厂。
    public static DrawableWidget createTitle(String translationKey, int x, int y, int dx, int dy) {
        return ELEMENT_FACTORY.createTitle(translationKey, x, y, dx, dy);
    }

    public static DrawableWidget createElement(
            ElementHandler elementHandler,
            @Nullable Supplier<List<Component>> tooltips,
            @Nullable ButtonAction action,
            int x,
            int y,
            int dx,
            int dy) {
        return ELEMENT_FACTORY.createElement(
                elementHandler, tooltips == null ? null : TooltipHandler.of(tooltips), action, x, y, dx, dy);
    }

    public static DrawableWidget createElement(
            RenderHandler renderHandler,
            @Nullable Supplier<List<Component>> tooltips,
            @Nullable ButtonAction action,
            int x,
            int y,
            int dx,
            int dy) {
        return ELEMENT_FACTORY.createElement(
                renderHandler, tooltips == null ? null : TooltipHandler.of(tooltips), action, x, y, dx, dy);
    }

    // SlotElement.withRenderCondition 返回的是 RenderHandler，需要单独的 RenderHandler 重载，
    // 否则链式调用后无法再匹配 ElementHandler 版本。
    public static DrawableWidget createRefEditor(
            String path, Ref<?> ref, int x, int y, int dx, int dy, ElementFactory factory) {
        var layout = customWidgetLayout(dx);
        return new DefaultedKeyValueInputWidget(
                x, y, dx, dy, layout.indexWidth(), layout.blankWidth(), layout.buttonWidth(), ref, path, factory) {
            @Override
            public DrawableWidget createKeyLabel() {
                return factory.createLabel(this::getTranslationName, this::getTooltips, 0, 0, dkey, dy);
            }
        };
    }

    public static Component getModuleMeta(Enum<?> enumReff) {
        ConfigEnum configEnum = (ConfigEnum) enumReff;
        return Component.translatable("module-meta." + configEnum.getConfigEnumType().replace("_", "-") + "."
                + enumReff.name().toLowerCase(Locale.ROOT));
    }

    public static Supplier<Component> moduleMeta(Supplier<EnumRef<?>> enumReff) {
        return new Supplier<Component>() {
            String suffix;

            @Override
            public Component get() {
                if (suffix == null) {
                    ConfigEnum configEnum = enumReff.get().get();
                    suffix = "module-meta." + configEnum.getConfigEnumType().replace("_", "-") + ".";
                }
                return Component.translatable(
                        suffix + enumReff.get().get().cast().name().toLowerCase(Locale.ROOT));
            }
        };
    }

    /**
     * The builder of a module: delegates to the {@link ConfigRefBuilder} of the module's {@link
     * ConfigRefSubscriber}, which owns the validators, update listeners and the {@link WrapperConfigRef}, and
     * registers the bound hotkey to the module's {@link HotkeySubscriber} when built.
     */
    public static class WrapperSettingBuilder<W> implements ConfigRefBuilder<W> {
        protected final ConfigRefBuilder<W> delegate;
        protected final BaseModule module;
        private String[] path;
        private boolean hotkeyBound = false;

        public WrapperSettingBuilder(ConfigRefBuilder<W> delegate, BaseModule module) {
            this.delegate = delegate;
            this.module = module;
        }

        @Override
        public WrapperSettingBuilder<W> listValidator(Predicate<String> va) {
            delegate.listValidator(va);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> validator(Predicate<W> va) {
            delegate.validator(va);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> updateListener(Consumer<W> va) {
            delegate.updateListener(va);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> path(String... path) {
            this.path = path;
            delegate.path(path);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> defaultValue(W val) {
            delegate.defaultValue(val);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> registerHotkey(SimpleHotKey.InputHandler handler) {
            delegate.registerHotkey(handler);
            hotkeyBound = true;
            return this;
        }

        @Override
        public <W1 extends Ref<W>> WrapperSettingBuilder<W> apply(Consumer<W1> va) {
            delegate.apply(va);
            return this;
        }

        // for gui building
        @Override
        public WrapperSettingBuilder<W> hideConfig() {
            delegate.hideConfig();
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> showConfig() {
            delegate.showConfig();
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> show(BooleanSupplier supplier) {
            delegate.show(supplier);
            return this;
        }

        @Override
        public WrapperSettingBuilder<W> experimental() {
            delegate.experimental();
            return this;
        }

        public WrapperSettingBuilder<W> registerModuleEntry() {
            throw new UnsupportedOperationException();
        }

        @Override
        public <W1 extends Ref<W>> W1 build() {
            W1 re = delegate.build();
            if (hotkeyBound) {
                // the delegate has created or found the hotkey while building
                SimpleHotKey hotkey =
                        (SimpleHotKey) SimpleInputManager.getInstance().getHotkey(String.join(".", this.path));
                if (hotkey != null) {
                    this.module.registerHotkey(hotkey);
                }
            }
            return re;
        }
    }

    public static class WrapperModuleSettingBuilder extends WrapperSettingBuilder<MultiKeyBind> {
        ModuleEntry moduleEntry;

        public WrapperModuleSettingBuilder(Config rootConfig, BaseModule module, ModuleEntry moduleEntry) {
            super(module.configRefSubscriber.builder(rootConfig, KeyBindRef.TYPE), module);
            this.moduleEntry = moduleEntry;
            this.path(moduleEntry.hotkeyPath);
        }

        boolean registered = false;

        @Override
        public WrapperSettingBuilder<MultiKeyBind> registerModuleEntry() {
            registered = true;
            return this;
        }

        @Override
        public <W2 extends Ref<MultiKeyBind>> W2 build() {
            W2 val = super.build();
            if (registered) {
                this.module.registeredModuleEntry.add(this.moduleEntry);
            }
            return val;
        }
    }

    public <T> T cast() {
        return (T) this;
    }
}
