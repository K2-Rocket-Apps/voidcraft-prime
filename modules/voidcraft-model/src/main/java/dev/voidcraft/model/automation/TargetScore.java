package dev.voidcraft.model.automation;

import dev.voidcraft.model.sensor.IffRelation;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * How ENGAGE ALL ranks the contacts it may choose (ADR-0087 D3): a documented sum of four terms, each
 * read from what the choosing seat's own sensors disclosed and nothing else.
 *
 * <ul>
 *   <li><b>Threat</b>, up to 580: {@value #HOSTILE_POINTS} for a hostile, {@value #SUSPECT_POINTS} for a
 *       suspect, {@value #NEUTRAL_POINTS} for a neutral (weapons free only); {@value #ARMED_POINTS} more
 *       when it is seen to carry weapons, and {@value #PER_WEAPON_CLASS_POINTS} for each weapon class the
 *       scan resolved, at most four.
 *   <li><b>Range</b>, up to {@value #RANGE_POINTS}: falling linearly from the full sum alongside to
 *       nothing at {@value #RANGE_HORIZON_METRES} m. The nearest threat is the most urgent one, and the
 *       one her weapons reach first.
 *   <li><b>Damage</b>, up to {@value #DAMAGE_POINTS}: the whole sum when its shields are seen to be
 *       down, and in proportion to what is gone when the scan resolves their strength. Finish what is
 *       already hurt.
 *   <li><b>Bearing</b>, up to {@value #BEARING_POINTS}: the whole sum when the contact already stands on
 *       the bearing her weapons want it on, nothing when it is the opposite way. A target she does not
 *       have to turn for is fired on sooner.
 * </ul>
 *
 * <p>The highest total wins; a tie goes to the lower contact number, which is the order a crew reads
 * on every console. Once chosen, a target is not re-scored: ENGAGE ALL stays on it until the sensors no
 * longer hold it.
 *
 * @param total the sum
 * @param threat the threat term
 * @param proximity the range term
 * @param damage the damage term
 * @param bearing the bearing term
 */
public record TargetScore(int total, int threat, int proximity, int damage, int bearing) {

    /** A contact the seat believes hostile. */
    public static final int HOSTILE_POINTS = 400;
    /** A contact the seat believes suspect: aiming at her without yet being able to guide anything. */
    public static final int SUSPECT_POINTS = 250;
    /** A contact the seat believes neutral, which only weapons free may choose. */
    public static final int NEUTRAL_POINTS = 100;
    /** A contact seen to carry weapons at all. */
    public static final int ARMED_POINTS = 100;
    /** Each weapon class the scan resolved, at most {@link #MAX_WEAPON_CLASSES}. */
    public static final int PER_WEAPON_CLASS_POINTS = 20;
    /** The most weapon classes that count. */
    public static final int MAX_WEAPON_CLASSES = 4;
    /** The range term alongside. */
    public static final int RANGE_POINTS = 300;
    /** Where the range term reaches nothing. */
    public static final int RANGE_HORIZON_METRES = 1_000;
    /** The damage term for a contact whose shields are down. */
    public static final int DAMAGE_POINTS = 150;
    /** The bearing term for a contact on the wanted bearing. */
    public static final int BEARING_POINTS = 100;

    /**
     * What the seat knows about one contact, as the score reads it.
     *
     * @param relation the disclosed relation
     * @param armed whether the scan disclosed that it carries weapons
     * @param weaponClasses how many weapon classes the scan resolved
     * @param rangeMetres the believed range
     * @param shieldsDown true when the scan discloses whether shields are raised and they are not
     * @param shieldStrength the believed remaining shield strength, 0 to 1, when the scan resolves it
     * @param offBearingDegrees how far the contact stands from the bearing her weapons want, 0 to 180
     */
    public record Inputs(
            IffRelation relation,
            boolean armed,
            int weaponClasses,
            double rangeMetres,
            boolean shieldsDown,
            OptionalDouble shieldStrength,
            double offBearingDegrees) {

        public Inputs {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(shieldStrength, "shieldStrength");
            if (weaponClasses < 0) {
                throw new IllegalArgumentException("weapon classes must not be negative, got " + weaponClasses);
            }
            if (!Double.isFinite(rangeMetres) || rangeMetres < 0.0) {
                throw new IllegalArgumentException("range must be finite and non-negative, got " + rangeMetres);
            }
            if (shieldStrength.isPresent()
                    && !(shieldStrength.getAsDouble() >= 0.0 && shieldStrength.getAsDouble() <= 1.0)) {
                throw new IllegalArgumentException("shield strength must be 0..1, got " + shieldStrength);
            }
            if (!(offBearingDegrees >= 0.0 && offBearingDegrees <= 180.0)) {
                throw new IllegalArgumentException("off-bearing must be 0..180 degrees, got " + offBearingDegrees);
            }
        }
    }

    /**
     * Scores one contact.
     *
     * @param inputs what the seat knows about it
     * @return its score
     */
    public static TargetScore of(Inputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        int threat = switch (inputs.relation()) {
            case HOSTILE -> HOSTILE_POINTS;
            case SUSPECT -> SUSPECT_POINTS;
            case NEUTRAL -> NEUTRAL_POINTS;
            case FRIENDLY -> 0;
        };
        if (inputs.armed()) {
            threat += ARMED_POINTS;
        }
        threat += PER_WEAPON_CLASS_POINTS * Math.min(MAX_WEAPON_CLASSES, inputs.weaponClasses());
        double near = 1.0 - Math.min(inputs.rangeMetres(), RANGE_HORIZON_METRES) / RANGE_HORIZON_METRES;
        int proximity = (int) Math.round(RANGE_POINTS * near);
        int damage;
        if (inputs.shieldsDown()) {
            damage = DAMAGE_POINTS;
        } else if (inputs.shieldStrength().isPresent()) {
            damage = (int) Math.round(DAMAGE_POINTS * (1.0 - inputs.shieldStrength().getAsDouble()));
        } else {
            damage = 0;
        }
        int bearing = (int) Math.round(BEARING_POINTS * (1.0 - inputs.offBearingDegrees() / 180.0));
        return new TargetScore(threat + proximity + damage + bearing, threat, proximity, damage, bearing);
    }

    /**
     * The score as {@code inspect combat} and the decision log print it.
     *
     * @return {@code 812 (threat 520, range 212, damage 0, bearing 80)}
     */
    public String describe() {
        return String.format(Locale.ROOT, "%d (threat %d, range %d, damage %d, bearing %d)",
                total, threat, proximity, damage, bearing);
    }
}
