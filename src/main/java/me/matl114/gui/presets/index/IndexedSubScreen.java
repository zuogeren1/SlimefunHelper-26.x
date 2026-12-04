package me.matl114.gui.presets.index;

import java.util.*;
import me.matl114.gui.basic.*;
import me.matl114.gui.interfaces.DefaultElementFactory;
import me.matl114.gui.presets.lists.ListImmutableWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;

public abstract class IndexedSubScreen<T, W extends GuiEventListener & Renderable & NarratableEntry> extends SubScreenWidget {
    private static final int INDEX_SCROLLBAR_GAP = 16;

    protected List<T> list;
    protected ListImmutableWidget<T> selectedList;
    private ContentDelegateWidget<W> displayedList;
    protected int indexDx;
    protected int buttonDy;
    protected T currentSelected = null;

    protected IndexedSubScreen(List<T> list, int x, int y, int dx, int dy, int indexDx, int indexDy) {
        super(x, y, dx, dy);
        this.list = list;
        this.indexDx = indexDx;
        this.buttonDy = indexDy;
        init();
    }

    protected abstract ElementHandler createIndexHandler(T val);

    public abstract void setGlobal(T config);

    protected abstract W createSelectingDisplayWidget(T val);

    public abstract T getGlobal();

    protected void init() {

        this.selectedList = new ListImmutableWidget<>(
                        list,
                        (factory, value) -> ExecutableWidget.instance(0, 0, this.indexDx, this.buttonDy)
                                .setElementHandler(createIndexHandler(value)),
                        null,
                        null,
                        0,
                        0,
                        this.indexDx + 4,
                        this.dy,
                        DefaultElementFactory.INSTANCE)
                .addToSub(this);
        this.displayedList = new ContentDelegateWidget<>(
                        this.indexDx + INDEX_SCROLLBAR_GAP,
                        0,
                        Math.max(1, this.dx - this.indexDx - INDEX_SCROLLBAR_GAP),
                        this.dy)
                .addToSub(this);
        T selected = getGlobal();
        selectIndexToDisplay(selected, false);
    }

    public void selectIndexToDisplay(T key, boolean force) {
        if (!Objects.equals(currentSelected, key) || force) {
            if (currentSelected != null) {
                saveSelected();
            }
            currentSelected = key;
            this.displayedList.setContentDelegate(key == null ? null : createSelectingDisplayWidget(key));
        }
    }

    public W getDisplaying() {
        return this.displayedList.getDelegate();
    }

    public abstract void saveSelected();
}
