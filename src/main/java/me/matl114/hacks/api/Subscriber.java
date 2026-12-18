package me.matl114.hacks.api;

public interface Subscriber {
    static final String REASON_BIND = "module binding";
    static final String REASON_LISTENER = "event listener";
    static final String REASON_VALIDATOR = "config validator";
    static final String REASON_UPDATE_LISTENER = "config update listener";
    static final String REASON_COMMAND = "command bootstrap";
    static final String REASON_CUSTOM = "custom wrapper";

    public void registerAll();

    public void unregisterAll();
}
