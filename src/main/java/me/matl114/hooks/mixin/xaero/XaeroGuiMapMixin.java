package me.matl114.hooks.mixin.xaero;

import lombok.AccessLevel;
import lombok.Getter;
import me.matl114.hooks.access.XaeroGuiMapAccess;
import me.matl114.hooks.interfaces.xaeroworldmap.MapRegion;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import xaero.map.gui.GuiMap;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.MapTileSelection;

@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(GuiMap.class)
@Getter
public abstract class XaeroGuiMapMixin implements IRightClickableElement, XaeroGuiMapAccess {
    @Shadow
    private ResourceKey<Level> rightClickDim;

    @Shadow(remap = false)
    private int rightClickX;

    @Shadow(remap = false)
    private int rightClickY;

    @Shadow(remap = false)
    private int rightClickZ;

    @Shadow(remap = false)
    @Getter(AccessLevel.NONE)
    private MapTileSelection mapTileSelection;

    @Override
    public MapRegion getSelectedRegion() {
        MapTileSelection selection = mapTileSelection;
        return selection == null
                ? null
                : new MapRegion(selection.getLeft(), selection.getTop(), selection.getRight(), selection.getBottom());
    }
}
