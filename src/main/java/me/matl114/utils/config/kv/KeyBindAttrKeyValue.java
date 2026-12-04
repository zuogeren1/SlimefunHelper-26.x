package me.matl114.utils.config.kv;

import me.matl114.gui.presets.single.KeyBindConfigurateWidget;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.BaseAttrKeyValue;
import me.matl114.utils.config.WrapperFactory;
import org.jetbrains.annotations.NotNull;

public class KeyBindAttrKeyValue extends BaseAttrKeyValue<MultiKeyBind> {
    SimpleHotKey bindHotkey;

    public KeyBindAttrKeyValue(String key, @NotNull MultiKeyBind value, SimpleHotKey simpleHotKey) {
        super(key, value, WIDGET_FACTORY, FACTORY);
        this.bindHotkey = simpleHotKey;
    }

    public static final AttrKeyValue.CustomWidgetGenerator<MultiKeyBind> WIDGET_FACTORY =
            (factory, s, x, y, dx, dy) -> {
                if (s instanceof KeyBindAttrKeyValue keyBinded && keyBinded.bindHotkey != null) {
                    return new KeyBindConfigurateWidget(factory, x, y, dx, dy, s, keyBinded.bindHotkey);
                }
                return new KeyBindConfigurateWidget(factory, x, y, dx, dy, s);
            };

    public static final WrapperFactory<String, MultiKeyBind> FACTORY = WrapperFactory.of(
            (s) -> {
                if (s.startsWith("hotkey:")) {
                    return new MultiKeyBind(s);
                } else {
                    throw WrapperFactory.PARSE_FAILURE;
                }
            },
            MultiKeyBind::asString);
}
