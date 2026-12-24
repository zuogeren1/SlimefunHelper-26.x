package me.matl114.hacks.api;

/** 整体反作弊预设，由 preset ac 子指令使用；单项预设由 ConfigPreset 直接遍历配置完成。 */
public enum ModulePreset {
    HACKING,
    VANILLA,
    AC_COMMON,
    AC_GRIM,
    AC_GRIM_LEGACY,
    AC_MATRIX,
    AC_VULCAN,
    ;

    public boolean hasAC() {
        return !(this == VANILLA || this == AC_VULCAN);
    }
}
