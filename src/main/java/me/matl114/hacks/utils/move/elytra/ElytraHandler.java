package me.matl114.hacks.utils.move.elytra;

import me.matl114.events.Event;
import me.matl114.events.impl.MetadataUpdate;
import me.matl114.hacks.utils.entity.LegalMovementManager;

/**
 * One feature that keeps the client gliding through a server-side fall-flying reset (armor glide, unbreakable
 * elytra, manually queued resets, ...). {@link me.matl114.hacks.modules.move.ElytraExtra} creates the handlers from
 * its handler factories and calls every event on every handler, lowest {@link #priority()} first:
 *
 * <ol>
 *   <li>{@link #onPreTick}: the client tick starts (PreTick);
 *   <li>{@link #onDataUpdate}: the server sent the local player's fall-flying flag while the client glides; a
 *       handler cancels the flag event to keep the client gliding through a reset;
 *   <li>{@link #onTakeOff}: the player tries to start gliding;
 *   <li>{@link #onHandleDelayReset}: the movement tick after a kept reset; every handler is called, the one that
 *       handles the reset cancels the event and the others check it;
 *   <li>{@link #onPreMove}: per movement tick processing right after;
 *   <li>{@link #onBeforePacket}: the player has moved, its input and movement packets are not sent yet;
 *   <li>{@link #onPostMove}: the movement tick ends (ElytraExtra's postModify).
 * </ol>
 */
public interface ElytraHandler {
    /** Order of every event: lower runs first. */
    int priority();

    /** The client tick starts (PreTick), only called while the player and world exist. */
    default void onPreTick(Event<Void> event) {}

    /**
     * The server updated the local player's fall-flying flag while the client is gliding. Every handler is called,
     * whatever the flag value.
     *
     * @param val {@code val.context} is the raw flag the server sent; cancel {@code val} to keep the client gliding
     *     through a reset (only used when the flag is false) and handle the reset in {@link #onHandleDelayReset}
     */
    default void onDataUpdate(Event<MetadataUpdate> event, Event<Boolean> val) {}

    /** The player switches into fall flying; set the context to true when this handler made gliding possible. */
    default void onTakeOff(Event<Boolean> event) {}

    /**
     * Handles a server reset kept by {@link #onDataUpdate}. Every handler is called even after one
     * handled it: check {@code event.isCancelled()} before handling, and cancel {@code event} when handled.
     */
    default void onHandleDelayReset(Event<Void> event) {}

    /** Per movement tick processing, after {@link #onHandleDelayReset}. */
    default void onPreMove(Event<LegalMovementManager> event) {}

    /**
     * The player has moved, right before the input and movement packets of this tick (in a vehicle too), after the chest
     * swap that follows a takeoff. Clicks belong here and not in {@link #onPostMove}: Grim (PacketOrderO) flags every
     * packet between the movement packet and the end tick packet.
     *
     * @param startFallFlyingThisTick whether the player started fall flying in this tick
     */
    default void onBeforePacket(Event<LegalMovementManager> event, boolean startFallFlyingThisTick) {}

    /**
     * The movement tick ends (ElytraExtra's postModify), after the movement packet and the rocket flush.
     *
     * @param startFallFlyingThisTick whether the player started fall flying in this tick
     */
    default void onPostMove(Event<LegalMovementManager> event, boolean startFallFlyingThisTick) {}

    /**
     * Whether this handler would keep a server fall-flying reset received now away from the client; a query for other
     * modules, the reset itself is kept in {@link #onDataUpdate}.
     */
    default boolean hasPendingFallFlyingReset() {
        return false;
    }

    /**
     * Whether inbound packets may be delayed while the server resets fall flying (see ElytraExtra's
     * fall-flying-reset-delay settings).
     */
    default boolean shouldDelayOnFallFlyingReset() {
        return false;
    }
}