package dev.voidcraft.domain.ship.surface;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A hull's coarse bounds for a broad phase (Issue #661), from the cells the surface index has read.
 *
 * <p>{@code occupied} is the tightest ship-local box round every occupied cell read; under the ship's transform it is
 * her oriented bounding box in the world. {@code sections} is one tight box per occupied section, at most 16 cells on
 * a side, so a nacelle tip is the few boxes round the nacelle and not the whole hull's box: a broad phase tests the
 * hull box first and the section boxes after.
 *
 * @param ship the hull
 * @param freshness {@link SurfaceFreshness#CURRENT} when every section of her extent is read and nothing is waiting to
 *     be read again; {@code PARTIAL} while some are unread or not resident (the boxes cover only what is read);
 *     {@code STALE} while a committed change is waiting
 * @param revision the structure revision the bounds were built against
 * @param occupied the box round every occupied cell read, if any is
 * @param sections a tight box per occupied section read
 * @param unreadSections sections of her extent not read or not resident
 */
public record SurfaceBounds(ShipKey ship, SurfaceFreshness freshness, long revision, Optional<BlockRegion> occupied,
        List<BlockRegion> sections, int unreadSections) {

    /** Checks its fields and copies the section list. */
    public SurfaceBounds {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(freshness, "freshness");
        Objects.requireNonNull(occupied, "occupied");
        sections = List.copyOf(sections);
    }
}
