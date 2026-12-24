package me.matl114.versioned.accessors;

import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

public interface GuiRendererAccess {
    /**
     * Prepares a detached state on a renderer owned by the mod: resolves items and glyphs and sorts the element
     * layers without running the screen render pass.
     */
    public void prepareDetachedState(GuiRenderState detached, int frame);

    public int getFrame();

    public static GuiRendererAccess of(GuiRenderer renderer) {
        return (GuiRendererAccess) renderer;
    }
}
