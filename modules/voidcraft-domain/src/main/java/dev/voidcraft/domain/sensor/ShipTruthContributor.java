package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;

/**
 * One subsystem's contribution to what the server knows about a ship.
 *
 * <p>{@code ShipTruth} is assembled field by field from several authoritative systems, and this is
 * the seam. Splitting it this way keeps each contributor testable against its own system, and it
 * makes the absence of a field an explicit fact: a datum with no contributor is a datum no
 * authoritative source can currently answer, not a datum somebody forgot. Adding cargo later is
 * adding a contributor, and until then {@code CARGO_MANIFEST} is simply never populated — which,
 * per ADR-0031 Decision D3, discloses nothing rather than disclosing a zero.
 *
 * <p>A contributor reads authoritative state and writes only into the builder it is handed. It
 * never touches an observer, a projection, or a ledger: this is the truth side of the boundary,
 * and the reduction that makes truth into belief happens once, afterwards, in
 * {@code TruthReduction}.
 */
@FunctionalInterface
public interface ShipTruthContributor {

    /**
     * Adds this subsystem's facts about one ship.
     *
     * <p>{@code deepest} is the deepest tier any observer of this sweep earned, and it is a work
     * budget rather than a permission: a contributor may skip reads whose output no observer can
     * be told about. It is never a second disclosure check — the matrix remains the only thing
     * that decides what reaches an observer, and a contributor that ignored this parameter
     * entirely would be slower but equally safe.
     *
     * @param ship the ship being described
     * @param deepest the deepest tier any observer earned against this ship this sweep
     * @param builder the truth under assembly
     */
    void contribute(ShipKey ship, ScanTier deepest, ShipTruth.Builder builder);
}
