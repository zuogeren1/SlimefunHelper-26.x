package me.matl114.mixins.hack;

import me.matl114.accessors.access.MerchantScreenAccess;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
//#if MC >= 260400
//$$ import net.minecraft.client.gui.components.ScrollableLayout;
//#endif
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.network.chat.Component;
//#if MC >= 260400
//$$ import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
//#endif
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MerchantMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MerchantScreen.class)
@Environment(EnvType.CLIENT)
public abstract class VillagerTradeScreenMixin extends AbstractContainerScreen<MerchantMenu>
        implements MerchantScreenAccess {
    public VillagerTradeScreenMixin(MerchantMenu handler, Inventory inventory, Component title) {
        super(handler, inventory, title);
    }

    //#if MC >= 260400
    //$$ @Shadow
    //$$ private int selectedOfferIndex;

    //$$ @Shadow
    //$$ private boolean hasSelectedTrade;

    //$$ @Shadow
    //$$ private ScrollableLayout tradeArea;
    //#else
    @Shadow
    private int shopItem;

    @Shadow
    protected abstract void postButtonClick();

    @Shadow
    private int scrollOff;
    //#endif

    //#if MC >= 260400
    //$$ @Accessor("selectedOfferIndex")
    //$$ public abstract int getSelectedIndex();
    //#else
    @Accessor("shopItem")
    public abstract int getSelectedIndex();
    //#endif

    /**
     * 只改本地选中的交易项，不向服务端发同步包。
     *
     * <p>批量挑选交易时每换一项都发一次同步包会被服务端限流，
     * 因此先本地翻页，最后再用 {@link #setSelectedIndex(int)} 同步一次。
     */
    @Unique
    @Override
    //#if MC >= 260400
    //$$ public void selectIndexLocally(int index) {
    //$$     this.selectedOfferIndex = index;
    //$$     // 26.4.1 的交易列表由 ScrollableLayout 按像素滚动：行高 20px，可见窗口仍按 7 行算，
    //$$     // 选中行不在窗口内时让它落在最后一行。
    //$$     ScrollableLayout area = this.tradeArea;
    //$$     if (area != null) {
    //$$         double rowTop = (double) index * 20.0;
    //$$         double scroll = area.getScrollAmount();
    //$$         if (rowTop < scroll || rowTop >= scroll + 140.0) {
    //$$             area.setScrollAmount(Math.max(0.0, rowTop - 120.0));
    //$$         }
    //$$     }
    //$$ }
    //#else
    public void selectIndexLocally(int index) {
        this.shopItem = index;
        if (index < this.scrollOff || index >= this.scrollOff + 7) {
            this.scrollOff = Math.max(0, index - 6);
        }
    }
    //#endif

    @Unique
    @Override
    //#if MC >= 260400
    //$$ public void setSelectedIndex(int index) {
    //$$     // 与 MerchantScreen#selectTrade 同序：先更新本地选中态，再通知菜单并发送选择包。
    //$$     this.selectedOfferIndex = index;
    //$$     this.hasSelectedTrade = true;
    //$$     this.menu.setSelectionHint(index);
    //$$     this.menu.tryMoveItems(index);
    //$$     this.minecraft.getConnection().send(new ServerboundSelectTradePacket(index));
    //$$ }
    //#else
    public void setSelectedIndex(int index) {
        this.shopItem = index;
        postButtonClick();
    }
    //#endif
}
