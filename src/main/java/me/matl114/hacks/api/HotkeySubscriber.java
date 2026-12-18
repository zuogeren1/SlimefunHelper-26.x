package me.matl114.hacks.api;

import me.matl114.managers.input.SimpleHotKey;

public interface HotkeySubscriber extends Subscriber {
    public void registerHotkey(SimpleHotKey register);
}
