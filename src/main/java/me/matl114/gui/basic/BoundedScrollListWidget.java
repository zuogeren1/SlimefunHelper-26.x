package me.matl114.gui.basic;

import java.util.List;
import java.util.function.IntSupplier;
import me.matl114.gui.elements.AdvancedScrollElement;
import me.matl114.utils.config.ValueAccessor;
import me.matl114.versioned.api.VDrawContext;
import net.minecraft.client.gui.screens.Screen;

public class BoundedScrollListWidget extends DynamicListWidget {
    public static final int SCROLLBAR_WIDTH = 12;
    public static final int SCROLL_STEP = 10;

    protected final DynamicListWidget content;
    protected final IntSupplier maxHeight;
    protected int yOffset = 0;
    protected final ExecutableWidget scrollBar;
    protected DrawableWidget dragging;
    protected DrawableWidget selected;

    private List<DrawableWidget> children() {
        return content.children;
    }

    private boolean visible(DrawableWidget child, int yLevel) {
        double minY = content.y() + (yLevel + child.y()) * content.getTextureScale() - yOffset;
        double maxY = minY + child.height() * content.getTextureScale();
        return maxY > 0 && minY < height();
    }

    private double childMouseX(double mouseX) {
        return (mouseX - x() - content.x()) / content.getTextureScale();
    }

    private double childMouseY(double mouseY, int yLevel) {
        return (mouseY - y() + yOffset - content.y()) / content.getTextureScale() - yLevel;
    }

    private int childYLevel(DrawableWidget child) {
        int yLevel = 0;
        for (DrawableWidget current : children()) {
            if (current == child) break;
            yLevel += current.y() + current.height();
        }
        return yLevel;
    }

    public BoundedScrollListWidget(int x, int y, DynamicListWidget content, IntSupplier maxHeight) {
        super(x, y, content.width());
        this.content = content;
        this.maxHeight = maxHeight;
        content.setSubWidget(true);
        this.scrollBar = new ExecutableWidget(0, 0, SCROLLBAR_WIDTH, 0) {
            @Override
            public int height() {
                return BoundedScrollListWidget.this.height();
            }

            @Override
            public int getTextureHeight() {
                return (int) (height() / getTextureScale());
            }

            @Override
            public boolean isOver(double mouseX, double mouseY) {
                return mouseX >= x() && mouseY >= y() && mouseX < x() + width() && mouseY < y() + height();
            }
        }.setElementHandler(new AdvancedScrollElement(
                        ValueAccessor.ofIgnore(this::height),
                        ValueAccessor.ofIgnore(this::getContentHeight),
                        ValueAccessor.of(
                                () -> getMaxOffset() == 0 ? 0.0 : (double) yOffset / getMaxOffset(),
                                percentage -> setYOffset((int) Math.round(percentage * getMaxOffset()))))
                .setBackGround(true));
    }

    public BoundedScrollListWidget(int x, int y, DynamicListWidget content, int maxHeight) {
        this(x, y, content, () -> maxHeight);
    }

    @Override
    public int width() {
        return content.width();
    }

    @Override
    public int height() {
        return Math.max(0, Math.min(content.height(), maxHeight.getAsInt()));
    }

    public int getContentHeight() {
        return content.height();
    }

    public boolean isOverflowing() {
        return getContentHeight() > height();
    }

    public int getMaxOffset() {
        return Math.max(0, getContentHeight() - height());
    }

    public int getYOffset() {
        return yOffset;
    }

    public void setYOffset(int yOffset) {
        this.yOffset = Math.max(0, Math.min(yOffset, getMaxOffset()));
    }

    public DynamicListWidget getContent() {
        return content;
    }

    private void clampOffset() {
        setYOffset(yOffset);
    }

    private boolean inContentArea(double mouseX, double mouseY) {
        return mouseX >= x() && mouseY >= y() && mouseX < x() + width() + SCROLLBAR_WIDTH && mouseY < y() + height();
    }

    private boolean overBar(double mouseX, double mouseY) {
        return isOverflowing()
                && mouseX >= x() + width()
                && mouseY >= y()
                && mouseX < x() + width() + SCROLLBAR_WIDTH
                && mouseY < y() + height();
    }

    @Override
    public boolean isOver(double mouseX, double mouseY) {
        if (overBar(mouseX, mouseY)) return true;
        int yLevel = 0;
        for (DrawableWidget child : children()) {
            if (visible(child, yLevel) && child.isOver(childMouseX(mouseX), childMouseY(mouseY, yLevel))) return true;
            yLevel += child.y() + child.height();
        }
        return false;
    }

    @Override
    public void render0(VDrawContext context, int mouseX, int mouseY, float delta, boolean disableSelect) {
        clampOffset();
        this.currentMouseHighlighting = !disableSelect && isOver(mouseX, mouseY);
        boolean clipContent = getContentHeight() > maxHeight.getAsInt();
        if (clipContent) {
            context.enableScissor(x(), y(), x() + width() + SCROLLBAR_WIDTH, y() + height());
        }
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x(), y() - yOffset);
        if (this.priority != 0) {
            context.pushLayer(this.priority);
        }
        float textureScale = getTextureScale();
        if (textureScale != 1.0f) {
            context.getMatrices().scale(textureScale, textureScale);
        }
        content.render0(context, mouseX - x(), mouseY - y() + yOffset, delta, disableSelect);
        if (this.priority != 0) {
            context.popLayer();
        }
        context.getMatrices().popMatrix();
        if (clipContent) {
            context.disableScissor();
        }

        if (isOverflowing()) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(x() + width(), y());
            scrollBar.render0(
                    context, mouseX - x() - width(), mouseY - y(), delta, disableSelect || !overBar(mouseX, mouseY));
            context.getMatrices().popMatrix();
        }
        renderAbsolute(context, mouseX, mouseY, delta, disableSelect);
    }

    @Override
    public boolean onMouseClicked(double mouseX, double mouseY, int button) {
        clampOffset();
        if (overBar(mouseX, mouseY)) {
            return scrollBar.onMouseClicked(mouseX - x() - width(), mouseY - y(), button);
        }
        int yLevel = 0;
        for (DrawableWidget child : children()) {
            if (visible(child, yLevel)
                    && child.onMouseClicked(childMouseX(mouseX), childMouseY(mouseY, yLevel), button)) {
                content.setSelected(child);
                setSelected(content);
                return true;
            }
            yLevel += child.y() + child.height();
        }
        content.setSelected(null);
        setSelected(null);
        return false;
    }

    @Override
    public boolean onMouseReleased(double mouseX, double mouseY, int button) {
        clampOffset();
        if (overBar(mouseX, mouseY) && scrollBar.onMouseReleased(mouseX - x() - width(), mouseY - y(), button)) {
            return true;
        }
        if (overBar(mouseX, mouseY)) return false;
        int yLevel = 0;
        for (DrawableWidget child : children()) {
            if (visible(child, yLevel)
                    && child.onMouseReleased(childMouseX(mouseX), childMouseY(mouseY, yLevel), button)) return true;
            yLevel += child.y() + child.height();
        }
        return false;
    }

    @Override
    public void onMouseMoved(double mouseX, double mouseY) {
        clampOffset();
        if (!overBar(mouseX, mouseY)) {
            int yLevel = 0;
            for (DrawableWidget child : children()) {
                if (visible(child, yLevel)) child.onMouseMoved(childMouseX(mouseX), childMouseY(mouseY, yLevel));
                yLevel += child.y() + child.height();
            }
        }
    }

    @Override
    public boolean startDrag(Screen screen, double mouseX, double mouseY) {
        clampOffset();
        if (overBar(mouseX, mouseY) && scrollBar.startDrag(screen, mouseX - x() - width(), mouseY - y())) {
            dragging = scrollBar;
            return true;
        }
        if (!overBar(mouseX, mouseY)) {
            int yLevel = 0;
            for (DrawableWidget child : children()) {
                if (visible(child, yLevel)
                        && child.startDrag(screen, childMouseX(mouseX), childMouseY(mouseY, yLevel))) {
                    dragging = child;
                    return true;
                }
                yLevel += child.y() + child.height();
            }
        }
        return false;
    }

    @Override
    public boolean onMouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        clampOffset();
        if (dragging == null) {
            return false;
        }
        if (dragging == scrollBar) {
            return scrollBar.onMouseDragged(mouseX - x() - width(), mouseY - y(), button, deltaX, deltaY);
        }
        return dragging.onMouseDragged(
                childMouseX(mouseX),
                childMouseY(mouseY, childYLevel(dragging)),
                button,
                deltaX / content.getTextureScale(),
                deltaY / content.getTextureScale());
    }

    @Override
    public void releaseDrag(Screen screen, double mouseX, double mouseY) {
        clampOffset();
        if (dragging == scrollBar) {
            scrollBar.releaseDrag(screen, mouseX - x() - width(), mouseY - y());
        } else if (dragging != null) {
            dragging.releaseDrag(screen, childMouseX(mouseX), childMouseY(mouseY, childYLevel(dragging)));
        }
        dragging = null;
    }

    @Override
    public boolean isDragging() {
        return dragging != null && dragging.isDragging();
    }

    @Override
    public boolean onMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        clampOffset();
        if (!overBar(mouseX, mouseY)) {
            int yLevel = 0;
            for (DrawableWidget child : children()) {
                if (visible(child, yLevel)
                        && child.onMouseScrolled(
                                childMouseX(mouseX), childMouseY(mouseY, yLevel), horizontalAmount, verticalAmount))
                    return true;
                yLevel += child.y() + child.height();
            }
        }
        if (isOverflowing() && inContentArea(mouseX, mouseY)) {
            setYOffset(yOffset - (int) Math.round(verticalAmount * SCROLL_STEP));
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
        return content.onKeyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean onKeyReleased(int keyCode, int scanCode, int modifiers) {
        return content.onKeyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean onCharTyped(char chr, int modifiers) {
        return content.onCharTyped(chr, modifiers);
    }

    @Override
    public <T extends SubSelectable> T setSelected(DrawableWidget subWidget) {
        if (selected != null) {
            selected.setSelected(false);
        }
        selected = subWidget;
        if (selected != null && super.isSelected()) {
            selected.setSelected(true);
        }
        return (T) this;
    }

    @Override
    public DrawableWidget getSelectedWidget() {
        return selected;
    }

    @Override
    public boolean isSelected() {
        return selected != null && selected.isSelected();
    }

    @Override
    public void setSelected(boolean selected) {
        super.setSelected(selected);
        if (this.selected != null) {
            this.selected.setSelected(selected);
        }
    }

    @Override
    public boolean canSelect() {
        return true;
    }
}
