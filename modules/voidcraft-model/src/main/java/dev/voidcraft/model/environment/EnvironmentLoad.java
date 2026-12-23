package dev.voidcraft.model.environment;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One sample's environmental energy on each face of a ship, and what her own equipment took of it (issue #1055).
 *
 * <p>The sky delivers {@code energy per cell × solar constants × exposed cells × how squarely the face meets it} to
 * each face over the interval: a larger ship takes more, a turned ship takes it on another face. Her raised shield
 * face on that side takes what its charge can hold, then the polarized section of hull behind it, and the rest reaches
 * the plating. None of the fractions is configured: they are what those systems actually absorbed.
 *
 * @param faces one load per face the sky reached, in face order
 * @param seconds the interval the energy was delivered over
 */
public record EnvironmentLoad(List<FaceLoad> faces, double seconds) {

    /** No energy anywhere. */
    public static final EnvironmentLoad NONE = new EnvironmentLoad(List.of(), 0.0);

    public EnvironmentLoad {
        Objects.requireNonNull(faces, "faces");
        faces = List.copyOf(faces);
        if (!Double.isFinite(seconds) || seconds < 0.0) {
            throw new IllegalArgumentException("seconds must be finite and non-negative, got " + seconds);
        }
    }

    /**
     * One face's share.
     *
     * @param face the face
     * @param weight how squarely it meets the source, 0 to 1
     * @param exposedCells hull cells it shows
     * @param thermalIncoming heat energy that arrived
     * @param ionizingIncoming ionizing energy that arrived
     * @param shieldAbsorbed what the shield face took of both
     * @param fieldAbsorbed what the polarized section took of what the shield passed
     */
    public record FaceLoad(
            ShieldRegion face,
            double weight,
            double exposedCells,
            int thermalIncoming,
            int ionizingIncoming,
            int shieldAbsorbed,
            int fieldAbsorbed) {

        public FaceLoad {
            Objects.requireNonNull(face, "face");
            if (!Double.isFinite(weight) || weight < 0.0 || !Double.isFinite(exposedCells) || exposedCells < 0.0) {
                throw new IllegalArgumentException("weight and exposed cells must be finite and non-negative");
            }
            if (thermalIncoming < 0 || ionizingIncoming < 0 || shieldAbsorbed < 0 || fieldAbsorbed < 0) {
                throw new IllegalArgumentException("energies must not be negative");
            }
            if ((long) shieldAbsorbed + fieldAbsorbed > (long) thermalIncoming + ionizingIncoming) {
                throw new IllegalArgumentException("a face cannot absorb more than reached it");
            }
        }

        /** @return everything that arrived */
        public int incoming() {
            return thermalIncoming + ionizingIncoming;
        }

        /** @return what reached the plating */
        public int residual() {
            return incoming() - shieldAbsorbed - fieldAbsorbed;
        }

        /** @return the share that reached the plating, 0 to 1; one when nothing arrived */
        public double passFraction() {
            return incoming() == 0 ? 1.0 : (double) residual() / incoming();
        }

        /** @return the share the shield face took, 0 to 1 */
        public double shieldFraction() {
            return incoming() == 0 ? 0.0 : (double) shieldAbsorbed / incoming();
        }

        /** @return the share the polarized hull took, 0 to 1 */
        public double fieldFraction() {
            return incoming() == 0 ? 0.0 : (double) fieldAbsorbed / incoming();
        }

        /** This load with what the shield face took. */
        public FaceLoad withShield(int absorbed) {
            return new FaceLoad(face, weight, exposedCells, thermalIncoming, ionizingIncoming,
                    Math.max(0, Math.min(absorbed, incoming() - fieldAbsorbed)), fieldAbsorbed);
        }

        /** This load with what the polarized section took. */
        public FaceLoad withField(int absorbed) {
            return new FaceLoad(face, weight, exposedCells, thermalIncoming, ionizingIncoming, shieldAbsorbed,
                    Math.max(0, Math.min(absorbed, incoming() - shieldAbsorbed)));
        }
    }

    /**
     * The energy that arrives on each face before anything stops it.
     *
     * @param hull the surveyed faces
     * @param weights {@link FaceExposure#weights}
     * @param solarMultiples flux at the ship, after shelters and shadow
     * @param radiationIndexPermille the source's ionizing index
     * @param seconds the interval
     * @param tuning the energy per cell
     * @return a load with nothing absorbed yet; {@link #NONE} when nothing arrives
     */
    public static EnvironmentLoad arriving(HullFaces hull, Map<ShieldRegion, Double> weights, double solarMultiples,
            int radiationIndexPermille, double seconds, EnvironmentTuning tuning) {
        return arriving(hull, weights, solarMultiples, radiationIndexPermille, seconds, tuning, new double[CARRY]);
    }

    /** Fractions of energy one ship carries from sample to sample: heat on each face, then ionizing on each. */
    public static final int CARRY = 12;

    /**
     * As {@link #arriving(HullFaces, Map, double, int, double, EnvironmentTuning)}, carrying each face's fraction of an
     * energy unit to the next sample, so faint light on a small face still reaches it over time instead of rounding to
     * nothing every sample.
     *
     * @param hull the surveyed faces
     * @param weights {@link FaceExposure#weights}
     * @param solarMultiples flux at the ship
     * @param radiationIndexPermille the source's ionizing index
     * @param seconds the interval
     * @param tuning the energy per cell
     * @param carry {@link #CARRY} fractions this ship carried, updated in place
     * @return a load with nothing absorbed yet
     */
    public static EnvironmentLoad arriving(HullFaces hull, Map<ShieldRegion, Double> weights, double solarMultiples,
            int radiationIndexPermille, double seconds, EnvironmentTuning tuning, double[] carry) {
        Objects.requireNonNull(carry, "carry");
        if (carry.length != CARRY) {
            throw new IllegalArgumentException("carry holds " + CARRY + " fractions");
        }
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(weights, "weights");
        Objects.requireNonNull(tuning, "tuning");
        if (!Double.isFinite(solarMultiples) || solarMultiples <= 0.0 || !(seconds > 0.0)) {
            return NONE;
        }
        List<FaceLoad> loads = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            HullFaces.Face face = hull.faces().get(region);
            double weight = weights.getOrDefault(region, 0.0);
            if (face == null || weight <= 0.0 || face.exposedCells() <= 0.0) {
                continue;
            }
            double area = face.exposedCells() * weight * seconds;
            int slot = region.ordinal();
            double heat = tuning.thermalEnergyPerCellSolarSecond() * solarMultiples * area + carry[slot];
            double ion = tuning.ionizingEnergyPerCellSolarSecond() * solarMultiples
                    * (radiationIndexPermille / 1_000.0) * area + carry[slot + 6];
            int thermal = energy(Math.floor(heat));
            int ionizing = energy(Math.floor(ion));
            carry[slot] = Math.max(0.0, Math.min(1.0, heat - thermal));
            carry[slot + 6] = Math.max(0.0, Math.min(1.0, ion - ionizing));
            if (thermal + ionizing > 0) {
                loads.add(new FaceLoad(region, weight, face.exposedCells(), thermal, ionizing, 0, 0));
            }
        }
        return new EnvironmentLoad(loads, seconds);
    }

    /**
     * What the shields and polarization stopped, as the integrator's block: of all heat that arrived, the share they
     * took, and the same of the ionizing part.
     *
     * @return the protection; none when nothing arrived
     */
    public EnvironmentProtection protection() {
        long thermal = 0;
        long ionizing = 0;
        double thermalStopped = 0.0;
        double ionizingStopped = 0.0;
        for (FaceLoad face : faces) {
            thermal += face.thermalIncoming();
            ionizing += face.ionizingIncoming();
            double stopped = 1.0 - face.passFraction();
            thermalStopped += face.thermalIncoming() * stopped;
            ionizingStopped += face.ionizingIncoming() * stopped;
        }
        int heatBlock = thermal == 0 ? 0 : permille(thermalStopped / thermal);
        // A faint ionizing share that rounded to nothing is stopped as the heat beside it was.
        return new EnvironmentProtection(heatBlock, ionizing == 0 ? heatBlock : permille(ionizingStopped / ionizing));
    }

    /**
     * The heat energy per second one cell of a face's plating receives after the shield and the polarization:
     * what a strike on that face carries per second of exposure.
     *
     * @param region the face
     * @return energy per cell per second, zero when nothing reaches it
     */
    public double residualThermalPerCellSecond(ShieldRegion region) {
        for (FaceLoad face : faces) {
            if (face.face() == region && face.exposedCells() > 0.0 && seconds > 0.0) {
                return face.thermalIncoming() * face.passFraction() / face.exposedCells() / seconds;
            }
        }
        return 0.0;
    }

    /**
     * Each face's load, by face.
     *
     * @return the loads
     */
    public Map<ShieldRegion, FaceLoad> byFace() {
        EnumMap<ShieldRegion, FaceLoad> map = new EnumMap<>(ShieldRegion.class);
        for (FaceLoad face : faces) {
            map.put(face.face(), face);
        }
        return map;
    }

    /**
     * The face carrying the most energy.
     *
     * @return the face, empty when nothing arrived
     */
    public Optional<FaceLoad> heaviest() {
        FaceLoad best = null;
        for (FaceLoad face : faces) {
            if (best == null || face.incoming() > best.incoming()) {
                best = face;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * This load with one face replaced.
     *
     * @param replacement the new load of that face
     * @return the load
     */
    public EnvironmentLoad with(FaceLoad replacement) {
        Objects.requireNonNull(replacement, "replacement");
        List<FaceLoad> next = new ArrayList<>(faces.size());
        for (FaceLoad face : faces) {
            next.add(face.face() == replacement.face() ? replacement : face);
        }
        return new EnvironmentLoad(next, seconds);
    }

    private static int energy(double value) {
        if (!(value > 0.0)) {
            return 0;
        }
        return (int) Math.min(MAX_FACE_ENERGY, Math.round(value));
    }

    private static int permille(double fraction) {
        return (int) Math.max(0L, Math.min(1_000L, Math.round(fraction * 1_000.0)));
    }

    /** The most energy one face takes in one sample, so a sum of faces cannot overflow. */
    public static final int MAX_FACE_ENERGY = 100_000_000;
}
