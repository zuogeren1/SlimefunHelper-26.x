package me.matl114.hacks.utils.enums;

import me.matl114.managers.config.ConfigEnum;

public enum LegalInteractMode implements ConfigEnum {
    NONE,
    MOVEMENT_POST,
    DELAY_MOVEMENT,
    LEGACY_SLIENT_ROT;
    ;

    @Override
    public String getConfigEnumType() {
        return "legal_interact_mode";
    }

    public boolean canMultiRotPlace() {
        return this == NONE || this == LEGACY_SLIENT_ROT;
    }
}
