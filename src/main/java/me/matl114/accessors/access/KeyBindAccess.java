package me.matl114.accessors.access;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;

public interface KeyBindAccess {
    public void resetKeyState();

    InputConstants.Key getBoundKey();

    static KeyBindAccess of(KeyMapping keyBinding) {
        return (KeyBindAccess) keyBinding;
    }
}
