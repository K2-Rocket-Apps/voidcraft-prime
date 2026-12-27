package dev.voidcraft.model.survey;

import java.util.Objects;

/**
 * One row of a ship's survey log (plan 8.2): the best of everything her instruments have read of one object, and
 * when. It ages from {@link #lastTick}; nothing compares it with the live object (ADR-0039 D6's rule for analyses).
 *
 * @param reading what is known
 * @param firstTick when it was first seen, on the server tick
 * @param lastTick when it was last seen
 */
public record SurveyEntry(SurveyReading reading, long firstTick, long lastTick) {

    public SurveyEntry {
        Objects.requireNonNull(reading, "reading");
        if (lastTick < firstTick) {
            throw new IllegalArgumentException("last seen before first seen: " + firstTick + " > " + lastTick);
        }
    }

    /**
     * @param reading the first look
     * @param tick when
     * @return a new row
     */
    public static SurveyEntry first(SurveyReading reading, long tick) {
        return new SurveyEntry(reading, tick, tick);
    }

    /**
     * A later look added to this row. A survey is never undone by a detection; of two looks at one depth the
     * tighter position stands; a known fact replaces an unknown one and a newer known fact an older one.
     *
     * @param newer the later look at the same object
     * @param tick when
     * @return the merged row
     */
    public SurveyEntry merge(SurveyReading newer, long tick) {
        Objects.requireNonNull(newer, "newer");
        if (!newer.object().equals(reading.object())) {
            throw new IllegalArgumentException("a reading of " + newer.object() + " is not one of " + reading.object());
        }
        SurveyReading old = reading;
        SurveyReading base;
        if (newer.state() != old.state()) {
            base = newer.state().atLeast(old.state()) ? newer : old;
        } else {
            base = newer.uncertaintyMetres() <= old.uncertaintyMetres() ? newer : old;
        }
        SurveyReading merged = base;
        if (base.state() == SurveyState.SURVEYED) {
            SurveyReading other = base == newer ? old : newer;
            boolean otherSurveyed = other.state() == SurveyState.SURVEYED;
            SurveyFact realized = newer.realized().known() ? newer.realized() : old.realized();
            SurveyFact lifeSigns = newer.lifeSigns().known() ? newer.lifeSigns() : old.lifeSigns();
            boolean edge = base.anomalyEdgeExact() || otherSurveyed && other.anomalyEdgeExact();
            long radius = edge ? (base.anomalyEdgeExact() ? base.radiusMetres() : other.radiusMetres())
                    : Math.max(base.radiusMetres(), otherSurveyed ? other.radiusMetres() : 0);
            int strength = newer.anomalyStrengthMilli() != 0 ? newer.anomalyStrengthMilli()
                    : old.anomalyStrengthMilli();
            merged = new SurveyReading(base.object(), base.contentClass(), SurveyState.SURVEYED, base.position(), 0.0,
                    radius, realized, lifeSigns, strength, edge, base.instrument(), base.instrumentClass());
        }
        return new SurveyEntry(merged, firstTick, Math.max(lastTick, tick));
    }

    /**
     * @param now the server tick
     * @return how long ago it was last seen, never negative
     */
    public long ageTicks(long now) {
        return Math.max(0L, now - lastTick);
    }
}
