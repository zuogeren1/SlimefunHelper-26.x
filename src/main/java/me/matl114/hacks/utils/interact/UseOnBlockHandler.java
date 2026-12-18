package me.matl114.hacks.utils.interact;

import me.matl114.hacks.InteractionTasks;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;

/** Abstraction of {@code interactBlock}: uses the item in {@code hand} on a block. */
@FunctionalInterface
public non-sealed interface UseOnBlockHandler extends InteractHandler {
    UseOnBlockHandler DEFAULT = InteractionTasks::interactBlock;

    InteractionResult interact(InteractionHand hand, BlockHitResult hitResult);
}
