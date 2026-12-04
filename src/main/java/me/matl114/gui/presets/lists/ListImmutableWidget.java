package me.matl114.gui.presets.lists;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import me.matl114.gui.FilterService;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicListWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.basic.ScrollableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.utils.config.ValueAccessor;

/** A filtered, read-only list of widgets. */
public class ListImmutableWidget<W> extends ScrollableWidget {
    private final List<W> values;
    private final ValueAccessor<String> filterInput;
    private final BiPredicate<W, String> filter;
    private final BiFunction<ElementFactory, W, DrawableWidget> widgetFactory;
    private final ElementFactory elementFactory;
    private final DynamicListWidget rows;
    private Predicate<W> show = value -> true;

    public ListImmutableWidget(
            List<W> values,
            BiFunction<ElementFactory, W, DrawableWidget> widgetFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int width,
            int height,
            ElementFactory elementFactory) {
        super(x, y, width, height);
        this.values = values;
        this.widgetFactory = widgetFactory;
        this.filterInput = filterInput == null ? ValueAccessor.holder("") : filterInput;
        this.filter = filter;
        this.elementFactory = elementFactory;
        this.rows = new DynamicListWidget(0, 0, width);
        addScrollingWidget(rows);
        if (filterInput != null) {
            var filterValue = FilterService.createFilterValue(filterInput, this::refreshList);
            scrollableBorder.addDrawableChild(ExecutableWidget.instance(1, -19, width - 2, 18)
                    .setElementHandler(elementFactory.createInput(filterValue)));
        }
        refreshList();
    }

    public ListImmutableWidget(
            List<W> values,
            Function<W, DrawableWidget> widgetFactory,
            ValueAccessor<String> filterInput,
            BiPredicate<W, String> filter,
            int x,
            int y,
            int width,
            int height,
            ElementFactory elementFactory) {
        this(
                values,
                (factory, value) -> widgetFactory.apply(value),
                filterInput,
                filter,
                x,
                y,
                width,
                height,
                elementFactory);
    }

    public ListImmutableWidget<W> show(Predicate<W> predicate) {
        this.show = predicate;
        refreshList();
        return this;
    }

    public void refreshList() {
        rows.clearChildren();
        String text = filterInput.getValue();
        for (W value : values) {
            if (show.test(value) && (filter == null || filter.test(value, text))) {
                rows.addDrawableChild(widgetFactory.apply(elementFactory, value));
            }
        }
    }
}
