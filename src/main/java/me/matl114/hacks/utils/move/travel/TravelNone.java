package me.matl114.hacks.utils.move.travel;

import me.matl114.events.Event;

/** Travel mode without an implementation: finishes on its first tick. */
public class TravelNone extends AbstractTravelTask {
    @Override
    public boolean onPreTick(Event<Void> event) {
        return true;
    }
}
