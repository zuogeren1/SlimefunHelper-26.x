package me.matl114.versioned.impl;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
//#if MC < 260400
import com.mojang.blaze3d.systems.ScissorState;
//#endif
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import me.matl114.events.RenderListener;
import me.matl114.utils.Debug;
import me.matl114.versioned.accessors.GuiRendererAccess;
import me.matl114.versioned.api.VDrawContext3d;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.GuiPipeline;
//#else
import net.minecraft.client.renderer.RenderPipelines;
//#endif
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
//#if MC >= 260400
//$$ import com.mojang.blaze3d.pipeline.RenderPipeline;
//$$ import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
//$$ import com.mojang.renderpearl.api.commands.RenderPass;
//$$ import com.mojang.renderpearl.api.textures.AddressMode;
//$$ import com.mojang.renderpearl.api.textures.FilterMode;
//$$ import com.mojang.renderpearl.api.textures.GpuSampler;
//$$ import net.minecraft.client.renderer.RenderPassLayouts;
//$$ import net.minecraft.client.renderer.StagedVertexBuffer;
//#elseif MC >= 260300
//$$ import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
//$$ import com.mojang.renderpearl.api.commands.RenderPass;
//$$ import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//$$ import com.mojang.renderpearl.api.textures.AddressMode;
//$$ import com.mojang.renderpearl.api.textures.FilterMode;
//$$ import com.mojang.renderpearl.api.textures.GpuSampler;
//$$ import java.util.Optional;
//$$ import net.minecraft.client.renderer.StagedVertexBuffer;
//#elseif MC >= 260200
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Optional;
import net.minecraft.client.renderer.StagedVertexBuffer;
//#else
//$$ import com.mojang.blaze3d.buffers.GpuBuffer;
//$$ import com.mojang.blaze3d.buffers.GpuBufferSlice;
//$$ import com.mojang.blaze3d.pipeline.RenderPipeline;
//$$ import com.mojang.blaze3d.systems.RenderPass;
//$$ import com.mojang.blaze3d.textures.AddressMode;
//$$ import com.mojang.blaze3d.textures.FilterMode;
//$$ import com.mojang.blaze3d.textures.GpuSampler;
//$$ import com.mojang.blaze3d.textures.GpuTextureView;
//$$ import com.mojang.blaze3d.vertex.BufferBuilder;
//$$ import com.mojang.blaze3d.vertex.ByteBufferBuilder;
//$$ import com.mojang.blaze3d.vertex.MeshData;
//$$ import com.mojang.blaze3d.vertex.VertexFormat;
//$$ import java.util.OptionalInt;
//$$ import net.minecraft.client.renderer.SubmitNodeStorage;
//$$ import org.joml.Vector3f;
//$$ import org.joml.Vector4f;
//#endif

/**
 * Records GUI elements for a world-facing plane and renders them right before the screen GUI pass.
 *
 * <p>During world feature submission vanilla has not yet rasterized terrain or flushed its own feature collector, and
 * {@code GuiItemAtlas} invokes {@code FeatureRenderDispatcher} while overriding {@code RenderSystem} state. Queuing
 * each plane here and flushing in {@code GameRendererEvents} keeps world rendering intact, guarantees 3D panels appear
 * beneath screen UI, and lets all planes in a frame share one detached {@code GuiRenderer} item atlas.
 *
 * <p>Limitations: {@code PictureInPictureRenderState} is ignored and screen-space scissor rectangles are not applied
 * because a screen scissor cannot describe a rotated rectangle in world space.
 */
public final class DrawContext3dImpl implements VDrawContext3d {
    private record PendingPlane(
            GuiRenderState state, Matrix4f planeMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix) {}

    private static final List<PendingPlane> PENDING = new ArrayList<>();
    private static @Nullable GuiRenderer planeRenderer;
    private static @Nullable ProjectionMatrixBuffer projectionBuffer;
    private static boolean reportedFailure;
    //#if MC >= 260200
    private static @Nullable StagedVertexBuffer planeBuffer;
    //#endif

    private final GuiRenderState state = new GuiRenderState();
    private final GuiGraphicsExtractor extractor;
    private final Matrix4f planeMatrix;

    public DrawContext3dImpl(PoseStack matrices) {
        Minecraft client = Minecraft.getInstance();
        this.extractor = new GuiGraphicsExtractor(client, this.state, 0, 0);
        // Tooltips are positioned against the window size, so the plane origin is recorded at the window center.
        float centerX = client.getWindow().getGuiScaledWidth() / 2.0F;
        float centerY = client.getWindow().getGuiScaledHeight() / 2.0F;
        this.extractor.pose().translate(centerX, centerY);
        this.planeMatrix = new Matrix4f(matrices.last().pose()).translate(-centerX, -centerY, 0.0F);
    }

    @Override
    public GuiGraphicsExtractor cast() {
        return this.extractor;
    }

    @Override
    public void render() {
        //#if MC >= 260400
        //$$ this.extractor.extractDeferredElements();
        //#else
        this.extractor.extractDeferredElements(0, 0, 0.0F);
        //#endif
        Matrix4f view = RenderListener.getWorldModelViewMatrix();
        Matrix4f proj = RenderListener.getWorldProjectionMatrix();
        if (view == null || proj == null) {
            this.state.reset();
            return;
        }
        PENDING.add(new PendingPlane(this.state, new Matrix4f(this.planeMatrix), new Matrix4f(view), new Matrix4f(proj)));
    }

    public static void flush(GpuBufferSlice noFogBuffer) {
        if (PENDING.isEmpty()) {
            return;
        }
        List<PendingPlane> frame = new ArrayList<>(PENDING);
        PENDING.clear();
        Minecraft client = Minecraft.getInstance();
        GpuBufferSlice prevFog = RenderSystem.getShaderFog();
        //#if MC >= 260400
        //$$ // scissor 是每个 RenderPass 自己的状态：新开的 pass 默认裁剪范围就是整个目标区域，
        //$$ // 关闭后也不会改动调用方所在 pass 的裁剪矩形，因此无需保存或恢复全局 scissor。
        //#else
        ScissorState scissor = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean scissorWasEnabled = scissor.enabled();
        RenderSystem.disableScissorForRenderTypeDraws();
        //#endif
        RenderSystem.setShaderFog(noFogBuffer);
        try {
            for (PendingPlane plane : frame) {
                try {
                    renderPlane(client, plane);
                } catch (RuntimeException failure) {
                    if (!reportedFailure) {
                        reportedFailure = true;
                        Debug.info("DrawContext3d: world GUI plane render failed", failure);
                    }
                } finally {
                    plane.state().reset();
                }
            }
            if (planeRenderer != null) {
                planeRenderer.endFrame();
            }
        } finally {
            RenderSystem.setShaderFog(prevFog);
            //#if MC < 260400
            if (scissorWasEnabled) {
                RenderSystem.enableScissorForRenderTypeDraws(
                        scissor.x(), scissor.y(), scissor.width(), scissor.height());
            }
            //#endif
        }
    }

    private static void renderPlane(Minecraft client, PendingPlane plane) {
        prepareElements(client, plane.state());
        drawElements(client, plane);
    }

    /** Item preparation renders into the detached item atlas and temporarily replaces RenderSystem state. */
    private static void prepareElements(Minecraft client, GuiRenderState state) {
        GpuBufferSlice projection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType projectionType = RenderSystem.getProjectionType();
        GpuBufferSlice lights = RenderSystem.getShaderLights();
        //#if MC < 260300
        //$$ GpuTextureView colorOverride = RenderSystem.outputColorTextureOverride;
        //$$ GpuTextureView depthOverride = RenderSystem.outputDepthTextureOverride;
        //#endif
        RenderSystem.getModelViewStack().pushMatrix().identity();
        try {
            GuiRendererAccess.of(getPlaneRenderer(client)).prepareDetachedState(state, 0);
        } finally {
            RenderSystem.getModelViewStack().popMatrix();
            //#if MC < 260300
            //$$ RenderSystem.outputColorTextureOverride = colorOverride;
            //$$ RenderSystem.outputDepthTextureOverride = depthOverride;
            //#endif
            RenderSystem.setShaderLights(lights);
            RenderSystem.setProjectionMatrix(projection, projectionType);
        }
    }

    private static GuiRenderer getPlaneRenderer(Minecraft client) {
        if (planeRenderer == null) {
            //#if MC >= 260200
            planeRenderer = new GuiRenderer(
                    new GuiRenderState(), client.gameRenderer.featureRenderDispatcher(), List.of());
            //#else
            //$$ planeRenderer = new GuiRenderer(
            //$$         new GuiRenderState(),
            //$$         client.renderBuffers().bufferSource(),
            //$$         new SubmitNodeStorage(),
            //$$         client.gameRenderer.getFeatureRenderDispatcher(),
            //$$         List.of());
            //#endif
        }
        return planeRenderer;
    }

    private static ProjectionMatrixBuffer getProjectionBuffer() {
        if (projectionBuffer == null) {
            projectionBuffer = new ProjectionMatrixBuffer("gui_plane_world");
        }
        return projectionBuffer;
    }

    private static void drawElements(Minecraft client, PendingPlane plane) {
        RenderTarget target =
                //#if MC >= 260200
                client.gameRenderer.mainRenderTarget();
                //#else
                //$$ client.getMainRenderTarget();
                //#endif
        if (target == null) {
            return;
        }
        GpuBufferSlice prevProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType prevProjectionType = RenderSystem.getProjectionType();
        RenderSystem.setProjectionMatrix(
                getProjectionBuffer().getBuffer(plane.projectionMatrix()), ProjectionType.PERSPECTIVE);
        try {
            Matrix4f modelView = new Matrix4f(plane.viewMatrix()).mul(plane.planeMatrix());
            //#if MC >= 260200
            GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(modelView);
            drawElementsStaged(target, plane.state(), transforms);
            //#else
            //$$ GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
            //$$         .writeTransform(modelView, new Vector4f(1.0F, 1.0F, 1.0F, 1.0F), new Vector3f(), new Matrix4f());
            //$$ drawElementsLegacy(target, plane.state(), transforms);
            //#endif
        } finally {
            RenderSystem.setProjectionMatrix(prevProjection, prevProjectionType);
        }
    }

    //#if MC >= 260200
    private record PlaneDraw(StagedVertexBuffer.Draw draw, RenderPipeline pipeline, TextureSetup textures) {}

    private static void drawElementsStaged(RenderTarget target, GuiRenderState state, GpuBufferSlice transforms) {
        if (planeBuffer == null) {
            planeBuffer = new StagedVertexBuffer(() -> "GUI plane in world", 16384);
        }
        List<PlaneDraw> draws = new ArrayList<>();
        RenderPipeline[] prevPipeline = new RenderPipeline[1];
        TextureSetup[] prevTextures = new TextureSetup[1];
        StagedVertexBuffer.Draw[] prevDraw = new StagedVertexBuffer.Draw[1];

        state.forEachElement(
                element -> {
                    //#if MC >= 260400
                    //$$ RenderPipeline pipeline = element.pipeline().pipeline();
                    //#else
                    RenderPipeline pipeline = element.pipeline();
                    //#endif
                    TextureSetup textures = element.textureSetup();
                    if (prevDraw[0] == null || pipeline != prevPipeline[0] || !textures.equals(prevTextures[0])) {
                        prevPipeline[0] = pipeline;
                        prevTextures[0] = textures;
                        prevDraw[0] = planeBuffer.appendDraw(
                                pipeline.getVertexFormatBinding(0), pipeline.getPrimitiveTopology());
                        draws.add(new PlaneDraw(prevDraw[0], pipeline, textures));
                    }
                    element.buildVertices(planeBuffer.getVertexBuilder(prevDraw[0]));
                },
                GuiRenderState.TraverseRange.ALL);

        if (draws.isEmpty()) {
            return;
        }
        //#if MC >= 260300
        //$$ for (PlaneDraw draw : draws) {
        //$$     planeBuffer.requestIndexCount(draw.draw());
        //$$ }
        //#endif
        planeBuffer.upload();
        //#if MC >= 260300
        //$$ RenderSystem.resizeAllAutoStorageIndexBuffers();
        //#endif
        try (RenderPass pass = RenderSystem.getDevice()
                .createCommandEncoder()
                //#if MC >= 260400
                //$$ .createRenderPass(
                //$$         () -> "GUI plane in world",
                //$$         RenderPassLayouts.COLOR_ONLY,
                //$$         target.getColorTextureView())) {
                //#else
                .createRenderPass(() -> "GUI plane in world", target.getColorTextureView(), Optional.empty())) {
                //#endif
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            for (PlaneDraw draw : draws) {
                StagedVertexBuffer.ExecuteInfo info = planeBuffer.getExecuteInfo(draw.draw());
                if (info == null) {
                    continue;
                }
                //#if MC >= 260400
                //$$ pass.setPipeline(RenderSystem.getCompiledPipeline(draw.pipeline(), pass.activeSubpass()));
                //#elseif MC >= 260300
                //$$ pass.setPipeline(RenderSystem.getCompiledPipeline(draw.pipeline()));
                //#else
                pass.setPipeline(draw.pipeline());
                //#endif
                pass.setVertexBuffer(0, info.vertexBuffer().slice());
                bindTextures(pass, draw.pipeline(), draw.textures());
                pass.setIndexBuffer(info.indexBuffer(), info.indexType());
                pass.drawIndexed(info.indexCount(), 1, info.firstIndex(), info.baseVertex(), 0);
            }
        } finally {
            planeBuffer.endDraw();
            planeBuffer.endFrame();
        }
    }
    //#else
    //$$ private static final class LegacyBatch {
    //$$     @Nullable RenderPipeline pipeline;
    //$$     @Nullable TextureSetup textures;
    //$$     @Nullable ByteBufferBuilder allocator;
    //$$     @Nullable BufferBuilder builder;
    //$$ }
    //$$
    //$$ private static void drawElementsLegacy(RenderTarget target, GuiRenderState state, GpuBufferSlice transforms) {
    //$$     LegacyBatch batch = new LegacyBatch();
    //$$     try {
    //$$         state.forEachElement(
    //$$                 element -> {
    //$$                     RenderPipeline pipeline = element.pipeline();
    //$$                     TextureSetup textures = element.textureSetup();
    //$$                     if (batch.builder == null || pipeline != batch.pipeline || !textures.equals(batch.textures)) {
    //$$                         flushLegacyBatch(target, transforms, batch);
    //$$                         batch.pipeline = pipeline;
    //$$                         batch.textures = textures;
    //$$                         batch.allocator = new ByteBufferBuilder(4096);
    //$$                         batch.builder = new BufferBuilder(
    //$$                                 batch.allocator, pipeline.getVertexFormatMode(), pipeline.getVertexFormat());
    //$$                     }
    //$$                     element.buildVertices(batch.builder);
    //$$                 },
    //$$                 GuiRenderState.TraverseRange.ALL);
    //$$         flushLegacyBatch(target, transforms, batch);
    //$$     } finally {
    //$$         if (batch.allocator != null) {
    //$$             batch.allocator.close();
    //$$             batch.allocator = null;
    //$$         }
    //$$         batch.builder = null;
    //$$     }
    //$$ }
    //$$
    //$$ private static void flushLegacyBatch(RenderTarget target, GpuBufferSlice transforms, LegacyBatch batch) {
    //$$     if (batch.builder == null || batch.pipeline == null || batch.textures == null) {
    //$$         return;
    //$$     }
    //$$     MeshData built = batch.builder.build();
    //$$     batch.builder = null;
    //$$     ByteBufferBuilder allocator = batch.allocator;
    //$$     batch.allocator = null;
    //$$     if (built == null) {
    //$$         if (allocator != null) {
    //$$             allocator.close();
    //$$         }
    //$$         return;
    //$$     }
    //$$     try (built) {
    //$$         MeshData.DrawState parameters = built.drawState();
    //$$         GpuBuffer vertices = parameters.format().uploadImmediateVertexBuffer(built.vertexBuffer());
    //$$         RenderSystem.AutoStorageIndexBuffer sequential = RenderSystem.getSequentialBuffer(parameters.mode());
    //$$         GpuBuffer indices = sequential.getBuffer(parameters.indexCount());
    //$$         try (RenderPass pass = RenderSystem.getDevice()
    //$$                 .createCommandEncoder()
    //$$                 .createRenderPass(
    //$$                         () -> "GUI plane in world", target.getColorTextureView(), OptionalInt.empty())) {
    //$$             pass.setPipeline(batch.pipeline);
    //$$             RenderSystem.bindDefaultUniforms(pass);
    //$$             pass.setUniform("DynamicTransforms", transforms);
    //$$             bindTextures(pass, batch.pipeline, batch.textures);
    //$$             pass.setVertexBuffer(0, vertices);
    //$$             pass.setIndexBuffer(indices, sequential.type());
    //$$             pass.drawIndexed(0, 0, parameters.indexCount(), 1);
    //$$         }
    //$$     } finally {
    //$$         if (allocator != null) {
    //$$             allocator.close();
    //$$         }
    //$$     }
    //$$ }
    //#endif

    private static void bindTextures(RenderPass pass, RenderPipeline pipeline, TextureSetup textures) {
        if (textures.texure0() != null) {
            // Item atlas slots are sized for GUI scale rather than world-plane size; linear minifying prevents shimmer.
            //#if MC >= 260400
            //$$ GpuSampler sampler = pipeline == GuiPipeline.TEXTURED_PREMULTIPLIED_ALPHA.pipeline()
            //$$         ? RenderSystem.getSamplerCache()
            //$$                 .getSampler(
            //$$                         AddressMode.CLAMP_TO_EDGE,
            //$$                         AddressMode.CLAMP_TO_EDGE,
            //$$                         FilterMode.LINEAR,
            //$$                         FilterMode.NEAREST,
            //$$                         false)
            //$$         : textures.sampler0();
            //#else
            GpuSampler sampler = pipeline == RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA
                    ? RenderSystem.getSamplerCache()
                            .getSampler(
                                    AddressMode.CLAMP_TO_EDGE,
                                    AddressMode.CLAMP_TO_EDGE,
                                    FilterMode.LINEAR,
                                    FilterMode.NEAREST,
                                    false)
                    : textures.sampler0();
            //#endif
            //#if MC >= 260300
            //$$ pass.setUniform("Sampler0", textures.texure0(), sampler);
            //#else
            pass.bindTexture("Sampler0", textures.texure0(), sampler);
            //#endif
        }
        if (textures.texure1() != null) {
            //#if MC >= 260300
            //$$ pass.setUniform("Sampler1", textures.texure1(), textures.sampler1());
            //#else
            pass.bindTexture("Sampler1", textures.texure1(), textures.sampler1());
            //#endif
        }
        if (textures.texure2() != null) {
            //#if MC >= 260300
            //$$ pass.setUniform("Sampler2", textures.texure2(), textures.sampler2());
            //#else
            pass.bindTexture("Sampler2", textures.texure2(), textures.sampler2());
            //#endif
        }
    }
}
