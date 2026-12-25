package me.matl114.gui.elements;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import me.matl114.gui.Constants;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.TextProvider;
import me.matl114.gui.basic.TooltipHandler;
import me.matl114.utils.ChatUtils;
import me.matl114.versioned.api.VDrawContext;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public class PageButtonElement extends ButtonElement {
    private IntSupplier maxPage;
    private IntSupplier pageGetter;
    private int delta;

    public static PageButtonElement prev(IntSupplier maxPage, IntSupplier page, IntConsumer set) {
        return new PageButtonElement(
                ChatUtils.parseTooltipsTranslation("widget.gui.page-button-element.prev.tooltips", ""),
                maxPage,
                page,
                set,
                -1);
    }

    public static PageButtonElement next(IntSupplier maxPage, IntSupplier page, IntConsumer set) {
        return new PageButtonElement(
                ChatUtils.parseTooltipsTranslation("widget.gui.page-button-element.next.tooltips", ""),
                maxPage,
                page,
                set,
                1);
    }

    public PageButtonElement(List<Component> pageSwitch, int maxPage, AtomicInteger page, boolean left) {
        this(pageSwitch, maxPage, page::get, page::set, left ? -1 : 1);
    }

    public PageButtonElement(
            List<Component> pageSwitch, int maxPage, IntSupplier pageGetter, IntConsumer pageSetter, int delta) {
        this(pageSwitch, () -> maxPage, pageGetter, pageSetter, delta);
    }

    public PageButtonElement(
            List<Component> pageSwitch, IntSupplier maxPage, IntSupplier pageGetter, IntConsumer pageSetter, int delta) {
        super(TextProvider.of(Component.empty()), ((element, widget, mouseButton) -> {
            int pageNow = pageGetter.getAsInt();
            //#if MC >= 260400
            //$$ int nextPage = Math.clamp(pageNow + delta, 1, maxPage.getAsInt());
            //#else
            int nextPage = Mth.clamp(pageNow + delta, 1, maxPage.getAsInt());
            //#endif
            pageSetter.accept(nextPage);
            return true;
        }));
        this.maxPage = maxPage;
        this.pageGetter = pageGetter;
        this.delta = delta;
        this.withTooltips(new TooltipHandler(pageSwitch));
    }

    public void renderTexture(VDrawContext context, DrawableWidget element, boolean highlight) {
        int tobe = pageGetter.getAsInt() + delta;
        boolean inactive = tobe <= 0 || tobe > maxPage.getAsInt();
        context.drawGuiTexture(
                (inactive
                        ? Constants.BUTTON_INACTIVE_SPRITE
                        : (highlight ? Constants.BUTTON_HIGHLIGHT_SPRITE : Constants.BUTTON_SPRITE)),
                0,
                0,
                element.getTextureWidth(),
                element.getTextureHeight());
        float x = (0.125f * element.getTextureWidth());
        float y = (0.125f * element.getTextureHeight());
        context.drawGuiTexture(
                delta < 0 ? Constants.ARROW_LEFT_SPRITE : Constants.ARROW_RIGHT_SPRITE,
                (int) x,
                (int) y,
                0,
                (int) (element.getTextureWidth() - x),
                (int) (element.getTextureHeight() - y));
    }
}
