package dev.voidcraft.model.sensor;

import dev.voidcraft.model.station.CommandDomain;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One row of the disclosure matrix: what a field discloses at each tier, what gates it, and how
 * many entries of it one contact may carry.
 *
 * <p>A row is deliberately total. Every tier has a precision, including {@link ScanTier#NONE}, so
 * "what does a basic contact carry" is answered by reading a value rather than by inferring one
 * from an absent entry.
 *
 * <p>{@code maximumEntries} is what makes a deep scan's payload boundable. A subsystem inventory
 * is a list, and a list with no declared ceiling is a per-contact cost nobody can budget; the cap
 * is part of the disclosure decision rather than a serialiser detail.
 *
 * @param field the datum this row governs
 * @param atNone precision at {@link ScanTier#NONE}, which must be {@link DisclosurePrecision#ABSENT}
 * @param atBasic precision at {@link ScanTier#BASIC}
 * @param atBetter precision at {@link ScanTier#BETTER}
 * @param atDeep precision at {@link ScanTier#DEEP}
 * @param requiredDomain the command domain an observer's role must hold on top of the tier, empty
 *     when the earned tier alone is enough
 * @param maximumEntries how many values of this field one contact may carry, at least one
 * @param coarseScale bucket count a {@link DisclosurePrecision#COARSE} disclosure of this field
 *     uses, at least two; zero when no tier discloses it coarsely
 * @param bandedScale bucket count a {@link DisclosurePrecision#BANDED} disclosure uses, at least
 *     two; zero when this field is not bucket-shaped at that precision
 * @param vectorQuantum the resolution a {@link DisclosurePrecision#BANDED} vector disclosure uses,
 *     at least two; one when the field is vector-shaped but only ever disclosed exactly; zero when
 *     the field is not vector-shaped at all
 */
public record FieldDisclosure(
        KnowledgeField field,
        DisclosurePrecision atNone,
        DisclosurePrecision atBasic,
        DisclosurePrecision atBetter,
        DisclosurePrecision atDeep,
        Optional<CommandDomain> requiredDomain,
        int maximumEntries,
        int coarseScale,
        int bandedScale,
        int vectorQuantum) {

    public FieldDisclosure {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(atNone, "atNone");
        Objects.requireNonNull(atBasic, "atBasic");
        Objects.requireNonNull(atBetter, "atBetter");
        Objects.requireNonNull(atDeep, "atDeep");
        Objects.requireNonNull(requiredDomain, "requiredDomain");
        if (atNone != DisclosurePrecision.ABSENT) {
            throw new IllegalArgumentException(
                    "an unscanned contact discloses nothing, but " + field + " claims " + atNone);
        }
        requireNonDecreasing(field, ScanTier.BASIC, atNone, atBasic);
        requireNonDecreasing(field, ScanTier.BETTER, atBasic, atBetter);
        requireNonDecreasing(field, ScanTier.DEEP, atBetter, atDeep);
        if (atDeep == DisclosurePrecision.ABSENT) {
            throw new IllegalArgumentException(
                    "a field no tier ever discloses is not a disclosure row: " + field);
        }
        if (maximumEntries < 1) {
            throw new IllegalArgumentException(
                    "a field must permit at least one entry, got " + maximumEntries);
        }
        requireScale(field, "coarseScale", coarseScale, 2);
        requireScale(field, "bandedScale", bandedScale, 2);
        requireScale(field, "vectorQuantum", vectorQuantum, 1);
        if (declares(atBasic, atBetter, atDeep, DisclosurePrecision.COARSE) && coarseScale == 0) {
            throw new IllegalArgumentException(
                    field + " discloses coarsely without declaring a bucket scale");
        }
        if (declares(atBasic, atBetter, atDeep, DisclosurePrecision.BANDED)
                && bandedScale == 0 && vectorQuantum < 2) {
            throw new IllegalArgumentException(
                    field + " discloses in bands without declaring a bucket scale or a quantum");
        }
        if (bandedScale != 0 && vectorQuantum >= 2) {
            throw new IllegalArgumentException(
                    field + " cannot be both bucket-shaped and vector-shaped in bands");
        }
    }

    private static boolean declares(
            DisclosurePrecision basic,
            DisclosurePrecision better,
            DisclosurePrecision deep,
            DisclosurePrecision wanted) {
        return basic == wanted || better == wanted || deep == wanted;
    }

    private static void requireScale(
            KnowledgeField field, String name, int value, int minimum) {
        if (value != 0 && value < minimum) {
            throw new IllegalArgumentException(
                    field + "'s " + name + " must be zero or at least " + minimum + ", got " + value);
        }
    }

    /**
     * The precision this field is disclosed at, for an observer holding {@code tier}.
     *
     * @param tier the earned scan depth
     * @return the precision, possibly {@link DisclosurePrecision#ABSENT}
     */
    public DisclosurePrecision precisionAt(ScanTier tier) {
        Objects.requireNonNull(tier, "tier");
        return switch (tier) {
            case NONE -> atNone;
            case BASIC -> atBasic;
            case BETTER -> atBetter;
            case DEEP -> atDeep;
        };
    }

    /**
     * The shallowest tier that discloses this field at all.
     *
     * @return the minimum tier
     */
    public ScanTier minimumTier() {
        for (ScanTier tier : ScanTier.values()) {
            if (precisionAt(tier) != DisclosurePrecision.ABSENT) {
                return tier;
            }
        }
        throw new IllegalStateException("the constructor rejects a row no tier discloses");
    }

    /**
     * Whether an observer holding {@code tier} and {@code grants} may receive this field.
     *
     * @param tier the earned scan depth
     * @param grants the command domains the observer's role holds
     * @return true when both the tier and the role gate are satisfied
     */
    public boolean disclosedTo(ScanTier tier, Set<CommandDomain> grants) {
        Objects.requireNonNull(grants, "grants");
        if (precisionAt(tier) == DisclosurePrecision.ABSENT) {
            return false;
        }
        return admits(grants);
    }

    /**
     * Whether a role holding {@code grants} passes this row's role gate, whatever the tier.
     *
     * <p>A row gated on {@code SENSORS} also admits {@code WEAPONS}: Tactical is told everything Science is (the
     * owner's answer to the targeting plan's Q1 and Q7, rule R1, amending ADR-0031's matrix). The widening is one way:
     * a row gated on {@code WEAPONS} still admits only {@code WEAPONS}, so Science is not given the mount and
     * weak-point
     * fields by it. Every reader of a row's gate asks this method, so the rule is written once.
     *
     * @param grants the command domains the observer's role holds
     * @return true when the role gate is satisfied
     */
    public boolean admits(Set<CommandDomain> grants) {
        Objects.requireNonNull(grants, "grants");
        if (requiredDomain.isEmpty()) {
            return true;
        }
        CommandDomain required = requiredDomain.get();
        return grants.contains(required)
                || (required == CommandDomain.SENSORS && grants.contains(CommandDomain.WEAPONS));
    }

    private static void requireNonDecreasing(
            KnowledgeField field,
            ScanTier tier,
            DisclosurePrecision shallower,
            DisclosurePrecision deeper) {
        if (!deeper.atLeast(shallower)) {
            throw new IllegalArgumentException(
                    "disclosure may not narrow as a scan deepens: " + field + " drops from "
                            + shallower + " to " + deeper + " at " + tier);
        }
    }
}
