package me.matl114.gui.complex.tree;

import java.util.function.Function;
import me.matl114.gui.basic.DrawableWidget;

/** Lays out the root to the left of its children. */
public class HorizontalTreeView<T> extends TreeView<T> {
    /** Creates a left-to-right tree view. */
    public HorizontalTreeView(int x, int y, Function<T, DrawableWidget> widgetFactory, int nodeWidth, int nodeHeight) {
        super(x, y, widgetFactory, nodeWidth, nodeHeight);
    }

    @Override
    protected int breadthSize() {
        return nodeHeight();
    }

    @Override
    protected int depthSize() {
        return nodeWidth();
    }

    @Override
    protected int toX(int breadth, int depth) {
        return depth;
    }

    @Override
    protected int toY(int breadth, int depth) {
        return breadth;
    }

    @Override
    protected int toWidth(int breadthLength, int depthLength) {
        return depthLength;
    }

    @Override
    protected int toHeight(int breadthLength, int depthLength) {
        return breadthLength;
    }
}
