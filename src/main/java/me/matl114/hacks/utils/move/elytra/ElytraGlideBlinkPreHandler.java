package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.ElytraExtra;

/**
 * First half of the elytra glide blink around a takeoff and a kept fall-flying reset: runs before every other
 * handler and starts queueing the outbound packets, so whatever the handlers send goes out with the takeoff. {@link
 * ElytraGlideBlinkPostHandler} runs after them and sends or drops the queue.
 *
 * <p>Only the takeoff and reset parts of the blink live here; the rest of the blink, and the queued flags both
 * handlers share, stay in {@link ElytraExtra}.
 */
public class ElytraGlideBlinkPreHandler implements ElytraHandler {
    public static final int PRIORITY = 0;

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
            extra.startOutboundQueue();
        }
    }

    @Override
    public void onHandleDelayReset(Event<Void> event) {
        boolean queued = extra.hasPendingBlinkStartFallFlying();
        extra.blinkResetQueued = queued;
        if (queued) {
            extra.flushImmediately();
            extra.startOutboundQueue();
        }
    }
}