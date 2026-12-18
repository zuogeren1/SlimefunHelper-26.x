package me.matl114.hacks.utils.enums;

import me.matl114.managers.config.ConfigEnum;

public enum FakeBlockMode implements ConfigEnum {
    INV_SWAP,
    OFFHAND_SWAP,
    OVER_INTERACT;

    @Override
    public String getConfigEnumType() {
        return "fake_block_mode";
    }
}
