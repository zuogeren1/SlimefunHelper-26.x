package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;

/**
 * First half of the elytra glide blink around a takeoff and a kept fall-flying reset: runs before every other
 * handler and starts queueing the outbound packets, so whatever the handlers send goes out with the takeoff. {@link
 * ElytraGlideBlinkPostHandler} runs after them and sends or keeps the queue.
 *
 * <p>Both a takeoff and a reset queue in the method-level layer only (a reset sends the module-level queue of the
 * blink transaction first); the post handler moves it into the module-level layer of the blink transaction.
 *
 * <p>Only the takeoff and reset parts of the blink live here; the rest of the blink, and the queued flags both
 * handlers share, stay in {@link ElytraExtra}.
 */
public class ElytraGlideBlinkPreHandler implements ElytraHandler {
    public static final int PRIORITY = Integer.MIN_VALUE;

    private final ElytraExtra extra;

    public ElytraGlideBlinkPreHandler(ElytraExtra extra) {
        this.extra = extra;
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public void onTakeOff(Event<Boolean> event) {
        boolean queued = extra.elytraBlinkEnable.get() && extra.canContinueArmorGliding();
        extra.blinkTakeOffQueued = queued;
        if (queued) {
            extra.startMethodQueue();
        }
    }

    /**
     * For a takeoff a handler starts outside the handler events (the TICK_3C3U armor glide takeoff after its delay):
     * inside a blink transaction, starts queueing it in the method-level layer like {@link #onTakeOff}. Pass the
     * result to {@link ElytraGlideBlinkPostHandler#endExternalTakeOff} after the takeoff.
     *
     * @return whether the takeoff is queued
     */
    public boolean beginExternalTakeOff() {
        boolean queued = extra.hasPendingBlinkStartFallFlying();
        if (queued) {
            extra.startMethodQueue();
        }
        return queued;
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        boolean queued = extra.hasPendingBlinkStartFallFlying();
        extra.blinkResetQueued = queued;
        if (queued) {
            // send what the blink transaction queued so far, then queue this reset in the method-level layer
            extra.flushImmediately();
            extra.startMethodQueue();
        }
    }
}