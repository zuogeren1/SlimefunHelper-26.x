package me.matl114.gui.complex.config;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import me.matl114.gui.Constants;
import me.matl114.gui.FilterService;
import me.matl114.gui.basic.*;
import me.matl114.gui.elements.IconElement;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class ListModifyWidget<W> extends ScrollableWidget {
    boolean appendAdd = true;
    private final DynamicListWidget rows;
    private Predicate<Integer> show = index -> true;
    private final List<W> values;
    private final List<DrawableWidget> cachedWidgets;
    private final Supplier<W> newValue;
    private final BiFunction<ElementFactory, W, DrawableWidget> widgetFactory;
    private final ElementFactory elementFactory;
    private final int rowHeight;
    private final int contentWidth;
    private ValueAccessor<String> valueFilterInput;
    private BiPredicate<W, String> valueFilter;

    public ListModifyWidget<W> appendAddButton(boolean bl) {
        this.appendAdd = bl;
        refreshList();
        return this;
    }

    public ListModifyWidget(
            List<W> values,
            Supplier<W> newValue,
            BiFunction<ElementFactory, W, DrawableWidget> widgetFactory,
            int rowHeight,
            int contentWidth,
            ElementFactory elementFactory,
            int x,
            int y,
            int width,
            int height) {
        super(x, y, width, height);
        this.values = values;
        this.newValue = newValue;
        this.widgetFactory = widgetFactory;
        this.elementFactory = elementFactory;
        this.rowHeight = rowHeight;
        this.contentWidth = contentWidth;
        this.cachedWidgets = new ArrayList<>();
        for (W value : values) cachedWidgets.add(widgetFactory.apply(elementFactory, value));
        this.rows = new DynamicListWidget(0, 0, width);
        addScrollingWidget(rows);
        refreshList();
    }

    public ListModifyWidget(
            List<W> values,
            Supplier<W> newValue,
            BiFunction<ElementFactory, W, DrawableWidget> widgetFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int rowHeight,
            int contentWidth,
            ElementFactory elementFactory,
            int x,
            int y,
            int width,
            int height) {
        this(values, newValue, widgetFactory, rowHeight, contentWidth, elementFactory, x, y, width, height);
        this.valueFilterInput = filterInput;
        this.valueFilter = filter;
        if (filterInput != null) {
            var filterValue = FilterService.createFilterValue(filterInput, this::refreshList);
            scrollableBorder.addDrawableChild(ExecutableWidget.instance(1, -19, width - 2, 18)
                    .setElementHandler(elementFactory.createInput(filterValue)));
        }
        refreshList();
    }

    private DrawableWidget control(
            Identifier icon, Runnable action, List<Component> tooltips, int x, int y, int size, boolean active) {
        var handler = IconElement.fixedGui(icon, ButtonAction.run(action))
                .setActive(active)
                .withTooltips(TooltipHandler.of(tooltips));
        return elementFactory == null
                ? ExecutableWidget.instance(x, y, size, size).setElementHandler(handler)
                : elementFactory.createElement(handler, null, null, x, y, size, size);
    }

    public ListModifyWidget<W> show(Predicate<Integer> predicate) {
        this.show = predicate;
        refreshList();
        return this;
    }

    public void resync() {
        cachedWidgets.clear();
        for (W value : values) cachedWidgets.add(widgetFactory.apply(elementFactory, value));
        refreshList();
    }

    protected void refreshList() {
        rows.clearChildren();
        for (int i = 0; i < values.size(); ++i) {
            if (!show.test(i)
                    || (valueFilter != null && !valueFilter.test(values.get(i), valueFilterInput.getValue()))) {
                continue;
            }
            rows.addDrawableChild(wrapWidget(cachedWidgets.get(i), i, 0, 0));
        }
        if (appendAdd) {
            rows.addDrawableChild(getListEndAdd(0, 0));
        }
    }

    private static final Identifier SHIFT_UP_TEXTURE_SPRITE = Constants.SHIFT_UP_SPRITE;
    private static final Identifier SHIFT_DOWN_TEXTURE_SPRITE = Constants.SHIFT_DOWN_SPRITE;
    private static final Identifier DEL_TEXTURE_SPRITE = Constants.REMOVE_SPRITE;
    private static final Identifier NEW_TEXTURE_SPRITE = Constants.ADD_SPRITE;

    private static List<Component> insertTooltips() {
        return ChatUtils.parseTooltipsTranslation("widget.gui.list-modify-widget.insert.tooltips", "");
    }

    private void shiftUp(int index) {
        if (index <= 0 || index >= values.size()) return;
        java.util.Collections.swap(values, index, index - 1);
        java.util.Collections.swap(cachedWidgets, index, index - 1);
        refreshList();
    }

    private void shiftDown(int index) {
        if (index < 0 || index >= values.size() - 1) return;
        java.util.Collections.swap(values, index, index + 1);
        java.util.Collections.swap(cachedWidgets, index, index + 1);
        refreshList();
    }

    private void delete(int index) {
        if (index < 0 || index >= values.size()) return;
        values.remove(index);
        cachedWidgets.remove(index);
        refreshList();
    }

    private void insert(int index) {
        int position = index < 0 || index >= values.size() ? values.size() : index + 1;
        W value = newValue.get();
        values.add(position, value);
        cachedWidgets.add(position, widgetFactory.apply(elementFactory, value));
        refreshList();
    }

    protected <T extends GuiEventListener & Renderable & NarratableEntry> SubScreenWidget wrapWidget(
            T widget, int listIndex, int startX, int startY) {
        int height = rowHeight;
        int width = contentWidth;
        DrawableWidget wrap1 = widget instanceof DrawableWidget www
                ? www
                : new ContentDelegateWidget<>(0, 0, width, height).setContentDelegate(widget);
        int curHeight = startY;
        int buttonSize = Math.min(20, height);
        int buttonMiddle = 0;
        return new SubScreenWidget(startX, curHeight, width, height)
                .addDrawableChild(wrap1)
                .addDrawableChild(control(
                        SHIFT_UP_TEXTURE_SPRITE,
                        () -> shiftUp(listIndex),
                        ChatUtils.parseTooltipsTranslation("widget.gui.list-modify-widget.shift-up.tooltips", ""),
                        width,
                        buttonMiddle,
                        buttonSize,
                        listIndex != 0))
                .addDrawableChild(control(
                        SHIFT_DOWN_TEXTURE_SPRITE,
                        () -> shiftDown(listIndex),
                        ChatUtils.parseTooltipsTranslation("widget.gui.list-modify-widget.shift-down.tooltips", ""),
                        width + buttonSize,
                        buttonMiddle,
                        buttonSize,
                        listIndex != values.size() - 1))
                .addDrawableChild(control(
                        DEL_TEXTURE_SPRITE,
                        () -> delete(listIndex),
                        ChatUtils.parseTooltipsTranslation("widget.gui.list-modify-widget.delete.tooltips", ""),
                        width + 2 * buttonSize,
                        buttonMiddle,
                        buttonSize,
                        true))
                .addDrawableChild(control(
                        NEW_TEXTURE_SPRITE,
                        () -> insert(listIndex),
                        insertTooltips(),
                        width + 3 * buttonSize,
                        buttonMiddle,
                        buttonSize,
                        true));
    }

    protected DrawableWidget getListEndAdd(int startX, int startY) {
        int height = rowHeight;
        int width = contentWidth;
        int buttonSize = Math.min(20, height);
        return control(
                NEW_TEXTURE_SPRITE,
                () -> insert(-1),
                insertTooltips(),
                startX + width / 2 - buttonSize / 2 + 2 * buttonSize,
                startY,
                buttonSize,
                true);
    }
}
