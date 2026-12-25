package me.matl114.mixins.access;

import me.matl114.accessors.access.HandledScreenAccess;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Accessor;
//#if MC >= 260400
//$$ import java.util.List;
//$$ import net.minecraft.client.gui.components.inventory.SlotGroup;
//$$ import net.minecraft.client.gui.components.inventory.SlotWidget;
//#endif

@Mixin(AbstractContainerScreen.class)
public abstract class HandledScreenMixin extends Screen implements HandledScreenAccess {
    protected HandledScreenMixin(Component title) {
        super(title);
    }

//#if MC >= 260400
//$$ // 26.4.1 的 getHoveredSlot() 无参且读取真实鼠标坐标；按传入坐标查槽位需直接遍历槽位组
//$$ @Shadow
//$$ @Final
//$$ private List<SlotGroup> slotGroups;
//$$
//$$ @Override
//$$ @Unique
//$$ public Slot reallyGetSlotAt(double var1, double var3) {
//$$     for (SlotGroup group : this.slotGroups) {
//$$         for (SlotWidget slotWidget : group.children()) {
//$$             if (slotWidget.slot().isActive() && slotWidget.isMouseOver(var1, var3)) {
//$$                 return slotWidget.slot();
//$$             }
//$$         }
//$$     }
//$$     return null;
//$$ }
//#else
    @Shadow
    protected abstract Slot getHoveredSlot(double x, double y);

    @Override
    @Unique
    public Slot reallyGetSlotAt(double var1, double var3) {
        return getHoveredSlot(var1, var3);
    }
//#endif

    @Shadow
    protected int leftPos;

    @Shadow
    protected int topPos;

    @Accessor("leftPos")
    public abstract int getScreenX();

    @Accessor("topPos")
    public abstract int getScreenY();

    @Accessor("imageWidth")
    public abstract int getScreenBackgroundX();

    @Accessor("imageHeight")
    public abstract int getScreenBackgroundY();
}
