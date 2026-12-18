package me.matl114.hacks.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigSettingBuilderImpl;
import me.matl114.managers.config.ListRef;
import me.matl114.managers.config.Ref;
import me.matl114.managers.input.SimpleHotKey;

public class ConfigRefSubscriberImpl extends SubScriberImpl implements ConfigRefSubscriber {
    private final List<WrapperConfigRef<?>> registeredConfigRefs = new ArrayList<>();

    @Override
    public void registerAll() {}

    @Override
    public void unregisterAll() {
        registeredConfigRefs.forEach(s -> s.ref.removeUpdateListener(this::isOwner));
        registeredConfigRefs.forEach(s -> s.ref.removeValidator(this::isOwner));
        registeredConfigRefs.forEach(s -> {
            if (s.ref instanceof ListRef list) {
                list.removeElementValidator(this::isOwner);
            }
        });
        registeredConfigRefs.clear();
        clearReasons();
    }

    @Override
    public List<WrapperConfigRef<?>> getRegisteredConfigRefs() {
        return Collections.unmodifiableList(registeredConfigRefs);
    }

    private <T> void registerConfigWrapper(WrapperConfigRef<T> ref) {
        registeredConfigRefs.removeIf(ref::isSamePath);
        registeredConfigRefs.add(ref);
    }

    @Override
    public <T> RefBuilder<T> builder(Config config, Class<T> type) {
        return new RefBuilder<>(config, type);
    }

    /**
     * Marks the validators and update listeners it adds as owned by this subscriber, and registers the built ref as a
     * {@link WrapperConfigRef}.
     */
    public class RefBuilder<W> extends ConfigSettingBuilderImpl<W> {
        public RefBuilder(Config rootConfig, Class<W> clazz) {
            super(rootConfig, clazz);
        }

        private WrapperConfigRef<W> createWrapper() {
            WrapperConfigRef<W> wrapper = new WrapperConfigRef<>(getRef(), this.rootConfig, this.path);
            if (isHidden()) {
                wrapper.hideConfig();
            } else if (getShowPredicate() != null) {
                wrapper.addShowPredicate(getShowPredicate());
            }
            wrapper.experimental(isExperimental());
            return wrapper;
        }

        @Override
        public RefBuilder<W> path(String... path) {
            super.path(path);
            return this;
        }

        @Override
        public RefBuilder<W> defaultValue(W val) {
            super.defaultValue(val);
            return this;
        }

        @Override
        public RefBuilder<W> validator(Predicate<W> va) {
            super.validator(registerReason(va, REASON_VALIDATOR));
            return this;
        }

        @Override
        public RefBuilder<W> listValidator(Predicate<String> va) {
            super.listValidator(registerReason(va, REASON_VALIDATOR));
            return this;
        }

        @Override
        public RefBuilder<W> updateListener(Consumer<W> va) {
            super.updateListener(registerReason(va, REASON_UPDATE_LISTENER));
            return this;
        }

        @Override
        public RefBuilder<W> registerHotkey(SimpleHotKey.InputHandler handler) {
            super.registerHotkey(handler);
            return this;
        }

        @Override
        public <W1 extends Ref<W>> RefBuilder<W> apply(Consumer<W1> va) {
            super.apply(va);
            return this;
        }

        @Override
        public RefBuilder<W> hideConfig() {
            super.hideConfig();
            return this;
        }

        @Override
        public RefBuilder<W> showConfig() {
            super.showConfig();
            return this;
        }

        @Override
        public RefBuilder<W> show(BooleanSupplier supplier) {
            super.show(supplier);
            return this;
        }

        @Override
        public RefBuilder<W> experimental() {
            super.experimental();
            return this;
        }

        @Override
        public <W1 extends Ref<W>> W1 build() {
            W1 re = super.build();
            registerConfigWrapper(createWrapper());
            return re;
        }
    }
}
