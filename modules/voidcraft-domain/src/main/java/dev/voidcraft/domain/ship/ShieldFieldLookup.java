package dev.voidcraft.domain.ship;

import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.List;

/**
 * Where a ship's shield field stands, for a shot deciding what it meets first.
 *
 * <p>A shot used to find its target only by walking into a solid cell, and the shield was weighed
 * where that cell was. So a beam whose line ran down a crater an earlier shot had cut, or through a
 * gap in a hull, met no cell, and a fully charged face let it through untouched. The field is a box
 * around the hull, and a shot that crosses the box meets the field there whether or not a block
 * stands behind it.
 *
 * <p>This is the read a weapon needs and nothing more: the box and which faces are holding. The
 * shield system decides what a strike absorbs; this only says where the strike lands.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface ShieldFieldLookup {

    /**
     * A ship's field as a shot meets it.
     *
     * @param geometry the field box, in the ship's own model space
     * @param holding the faces that are up and carry charge, so a strike on them is absorbed
     */
    record Field(ShieldFieldGeometry geometry, Set<ShieldRegion> holding) {
        public Field {
            Objects.requireNonNull(geometry, "geometry");
            holding = Set.copyOf(holding);
        }
    }

    /**
     * @param ship a ship
     * @return its field, or empty when it carries no shield a strike could meet — no bank, or no
     *     face with an emitter
     */
    Optional<Field> fieldOf(ShipKey ship);

    /**
     * Finds fields whose visible bubble bounds meet a world box. An empty Optional means this
     * lookup has no spatial index, so legacy test lookups may fall back to active-ship enumeration;
     * a present empty list means the indexed query found no candidate.
     */
    default Optional<List<ShipHandle>> candidates(WorldAabb box) {
        return Optional.empty();
    }

    /** @return a lookup that knows no fields, so every shot finds its target by blocks alone */
    static ShieldFieldLookup none() {
        return new ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                return Optional.empty();
            }

            @Override
            public Optional<List<ShipHandle>> candidates(WorldAabb box) {
                return Optional.of(List.of());
            }
        };
    }
}
