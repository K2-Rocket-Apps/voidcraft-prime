package dev.voidcraft.model.atmosphere;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Every number ADR-0034 names, in one place, so a balance pass moves fields rather than literals.
 *
 * <p>Units are stated per field and are the ones the record's own arithmetic uses: moles for
 * amounts, pascals for pressure, kelvin for the fixed temperature, and cells for volume, where
 * ADR-0034 D1 fixes one cell as one cubic metre. A "tick" is one server tick, so a rate in
 * {@code mol·tick⁻¹} multiplied by a step in ticks is an amount.
 *
 * @param gasConstant the molar gas constant R, in J·mol⁻¹·K⁻¹
 * @param temperatureKelvin ADR-0034 D1's fixed compartment temperature; not simulated
 * @param nominalPressurePascals the pressure a habitable compartment is filled to
 * @param nominalOxygenFraction the oxygen share a habitable compartment is filled to
 * @param doorConductance open-door conductance per cell of area, in mol·Pa⁻¹·tick⁻¹
 * @param ventConductance vent conductance per cell of area, in mol·Pa⁻¹·tick⁻¹
 * @param breachConductance breach conductance per cell of area, in mol·Pa⁻¹·tick⁻¹
 * @param stabilityFactor ADR-0034 D2's θ, the largest per-compartment exchange share one step may
 *     apply; must be in {@code (0, 1]} for the discrete maximum principle to hold
 * @param equilibriumPressurePascals the pressure difference below which a connection sleeps
 * @param conservationTolerance the molar slack conservation assertions allow for rounding
 * @param lifeSupportOxygenRate oxygen one unit can add per tick, in mol·tick⁻¹
 * @param lifeSupportInertRate inert gas one unit can add per tick, in mol·tick⁻¹
 * @param lifeSupportScrubRate inert gas one unit can remove per tick, in mol·tick⁻¹
 * @param lifeSupportWatts one unit's rated draw while it is moving gas
 */
public record AtmosphereTuning(
        double gasConstant,
        double temperatureKelvin,
        double nominalPressurePascals,
        double nominalOxygenFraction,
        double doorConductance,
        double ventConductance,
        double breachConductance,
        double stabilityFactor,
        double equilibriumPressurePascals,
        double conservationTolerance,
        double lifeSupportOxygenRate,
        double lifeSupportInertRate,
        double lifeSupportScrubRate,
        int lifeSupportWatts) {

    /** CODATA molar gas constant, exact since the 2019 SI redefinition. */
    public static final double GAS_CONSTANT = 8.314462618;

    /** ADR-0034 D1's fixed compartment temperature: 20 °C. */
    public static final double ROOM_TEMPERATURE_KELVIN = 293.15;

    /** Earth sea level, and the pressure a habitable compartment is held at. */
    public static final double SEA_LEVEL_PASCALS = 101_325.0;

    /** Earth's oxygen share, and the fraction a habitable compartment is held at. */
    public static final double EARTH_OXYGEN_FRACTION = 0.2095;

    public AtmosphereTuning {
        requirePositive(gasConstant, "gas constant");
        requirePositive(temperatureKelvin, "temperature");
        requirePositive(nominalPressurePascals, "nominal pressure");
        requireConductance(doorConductance, "door conductance");
        requireConductance(ventConductance, "vent conductance");
        requireConductance(breachConductance, "breach conductance");
        requirePositive(equilibriumPressurePascals, "equilibrium pressure");
        requirePositive(conservationTolerance, "conservation tolerance");
        requireConductance(lifeSupportOxygenRate, "life support oxygen rate");
        requireConductance(lifeSupportInertRate, "life support inert rate");
        requireConductance(lifeSupportScrubRate, "life support scrub rate");
        if (!Double.isFinite(nominalOxygenFraction)
                || nominalOxygenFraction < 0.0
                || nominalOxygenFraction > 1.0) {
            throw new IllegalArgumentException(
                    "nominal oxygen fraction must be in [0, 1], got " + nominalOxygenFraction);
        }
        if (!Double.isFinite(stabilityFactor) || stabilityFactor <= 0.0 || stabilityFactor > 1.0) {
            // Above one the update stops being a convex combination and ADR-0034 D2's maximum
            // principle — and with it non-negativity and the absence of oscillation — is gone.
            throw new IllegalArgumentException(
                    "stability factor must be in (0, 1], got " + stabilityFactor);
        }
        if (lifeSupportWatts < 0) {
            throw new IllegalArgumentException(
                    "life support watts must not be negative, got " + lifeSupportWatts);
        }
    }

    /** The ADR-0034 production tuning. */
    public static AtmosphereTuning defaults() {
        return new AtmosphereTuning(
                GAS_CONSTANT,
                ROOM_TEMPERATURE_KELVIN,
                SEA_LEVEL_PASCALS,
                EARTH_OXYGEN_FRACTION,
                4.0e-6,
                1.0e-6,
                2.0e-6,
                0.5,
                1.0,
                1.0e-6,
                0.05,
                0.20,
                0.20,
                24);
    }

    /**
     * {@code R · T}: the pascals one mole exerts in one cubic metre.
     *
     * @return the conversion factor between amount density and pressure
     */
    public double molarPressurePerCubicMetre() {
        return gasConstant * temperatureKelvin;
    }

    /**
     * The amount of gas one cell of a habitable compartment holds.
     *
     * @return moles per cell at the nominal pressure
     */
    public double nominalMolesPerCell() {
        return nominalPressurePascals / molarPressurePerCubicMetre();
    }

    /**
     * A freshly discovered compartment's atmosphere: habitable, at the nominal mix.
     *
     * @param volumeCells the compartment's volume in cells, positive
     * @return the fill
     */
    public CompartmentAtmosphere nominalAtmosphere(int volumeCells) {
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
        return CompartmentAtmosphere.of(
                nominalMolesPerCell() * volumeCells, nominalOxygenFraction);
    }

    /**
     * The conductance of one cell of aperture of a given kind.
     *
     * @param kind the aperture kind
     * @return conductance in mol·Pa⁻¹·tick⁻¹ per cell
     */
    public double conductancePerCell(ConnectionKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case DOOR -> doorConductance;
            case VENT -> ventConductance;
            case BREACH -> breachConductance;
        };
    }

    /** Every kind's conductance, for diagnostics that print the whole table. */
    public Map<ConnectionKind, Double> conductances() {
        Map<ConnectionKind, Double> table = new EnumMap<>(ConnectionKind.class);
        for (ConnectionKind kind : ConnectionKind.values()) {
            table.put(kind, conductancePerCell(kind));
        }
        return Map.copyOf(table);
    }

    private static void requirePositive(double value, String what) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(what + " must be finite and positive, got " + value);
        }
    }

    private static void requireConductance(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(
                    what + " must be finite and not negative, got " + value);
        }
    }
}
