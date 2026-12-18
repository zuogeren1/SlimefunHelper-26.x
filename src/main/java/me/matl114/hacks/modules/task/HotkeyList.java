package me.matl114.hacks.modules.task;

import java.util.function.Consumer;
import me.matl114.gui.FilterService;
import me.matl114.gui.WidgetUtils;
import me.matl114.gui.basic.BoundedScrollListWidget;
import me.matl114.gui.basic.DisplayWidget;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicContentWidget;
import me.matl114.gui.basic.DynamicListWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.modules.HackModules;
import me.matl114.managers.Configs;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.ChatUtils;

public class HotkeyList extends BaseModule {
    public static final int LIST_MAX_ROWS = 10;
    public final ModulePath hotkeys = makePath(Configs.MISC_CONFIG, "hotkeys");
    public static HotkeyList INSTANCE;
    public final KeyBindRef filter =
            hotkey(hotkeys.add("filter")).defaultValue(new MultiKeyBind()).build();
    public final StringRef nameFilter =
            builder(hotkeys.add("name-filter"), StringRef.TYPE).defaultValue("").build();

    public HotkeyList() {
        super("Hotkey");
        INSTANCE = this;
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(factory.createTitle("widget.hotkey-manager.list", 0, dblank, dx, dy));
        var layout = WidgetUtils.DEFAULT_CONFIG_SCREEN_LAYOUT.forWidth(dx);
        int width = layout.totalWidth();
        int rowHeight = layout.buttonHeight() + layout.buttonBlank();
        DynamicListWidget rows = new DynamicListWidget(0, 0, width);
        var keyBinds = HackModules.getModuleGroups().stream()
                .flatMap(group -> group.getModules().stream())
                .flatMap(module -> module.getEditableConfig().stream())
                .filter(config -> config.ref() instanceof KeyBindRef && config.ref() != filter)
                .toList();

        for (WrapperConfigRef<?> config : keyBinds) {
            KeyBindRef keyBind = (KeyBindRef) config.ref();
            SubScreenWidget row = new SubScreenWidget(0, 0, width, rowHeight);
            row.addDrawableChild(DisplayWidget.instance(0, 0, width, rowHeight));
            row.addDrawableChild(WidgetUtils.createKeyValueWidget(keyBind, config.keyName(), layout, CONFIG_FACTORY));
            rows.addDrawableChild(new DynamicContentWidget<>(
                    () -> config.shouldShow() && matchesFilter(keyBind.get()) && matchesName(config) ? row : null,
                    0,
                    0));
        }
        acceptor.accept(new BoundedScrollListWidget(0, 0, rows, LIST_MAX_ROWS * rowHeight));
    }

    private boolean matchesName(WrapperConfigRef<?> config) {
        String text = nameFilter.get();
        if (text == null || text.isEmpty()) return true;
        return FilterService.nameMatch(ChatUtils.parseTranslation(config.keyName()), text);
    }

    private boolean matchesFilter(MultiKeyBind keyBind) {
        int[] filterKeyCodes = filter.get().getKeyCodes();
        for (int filterKeyCode : filterKeyCodes) {
            boolean match = false;
            for (int keyCode : keyBind.getKeyCodes()) {
                if (keyCode == filterKeyCode) {
                    match = true;
                }
            }
            if (!match) return false;
        }

        return true;
    }
}
