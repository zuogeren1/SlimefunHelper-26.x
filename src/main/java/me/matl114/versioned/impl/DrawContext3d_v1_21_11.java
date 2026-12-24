package me.matl114.versioned.impl;

import com.mojang.blaze3d.vertex.PoseStack;
import me.matl114.versioned.api.VDrawContext3d;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

/**
 * Records GUI elements for a world-facing drawing plane.
 *
 * <p>26.x GUI drawing is state based: a {@link GuiGraphicsExtractor} fills a {@link GuiRenderState}, which the GUI
 * renderer later turns into draw calls. The host version keeps the same extractor API, so the collector can reuse it
 * directly; the final world-plane pass is intentionally left to the caller-visible renderer implementation.
 */
public final class DrawContext3d_v1_21_11 implements VDrawContext3d {
    private final GuiRenderState state = new GuiRenderState();
    private final GuiGraphicsExtractor extractor;
    private final PoseStack worldMatrices;

    public DrawContext3d_v1_21_11(PoseStack matrices) {
        this.worldMatrices = matrices;
        this.extractor = new GuiGraphicsExtractor(Minecraft.getInstance(), state, 0, 0);
        float centerX = Minecraft.getInstance().getWindow().getGuiScaledWidth() / 2.0F;
        float centerY = Minecraft.getInstance().getWindow().getGuiScaledHeight() / 2.0F;
        this.extractor.pose().translate(centerX, centerY);
    }

    @Override
    public GuiGraphicsExtractor cast() {
        return this.extractor;
    }

    @Override
    public void render() {
        this.state.reset();
    }

    public PoseStack worldMatrices() {
        return this.worldMatrices;
    }
}
