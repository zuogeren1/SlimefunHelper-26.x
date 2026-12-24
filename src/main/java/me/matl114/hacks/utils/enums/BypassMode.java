package me.matl114.hacks.utils.enums;

import me.matl114.managers.config.ConfigEnum;

public enum BypassMode implements ConfigEnum {
    NO_BYPASS,
    BYPASS_GRIM;

    public boolean hasAc() {
        return this != NO_BYPASS;
    }

    @Override
    public String getConfigEnumType() {
        return "bypass_mode";
    }
}
