package me.matl114.accessors.events;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;

public interface ClientPlayerInteractionManagerAccess {
    public InteractionResult simulateInteractBlock(InteractionHand hand, BlockHitResult hitResult);

    public InteractionResult simulateInteractItem(InteractionHand hand);

    public static ClientPlayerInteractionManagerAccess of(MultiPlayerGameMode m) {
        return (ClientPlayerInteractionManagerAccess) m;
    }
}
