package me.matl114.mixins.versioned;

import me.matl114.versioned.accessors.GuiRenderStateLayerAccess;
import me.matl114.versioned.impl.DrawContextImpl;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderState.Node.class)
public abstract class GuiRenderStateLayerMixin implements GuiRenderStateLayerAccess {
    // add depth impl
    // 26.2: GuiRenderState$Node 的构造器带一个 Node 参数，@Inject 的 handler 必须一并声明
    @Inject(method = "<init>", at = @At(value = "RETURN"))
    private void onInit(GuiRenderState.Node node, CallbackInfo ci) {
        this.depthLevel = DrawContextImpl.getCurrentDepthLevel();
    }

    @Unique
    int depthLevel = 0;

    @Unique
    public int getDepth() {
        return depthLevel;
    }

    @Unique
    public void setDepth(int depth) {
        this.depthLevel = depth;
    }
}
