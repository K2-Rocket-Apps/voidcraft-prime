package dev.voidcraft.model.combat;

import dev.voidcraft.model.ship.ShipKey;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * The committed damage that last struck one piece of equipment: which ship's fire it was, when known,
 * and the damage plan's own cause reference.
 *
 * @param sourceShip the ship the damage was attributed to, empty for environmental or unattributed damage
 * @param causeRef the committed damage plan's cause reference, at most {@link #MAX_CAUSE_BYTES} UTF-8 bytes
 * @param tick the tick the damage committed on
 */
public record StrikeProvenance(Optional<ShipKey> sourceShip, String causeRef, long tick) {

    /** The longest cause reference kept, in UTF-8 bytes. */
    public static final int MAX_CAUSE_BYTES = 128;

    public StrikeProvenance {
        Objects.requireNonNull(sourceShip, "sourceShip");
        Objects.requireNonNull(causeRef, "causeRef");
        if (causeRef.getBytes(StandardCharsets.UTF_8).length > MAX_CAUSE_BYTES) {
            throw new IllegalArgumentException("a cause reference is at most " + MAX_CAUSE_BYTES + " bytes");
        }
    }

    /** The cause reference prefix every collision slice carries (Issue #647's episode book). */
    public static final String COLLISION_CAUSE_PREFIX = "collision:";

    /** @return whether this strike was a collision's (Issue #680), not a weapon's */
    public boolean collision() {
        return causeRef.startsWith(COLLISION_CAUSE_PREFIX);
    }

    /**
     * A provenance whose cause reference is cut to fit.
     *
     * @param sourceShip the attributed ship
     * @param causeRef any cause reference
     * @param tick the commit tick
     * @return the provenance
     */
    public static StrikeProvenance of(Optional<ShipKey> sourceShip, String causeRef, long tick) {
        String kept = Objects.requireNonNull(causeRef, "causeRef");
        while (kept.getBytes(StandardCharsets.UTF_8).length > MAX_CAUSE_BYTES) {
            kept = kept.substring(0, kept.length() - 1);
        }
        return new StrikeProvenance(sourceShip, kept, tick);
    }
}
