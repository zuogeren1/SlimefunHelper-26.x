package me.matl114.hacks.api;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;

public abstract class SubScriberImpl implements Subscriber {
    private final ReferenceSet<Object> registerReasons = new ReferenceOpenHashSet<>();

    protected boolean isOwner(Object c) {
        return registerReasons.contains(c);
    }

    protected <T> T registerReason(T value, String reason) {
        registerReasons.add(value);
        return value;
    }

    protected void clearReasons() {
        registerReasons.clear();
    }
}
