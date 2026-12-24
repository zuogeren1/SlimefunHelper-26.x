package me.matl114.versioned.api;

import com.mojang.blaze3d.vertex.PoseStack;
import me.matl114.versioned.impl.DrawContext3d_v1_21_11;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Collects GUI elements drawn onto a world-facing plane. */
public interface VDrawContext3d {
    static DrawContext3d_v1_21_11 createDrawContext(PoseStack matrices) {
        return new DrawContext3d_v1_21_11(matrices);
    }

    public void render();

    public GuiGraphicsExtractor cast();
}
