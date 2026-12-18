package me.matl114.hacks.api;

import java.util.List;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigRefBuilder;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;

/**
 * Builds config refs owned by a subscriber: the validators and update listeners added through its builders are removed
 * on {@link #unregisterAll()}, and each built ref is kept as a {@link WrapperConfigRef}.
 */
public interface ConfigRefSubscriber extends Subscriber {
    <T> ConfigRefBuilder<T> builder(Config config, Class<T> type);

    /** The refs built through {@link #builder}, one per config path, in build order. */
    List<WrapperConfigRef<?>> getRegisteredConfigRefs();

    // ---------------------------------------------------------------- builder shortcuts

    default <T> ConfigRefBuilder<T> builder(Config config, String[] path, Class<T> type) {
        return builder(config, type).path(path);
    }

    default ConfigRefBuilder<Boolean> flagBuilder(Config config, String... path) {
        return builder(config, Boolean.class).path(path).defaultValue(false);
    }

    default ConfigRefBuilder<Boolean> flagBuilder(Config config, String[] path, boolean defaultVal) {
        return builder(config, Boolean.class).path(path).defaultValue(defaultVal);
    }

    default ConfigRefBuilder<Integer> intBuilder(Config config, String... path) {
        return builder(config, path, IntRef.TYPE);
    }

    default ConfigRefBuilder<Double> doubleBuilder(Config config, String... path) {
        return builder(config, path, DoubleRef.TYPE);
    }

    // ---------------------------------------------------------------- hotkeys

    default ConfigRefBuilder<MultiKeyBind> hotkey(Config config, String... path) {
        return builder(config, MultiKeyBind.class).path(path);
    }

    default ConfigRefBuilder<MultiKeyBind> hotkey(Config config, String[] path, MultiKeyBind defaultValue) {
        return builder(config, MultiKeyBind.class).path(path).defaultValue(defaultValue);
    }

    /** A hotkey that toggles the flag at {@code togglePath}. */
    default ConfigRefBuilder<MultiKeyBind> toggleHotkey(
            Config config, String[] path, MultiKeyBind defaultValue, String[] togglePath) {
        return builder(config, KeyBindRef.TYPE)
                .path(path)
                .defaultValue(defaultValue)
                .registerHotkey(HotKeyUtils.getToggleHandler(config, togglePath));
    }
}
