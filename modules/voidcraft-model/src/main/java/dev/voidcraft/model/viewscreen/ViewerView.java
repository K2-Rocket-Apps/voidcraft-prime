package dev.voidcraft.model.viewscreen;

import java.util.Objects;
import java.util.Optional;

/**
 * What the ship's main viewer shows: one of the six hull-camera sectors, or the chase view from behind
 * and above the ship (ADR-0078 D2).
 *
 * <p>The first six constants are {@link ViewerSector}'s, in its order, so a sector's view has the
 * sector's ordinal. The declaration order is a wire and persistence contract.
 */
public enum ViewerView {

    /** The forward camera. */
    FWD,

    /** The aft camera. */
    AFT,

    /** The port camera. */
    PORT,

    /** The starboard camera. */
    STBD,

    /** The dorsal camera, looking up. */
    UP,

    /** The ventral camera, looking down. */
    DOWN,

    /**
     * Behind and above the ship, looking along her bow. Presentation only: the client places it from
     * the ship's committed render transform and her block extent. It is fed only while the ship has a
     * working camera, so a hull with no camera still shows nothing (ADR-0078 D2).
     */
    CHASE;

    /**
     * The hull-camera sector this view shows.
     *
     * @return the sector, empty for {@link #CHASE}
     */
    public Optional<ViewerSector> sector() {
        return this == CHASE ? Optional.empty() : Optional.of(ViewerSector.values()[ordinal()]);
    }

    /**
     * The view that shows one sector.
     *
     * @param sector the sector
     * @return its view
     */
    public static ViewerView of(ViewerSector sector) {
        Objects.requireNonNull(sector, "sector");
        return values()[sector.ordinal()];
    }

    /**
     * The view with a wire ordinal, or {@link #FWD} for one out of range.
     *
     * @param ordinal the ordinal
     * @return the view
     */
    public static ViewerView ofOrdinal(int ordinal) {
        ViewerView[] views = values();
        return ordinal >= 0 && ordinal < views.length ? views[ordinal] : FWD;
    }
}
