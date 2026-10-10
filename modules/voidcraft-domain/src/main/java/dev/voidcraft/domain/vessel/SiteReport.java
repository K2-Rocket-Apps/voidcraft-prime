package dev.voidcraft.domain.vessel;

import java.util.Objects;

/**
 * Whether a hull's site is fit to build into, as {@link ShipConstructionPort#inspectSite} saw it.
 *
 * @param kind the verdict; the first thing wrong, in the order of the constants
 * @param detail what was found, for the log, or an empty string when the site is clear
 */
public record SiteReport(Kind kind, String detail) {

    /** The verdict, in the order the port checks. */
    public enum Kind {
        /** Nothing is in the way and every chunk is loaded. */
        CLEAR,
        /** A chunk the hull would touch is not loaded; the check never loads one. */
        NOT_RESIDENT,
        /** A block stands in the volume. */
        BLOCKS_IN_VOLUME,
        /** A ship's bounds reach into the volume. */
        SHIP_IN_VOLUME,
        /** An entity, a player included, is in the volume. */
        ENTITY_IN_VOLUME
    }

    public SiteReport {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detail, "detail");
    }

    /** @return a clear site */
    public static SiteReport clear() {
        return new SiteReport(Kind.CLEAR, "");
    }
}
