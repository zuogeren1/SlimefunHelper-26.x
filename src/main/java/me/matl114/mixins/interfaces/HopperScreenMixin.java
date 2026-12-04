package me.matl114.mixins.interfaces;

import me.matl114.accessors.interfaces.TileInventory;
import me.matl114.hacks.InteractionTasks;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.HopperScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HopperScreen.class)
public abstract class HopperScreenMixin extends AbstractContainerScreen<HopperMenu> implements TileInventory {
    @Unique
    private BlockPos pos;

    @Unique
    public BlockPos getPos() {
        return this.pos;
    }

    @Unique
    private Block cacheBlockType;

    @Unique
    public Block getBlockType() {
        return this.cacheBlockType;
    }

    @Unique
    private ClientLevel world;

    @Unique
    public ClientLevel getWorld() {
        return this.world;
    }

    @Unique
    private ContainerPosition containerPosition;

    @Unique
    public ContainerPosition getContainerPosition() {
        return this.containerPosition;
    }

    @Unique
    public AbstractContainerScreen<?> castHandled() {
        return this;
    }

    public HopperScreenMixin(HopperMenu handler, Inventory inventory, Component title) {
        super(handler, inventory, title);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void initTileInventory(
            HopperMenu handler, Inventory inventory, Component title, CallbackInfo ci) {
        this.world = Minecraft.getInstance().level;
        this.pos = InteractionTasks.predictBlockScreenFrom(block -> block == Blocks.HOPPER);
        if (this.pos != null && this.world != null) {
            this.cacheBlockType = this.world.getBlockState(this.pos).getBlock();
            this.containerPosition = ContainerPosition.ofSingle(this.world, this.pos);
        }
        if (this.menu instanceof TileInventory.Handler tileHandler) {
            tileHandler.sync(this);
        }
    }
}
