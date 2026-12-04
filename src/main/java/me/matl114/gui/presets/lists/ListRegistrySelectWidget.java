package me.matl114.gui.presets.lists;

import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;
import me.matl114.gui.FilterService;
import me.matl114.gui.basic.*;
import me.matl114.gui.interfaces.DefaultElementFactory;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.gui.presets.single.RegistryDisplays;
import me.matl114.utils.config.ValueAccessor;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import oshi.util.tuples.Triplet;

public class ListRegistrySelectWidget<T> extends ListSelectWidget<Triplet<Component, Identifier, T>> {
    public T getSelectedRegistry() {
        return selected() == null ? null : selected().getC();
    }

    private static final BiPredicate<Triplet<Component, Identifier, Object>, String> filter = (s, b) -> {
        String id = s.getB().toString();
        if (FilterService.nameMatch(id, b)) {
            return true;
        }
        String zhcn = s.getA().getString();
        if (FilterService.nameMatch(zhcn, b)) {
            return true;
        }
        return false;
    };

    public ListRegistrySelectWidget(
            List<Triplet<Component, Identifier, T>> list,
            Function<Triplet<Component, Identifier, T>, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            int x,
            int y,
            int dx,
            int dy,
            int height) {
        this(list, renderFactory, filterInput, x, y, dx, dy, height, DefaultElementFactory.INSTANCE);
    }

    public ListRegistrySelectWidget(
            List<Triplet<Component, Identifier, T>> list,
            Function<Triplet<Component, Identifier, T>, RenderHandler> renderFactory,
            ValueAccessor<String> filterInput,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ElementFactory elementFactory) {
        super(list, renderFactory, filterInput, (BiPredicate) filter, x, y, dx, dy, height, elementFactory);
    }

    public static <T> List<T> listRegistry(Registry<T> registry) {
        return registry.stream().toList();
    }

    public static <T> List<Triplet<Component, Identifier, T>> list(
            List<T> lst, Registry<T> registry, Function<T, Component> localization) {
        return lst.stream()
                .map(s -> new Triplet<Component, Identifier, T>(localization.apply(s), registry.getKey(s), s))
                .toList();
    }

    public static <T> ListRegistrySelectWidget<T> registry(
            Registry<T> registry, ValueAccessor<String> filterInput, int x, int y, int dx, int dy, int height) {
        return registry(registry, filterInput, x, y, dx, dy, height, DefaultElementFactory.INSTANCE);
    }

    public static <T> ListRegistrySelectWidget<T> registry(
            Registry<T> registry,
            ValueAccessor<String> filterInput,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ElementFactory elementFactory) {
        ListRegistrySelectWidget<T> widget = new ListRegistrySelectWidget<>(
                list(listRegistry(registry), registry, RegistryDisplays::getDisplay),
                (trp) -> RegistryDisplays.of(registry, trp.getC(), trp.getA(), trp.getB()),
                filterInput,
                x,
                y,
                dx,
                dy,
                height,
                elementFactory);
        widget.widgetFactory((factory, trp) -> ExecutableWidget.instance(0, 0, dx, height)
                .setRenderHandler(RegistryDisplays.of(registry, trp.getC(), trp.getA(), trp.getB())));
        return widget;
    }

    public static <T> ListRegistrySelectWidget<T> registry(
            List<T> data,
            Registry<T> registry,
            ValueAccessor<String> filterInput,
            int x,
            int y,
            int dx,
            int dy,
            int height) {
        return registry(data, registry, filterInput, x, y, dx, dy, height, DefaultElementFactory.INSTANCE);
    }

    public static <T> ListRegistrySelectWidget<T> registry(
            List<T> data,
            Registry<T> registry,
            ValueAccessor<String> filterInput,
            int x,
            int y,
            int dx,
            int dy,
            int height,
            ElementFactory elementFactory) {
        ListRegistrySelectWidget<T> widget = new ListRegistrySelectWidget<>(
                list(data, registry, RegistryDisplays::getDisplay),
                (trp) -> RegistryDisplays.of(registry, trp.getC(), trp.getA(), trp.getB()),
                filterInput,
                x,
                y,
                dx,
                dy,
                height,
                elementFactory);
        widget.widgetFactory((factory, trp) -> ExecutableWidget.instance(0, 0, dx, height)
                .setRenderHandler(RegistryDisplays.of(registry, trp.getC(), trp.getA(), trp.getB())));
        return widget;
    }
}
