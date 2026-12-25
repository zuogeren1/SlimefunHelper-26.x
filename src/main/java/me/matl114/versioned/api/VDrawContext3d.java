package me.matl114.versioned.api;

import com.mojang.blaze3d.vertex.PoseStack;
import me.matl114.versioned.impl.DrawContext3dImpl;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Collects GUI elements drawn onto a world-facing plane. */
public interface VDrawContext3d {
    static DrawContext3dImpl createDrawContext(PoseStack matrices) {
        return new DrawContext3dImpl(matrices);
    }

    public void render();

    public GuiGraphicsExtractor cast();
}
