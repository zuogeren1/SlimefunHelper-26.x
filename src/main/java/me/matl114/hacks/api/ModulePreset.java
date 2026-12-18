package me.matl114.hacks.api;

public enum ModulePreset {
    HACKING,
    VANILLA,
    AC_COMMON,
    AC_GRIM,
    AC_GRIM_LEGACY,
    AC_MATRIX,
    AC_VULCAN,
    ENABLE_AIRPLACE,
    DISABLE_AIRPLACE,
    ENABLE_NOSWINGPLACE,
    DISABLE_NOSWINGPLACE,
    ENABLE_MULTITASK,
    DISABLE_MULTITASK,
    ENABLE_NOSWINGMINE,
    DISABLE_NOSWINGMINE,
    ;

    public boolean hasAC() {
        return !(this == VANILLA || this == AC_VULCAN);
    }

    public boolean getAirplace(boolean defaultValue) {
        return switch (this) {
            case ENABLE_AIRPLACE -> true;
            case DISABLE_AIRPLACE -> false;
            default -> defaultValue;
        };
    }

    public boolean isAirplacePreset() {
        return this == ENABLE_AIRPLACE || this == DISABLE_AIRPLACE;
    }

    public boolean getSwingPlace(boolean defaultValue) {
        return switch (this) {
            case ENABLE_NOSWINGPLACE -> false;
            case DISABLE_NOSWINGPLACE -> true;
            default -> defaultValue;
        };
    }

    public boolean isSwingPlacePreset() {
        return this == ENABLE_NOSWINGPLACE || this == DISABLE_NOSWINGPLACE;
    }

    public boolean getSwingMine(boolean defaultValue) {
        return switch (this) {
            case ENABLE_NOSWINGMINE -> false;
            case DISABLE_NOSWINGMINE -> true;
            default -> defaultValue;
        };
    }

    public boolean isSwingMinePreset() {
        return this == ENABLE_NOSWINGMINE || this == DISABLE_NOSWINGMINE;
    }

    public boolean getEatingAbort(boolean defaultValue) {
        return switch (this) {
            case ENABLE_MULTITASK -> false;
            case DISABLE_MULTITASK -> true;
            default -> defaultValue;
        };
    }

    public boolean isMultitaskPreset() {
        return this == ENABLE_MULTITASK || this == DISABLE_MULTITASK;
    }

    public boolean isOptionPreset() {
        return isAirplacePreset() || isSwingPlacePreset() || isMultitaskPreset() || isSwingMinePreset();
    }

    /** 整体反作弊预设（非单项开关预设），由 preset ac 子指令使用。 */
    public boolean isACPreset() {
        return !isOptionPreset();
    }
}
