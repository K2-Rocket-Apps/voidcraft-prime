package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One electronic-warfare effect: what a target's returns look like while it is in force.
 *
 * <p>An effect describes a <em>return</em>, never a ship. It can cap how deep a scan gets, move
 * where the target appears to be, weaken the confidence a return earns, and suppress named fields.
 * It cannot change the target's shields, position, or components, because nothing here is ever
 * applied to a {@link ShipTruth} — the overlay is handed an {@link Observation} and hands one back.
 *
 * <p>That is the whole of "distinguish believed projection from server truth without corrupting
 * truth". The truth object is not an input, so no jamming implementation, however careless, can
 * reach it.
 *
 * @param target the ship whose returns are affected
 * @param tierCap the deepest tier a return may earn while this holds. {@link ScanTier#NONE} is
 *     refused: a return that earns nothing is not an observation, and an effect that wants to hide
 *     a target entirely does so by stopping the return, not by producing an empty one
 * @param falseEstimate a decoy position and velocity, empty to leave the real estimate alone
 * @param confidenceCap the best confidence a return may earn while this holds
 * @param suppressed fields the effect hides entirely
 * @param expiresAt the tick after which the effect no longer applies
 */
public record SpoofEffect(
        ShipKey target,
        ScanTier tierCap,
        Optional<ContactEstimate> falseEstimate,
        Confidence confidenceCap,
        Set<KnowledgeField> suppressed,
        TickStamp expiresAt) {

    public SpoofEffect {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tierCap, "tierCap");
        if (tierCap == ScanTier.NONE) {
            throw new IllegalArgumentException(
                    "a total blackout is the absence of a return, not a return capped at NONE");
        }
        Objects.requireNonNull(falseEstimate, "falseEstimate");
        Objects.requireNonNull(confidenceCap, "confidenceCap");
        Objects.requireNonNull(suppressed, "suppressed");
        Objects.requireNonNull(expiresAt, "expiresAt");
        suppressed = Set.copyOf(suppressed);
    }

    /**
     * Whether this effect is still in force.
     *
     * @param now the current tick
     * @return true when {@code now} is not past the expiry
     */
    public boolean activeAt(TickStamp now) {
        Objects.requireNonNull(now, "now");
        return !now.isAfter(expiresAt);
    }
}
