package me.matl114.gui.complex.tree;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;
import me.matl114.gui.basic.AbstractElement;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.ExecutableWidget;
import me.matl114.gui.basic.SubScreenWidget;
import me.matl114.utils.collections.TreeNode;
import me.matl114.versioned.api.VDrawContext;
import org.jetbrains.annotations.Nullable;

/** Displays a generic tree using a node-widget factory and an orientation mapping. */
public abstract class TreeView<T> extends SubScreenWidget {
    private final Function<T, DrawableWidget> widgetFactory;
    private final int nodeWidth;
    private final int nodeHeight;

    private @Nullable TreeNode<T> root;
    private int siblingGap = 4;
    private int levelGap = 6;
    private int lineColor = 0xFFA0A0A0;
    private int lineWidth = 1;
    private int contentBreadth;
    private int contentDepth;

    /** Creates a tree view with fixed node cell dimensions. */
    protected TreeView(int x, int y, Function<T, DrawableWidget> widgetFactory, int nodeWidth, int nodeHeight) {
        super(x, y, 0, 0);
        this.widgetFactory = widgetFactory;
        this.nodeWidth = nodeWidth;
        this.nodeHeight = nodeHeight;
    }

    /** Sets the horizontal or vertical spacing between sibling cells. */
    public TreeView<T> setSiblingGap(int siblingGap) {
        this.siblingGap = siblingGap;
        return this;
    }

    /** Sets the spacing between parent and child levels. */
    public TreeView<T> setLevelGap(int levelGap) {
        this.levelGap = levelGap;
        return this;
    }

    /** Sets the connector color. */
    public TreeView<T> setLineColor(int lineColor) {
        this.lineColor = lineColor;
        return this;
    }

    /** Sets connector thickness in pixels. */
    public TreeView<T> setLineWidth(int lineWidth) {
        this.lineWidth = lineWidth;
        return this;
    }

    /** Sets the root node and rebuilds the view. */
    public TreeView<T> setRoot(@Nullable TreeNode<T> root) {
        this.root = root;
        rebuild();
        return this;
    }

    /** Returns the root node, or null when the view is empty. */
    public @Nullable TreeNode<T> getRoot() {
        return root;
    }

    /** Recomputes node positions, connectors, and content dimensions. */
    public void rebuild() {
        clearChildren();
        if (root == null) {
            contentBreadth = 0;
            contentDepth = 0;
            width(0);
            height(0);
            return;
        }

        IdentityHashMap<TreeNode<T>, Layout> layouts = new IdentityHashMap<>();
        List<TreeNode<T>> nodes = new ArrayList<>();
        int[] leafIndex = {0};
        int[] maxDepth = {0};
        assign(root, 0, leafIndex, maxDepth, layouts, nodes);

        contentBreadth = leafIndex[0] * breadthStep() - siblingGap;
        contentDepth = (maxDepth[0] + 1) * depthStep() - levelGap;

        addConnectors(root, layouts);
        for (TreeNode<T> node : nodes) {
            Layout layout = layouts.get(node);
            int breadthStart = layout.center() - breadthSize() / 2;
            int depthStart = layout.depth() * depthStep();
            DrawableWidget widget = widgetFactory.apply(node.getValue());
            if (widget != null) {
                widget.setX(toX(breadthStart, depthStart));
                widget.setY(toY(breadthStart, depthStart));
                addDrawableChild(widget);
            }
        }

        width(contentWidth());
        height(contentHeight());
    }

    /** Returns the tree content width in pixels. */
    public int contentWidth() {
        return root == null ? 0 : toWidth(contentBreadth, contentDepth);
    }

    /** Returns the tree content height in pixels. */
    public int contentHeight() {
        return root == null ? 0 : toHeight(contentBreadth, contentDepth);
    }

    /** Returns the node cell width. */
    protected int nodeWidth() {
        return nodeWidth;
    }

    /** Returns the node cell height. */
    protected int nodeHeight() {
        return nodeHeight;
    }

    /** Returns the sibling-axis extent of a node. */
    protected abstract int breadthSize();

    /** Returns the level-axis extent of a node. */
    protected abstract int depthSize();

    /** Maps breadth and depth coordinates to x. */
    protected abstract int toX(int breadth, int depth);

    /** Maps breadth and depth coordinates to y. */
    protected abstract int toY(int breadth, int depth);

    /** Maps breadth and depth lengths to a widget width. */
    protected abstract int toWidth(int breadthLength, int depthLength);

    /** Maps breadth and depth lengths to a widget height. */
    protected abstract int toHeight(int breadthLength, int depthLength);

    private int breadthStep() {
        return breadthSize() + siblingGap;
    }

    private int depthStep() {
        return depthSize() + levelGap;
    }

    private int assign(
            TreeNode<T> node,
            int depth,
            int[] leafIndex,
            int[] maxDepth,
            IdentityHashMap<TreeNode<T>, Layout> layouts,
            List<TreeNode<T>> nodes) {
        nodes.add(node);
        maxDepth[0] = Math.max(maxDepth[0], depth);
        List<TreeNode<T>> nodeChildList = node.getChildren();

        int center;
        if (nodeChildList.isEmpty()) {
            center = leafIndex[0]++ * breadthStep() + breadthSize() / 2;
        } else {
            int firstCenter = 0;
            int lastCenter = 0;
            for (int i = 0; i < nodeChildList.size(); i++) {
                int childCenter = assign(nodeChildList.get(i), depth + 1, leafIndex, maxDepth, layouts, nodes);
                if (i == 0) firstCenter = childCenter;
                lastCenter = childCenter;
            }
            center = (firstCenter + lastCenter) / 2;
        }
        layouts.put(node, new Layout(center, depth));
        return center;
    }

    private void addConnectors(TreeNode<T> node, IdentityHashMap<TreeNode<T>, Layout> layouts) {
        List<TreeNode<T>> nodeChildList = node.getChildren();
        if (nodeChildList.isEmpty()) return;

        Layout parent = layouts.get(node);
        int parentEnd = parent.depth() * depthStep() + depthSize();
        int bus = parentEnd + levelGap / 2;
        int thickness = Math.max(1, lineWidth);
        addLine(
                parent.center() - thickness / 2,
                Math.min(parentEnd, bus),
                thickness,
                Math.max(1, Math.abs(bus - parentEnd) + 1));

        int firstChildCenter = layouts.get(nodeChildList.get(0)).center();
        int lastChildCenter =
                layouts.get(nodeChildList.get(nodeChildList.size() - 1)).center();
        if (nodeChildList.size() != 1 || firstChildCenter != parent.center()) {
            addLine(
                    Math.min(firstChildCenter, lastChildCenter),
                    bus - thickness / 2,
                    Math.max(1, Math.abs(lastChildCenter - firstChildCenter) + 1),
                    thickness);
        }

        for (TreeNode<T> child : nodeChildList) {
            Layout childLayout = layouts.get(child);
            int childStart = childLayout.depth() * depthStep();
            addLine(
                    childLayout.center() - thickness / 2,
                    Math.min(bus, childStart),
                    thickness,
                    Math.max(1, Math.abs(childStart - bus) + 1));
            addConnectors(child, layouts);
        }
    }

    /** Adds an unselectable connector box in breadth and depth coordinates. */
    protected void addLine(int breadthStart, int depthStart, int breadthLength, int depthLength) {
        int x = toX(breadthStart, depthStart);
        int y = toY(breadthStart, depthStart);
        int width = Math.max(1, toWidth(breadthLength, depthLength));
        int height = Math.max(1, toHeight(breadthLength, depthLength));
        addDrawableChild(ExecutableWidget.instance(x, y, width, height).setElementHandler(new LineElement(lineColor)));
    }

    private record Layout(int center, int depth) {}

    private static final class LineElement extends AbstractElement {
        private final int color;

        private LineElement(int color) {
            this.color = color;
            setShowTooltips(false);
        }

        @Override
        public void renderCentered0(
                DrawableWidget element,
                VDrawContext context,
                int mouseX,
                int mouseY,
                float delta,
                float alpha,
                boolean shouldHighlight) {
            context.fill(0, 0, element.getTextureWidth(), element.getTextureHeight(), color);
        }
    }
}
