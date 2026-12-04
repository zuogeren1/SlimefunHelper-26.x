package me.matl114.hacks.utils.player;

/**
 * represent a state of player trying to perform a rotate-move-interact action
 */
public enum InteractResult {
    SUCCESS,
    PENDING_SUCCESS,
    OUT_OF_RANGE,
    ROTATION_CONFLICT,
    UNREACHABLE_STATE;

    public boolean isSuccess() {
        return this == SUCCESS || this == PENDING_SUCCESS;
    }

    public boolean isDelayedFinish() {
        return this == PENDING_SUCCESS;
    }

    public boolean isFinished() {
        return this == SUCCESS;
    }
}
