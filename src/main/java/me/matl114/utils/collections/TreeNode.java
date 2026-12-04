package me.matl114.utils.collections;

import java.util.List;

public class TreeNode<T> {
    private final T value;
    private final List<TreeNode<T>> children;

    public TreeNode(T value) {
        this(value, List.of());
    }

    public TreeNode(T value, List<TreeNode<T>> children) {
        this.value = value;
        this.children = children == null ? List.of() : List.copyOf(children);
    }

    public T getValue() {
        return value;
    }

    public List<TreeNode<T>> getChildren() {
        return children;
    }

    public boolean isLeaf() {
        return children.isEmpty();
    }
}
