package dev.voidcraft.model.automation;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.projectile.WarheadSpec;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * How ENGAGE ALL fights with the weapons one ship carries (ADR-0087 D5): which side of her it turns
 * to the target, how close it closes, and from how far a torpedo is worth launching. Decided from her
 * weapon banks (ADR-0071), which the bank index keeps from commit events, and from the reach of her
 * energy mounts; never from a walk of her components.
 *
 * <p><b>Which side.</b> Each of her four horizontal faces is weighed by what bears out of it: an array
 * or beam counts one, a spinal mount two, a tube one. Arrays count {@value #BROADSIDE_PREFERENCE} times
 * as much on a beam, and spinal mounts and tubes {@value #BROADSIDE_PREFERENCE} times as much on the bow,
 * so a tie between faces goes to the broadside for arrays and to the bow for torpedoes and spinal mounts.
 * The heaviest face is the one the autopilot holds on the target; a remaining tie goes bow, port,
 * starboard, then stern. Dorsal and ventral mounts bear on a target at her own height whichever way
 * she faces, so they do not vote.
 *
 * <p><b>How close.</b> With any energy mount aboard, {@value #ENERGY_STANDOFF_FRACTION} of the shortest
 * reach among them, so every one of them reaches with margin to spare; with tubes alone, just past the
 * range a torpedo arms at ({@link #torpedoMinimumMetres}) plus {@value #TORPEDO_STANDOFF_MARGIN_METRES} m.
 * Never inside {@value #MIN_STANDOFF_METRES} m, where two hulls are nearly touching.
 *
 * @param sector the face she holds on the target
 * @param aspectDegrees the same, as the autopilot's aspect: degrees off her bow, positive to port
 * @param standoffMetres the range she closes to and holds
 * @param energyMounts how many energy mounts she carries, on every face
 * @param launchers how many launchers she carries
 */
public record EngagementDoctrine(
        BankSector sector, double aspectDegrees, double standoffMetres, int energyMounts, int launchers) {

    /** How much more an array counts on a beam, and a spinal mount or tube on the bow. */
    public static final double BROADSIDE_PREFERENCE = 1.25;

    /** The share of the shortest energy reach she closes to. */
    public static final double ENERGY_STANDOFF_FRACTION = 0.6;

    /** How far past a torpedo's arming run a torpedo boat stands off. */
    public static final double TORPEDO_STANDOFF_MARGIN_METRES = 40.0;

    /** How far past a torpedo's arming run a round is worth launching at all. */
    public static final double TORPEDO_ARMING_MARGIN_METRES = 10.0;

    /** The closest she is ever told to stand off. */
    public static final double MIN_STANDOFF_METRES = 25.0;

    /** The four faces that vote, in the order a tie is broken. */
    private static final List<BankSector> VOTING = List.of(
            BankSector.BOW, BankSector.PORT, BankSector.STARBOARD, BankSector.AFT);

    public EngagementDoctrine {
        Objects.requireNonNull(sector, "sector");
        if (!Double.isFinite(standoffMetres) || standoffMetres < AutopilotOrder.MIN_STANDOFF_METRES
                || standoffMetres > AutopilotOrder.MAX_STANDOFF_METRES) {
            throw new IllegalArgumentException("standoff out of the autopilot's range: " + standoffMetres);
        }
        if (energyMounts < 0 || launchers < 0) {
            throw new IllegalArgumentException("mount counts must not be negative");
        }
    }

    /**
     * The doctrine for one ship's armament.
     *
     * @param banks how many mounts each non-empty bank holds
     * @param shortestEnergyReachMetres the shortest reach among her energy mounts, empty with none
     * @return the doctrine; with no weapon at all, bow-on at the Helm's default standoff
     */
    public static EngagementDoctrine of(Map<WeaponBank, Integer> banks, OptionalInt shortestEnergyReachMetres) {
        Objects.requireNonNull(banks, "banks");
        Objects.requireNonNull(shortestEnergyReachMetres, "shortestEnergyReachMetres");
        Map<BankSector, Double> weight = new EnumMap<>(BankSector.class);
        int energy = 0;
        int launchers = 0;
        for (Map.Entry<WeaponBank, Integer> entry : banks.entrySet()) {
            int count = Math.max(0, entry.getValue());
            BankFamily family = entry.getKey().family();
            BankSector sector = entry.getKey().sector();
            if (family == BankFamily.LAUNCHER) {
                launchers += count;
            } else {
                energy += count;
            }
            if (!VOTING.contains(sector)) {
                continue;
            }
            boolean beam = sector == BankSector.PORT || sector == BankSector.STARBOARD;
            double each = switch (family) {
                case PHASER -> beam ? BROADSIDE_PREFERENCE : 1.0;
                case BEAM -> 1.0;
                case SPINAL -> sector == BankSector.BOW ? 2.0 * BROADSIDE_PREFERENCE : 2.0;
                case LAUNCHER -> sector == BankSector.BOW ? BROADSIDE_PREFERENCE : 1.0;
            };
            weight.merge(sector, each * count, Double::sum);
        }
        BankSector best = BankSector.BOW;
        double bestWeight = weight.getOrDefault(BankSector.BOW, 0.0);
        for (BankSector sector : VOTING) {
            double candidate = weight.getOrDefault(sector, 0.0);
            if (candidate > bestWeight + 1.0e-9) {
                best = sector;
                bestWeight = candidate;
            }
        }
        double standoff;
        if (energy > 0 && shortestEnergyReachMetres.isPresent()) {
            standoff = ENERGY_STANDOFF_FRACTION * shortestEnergyReachMetres.getAsInt();
        } else if (launchers > 0) {
            standoff = torpedoMinimumMetres() - TORPEDO_ARMING_MARGIN_METRES + TORPEDO_STANDOFF_MARGIN_METRES;
        } else {
            standoff = AutopilotOrder.DEFAULT_STANDOFF_METRES;
        }
        standoff = Math.max(MIN_STANDOFF_METRES, Math.min(AutopilotOrder.MAX_STANDOFF_METRES, standoff));
        return new EngagementDoctrine(best, aspectOf(best), standoff, energy, launchers);
    }

    /**
     * The aspect that holds a target square off one face.
     *
     * @param sector the face
     * @return degrees off the bow, positive to port; zero for the bow and for the two that do not vote
     */
    public static double aspectOf(BankSector sector) {
        return switch (Objects.requireNonNull(sector, "sector")) {
            case BOW, DORSAL, VENTRAL -> 0.0;
            case PORT -> 90.0;
            case STARBOARD -> -90.0;
            case AFT -> 180.0;
        };
    }

    /**
     * How far a standard torpedo flies before its warhead arms, plus a margin. A round arms after its delay or
     * once it has flown {@link WarheadSpec#CLEAR_ARM_METRES}, whichever comes first (ADR-0090). Since
     * 2026-11-21 a nearer target is no longer a dud, but a torpedo launched this close goes off near her own
     * hull, so ENGAGE ALL still waits for this range: a launch margin, not a fuse.
     *
     * @return metres
     */
    public static double torpedoMinimumMetres() {
        ProjectileTuning torpedo = ProjectileTuning.torpedoDefaults();
        double maxSpeed = torpedo.propulsion().maxSpeedMetresPerTick();
        double speed = maxSpeed / 4.0;
        double travelled = 0.0;
        for (int step = 0; step <= torpedo.warhead().armDelayTicks(); step++) {
            speed = Math.min(speed + torpedo.propulsion().accelerationMetresPerTick2(), maxSpeed);
            travelled += speed;
        }
        return Math.min(travelled, WarheadSpec.CLEAR_ARM_METRES) + TORPEDO_ARMING_MARGIN_METRES;
    }

    /**
     * How far one contact's relative bearing stands from the face this doctrine wants on it.
     *
     * @param relativeBearingDegrees the contact's bearing off her bow, positive to port
     * @return degrees, 0 to 180
     */
    public double offBearingDegrees(double relativeBearingDegrees) {
        double difference = ((relativeBearingDegrees - aspectDegrees) % 360.0 + 540.0) % 360.0 - 180.0;
        return Math.abs(difference);
    }

    /**
     * The doctrine in one line, for {@code inspect combat}.
     *
     * @return the line
     */
    public String describe() {
        return String.format(Locale.ROOT, "%s to the target (aspect %+.0f deg), stand off %.0f m; %d energy mounts,"
                + " %d launchers", sector, aspectDegrees, standoffMetres, energyMounts, launchers);
    }
}
