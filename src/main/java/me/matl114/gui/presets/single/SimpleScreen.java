package me.matl114.gui.presets.single;

import me.matl114.gui.GenericBackGroundScreen;
import me.matl114.gui.basic.ContentDelegateWidget;
import me.matl114.gui.basic.DrawableWidget;
import net.minecraft.network.chat.Component;

public class SimpleScreen extends GenericBackGroundScreen {
    DrawableWidget widget;

    public SimpleScreen(Component title, int backgroundWidth, int backgroundDefaultHeight, DrawableWidget widget) {
        super(title, backgroundWidth, backgroundDefaultHeight);
        // the widget is laid out against the full background, so shrink instead of cutting the background
        setMinScreenSize(backgroundWidth, backgroundDefaultHeight + 24);
        this.widget = widget;
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();

        new ContentDelegateWidget<>(this.x, this.y, 0, 0)
                .setContentDelegate(this.widget)
                .addTo(this);
    }
}
