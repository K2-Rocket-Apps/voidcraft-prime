package dev.voidcraft.model.environment;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The sheltered volumes of one world.
 *
 * <p>At coverage {@code w}, flux above the cap eases geometrically: {@code solar^(1-w) * cap^w}.
 * A linear blend would leave hundreds of solar constants at 99 percent coverage; a geometric one
 * halves the orders of magnitude at half coverage. Where shelters overlap, the lowest result wins.
 * Flux already under a cap is left alone.
 */
public final class ShelterField implements ExposureAttenuator {

    private final List<Shelter> shelters;

    /**
     * @param shelters the sheltered volumes, few enough to walk for every sample
     */
    public ShelterField(List<Shelter> shelters) {
        this.shelters = List.copyOf(Objects.requireNonNull(shelters, "shelters"));
    }

    /**
     * The volumes held.
     *
     * @return the shelters
     */
    public List<Shelter> shelters() {
        return shelters;
    }

    @Override
    public StellarExposure attenuate(StellarExposure exposure, double x, double y, double z, long celestialTick) {
        Objects.requireNonNull(exposure, "exposure");
        double solar = exposure.solarMultiples();
        double best = solar;
        Shelter chosen = null;
        double coverage = 0.0;
        for (Shelter shelter : shelters) {
            double weight = shelter.weight(x, y, z);
            if (weight <= 0.0 || solar <= shelter.capSolar()) {
                continue;
            }
            double screened = weight >= 1.0
                    ? shelter.capSolar()
                    : solar * Math.pow(shelter.capSolar() / solar, weight);
            if (screened < best) {
                best = screened;
                chosen = shelter;
                coverage = weight;
            }
        }
        if (chosen == null) {
            return exposure;
        }
        ShelterStatus status = new ShelterStatus(chosen.id(), chosen.label(), chosen.kind(),
                (int) Math.max(1L, Math.round(coverage * 1_000.0)), solar);
        return new StellarExposure(best, exposure.radiationIndexPermille(), exposure.nearest(),
                exposure.nearestRegistryMetres(), Optional.of(status), exposure.context());
    }
}
