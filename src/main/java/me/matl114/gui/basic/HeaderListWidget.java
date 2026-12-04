package me.matl114.gui.basic;

/**
 * Keeps the header fixed while the body scrolls inside a BoundedScrollListWidget capped to maxHeight minus the header
 * height; unbounded until a container calls setMaxHeight.
 */
public class HeaderListWidget extends DynamicListWidget implements HeightBounded {
    public static final int UNBOUNDED = Integer.MAX_VALUE / 4;

    private final DrawableWidget header;
    private final DynamicListWidget body;
    private final BoundedScrollListWidget list;
    private int maxHeight = UNBOUNDED;

    public HeaderListWidget(DrawableWidget header, DynamicListWidget body) {
        super(0, 0, Math.max(header.width(), body.width()));
        this.header = header;
        this.body = body;
        this.list = new BoundedScrollListWidget(0, 0, body, () -> Math.max(0, this.maxHeight - header.height()));
        addDrawableChild(header);
        addDrawableChild(list);
    }

    @Override
    public void setMaxHeight(int maxHeight) {
        this.maxHeight = Math.max(0, maxHeight);
    }

    public int getMaxHeight() {
        return maxHeight;
    }

    public DrawableWidget getHeader() {
        return header;
    }

    public DynamicListWidget getBody() {
        return body;
    }

    public BoundedScrollListWidget getList() {
        return list;
    }
}
