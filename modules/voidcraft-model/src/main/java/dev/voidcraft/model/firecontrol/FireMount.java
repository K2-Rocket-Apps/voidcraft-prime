package dev.voidcraft.model.firecontrol;

/** Which of a Tactical seat's two firing keys a result answers. */
public enum FireMount {
    /** An energy weapon mount, fired by {@code weapon.request_fire}. */
    WEAPON,
    /** A launcher, fired by {@code launcher.request_launch}. */
    LAUNCHER
}
