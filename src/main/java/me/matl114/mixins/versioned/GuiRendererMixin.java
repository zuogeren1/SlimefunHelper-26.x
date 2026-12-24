package me.matl114.mixins.versioned;

import java.util.Comparator;
import me.matl114.versioned.accessors.GuiRendererAccess;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(GuiRenderer.class)
public abstract class GuiRendererMixin implements GuiRendererAccess {
    @Shadow
    @Final
    private static Comparator<GuiElementRenderState> ELEMENT_SORT_COMPARATOR;

    @Shadow
    @Final
    @Mutable
    private GuiRenderState renderState;

    @Shadow
    abstract void prepareItemElements();

    @Shadow
    abstract void prepareText();

    // 26.x has no vanilla frame counter; the detached frame id requested by the caller is kept here.
    @Unique
    private int slimefunhelper$detachedFrame;

    @Unique
    @Override
    public int getFrame() {
        return this.slimefunhelper$detachedFrame;
    }

    @Unique
    @Override
    public void prepareDetachedState(GuiRenderState detached, int frame) {
        this.slimefunhelper$detachedFrame = frame;
        this.renderState = detached;
        this.prepareItemElements();
        this.prepareText();
        detached.sortElements(ELEMENT_SORT_COMPARATOR);
    }
}
