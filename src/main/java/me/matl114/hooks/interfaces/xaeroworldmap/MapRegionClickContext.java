package me.matl114.hooks.interfaces.xaeroworldmap;

import java.util.List;
import java.util.function.BiConsumer;
import me.matl114.hacks.utils.config.StringFormat;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** An entry of the world map right click menu that acts on the selected region, see {@link MapClickContext}. */
public class MapRegionClickContext {
    public StringFormat formatter;
    public BiConsumer<ResourceKey<Level>, MapRegion> function;

    /** {@code format} may use {from}, {to} (block corners "x z") and {width}, {height} (in chunks). */
    public MapRegionClickContext(String format, BiConsumer<ResourceKey<Level>, MapRegion> function) {
        this.formatter = new StringFormat(List.of("from", "to", "width", "height"), format);
        this.function = function;
    }
}
