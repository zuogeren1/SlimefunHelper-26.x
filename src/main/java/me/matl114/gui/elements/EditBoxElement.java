package me.matl114.gui.elements;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.experimental.Accessors;
import me.matl114.gui.McWidgetHelpers;
import me.matl114.gui.basic.AbstractElement;
import me.matl114.gui.basic.ColorProvider;
import me.matl114.gui.basic.ColorSampler;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.interfaces.InputElement;
import me.matl114.managers.input.KeyCode;
import me.matl114.renderer.TextRenderers;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.config.Value;
import me.matl114.utils.config.ValueAccessor;
import me.matl114.versioned.api.VDrawContext;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.client.input.KeyEvent;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.GuiPipeline;
//#else
import net.minecraft.client.renderer.RenderPipelines;
//#endif
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

/** A multiline text editor backed by Minecraft's wrapping and cursor implementation. */
@Accessors(chain = true)
public class EditBoxElement extends AbstractElement implements InputElement {
    private static final int LINE_HEIGHT = 9;
    private static final int MARGIN = 4;
    private static final int SCROLLBAR_WIDTH = 8;
    private static final int SCROLLBAR_GAP = 2;
    private static final int TEXT_COLOR = -2039584;
    private static final int CURSOR_COLOR = -3092272;
    private static final long DOUBLE_CLICK_INTERVAL = 250L;

    private ValueAccessor<String> value;
    private MultilineTextField editBox;
    private int editorWidth = -1;
    private int maxLength = Integer.MAX_VALUE;
    private int maxLines = Integer.MAX_VALUE;
    private Component placeholder = Component.empty();
    private boolean drawsBackground = true;
    private ColorProvider borderColorProvider;
    private ColorSampler backgroundColor = ColorSampler.of(-16777216);
    private Consumer<String> changeListener = text -> {};
    private double scrollY;
    private boolean focused;
    private boolean dragging;
    private boolean draggingScrollbar;
    private ExecutableWidget scrollbar;
    private DrawableWidget scrollbarOwner;
    private long lastSwitchFocusTime = Util.getMillis();
    private long lastClickTime;
    private int lastClickCursor = -1;

    public static EditBoxElement instance() {
        return new EditBoxElement();
    }

    public ExecutableWidget asWidget(int x, int y, int width, int height) {
        return new ExecutableWidget(x, y, width, height) {
            @Override
            public boolean isOver(double mouseX, double mouseY) {
                return mouseX >= x()
                        && mouseY >= y()
                        && mouseX < x() + width() + SCROLLBAR_GAP + SCROLLBAR_WIDTH
                        && mouseY < y() + height();
            }
        }.setElementHandler(this);
    }

    public static EditBoxElement ofValue(Value<String> value) {
        EditBoxElement element =
                new EditBoxElement(ValueAccessor.of(() -> value == null ? "" : value.getInput(), text -> {
                    if (value != null) value.setInput(text);
                }));
        if (value != null) {
            element.setBorderColorProvider(McWidgetHelpers.getWrongRedTextBoxColorProvider(value::isValidate));
        }
        return element;
    }

    public EditBoxElement() {
        this(ValueAccessor.holder(""));
    }

    public EditBoxElement(ValueAccessor<String> value) {
        this.value = value == null ? ValueAccessor.holder("") : value;
    }

    public EditBoxElement setPlaceholder(Component placeholder) {
        this.placeholder = placeholder == null ? Component.empty() : placeholder;
        return this;
    }

    public EditBoxElement setDrawsBackground(boolean drawsBackground) {
        this.drawsBackground = drawsBackground;
        this.editorWidth = -1;
        return this;
    }

    public EditBoxElement setBorderColorProvider(ColorProvider provider) {
        this.borderColorProvider = provider;
        return this;
    }

    public EditBoxElement setBackgroundColor(ColorSampler color) {
        this.backgroundColor = color == null ? ColorSampler.of(-16777216) : color;
        return this;
    }

    public EditBoxElement setChangeListener(Consumer<String> listener) {
        this.changeListener = listener == null ? text -> {} : listener;
        return this;
    }

    public EditBoxElement setMaxLength(int length) {
        this.maxLength = length;
        if (editBox != null) editBox.setCharacterLimit(length);
        return this;
    }

    public EditBoxElement setMaxLines(int lines) {
        this.maxLines = lines;
        if (editBox != null) editBox.setLineLimit(lines);
        return this;
    }

    public EditBoxElement setText(String text) {
        String next = text == null ? "" : text;
        if (editBox != null) editBox.setValue(next);
        else value.setValue(next);
        return this;
    }

    public String getText() {
        syncValue();
        return editBox == null ? Objects.toString(value.getValue(), "") : editBox.value();
    }

    private void ensureEditor(DrawableWidget widget) {
        int width = Math.max(1, widget.getTextureWidth() - (drawsBackground ? 2 * MARGIN : 0));
        if (editBox == null || editorWidth != width) {
            String text = editBox == null ? Objects.toString(value.getValue(), "") : editBox.value();
            editorWidth = width;
            editBox = new MultilineTextField(Minecraft.getInstance().font, width);
            editBox.setCharacterLimit(maxLength);
            editBox.setLineLimit(maxLines);
            editBox.setValue(text, true);
            editBox.setValueListener(next -> {
                value.setValue(next);
                changeListener.accept(next);
            });
            editBox.setCursorListener(() -> keepCursorVisible(widget));
        }
        syncValue();
        if (scrollbar == null || scrollbarOwner != widget) {
            int scrollbarWidth = Math.max(1, Math.round(SCROLLBAR_WIDTH * widget.getTextureScale()));
            scrollbar = ExecutableWidget.instance(
                            widget.x() + widget.width() + SCROLLBAR_GAP, widget.y(), scrollbarWidth, widget.height())
                    .setElementHandler(new AdvancedScrollElement(
                                    ValueAccessor.ofIgnore(widget::getTextureHeight),
                                    ValueAccessor.ofIgnore(() ->
                                            editBox.getLineCount() * LINE_HEIGHT + (drawsBackground ? 2 * MARGIN : 0)),
                                    ValueAccessor.of(
                                            () -> getMaxScroll(widget) == 0 ? 0.0 : scrollY / getMaxScroll(widget),
                                            percentage -> scrollY = percentage * getMaxScroll(widget)))
                            .setBackGround(false));
            scrollbarOwner = widget;
        }
        int scrollbarWidth = Math.max(1, Math.round(SCROLLBAR_WIDTH * widget.getTextureScale()));
        scrollbar.x(widget.x() + widget.width() + SCROLLBAR_GAP);
        scrollbar.y(widget.y());
        scrollbar.width(scrollbarWidth);
        scrollbar.height(widget.height());
        boolean selected = widget.isSelected();
        if (focused != selected) {
            focused = selected;
            if (focused) lastSwitchFocusTime = Util.getMillis();
            else editBox.setSelecting(false);
        }
    }

    private void syncValue() {
        if (editBox != null) {
            String current = Objects.toString(value.getValue(), "");
            if (!Objects.equals(current, editBox.value())) editBox.setValue(current, true);
        }
    }

    private void keepCursorVisible(DrawableWidget widget) {
        int line = editBox.getLineAtCursor();
        if (line < 0) return;
        int height = widget.getTextureHeight() - (drawsBackground ? 2 * MARGIN : 0);
        double top = line * LINE_HEIGHT;
        if (top < scrollY) scrollY = top;
        if (top + LINE_HEIGHT > scrollY + height) scrollY = top + LINE_HEIGHT - height;
        clampScroll(widget);
    }

    private void clampScroll(DrawableWidget widget) {
        //#if MC >= 260400
        //$$ scrollY = Math.clamp(scrollY, 0, getMaxScroll(widget));
        //#else
        scrollY = Mth.clamp(scrollY, 0, getMaxScroll(widget));
        //#endif
    }

    private int getMaxScroll(DrawableWidget widget) {
        int margin = drawsBackground ? 2 * MARGIN : 0;
        return Math.max(0, editBox.getLineCount() * LINE_HEIGHT + margin - widget.getTextureHeight());
    }

    private void moveCursor(ExecutableWidget widget, double mouseX, double mouseY, boolean selecting) {
        editBox.setSelecting(selecting);
        double scale = widget.getTextureScale();
        int margin = drawsBackground ? MARGIN : 0;
        double localX = (mouseX - widget.x()) / scale;
        double localY = (mouseY - widget.y()) / scale;
        //#if MC >= 260400
        //$$ int lineIndex = Math.clamp(
        //#else
        int lineIndex = Mth.clamp(
        //#endif
                Mth.floor((localY - margin + scrollY) / LINE_HEIGHT), 0, editBox.getLineCount() - 1);
        Line line = getLines(editBox.value()).get(lineIndex);
        //#if MC >= 260400
        //$$ int innerX = Math.clamp(Mth.floor(localX) - margin, 0, editorWidth);
        //#else
        int innerX = Mth.clamp(Mth.floor(localX) - margin, 0, editorWidth);
        //#endif
        int cursor = line.beginIndex()
                + TextRenderers.get()
                        .trimToWidth(editBox.value().substring(line.beginIndex(), line.endIndex()), innerX)
                        .length();
        editBox.seekCursor(Whence.ABSOLUTE, cursor);
    }

    private List<Line> getLines(String text) {
        List<Line> lines = new ArrayList<>();
        if (text.isEmpty()) lines.add(new Line(0, 0));
        else {
            TextRenderers.get()
                    .getTextHandler()
                    .splitLines(
                            text,
                            editorWidth,
                            Style.EMPTY,
                            false,
                            (style, start, end) -> lines.add(new Line(start, end)));
            if (text.endsWith("\n")) lines.add(new Line(text.length(), text.length()));
        }
        return lines;
    }

    @Override
    public boolean isPreparingInput() {
        return focused;
    }

    public void resetSelect() {
        if (editBox != null) editBox.setSelecting(false);
    }

    @Override
    public void renderCentered0(
            DrawableWidget widget,
            VDrawContext context,
            int mouseX,
            int mouseY,
            float delta,
            float alpha,
            boolean highlight) {
        ensureEditor(widget);
        int width = widget.getTextureWidth();
        int height = widget.getTextureHeight();
        int margin = drawsBackground ? MARGIN : 0;
        if (drawsBackground) {
            McWidgetHelpers.drawTextWidgetBox(
                    widget,
                    context.pushMatrix(),
                    0,
                    0,
                    width,
                    height,
                    focused,
                    borderColorProvider == null
                            ? McWidgetHelpers.getDefaultTextBoxColorProvider()
                            : borderColorProvider,
                    backgroundColor);
            context.popMatrix();
        }
        clampScroll(widget);
        context.enableScissor(1, 1, Math.max(0, width - 2), Math.max(0, height - 2));
        try {
            String text = editBox.value();
            var drawer = TextRenderers.get();
            int y = margin - (int) scrollY;
            if (text.isEmpty() && !focused) {
                context.drawText(drawer, placeholder.getVisualOrderText(), margin, y, TEXT_COLOR, true);
            } else {
                boolean blink = focused && (Util.getMillis() - lastSwitchFocusTime) / 300L % 2L == 0L;
                int cursor = editBox.cursor();
                int selectionStart = Math.min(cursor, editBox.selectCursor);
                int selectionEnd = Math.max(cursor, editBox.selectCursor);
                for (Line line : getLines(text)) {
                    if (y + LINE_HEIGHT >= 0 && y <= height) {
                        String lineText = text.substring(line.beginIndex(), line.endIndex());
                        context.drawText(drawer, lineText, margin, y, TEXT_COLOR, true);
                        if (selectionStart < line.endIndex() && selectionEnd > line.beginIndex()) {
                            int start = Math.max(selectionStart, line.beginIndex());
                            int end = Math.min(selectionEnd, line.endIndex());
                            int x1 = margin + drawer.getWidth(text.substring(line.beginIndex(), start));
                            int x2 = margin + drawer.getWidth(text.substring(line.beginIndex(), end));
                            GuiGraphicsExtractor g = context.pushMatrix();
                            //#if MC >= 260400
                            //$$ g.fill(GuiPipeline.INVERT, x1, y, x2, y + LINE_HEIGHT, -1);
                            //$$ g.fill(GuiPipeline.TEXT_HIGHLIGHT, x1, y, x2, y + LINE_HEIGHT, -16776961);
                            //#else
                            g.fill(RenderPipelines.GUI_INVERT, x1, y, x2, y + LINE_HEIGHT, -1);
                            g.fill(RenderPipelines.GUI_TEXT_HIGHLIGHT, x1, y, x2, y + LINE_HEIGHT, -16776961);
                            //#endif
                            context.popMatrix();
                        }
                        if (blink && cursor >= line.beginIndex() && cursor <= line.endIndex()) {
                            int x = margin + drawer.getWidth(text.substring(line.beginIndex(), cursor));
                            if (cursor < text.length())
                                context.fill(x, y - 1, x + 1, y + LINE_HEIGHT + 1, CURSOR_COLOR);
                            else context.drawText(drawer, "_", x, y, CURSOR_COLOR, true);
                            blink = false;
                        }
                    }
                    y += LINE_HEIGHT;
                }
            }
        } finally {
            context.disableScissor();
        }
        if (getMaxScroll(widget) > 0) {
            context.getMatrices().pushMatrix();
            context.getMatrices().translate(width + SCROLLBAR_GAP, 0);
            scrollbar.getRenderHandler().renderAtCentered(scrollbar, context, mouseX, mouseY, delta, alpha, false);
            context.getMatrices().popMatrix();
        }
    }

    @Override
    public boolean onAction(ExecutableWidget widget, double mouseX, double mouseY, int button, Type type) {
        ensureEditor(widget);
        if (type == Type.MOUSE_START_DRAG && scrollbar.isOver(mouseX, mouseY) && getMaxScroll(widget) > 0) {
            draggingScrollbar = scrollbar.getHandler() != null
                    && scrollbar.getHandler().onAction(scrollbar, mouseX, mouseY, button, type);
            return draggingScrollbar;
        }
        if (draggingScrollbar) {
            if (type == Type.MOUSE_DRAG && scrollbar.getHandler() != null)
                scrollbar.getHandler().onAction(scrollbar, mouseX, mouseY, button, type);
            if (type == Type.MOUSE_RELEASE || type == Type.MOUSE_RELEASE_DRAG) draggingScrollbar = false;
            return true;
        }
        if (type == Type.MOUSE_CLICK && scrollbar.isOver(mouseX, mouseY) && getMaxScroll(widget) > 0) return true;
        if (type == Type.MOUSE_CLICK && button == 0) {
            moveCursor(widget, mouseX, mouseY, ScreenUtils.hasShiftDown());
            long now = Util.getMillis();
            if (now - lastClickTime <= DOUBLE_CLICK_INTERVAL && editBox.cursor() == lastClickCursor)
                editBox.selectWordAtCursor();
            lastClickTime = now;
            lastClickCursor = editBox.cursor();
            return true;
        }
        if (type == Type.MOUSE_START_DRAG) return dragging = button == 0;
        if (type == Type.MOUSE_DRAG && dragging) {
            moveCursor(widget, mouseX, mouseY, true);
            return true;
        }
        if (type == Type.MOUSE_RELEASE || type == Type.MOUSE_RELEASE_DRAG) {
            boolean wasDragging = dragging;
            dragging = false;
            editBox.setSelecting(false);
            return wasDragging;
        }
        return super.onAction(widget, mouseX, mouseY, button, type);
    }

    @Override
    public boolean onScroll(ExecutableWidget widget, double mouseX, double mouseY, double horizontal, double vertical) {
        ensureEditor(widget);
        double before = scrollY;
        scrollY -= vertical * LINE_HEIGHT / 2.0;
        clampScroll(widget);
        return before != scrollY || super.onScroll(widget, mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean onKey(ExecutableWidget widget, int keyCode, int scanCode, int modifiers, boolean isPress) {
        ensureEditor(widget);
        if (isPress && focused && keyCode == KeyCode.getKeyCodeFromBinding(Minecraft.getInstance().options.keyInventory))
            return true;
        //#if MC >= 260400
        //$$ if (isPress && focused && editBox.keyPressed(new KeyEvent(keyCode, scanCode, modifiers, false))) return true;
        //#else
        if (isPress && focused && editBox.keyPressed(new KeyEvent(keyCode, scanCode, modifiers))) return true;
        //#endif
        return super.onKey(widget, keyCode, scanCode, modifiers, isPress);
    }

    @Override
    public boolean onTyped(ExecutableWidget widget, char chr, int modifiers) {
        ensureEditor(widget);
        if (focused && net.minecraft.util.StringUtil.isAllowedChatCharacter(chr)) {
            editBox.insertText(Character.toString(chr));
            return true;
        }
        return super.onTyped(widget, chr, modifiers);
    }

    private record Line(int beginIndex, int endIndex) {}
}
