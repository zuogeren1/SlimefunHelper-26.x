package me.matl114.hacks.api;

import java.util.LinkedHashSet;
import java.util.Set;
import me.matl114.managers.input.SimpleHotKey;

public class HotkeySubscriberImpl implements HotkeySubscriber {
    private final Set<SimpleHotKey> registeredHotkeys = new LinkedHashSet<>();

    @Override
    public void registerHotkey(SimpleHotKey register) {
        registeredHotkeys.add(register);
    }

    @Override
    public void registerAll() {}

    @Override
    public void unregisterAll() {
        registeredHotkeys.forEach(s -> s.setInputHandler(SimpleHotKey.InputHandler.EMPTY));
        registeredHotkeys.forEach(s -> s.setKeyCodeReference(null));
        registeredHotkeys.clear();
    }
}
