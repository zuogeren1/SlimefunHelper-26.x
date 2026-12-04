package me.matl114.gui.complex.tree;

import java.util.function.Function;
import me.matl114.gui.basic.DrawableWidget;

/** Lays out the root above its children. */
public class VerticalTreeView<T> extends TreeView<T> {
    /** Creates a top-down tree view. */
    public VerticalTreeView(int x, int y, Function<T, DrawableWidget> widgetFactory, int nodeWidth, int nodeHeight) {
        super(x, y, widgetFactory, nodeWidth, nodeHeight);
    }

    @Override
    protected int breadthSize() {
        return nodeWidth();
    }

    @Override
    protected int depthSize() {
        return nodeHeight();
    }

    @Override
    protected int toX(int breadth, int depth) {
        return breadth;
    }

    @Override
    protected int toY(int breadth, int depth) {
        return depth;
    }

    @Override
    protected int toWidth(int breadthLength, int depthLength) {
        return breadthLength;
    }

    @Override
    protected int toHeight(int breadthLength, int depthLength) {
        return depthLength;
    }
}
