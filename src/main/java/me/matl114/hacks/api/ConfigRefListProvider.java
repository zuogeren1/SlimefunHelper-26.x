package me.matl114.hacks.api;

import java.util.List;

public interface ConfigRefListProvider {
    public List<WrapperConfigRef<?>> getEditableConfig();

    public boolean hasEditableConfig();

    default boolean shouldShowInGui() {
        return hasEditableConfig();
    }
}
