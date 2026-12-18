package me.matl114.hacks.utils.interact;

/** Sends one interaction packet; the subtype decides whether it is a use-on-block or a use-item interaction. */
public sealed interface InteractHandler permits UseOnBlockHandler, UseHandler {}
