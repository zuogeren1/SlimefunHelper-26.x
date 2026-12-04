package me.matl114.hacks.utils;


import java.util.function.BooleanSupplier;
import me.matl114.hacks.modules.task.ModuleSettings;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.input.SimpleHotKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/** State checks and adapters for creating hotkey input handlers. */
public class HotKeyUtils {

    private static final Minecraft mc = Minecraft.getInstance();

    /**
     * Returns whether a hotkey may run in the current screen state: no open screen is valid, while
     * an open screen is valid only when condition hotkeys are not disabled by module settings.
     */
    public static boolean isValidState() {
        if (ClientUtils.getScreen(mc) == null) {
            return true;
        }
        if (ModuleSettings.INSTANCE.shouldNotExecuteConditionHotkey()) {
            return false;
        }
        return true;
    }

    /**
     * Wraps a task in a handler that runs it only when {@link #isValidState()} is true. The handler
     * returns true after running the task and false when blocked.
     */
    public static SimpleHotKey.InputHandler wrapAsHandler(Runnable task) {
        return (ih, in) -> {
            if (isValidState()) {
                task.run();
                return true;
            }
            return false;
        };
    }

    /**
     * Wraps a boolean task in a handler that runs it only when {@link #isValidState()} is true. A
     * blocked handler returns false; otherwise its return value is the task's result.
     */
    public static SimpleHotKey.InputHandler wrapAsHandler(BooleanSupplier task) {
        return (ih, in) -> {
            if (isValidState()) {
                return task.getAsBoolean();
            }
            return false;
        };
    }

    public static boolean isValidNonInputState() {
        if (ClientUtils.getScreen(mc) == null) {
            return true;
        }
        if (!ModuleSettings.INSTANCE.hotkeyPolicy.get().isIn(ModuleSettings.HotkeyPolicy.RUN_IN_ALL_SCREEN)
                && ModuleSettings.INSTANCE.shouldNotExecuteInInput()) {
            return false;
        }
        return true;
    }

    /** Same as {@link #wrapAsHandler(Runnable)}, using {@link #isValidNonInputState()} as the gate. */
    public static SimpleHotKey.InputHandler asNonInputHandler(Runnable task) {
        return (ih, in) -> {
            if (isValidNonInputState()) {
                task.run();
                return true;
            }
            return false;
        };
    }

    /** Same as {@link #wrapAsHandler(BooleanSupplier)}, using {@link #isValidNonInputState()} as the gate. */
    public static SimpleHotKey.InputHandler asNonInputHandler(BooleanSupplier task) {
        return (ih, in) -> {
            if (isValidNonInputState()) {
                return task.getAsBoolean();
            }
            return false;
        };
    }

    /** Wraps a task without a screen-state check; the handler returns true after it runs. */
    public static SimpleHotKey.InputHandler asHandler(Runnable task) {
        return (ih, in) -> {
            task.run();
            return true;
        };
    }

    /** Wraps a boolean task without a screen-state check; the handler returns the task's result. */
    public static SimpleHotKey.InputHandler asHandler(BooleanSupplier task) {
        return (ih, in) -> task.getAsBoolean();
    }

    /** Creates a task that toggles {@code flagRef} and sends a toggle message for the joined path. */
    public static Runnable wrapFlagAsToggle(String[] path, FlagRef flagRef) {
        return wrapFlagAsToggle(String.join(".", path), flagRef);
    }

    /** Creates a task that toggles {@code flagRef} and sends a toggle message for {@code path}. */
    public static Runnable wrapFlagAsToggle(String path, FlagRef flagRef) {
        return () -> {
            boolean result = !flagRef.get();
            flagRef.set(result);
            ModuleSettings.INSTANCE.sendToggleMessage(path, result);
        };
    }

    /**
     * Resolves a boolean config flag at {@code path} and returns a task that toggles it and sends
     * the corresponding toggle message. The varargs path segments are joined with dots.
     */
    public static Runnable getToggleTask(Config config, String... path) {
        String commonPath = String.join(".", path);
        var flag = config.getBoolean(path);
        return HotKeyUtils.wrapFlagAsToggle(commonPath, flag);
    }

    /**
     * Creates a hotkey handler for toggling the config flag at {@code path}. It requires a player
     * and a valid screen state; after toggling, it returns the configured
     * {@code toggleKeysStopVanilla} value. Throws {@link IllegalArgumentException} if the flag is
     * absent.
     */
    public static SimpleHotKey.InputHandler getToggleHandler(Config config, String... path) {
        String commonPath = String.join(".", path);
        var flag = config.getBoolean(path);
        if (flag != null) {
            var toggleTask = HotKeyUtils.wrapFlagAsToggle(commonPath, flag);
            return (ih, m) -> {
                LocalPlayer player = m.getClient().player;
                if (player != null && HotKeyUtils.isValidState()) {
                    toggleTask.run();
                    return ModuleSettings.INSTANCE.toggleKeysStopVanilla.get();
                }
                return false;
            };
        } else {
            throw new IllegalArgumentException("No Flag for " + commonPath);
        }
    }
}
