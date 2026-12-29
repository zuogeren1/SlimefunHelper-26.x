package me.matl114.hooks.impl.xaeroworldmap;

import me.matl114.hooks.interfaces.xaeroworldmap.MapRegion;
import me.matl114.hooks.interfaces.xaeroworldmap.MapRegionClickContext;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

public class RightClickRegionOption extends RightClickOption {
    private final MapRegionClickContext context;
    private final ResourceKey<Level> world;
    private final MapRegion region;

    public RightClickRegionOption(
            MapRegionClickContext context,
            ResourceKey<Level> world,
            MapRegion region,
            int index,
            IRightClickableElement target) {
        super(
                context.formatter.format(
                        "%d %d".formatted(region.minX(), region.minZ()),
                        "%d %d".formatted(region.maxX(), region.maxZ()),
                        String.valueOf(region.chunksX()),
                        String.valueOf(region.chunksZ())),
                index,
                target);
        this.context = context;
        this.world = world;
        this.region = region;
    }

    @Override
    public void onAction(Screen screen) {
        context.function.accept(world, region);
    }
}
