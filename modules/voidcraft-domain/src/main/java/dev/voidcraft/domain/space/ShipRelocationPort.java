package dev.voidcraft.domain.space;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;

/**
 * The one call a sector transition makes that actually moves a hull (ADR-0025 D7).
 *
 * <p>It is a port rather than a method on the pipeline because on the qualified engine it cannot
 * be implemented. ADR-0001 audited Valkyrien Skies 2.4.11 and found no approved teleport contract:
 * {@code unsafeSetTransform} is {@code @Experimental} and is explicitly not a safe teleport
 * transaction, and the create/delete/teleport implementation APIs are internal. So the live
 * adapter's implementation declines with {@link SpaceFaultCode#RELOCATION_UNSUPPORTED}, the
 * transaction around it is fully exercised against an implementation that can move a hull, and
 * the gap is a named absence rather than a stub that pretends.
 *
 * <p>Implementations run on the server game thread and must be synchronous: the pipeline treats a
 * successful return as "the hull is there now" and records the commit on that basis.
 */
@FunctionalInterface
public interface ShipRelocationPort {

    /**
     * Move a hull to a world point in another sector.
     *
     * @param ship the hull
     * @param destination the sector it is moving to
     * @param arrival the world point it should end up at
     * @return the point the hull actually arrived at, or the reason it did not move
     */
    SpaceResult<WorldPoint> relocate(ShipKey ship, SectorIndex destination, WorldPoint arrival);

    /**
     * The implementation for an engine with no teleport contract — which is every engine
     * Voidcraft currently qualifies.
     *
     * @return a port that always declines
     */
    static ShipRelocationPort unsupported() {
        return (ship, destination, arrival) -> SpaceResult.unavailable(
                SpaceFaultCode.RELOCATION_UNSUPPORTED, ship + " to " + destination);
    }
}
