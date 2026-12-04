package me.matl114.hacks.modules.extra;

import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;

/** Scales the client tick rate like /tick rate does for the server: multiplier 20 gives 2.5 ms per tick. */
public class Timer extends BaseModule {
    public static Timer INSTANCE;

    public Timer() {
        super("Timer");
        INSTANCE = this;
        bindFlag(enable);
    }

    public final ModulePath root = makePath(Configs.EXTRA_CONFIG, "other.timer");

    public final FlagRef enable = flagBuilder(root.addEnable()).build();

    public final KeyBindRef hotkey =
            toggleHotkey(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    public final DoubleRef multiplier = doubleBuilder(root.add("multiplier"))
            .defaultValue(1.0)
            .validator(Configs.doubleRange(0.05D, 100.0D))
            .build();

    /** Applied to MinecraftClient#getTickTargetMillis. */
    public float modifyMillisPerTick(float millis) {
        if (!enable.get()) {
            return millis;
        }
        double value = multiplier.get();
        return value > 0.0D ? (float) (millis / value) : millis;
    }
}
