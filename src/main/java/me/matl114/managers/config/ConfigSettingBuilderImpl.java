package me.matl114.managers.config;

import com.google.common.base.Preconditions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import me.matl114.managers.api.AutoRegisterType;
import me.matl114.managers.input.IHotKey;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.managers.input.SimpleInputManager;

public class ConfigSettingBuilderImpl<T> implements ConfigRefBuilder<T> {
    protected final Config rootConfig;

    public ConfigSettingBuilderImpl(Config rootConfig, Class<T> clazz) {
        this.clazz = clazz;
        this.rootConfig = rootConfig;
        AutoRegisterType.registerClassSupport(clazz);
    }

    protected final Class<T> clazz;
    protected String[] path;
    protected Ref<T> ref;

    @Nullable
    protected Optional<T> defaultValue;

    Runnable postTask;

    private static final BooleanSupplier HIDDEN = () -> false;
    // null: always shown; HIDDEN: never shown
    @Nullable
    private BooleanSupplier showPredicate;

    private boolean experimental = false;

    /** Whether the built ref is never shown in the config gui. */
    protected boolean isHidden() {
        return showPredicate == HIDDEN;
    }

    /** The condition to show the built ref in the config gui; null when always shown. */
    @Nullable
    protected BooleanSupplier getShowPredicate() {
        return isHidden() ? null : showPredicate;
    }

    protected boolean isExperimental() {
        return experimental;
    }

    protected Ref<T> getRef() {
        Preconditions.checkNotNull(ref);
        return ref;
    }

    public ConfigSettingBuilderImpl<T> path(String... path) {
        this.path = path;
        this.rootConfig.visitPath(String.join(".", path));
        return this;
    }

    public ConfigSettingBuilderImpl<T> defaultValue(T val) {
        this.defaultValue = Optional.ofNullable(val);
        if (ref != null) {
            var instance = Refs.wrapInstance(val);
            if (!instance.isSameTypeWith(ref)) {
                ref = null;
            }
        }
        if (ref == null) {
            var instance = Refs.wrapInstance(val);
            ref = (Ref<T>) rootConfig.getOrCreate(instance, path);
            if (ref == instance) {
                rootConfig.markForSave();
            }
        }
        ref.setDefaultValue(val);
        return this;
    }

    public ConfigSettingBuilderImpl<T> validator(Predicate<T> va) {

        addPost(() -> {
            // validate default value
            Preconditions.checkArgument(
                    va.test(this.defaultValue.orElse(null)),
                    "config default value validation failure: %s",
                    String.join(".", this.path));
            // validate current value
            if (!va.test(getRef().getValue())) {
                getRef().setValue(this.defaultValue.orElse(null));
            }
            getRef().addValidator(va);
        });
        return this;
    }

    public ConfigSettingBuilderImpl<T> listValidator(Predicate<String> va) {
        // deferred like the other options, so it works before defaultValue is called
        addPost(() -> {
            if (getRef() instanceof ListRef lsR) {
                lsR.addElementValidator(va);
                // drop invalid elements already in the list, like validator resets an invalid value
                List<String> current = lsR.get();
                if (!current.stream().allMatch(va)) {
                    lsR.set(new ArrayList<>(current.stream().filter(va).toList()));
                }
            } else {
                throw new UnsupportedOperationException("Not a list");
            }
        });
        return this;
    }

    public ConfigSettingBuilderImpl<T> hideConfig() {
        showPredicate = HIDDEN;
        return this;
    }

    public ConfigSettingBuilderImpl<T> showConfig() {
        showPredicate = null;
        return this;
    }

    public ConfigSettingBuilderImpl<T> show(BooleanSupplier supplier) {
        if (showPredicate == null) {
            showPredicate = supplier;
        } else if (showPredicate != HIDDEN) {
            BooleanSupplier previous = showPredicate;
            showPredicate = () -> previous.getAsBoolean() && supplier.getAsBoolean();
        }
        return this;
    }

    public ConfigSettingBuilderImpl<T> experimental() {
        experimental = true;
        return this;
    }

    public ConfigSettingBuilderImpl<T> updateListener(Consumer<T> va) {
        addPost(() -> {
            getRef().addUpdateListenerWithUpdate(va);
        });
        return this;
    }

    public ConfigSettingBuilderImpl<T> registerHotkey(SimpleHotKey.InputHandler handler) {
        if (clazz == MultiKeyBind.class) {
            String pathHotkey = String.join(".", this.path);
            addPost(() -> {
                IHotKey hotKey = SimpleInputManager.getInstance().getHotkey(pathHotkey);
                SimpleHotKey hotkey1;
                KeyBindRef keyBind = (KeyBindRef) getRef();
                if (hotKey instanceof SimpleHotKey simple) {
                    // keep track, and
                    hotkey1 = simple;
                } else {
                    // register here
                    MultiKeyBind defaultKeyBind = this.defaultValue == null
                            ? new MultiKeyBind("")
                            : (MultiKeyBind) this.defaultValue.orElse(null);
                    hotkey1 = new SimpleHotKey(path, defaultKeyBind);
                    SimpleInputManager.getInstance().registerHotKeys(hotkey1);
                }
                hotkey1.setInputHandler(handler);
                hotkey1.setKeyCodeReference(keyBind);
            });
            return this;

        } else {
            throw new IllegalArgumentException("Not a hotkey");
        }
    }

    public <W extends Ref<T>> ConfigSettingBuilderImpl<T> apply(Consumer<W> va) {
        addPost(() -> {
            va.accept((W) Objects.requireNonNull(getRef()));
        });
        return this;
    }

    public <W extends Ref<T>> W build() {
        Objects.requireNonNull(defaultValue);
        var ref1 = (W) Objects.requireNonNull(getRef());
        ref1.setConfigReference(rootConfig);
        if (postTask != null) {
            postTask.run();
        }
        return ref1;
    }

    protected void addPost(Runnable runnable) {
        if (postTask == null) {
            postTask = runnable;
        } else {
            Runnable currentPost = postTask;
            postTask = () -> {
                currentPost.run();
                runnable.run();
            };
        }
    }
}
