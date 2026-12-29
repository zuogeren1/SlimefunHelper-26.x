package me.matl114.hooks.access;

import me.matl114.hooks.interfaces.xaeroworldmap.MapRegion;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public interface XaeroGuiMapAccess {

    public ResourceKey<Level> getRightClickDim();

    public int getRightClickX();

    public int getRightClickY();

    public int getRightClickZ();

    /** The chunks selected by dragging with the right button, one chunk for a plain click; null without selection. */
    @Nullable
    public MapRegion getSelectedRegion();
}
