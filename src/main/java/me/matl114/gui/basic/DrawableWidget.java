package me.matl114.gui.basic;

import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.managers.input.KeyCode;
import me.matl114.versioned.api.VDrawContext;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.narration.NarrationTrigger;
//#endif
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.jetbrains.annotations.Nullable;

@Environment(EnvType.CLIENT)
public abstract class DrawableWidget
        implements GuiEventListener,
                Renderable,
                net.minecraft.client.gui.layouts.LayoutElement,
                NarratableEntry,
                Draggable {
    public DrawableWidget(int x, int y, int dx, int dy) {
        this.x = x;
        this.y = y;
        this.dx = dx;
        this.dy = dy;
        updateScale();
    }

    // do not read other's value, because of delegate
    private int x;
    private int y;

    protected int dx;
    protected int dy;

    private int textureWidth;
    private int textureHeight;
    // higher priority means more likely to be selected
    protected int priority;

    private final void updateScale() {
        this.textureWidth = (int) (dx / this.textureScale);
        this.textureHeight = (int) (dy / this.textureScale);
    }

    private float textureScale = 1.0f;
    private float alpha = 1.0f;
    private boolean subWidget = false;
    private RenderHandler renderHandler;
    protected boolean currentMouseHighlighting;
    protected boolean interacting;

    public RenderHandler getRenderHandler() {
        return this.renderHandler;
    }

    public float getTextureScale() {
        return textureScale;
    }

    public int getTextureWidth() {
        return this.textureWidth;
    }

    public int getTextureHeight() {
        return this.textureHeight;
    }

    public int getExtraDepth() {
        return this.priority;
    }

    public float getAlpha() {
        return this.alpha;
    }

    public boolean isSubWidget() {
        return subWidget;
    }

    public boolean shouldHighlight() {
        return currentMouseHighlighting;
    }
    // this should be set before they join any delegates or something, as they often causes problem
    public final <T extends DrawableWidget> T setPriority(int depth) {
        this.priority = depth;
        return (T) this;
    }

    public <T extends DrawableWidget> T setTextureScale(float scale) {
        this.textureScale = scale;
        updateScale();
        return (T) this;
    }

    public <T extends DrawableWidget> T setAlpha(float scale) {
        this.alpha = scale;
        return (T) this;
    }

    public void setSubWidget(boolean s) {
        this.subWidget = s;
    }

    public <T extends DrawableWidget> T setRenderHandler(RenderHandler renderHandler) {
        this.renderHandler = renderHandler;
        return (T) this;
    }

    public <T extends DrawableWidget> T updateRenderHandler(UnaryOperator<RenderHandler> updater) {
        this.renderHandler = updater.apply(this.renderHandler == null ? new AbstractElement() : this.renderHandler);
        return (T) this;
    }

    //    public boolean onElement(int mouseX, int mouseY){
    //
    //    }

    /**
     * override only for delegate!
     * @param context
     * @param mouseX
     * @param mouseY
     * @param delta
     */
//#if MC >= 260400
//$$     // 26.4 的提取阶段只传入提取器，鼠标坐标与部分刻从提取器读取
//$$     @Override
//$$     public final void extractRenderState(GuiGraphicsExtractor context) {
//$$         VDrawContext vd = VDrawContext.of(context);
//$$         render0(vd, context.mouseX(), context.mouseY(), context.partialTicks(), false);
//$$         vd.tryDraw();
//$$     }
//#else
    @Override
    public final void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        VDrawContext vd = VDrawContext.of(context);
        render0(vd, mouseX, mouseY, delta, false);
        vd.tryDraw();
    }
//#endif

    public boolean canSelect() {
        return renderHandler != null && renderHandler.canBeSelected(this);
    }

    public void render0(VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        this.currentMouseHighlighting = !disableSelect && isOver(mouseX, mouseY);
        float textureScale = getTextureScale();

        boolean shouldRescale = x() != 0 || y() != 0 || textureScale != 1.0F;
        if (shouldRescale) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(x(), y());
        }

        // compat low version
        if (priority != 0) {
            context.pushLayer(priority);
        }
        if (shouldRescale && textureScale != 1.0f) {
            context.getMatrices().scale(textureScale, textureScale);
        }
        renderInDefaultMatrix(context, mouseX, mouseY, delta, disableSelect);
        if (priority != 0) {
            context.popLayer();
        }
        if (shouldRescale) {
            context.getMatrices().popMatrix();
        }
        renderAbsolute(context, mouseX, mouseY, delta, disableSelect);
    }

    public void renderInDefaultMatrix(
            VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        if (this.renderHandler != null) {
            this.renderHandler.renderAtCentered(
                    this, context, mouseX, mouseY, delta, this.alpha, this.currentMouseHighlighting);
        }
    }

    public void renderAbsolute(VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        if (this.renderHandler != null) {
            this.renderHandler.renderExtraAbsoluteCoord(
                    this, context, mouseX, mouseY, delta, this.alpha, this.currentMouseHighlighting);
        }
    }

    // focusing api,

    public boolean isOver(double mouseX, double mouseY) {
        return mouseX >= this.x()
                && mouseY >= this.y()
                && mouseX < this.x() + this.textureWidth
                && mouseY < this.y() + this.textureHeight;
    }

    public void setSelected(boolean focused) {
        this.interacting = focused;
    }

    public boolean isSelected() {
        return interacting;
    }
    // compat element

    public final boolean isMouseOver(double mouseX, double mouseY) {
        return isOver(mouseX, mouseY);
    }

    public boolean isFocused() {
        return isSelected();
    }

    public void setFocused(boolean bl) {
        setSelected(bl);
    }

    // coord api

    public void x(int x) {
        this.x = x;
    }

    public void y(int y) {
        this.y = y;
    }

    public int x() {
        return this.x;
    }

    public int y() {
        return this.y;
    }

    public int width() {
        return dx;
    }

    public void width(int width) {
        this.dx = width;
    }

    public void height(int height) {
        this.dy = height;
    }

    public int height() {
        return dy;
    }

    // size compat
    // Size compatibility

    // Size compatibility

    public final void setX(int x) {
        x(x);
    }

    public final void setY(int y) {
        y(y);
    }

    public final void setWidth(int width) {
        width(width);
    }

    public final void setHeight(int height) {
        height(height);
    }

    public final int getX() {
        return x();
    }

    public final int getY() {
        return y();
    }

    public final int getWidth() {
        return width();
    }

    public final int getHeight() {
        return height();
    }
    //

    public <T extends DrawableWidget> T cast() {
        return (T) this;
    }

    public <T extends DrawableWidget> T addTo(Screen screen) {
        ScreenAccess.of(screen).addDrawableChildTo(this);
        return (T) this;
    }

    public <T extends DrawableWidget> T addToSub(SubScreenWidget screen) {
        addInternal(screen);
        return (T) this;
    }

    public <T extends DrawableWidget> T addToSub(SubScreenWidget screen, int priority) {
        setPriority(priority);
        addInternal(screen);
        return (T) this;
    }

    private void addInternal(SubScreenWidget screen) {
        this.subWidget = true;
        screen.addDrawableChild(this);
    }

    // input methods api

    public abstract boolean onMouseClicked(double mouseX, double mouseY, int button);

    public abstract boolean onMouseReleased(double mouseX, double mouseY, int button);

    public void onMouseMoved(double mouseX, double mouseY) {}

    public boolean onMouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        // should not drag
        return false;
    }

    public boolean onMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        return false;
    }

    public boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
        return false;
    }

    public boolean onKeyReleased(int keyCode, int scanCode, int modifiers) {
        return false;
    }

    public boolean onCharTyped(char chr, int modifiers) {
        return false;
    }

    // ------------------------------------- public functions left for -------------------------------------

    public final void visitWidgets(Consumer<AbstractWidget> consumer) {}

//#if MC >= 260400
//$$     @Override
//$$     public NarratableEntry.NarrationPriority narrationPriority(NarrationTrigger narrationTrigger) {
//$$         return this.currentMouseHighlighting
//$$                 ? NarratableEntry.NarrationPriority.HOVERED
//$$                 : NarratableEntry.NarrationPriority.NONE;
//$$     }
//#else
    public NarratableEntry.NarrationPriority narrationPriority() {
        return this.currentMouseHighlighting
                ? NarratableEntry.NarrationPriority.HOVERED
                : NarratableEntry.NarrationPriority.NONE;
    }
//#endif

    public final void updateNarration(NarrationElementOutput builder) {}

    @Nullable
    public final ComponentPath nextFocusPath(FocusNavigationEvent navigation) {
        return null;
    }

    @Nullable
    public final ComponentPath getCurrentFocusPath() {
        return null;
    }

    public final ScreenRectangle getRectangle() {
        return ScreenRectangle.empty();
    }

    // -------------------------------- API compat
    // dragging api

    public boolean isDragging() {
        return false;
    }

    public void releaseDrag(Screen screen, double mouseX, double mouseY) {}

    public boolean startDrag(Screen screen, double mouseX, double mouseY) {
        return false;
    }

    // will only be modified on main thread
    public static int THREAD_SAFE_MODIFIER_CACHE = 0;
    public static boolean THREAD_SAFE_DOUBLE_CLICK = false;

    public final boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        THREAD_SAFE_MODIFIER_CACHE = click.modifiers();
        THREAD_SAFE_DOUBLE_CLICK = doubled;
        return this.onMouseClicked(click.x(), click.y(), KeyCode.toGlfwMouseButton(click.button()));
    }

    public final boolean mouseReleased(MouseButtonEvent click) {
        THREAD_SAFE_MODIFIER_CACHE = click.modifiers();
        return this.onMouseReleased(click.x(), click.y(), KeyCode.toGlfwMouseButton(click.button()));
    }

    public final boolean mouseDragged(MouseButtonEvent click, double offsetX, double offsetY) {
        THREAD_SAFE_MODIFIER_CACHE = click.modifiers();
        return this.onMouseDragged(click.x(), click.y(), KeyCode.toGlfwMouseButton(click.button()), offsetX, offsetY);
    }

    public final boolean keyPressed(KeyEvent input) {
        THREAD_SAFE_MODIFIER_CACHE = input.modifiers();
//#if MC >= 260300
//$$         // 26.3 的 KeyEvent(key, keycode)：key 是 SDL scancode（InputConstants.KEY_* 的空间），keycode 是 keysym
//$$         return this.onKeyPressed(input.key(), input.keycode(), input.modifiers());
//#else
        return this.onKeyPressed(input.key(), input.scancode(), input.modifiers());
//#endif
    }

    public final boolean keyReleased(KeyEvent input) {
        THREAD_SAFE_MODIFIER_CACHE = input.modifiers();
//#if MC >= 260300
//$$         return this.onKeyReleased(input.key(), input.keycode(), input.modifiers());
//#else
        return this.onKeyReleased(input.key(), input.scancode(), input.modifiers());
//#endif
    }

    public final boolean charTyped(CharacterEvent input) {
        THREAD_SAFE_MODIFIER_CACHE = 0;
        return this.onCharTyped((char) input.codepoint(), 0);
    }

    public final void mouseMoved(double mouseX, double mouseY) {
        // should not move
        onMouseMoved(mouseX, mouseY);
    }

    public final boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        // should not scrolled

        return onMouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }
}
