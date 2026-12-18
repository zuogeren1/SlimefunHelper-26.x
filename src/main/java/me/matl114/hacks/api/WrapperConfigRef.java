package me.matl114.hacks.api;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.Ref;
import me.matl114.utils.config.AttrKeyValue;

// named consumer to mark who's owner
@Getter
@Setter
@Accessors(fluent = true)
public class WrapperConfigRef<T> {
    Ref<T> ref;
    static BooleanSupplier ALWAYS_TRUE = () -> true;
    static BooleanSupplier ALWAYS_FALSE = () -> false;
    BooleanSupplier showPredicate = ALWAYS_TRUE;
    Config config;
    String[] path;
    String keyName;

    @Getter
    boolean experimental = false;

    public WrapperConfigRef(Ref<T> ref, Config config, String[] path) {
        this.ref = Objects.requireNonNull(ref);
        this.path = path;
        this.config = config;
        this.keyName = String.join(".", path);
    }

    public boolean shouldShow() {
        return showPredicate.getAsBoolean();
    }

    public void hideConfig() {
        showPredicate = ALWAYS_FALSE;
    }

    public void showConfig() {
        showPredicate = ALWAYS_TRUE;
    }

    public void addShowPredicate(BooleanSupplier supplier) {
        if (showPredicate == ALWAYS_TRUE) {
            showPredicate = supplier;
        } else if (showPredicate == ALWAYS_FALSE) {
            return;
        } else {
            // capture the current predicate: reading the field inside the lambda would call itself
            BooleanSupplier previous = showPredicate;
            showPredicate = () -> previous.getAsBoolean() && supplier.getAsBoolean();
        }
    }

    public boolean isSamePath(WrapperConfigRef<?> ref) {
        return config == ref.config && Arrays.equals(path, ref.path);
    }

    public AttrKeyValue<T> createKeyValue() {
        return this.ref.createKeyValue(this.keyName);
    }
}
