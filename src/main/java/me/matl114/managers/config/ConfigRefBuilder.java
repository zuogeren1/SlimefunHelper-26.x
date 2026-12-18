package me.matl114.managers.config;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.managers.input.SimpleHotKey;

/**
 * Builds a {@link Ref} at a config path: its default value, validators, update listeners, hotkey, and how it shows in
 * the config gui.
 */
public interface ConfigRefBuilder<T> {
    ConfigRefBuilder<T> path(String... path);

    ConfigRefBuilder<T> defaultValue(T val);

    ConfigRefBuilder<T> validator(Predicate<T> va);

    /** Adds an element validator; only for list refs, after the default value is set. */
    ConfigRefBuilder<T> listValidator(Predicate<String> va);

    ConfigRefBuilder<T> updateListener(Consumer<T> va);

    /** Binds a hotkey to the ref; only for {@code MultiKeyBind} refs. */
    ConfigRefBuilder<T> registerHotkey(SimpleHotKey.InputHandler handler);

    <W extends Ref<T>> ConfigRefBuilder<T> apply(Consumer<W> va);

    // for gui building

    /** Never shows the ref in the config gui. */
    ConfigRefBuilder<T> hideConfig();

    /** Always shows the ref in the config gui, dropping earlier show conditions. */
    ConfigRefBuilder<T> showConfig();

    /** Shows the ref in the config gui only while {@code supplier} holds, together with earlier conditions. */
    ConfigRefBuilder<T> show(BooleanSupplier supplier);

    ConfigRefBuilder<T> experimental();

    <W extends Ref<T>> W build();
}
