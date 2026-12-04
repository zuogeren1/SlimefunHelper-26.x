package me.matl114.gui.presets.lists;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.gui.FilterService;
import me.matl114.gui.basic.*;
import me.matl114.gui.interfaces.DefaultElementFactory;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.CommonColors;

@Getter
@Setter
@Accessors(fluent = true, chain = true)
public class ListSelectWidget<W> extends ScrollableWidget {
    protected W selected;
    List<W> list;
    int entryHeight;
    List<W> filterList;
    Function<W, RenderHandler> renderFactory;
    BiPredicate<W, String> filter;
    boolean modifiable = true;
    ValueAccessor<String> filterInput;
    protected ElementFactory elementFactory;
    protected BiFunction<ElementFactory, W, DrawableWidget> widgetFactory;
    protected Predicate<W> show = value -> true;
    protected final DynamicListWidget rows;

    public ListSelectWidget(
            List<W> lst,
            Function<W, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int dx,
            int dy,
            int height) {
        this(lst, renderFactory, filterInput, filter, x, y, dx, dy, height, DefaultElementFactory.INSTANCE);
    }

    public ListSelectWidget(
            List<W> lst,
            Function<W, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ElementFactory elementFactory) {
        super(x, y, dx, dy);
        this.list = lst;
        this.entryHeight = height;
        this.filter = filter;
        this.renderFactory = renderFactory;
        this.filterInput = filterInput;
        this.elementFactory = elementFactory;
        this.rows = new DynamicListWidget(0, 0, dx);
        addScrollingWidget(rows);
        init();
    }

    public ListSelectWidget(
            List<W> list,
            BiFunction<ElementFactory, W, DrawableWidget> widgetFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int width,
            int height,
            int entryHeight,
            ElementFactory elementFactory) {
        this(
                list,
                value -> (widget, context, mouseX, mouseY, delta, alpha, highlight) -> {},
                filterInput,
                filter,
                x,
                y,
                width,
                height,
                entryHeight,
                elementFactory);
        this.widgetFactory = widgetFactory;
        updateFilterList();
    }

    public static <W> ListSelectWidget<W> fromWidgets(
            List<W> values,
            Function<W, DrawableWidget> widgetFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int width,
            int height,
            int entryHeight,
            ElementFactory elementFactory) {
        return new ListSelectWidget<>(
                values,
                (factory, value) -> widgetFactory.apply(value),
                filterInput,
                filter,
                x,
                y,
                width,
                height,
                entryHeight,
                elementFactory);
    }

    public W getSelected() {
        return selected;
    }

    public W getSelectedValue() {
        return getSelected();
    }

    public ListSelectWidget<W> show(Predicate<W> predicate) {
        this.show = predicate;
        updateFilterList();
        return this;
    }

    public ListSelectWidget<W> widgetFactory(BiFunction<ElementFactory, W, DrawableWidget> factory) {
        this.widgetFactory = factory;
        updateFilterList();
        return this;
    }

    public ListSelectWidget<W> filter(Predicate<W> fil) {
        return filter((s, b) -> fil.test(s));
    }

    public ListSelectWidget<W> filter(BiPredicate<W, String> fil) {
        if (this.filter != fil) {
            this.filter = fil;
            updateFilterList();
        }
        return this;
    }

    protected void refreshList() {
        rows.clearChildren();
        int size = this.filterList.size();
        boolean matchSelect = false;
        for (var i = 0; i < size; ++i) {
            rows.addDrawableChild(generateEntry(i));
            if (this.filterList.get(i) == this.selected) {
                matchSelect = true;
            }
        }
        if (!matchSelect) this.selected = null;
    }

    protected DrawableWidget generateEntry(int index) {
        W triplet = this.filterList.get(index);
        if (widgetFactory != null) {
            DrawableWidget content = widgetFactory.apply(elementFactory, triplet);
            return new SubScreenWidget(0, 0, dx, entryHeight) {
                @Override
                public boolean onMouseClicked(double mouseX, double mouseY, int button) {
                    boolean handled = super.onMouseClicked(mouseX, mouseY, button);
                    if (handled && button == 0 && modifiable) ListSelectWidget.this.selected = triplet;
                    return handled;
                }
            }.addDrawableChild(ExecutableWidget.instance(0, 0, dx, entryHeight)
                            .setElementHandler(elementFactory.createSelectBackground(
                                    ValueAccessor.of(() -> selected == triplet, value -> {
                                        if (modifiable && value) selected = triplet;
                                    }))))
                    .addDrawableChild(content);
        }
        ExecutableWidget shitWidget = ExecutableWidget.instance(0, 0, this.dx, this.entryHeight);
        RenderHandler renderHandler = renderFactory.apply(triplet);
        renderHandler =
                renderHandler.combineRender((element, context, mouseX, mouseY, delta, alpha, shouldHighlight) -> {
                    if (triplet == selected) {
                        RenderHandler.drawHighLightBox(context, 0, 0, this.dx, this.entryHeight, CommonColors.WHITE);
                    }
                });
        InputHandler mouseHandler = InputHandler.run(() -> {
            if (modifiable) {
                this.selected = triplet;
            }
        });
        shitWidget.setInputHandler(mouseHandler).setRenderHandler(renderHandler);
        return shitWidget;
    }

    public void updateFilterList() {
        String currentInput = this.filterInput.getValue();
        filterList = list.stream()
                .filter(show)
                .filter((v) -> filter == null || filter.test(v, currentInput))
                .toList();
        refreshList();
    }

    protected void init() {
        int textHeight = Math.min(20, this.entryHeight);
        var filterValue = FilterService.createFilterValue(this.filterInput, this::updateFilterList);
        this.scrollableBorder.addDrawableChild(
                ExecutableWidget.instance(1, -textHeight + 1, dx - 2 - textHeight, textHeight - 2)
                        .setElementHandler(elementFactory.createInput(filterValue)));
        this.scrollableBorder.addDrawableChild(elementFactory.createExecuteButton(
                () -> Component.literal("×"),
                () -> me.matl114.utils.ChatUtils.parseTooltipsTranslation(
                        "widget.gui.filter-service.reset-filter.tooltips", ""),
                ButtonAction.run(() -> filterValue.setInput("")),
                dx - 1 - textHeight,
                -textHeight + 1,
                textHeight,
                textHeight - 2));
        this.updateFilterList();
    }
}
