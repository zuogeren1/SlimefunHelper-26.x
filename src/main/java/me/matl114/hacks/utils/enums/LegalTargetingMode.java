package me.matl114.hacks.utils.enums;

import me.matl114.managers.config.ConfigEnum;

public enum LegalTargetingMode implements ConfigEnum {
    NONE,
    DELAY_MOVEMENT,
    MOVEMENT_POST,
    LEGACY_SLIENT_ROT;

    public boolean isMovement() {
        return this == LegalTargetingMode.DELAY_MOVEMENT || this == LegalTargetingMode.MOVEMENT_POST;
    }

    public boolean isLegal() {
        return this != NONE;
    }

    public boolean isLegacy() {
        return this == LegalTargetingMode.LEGACY_SLIENT_ROT;
    }

    @Override
    public String getConfigEnumType() {
        return "legal_targeting_mode";
    }
}
