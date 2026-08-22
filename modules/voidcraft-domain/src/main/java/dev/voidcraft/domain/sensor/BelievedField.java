package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Objects;

/**
 * One value an observer believes, and the precision it was earned at.
 *
 * <p>The stored value is already reduced to the precision the observing tier granted. The ledger
 * never stores the target's exact number beside a coarse one "in case the observer scans deeper
 * later"; a deeper scan produces a new observation and a new value. That is what makes the
 * observer's own store safe to inspect, and not only the payload derived from it.
 *
 * <p>The precision, rather than the tier, is what travels with the value, and that distinction is
 * load-bearing. A bearing earned by a {@link ScanTier#BETTER} scan is one of sixteen bands; the
 * same field at {@link ScanTier#BASIC} is one of four. When depth decays the value is kept only if
 * the surviving tier grants the <em>same</em> precision — otherwise it is dropped rather than
 * relabelled, because a sixteen-band reading sent under a four-band field is still a sixteen-band
 * reading. Stamping the observing tier instead would have thrown away perfectly good coarse values
 * — an existence flag is an existence flag at every tier — for no gain.
 *
 * @param field the datum
 * @param value the reduced value
 * @param precision the precision the observation granted, never {@link DisclosurePrecision#ABSENT}
 */
public record BelievedField(
        KnowledgeField field, DisclosedValue value, DisclosurePrecision precision) {

    public BelievedField {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(precision, "precision");
        if (precision == DisclosurePrecision.ABSENT) {
            throw new IllegalArgumentException("an absent field is not a believed value");
        }
        DisclosureMatrix.requireCompatible(field, precision, value);
    }

    /**
     * Whether a tier still grants exactly the precision this value was earned at.
     *
     * @param tier the surviving scan depth
     * @return true when the value may still be held and disclosed at {@code tier}
     */
    public boolean survivesAt(ScanTier tier) {
        Objects.requireNonNull(tier, "tier");
        return DisclosureMatrix.INSTANCE.row(field).precisionAt(tier) == precision;
    }
}
