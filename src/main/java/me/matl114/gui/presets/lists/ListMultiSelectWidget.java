package me.matl114.gui.presets.lists;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import me.matl114.gui.Constants;
import me.matl114.gui.FilterService;
import me.matl114.gui.basic.*;
import me.matl114.gui.elements.IconElement;
import me.matl114.gui.interfaces.DefaultElementFactory;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.CommonColors;

@Getter
@Setter
@Accessors(fluent = true, chain = true)
public class ListMultiSelectWidget<W> extends ScrollableWidget {
    Map<W, AttrKeyValue<Boolean>> list;
    int entryHeight;
    List<Map.Entry<W, AttrKeyValue<Boolean>>> filterList;
    BiFunction<W, AttrKeyValue<Boolean>, RenderHandler> renderFactory;
    FilterService.Filter<W> filter;
    ValueAccessor<String> filterInput;
    ValueAccessor<Boolean> regexFilterInput;
    boolean showFilter = true;
    boolean modifiable = true;
    protected ElementFactory elementFactory;
    protected final DynamicListWidget rows;
    protected Predicate<W> show = value -> true;
    protected BiFunction<ElementFactory, W, DrawableWidget> widgetFactory;

    public Set<W> buildSelected() {
        return list.entrySet().stream()
                .filter(i -> i.getValue().get() == Boolean.TRUE)
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public static ListMultiSelectWidget<String> stringCollection(
            List<String> list, Set<String> currentSelection, int x, int y, int dx, int dy, int height) {
        return new ListMultiSelectWidget<String>(
                list,
                currentSelection,
                (str, bl) -> RenderHandler.ofAutoScaleText(Component.translatable(str), CommonColors.WHITE),
                ValueAccessor.holder(""),
                FilterService.STRING_FILTER,
                x,
                y,
                dx,
                dy,
                height);
    }

    public ListMultiSelectWidget(
            List<W> lst,
            Set<W> currentSelection,
            BiFunction<W, AttrKeyValue<Boolean>, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            FilterService.Filter<W> filter,
            int x,
            int y,
            int dx,
            int dy,
            int height) {
        this(
                lst,
                currentSelection,
                renderFactory,
                filterInput,
                filter,
                x,
                y,
                dx,
                dy,
                height,
                ValueAccessor.holder(false),
                true,
                DefaultElementFactory.INSTANCE);
    }

    public ListMultiSelectWidget(
            List<W> lst,
            Set<W> currentSelection,
            BiFunction<W, AttrKeyValue<Boolean>, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            FilterService.Filter<W> filter,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ValueAccessor<Boolean> regexFilterInput,
            boolean showFilter) {
        this(
                lst,
                currentSelection,
                renderFactory,
                filterInput,
                filter,
                x,
                y,
                dx,
                dy,
                height,
                regexFilterInput,
                showFilter,
                DefaultElementFactory.INSTANCE);
    }

    public ListMultiSelectWidget(
            List<W> lst,
            Set<W> currentSelection,
            BiFunction<W, AttrKeyValue<Boolean>, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            FilterService.Filter<W> filter,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ValueAccessor<Boolean> regexFilterInput,
            boolean showFilter,
            ElementFactory elementFactory) {
        super(x, y, dx, dy);
        this.list = new LinkedHashMap<>();
        for (var shit : lst) {
            this.list.put(
                    shit,
                    AttrKeyValue.bool("widget.gui.list-multi-select-widget.selected", currentSelection.contains(shit)));
        }
        this.entryHeight = height;
        this.filter = filter;
        this.filterInput = filterInput;
        this.regexFilterInput = regexFilterInput;
        this.showFilter = showFilter;
        this.renderFactory = renderFactory;
        this.elementFactory = elementFactory;
        this.rows = new DynamicListWidget(0, 0, dx);
        addScrollingWidget(rows);
        init();
    }

    public Set<W> getSelected() {
        return buildSelected();
    }

    public Set<W> getSelectedValues() {
        return getSelected();
    }

    public ListMultiSelectWidget<W> show(Predicate<W> predicate) {
        this.show = predicate;
        updateFilterList();
        return this;
    }

    public ListMultiSelectWidget<W> widgetFactory(BiFunction<ElementFactory, W, DrawableWidget> factory) {
        this.widgetFactory = factory;
        updateFilterList();
        return this;
    }

    public ListMultiSelectWidget<W> widgetFactory(Function<W, DrawableWidget> factory) {
        return widgetFactory((elementFactory, value) -> factory.apply(value));
    }

    public int entryContentWidth() {
        return dx - (selectionButtonSize() + 2);
    }

    private int selectionButtonSize() {
        return Math.min(11, Math.max(1, entryHeight - 2));
    }

    protected void refreshList() {
        rows.clearChildren();
        int size = this.filterList.size();
        for (var i = 0; i < size; ++i) {
            rows.addDrawableChild(generateEntry(i));
        }
    }

    protected DrawableWidget generateEntry(int index) {
        Map.Entry<W, AttrKeyValue<Boolean>> triplet = this.filterList.get(index);
        var attrKeyValue = triplet.getValue();
        int buttonSize = selectionButtonSize();
        int contentX = buttonSize + 2;
        if (widgetFactory != null) {
            ValueAccessor<Boolean> selectionValue = ValueAccessor.of(attrKeyValue::get, value -> {
                if (modifiable) attrKeyValue.accept(value);
            });
            DrawableWidget content = widgetFactory.apply(elementFactory, triplet.getKey());
            DrawableWidget selectBackground = ExecutableWidget.instance(0, 0, dx, entryHeight)
                    .setElementHandler(elementFactory.createSelectBackground(selectionValue));
            DrawableWidget selectionButton = createSelectionButton(attrKeyValue, selectionValue, buttonSize);
            return new SubScreenWidget(0, 0, dx, entryHeight)
                    .addDrawableChild(selectBackground)
                    .addDrawableChild(selectionButton)
                    .addDrawableChild(new SubScreenWidget(contentX, 0, entryContentWidth(), entryHeight)
                            .addDrawableChild(content));
        }
        RenderHandler renderHandler = renderFactory.apply(triplet.getKey(), attrKeyValue);
        renderHandler =
                renderHandler.combineRender((element, context, mouseX, mouseY, delta, alpha, shouldHighlight) -> {
                    if (attrKeyValue.get() == Boolean.TRUE) {
                        RenderHandler.drawHighLightBox(context, -contentX, 0, this.dx, this.entryHeight, CommonColors.WHITE);
                    }
                });
        Runnable toggleSelection = () -> {
            if (modifiable) {
                attrKeyValue.accept(attrKeyValue.get() != Boolean.TRUE);
            }
            // Do not resort when the value changes because the player may click accidentally.
        };
        ValueAccessor<Boolean> selectionValue = ValueAccessor.of(attrKeyValue::get, value -> {
            if (modifiable) attrKeyValue.accept(value);
        });
        DrawableWidget selectionButton = createSelectionButton(attrKeyValue, selectionValue, buttonSize);
        DrawableWidget entry = ExecutableWidget.instance(contentX, 0, this.dx - contentX, this.entryHeight)
                .setInputHandler(InputHandler.run(toggleSelection))
                .setRenderHandler(renderHandler);
        return new SubScreenWidget(0, 0, this.dx, this.entryHeight)
                .addDrawableChild(selectionButton)
                .addDrawableChild(entry);
    }

    private DrawableWidget createSelectionButton(
            AttrKeyValue<Boolean> attrKeyValue, ValueAccessor<Boolean> selectionValue, int buttonSize) {
        return ExecutableWidget.instance(1, (entryHeight - buttonSize) / 2, buttonSize, buttonSize)
                .setElementHandler(elementFactory.createToggleButton(
                        () -> Component.empty(),
                        () -> List.of(Component.literal(
                                attrKeyValue.get() == Boolean.TRUE ? "Remove selection" : "Add selection")),
                        selectionValue))
                .setPriority(1);
    }

    public void updateFilterList() {
        Comparator<Map.Entry<W, AttrKeyValue<Boolean>>> comparator = (o1, o2) -> {
            if (o1.getValue().get() && !o2.getValue().get()) {
                return -1;
            } else if (!o1.getValue().get() && o2.getValue().get()) {
                return 1;
            } else {
                return 0;
            }
        };
        filterList = list.entrySet().stream()
                .filter(i -> show.test(i.getKey())
                        && (filter == null
                                || filter.isAccepted(i.getKey(), filterInput.getValue(), regexFilterInput.getValue())))
                .sorted(comparator)
                .toList();

        refreshList();
    }

    public void selectAllShown() {
        if (modifiable) this.filterList.forEach(s -> s.getValue().accept(true));
    }

    public void unselectAllShown() {
        if (modifiable) this.filterList.forEach(s -> s.getValue().accept(false));
    }

    protected void init() {
        int textHeight = Math.min(20, this.entryHeight);
        if (showFilter) {
            var filterValue = FilterService.createFilterValue(filterInput, this::updateFilterList);
            this.scrollableBorder.addDrawableChild(
                    ExecutableWidget.instance(1, -textHeight + 1, dx - 1 - 4 * textHeight, textHeight - 2)
                            .setElementHandler(elementFactory.createInput(filterValue)));
            this.scrollableBorder.addDrawableChild(elementFactory.createExecuteButton(
                    () -> Component.literal("×"),
                    () -> ChatUtils.parseTooltipsTranslation("widget.gui.filter-service.reset-filter.tooltips", ""),
                    ButtonAction.run(() -> filterValue.setInput("")),
                    dx - 4 * textHeight,
                    -textHeight + 1,
                    textHeight - 2,
                    textHeight - 2));
            ValueAccessor<Boolean> regexAccessor = ValueAccessor.of(regexFilterInput::getValue, value -> {
                regexFilterInput.setValue(value);
                updateFilterList();
            });
            this.scrollableBorder.addDrawableChild(
                    ExecutableWidget.instance(dx - 3 * textHeight, -textHeight + 1, textHeight - 2, textHeight - 2)
                            .setElementHandler(elementFactory.createToggleButton(
                                    () -> Component.literal("(.*)"),
                                    () -> ChatUtils.parseTooltipsTranslation(
                                            "widget.gui.filter-service.use-regex.tooltips", ""),
                                    regexAccessor)));
            SubScreenWidget widget =
                    new SubScreenWidget(dx - 2 * textHeight, -textHeight + 1, 2 * textHeight, textHeight - 2);
            widget.addDrawableChild(elementFactory.createElement(
                    IconElement.fixedGui(Constants.LIST_TAG_SPRITE, ButtonAction.run(this::selectAllShown))
                            .withTooltips(TooltipHandler.of(ChatUtils.parseTooltipsTranslation(
                                    "widget.gui.list-multi-select-widget.select-all.tooltips", ""))),
                    null,
                    null,
                    1,
                    0,
                    textHeight - 2,
                    textHeight - 2));
            widget.addDrawableChild(elementFactory.createElement(
                    IconElement.fixedGui(Constants.REMOVE_SPRITE, ButtonAction.run(this::unselectAllShown))
                            .withTooltips(TooltipHandler.of(ChatUtils.parseTooltipsTranslation(
                                    "widget.gui.list-multi-select-widget.unselect-all.tooltips", ""))),
                    null,
                    null,
                    1 + textHeight,
                    0,
                    textHeight - 2,
                    textHeight - 2));
            this.scrollableBorder.addDrawableChild(widget);
        }
        this.updateFilterList();
    }
}
