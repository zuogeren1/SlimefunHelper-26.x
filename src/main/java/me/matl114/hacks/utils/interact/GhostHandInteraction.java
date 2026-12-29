package me.matl114.hacks.utils.interact;

import me.matl114.hacks.InteractionTasks;
import me.matl114.hacks.utils.enums.LegalInteractMode;
import me.matl114.hacks.utils.move.Rotation;
import me.matl114.hacks.utils.player.InteractResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;

public record GhostHandInteraction(Runnable swap, InteractHandler handler, Runnable restore) {
    public boolean isUse() {
        return handler instanceof UseHandler;
    }

    public boolean isUseOnBlock() {
        return handler instanceof UseOnBlockHandler;
    }

    public UseOnBlockHandler useOnBlockHandler() {
        return (UseOnBlockHandler) handler;
    }

    public UseHandler useHandler() {
        return (UseHandler) handler;
    }

    public InteractResult useOn(LegalInteractMode mode, InteractionHand hand, BlockHitResult hitResult, boolean swingHand) {
        if (isUseOnBlock()) {
            swap.run();
            try {
                return InteractionTasks.handlePlaceMode(
                        mode, new TaskAction.UseOnBlock((UseOnBlockHandler) handler, hand, hitResult), swingHand);
            } finally {
                InteractionTasks.finishInteractGhostHand(mode, restore);
            }
        } else {
            return InteractResult.UNREACHABLE_STATE;
        }
    }

    public InteractResult use(LegalInteractMode mode, InteractionHand hand, Rotation rotation) {
        if (isUse()) {
            swap.run();
            try {
                return InteractionTasks.handlePlaceMode(
                        mode, new TaskAction.UseItem((UseHandler) handler, hand, rotation), false);
            } finally {
                InteractionTasks.finishInteractGhostHand(mode, restore);
            }
        } else {
            return InteractResult.UNREACHABLE_STATE;
        }
    }

    public InteractResult sendUse(InteractionHand hand, Rotation rotation) {
        if (isUse()) {
            swap.run();
            try {
                ((UseHandler) handler).interact(hand, rotation);
                return InteractResult.SUCCESS;
            } finally {
                restore.run();
            }
        } else {
            return InteractResult.UNREACHABLE_STATE;
        }
    }
}
