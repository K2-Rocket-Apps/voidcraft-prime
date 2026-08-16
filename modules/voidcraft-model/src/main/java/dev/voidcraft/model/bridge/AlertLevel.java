package dev.voidcraft.model.bridge;

/**
 * Ship-wide bridge alert severity, ordered so a higher ordinal is always worse.
 *
 * <p>This is the level every bridge crew member's presentation reacts to — ambient lighting,
 * klaxon, and the alert HUD all key off it. It is derived, never authored: {@link
 * dev.voidcraft.model.power.ThermalAlarmLevel} and overloaded-network state already name the real
 * condition, and this enum only renames the worst one found into the vocabulary the bridge shows.
 */
public enum AlertLevel {

    /** Nothing to report. */
    NOMINAL,

    /** Worth a crew member's attention; nothing has failed yet. */
    CAUTION,

    /** An active condition is degrading a system. */
    WARNING,

    /** A protected system has tripped, is damaging itself, or has lost power. */
    CRITICAL
}
