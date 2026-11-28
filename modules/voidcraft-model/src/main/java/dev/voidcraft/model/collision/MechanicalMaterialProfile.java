package dev.voidcraft.model.collision;

import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import java.util.Objects;

/**
 * Balance data for one physical material. Yield pressures are in Pa, and crush and shear work are
 * in whole J per occupied cell at unit deformation. Permanent deformation is retained as whole
 * points in the existing block-integrity state.
 */
public record MechanicalMaterialProfile(MaterialId id, long staticYieldPa, long impactYieldPa, long shearYieldPa,
        Joules crushWork, Joules shearWork, int frictionBasisPoints, DeformationStages deformationStages) {

    public static final long MAX_YIELD_PA = 1_000_000_000L;
    public static final long MAX_WORK_JOULES = 1_000_000_000_000L;
    public static final int MAX_FRICTION_BASIS_POINTS = 20_000;

    public MechanicalMaterialProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(deformationStages, "deformationStages");
        checkYield(staticYieldPa);
        checkYield(impactYieldPa);
        checkYield(shearYieldPa);
        checkWork(crushWork);
        checkWork(shearWork);
        if (frictionBasisPoints < 0 || frictionBasisPoints > MAX_FRICTION_BASIS_POINTS) {
            throw new IllegalArgumentException("mechanical friction coefficient outside supported range");
        }
    }

    /** Dimensionless coefficient for a later tangential solver. */
    public double frictionCoefficient() {
        return frictionBasisPoints / 10_000.0;
    }

    private static void checkYield(long pressure) {
        if (pressure < 1 || pressure > MAX_YIELD_PA) {
            throw new IllegalArgumentException("mechanical yield pressure outside supported range: " + pressure);
        }
    }

    private static void checkWork(Joules work) {
        // Every supported integrity step must cost at least one J, even at the highest integrity maximum.
        if (work.value() < MaterialProfile.MAX_INTEGRITY || work.value() > MAX_WORK_JOULES) {
            throw new IllegalArgumentException("mechanical cell work outside supported range: " + work.value());
        }
    }

    /** Percent loss for the first two retained deformation stages. Destruction is a separate outcome. */
    public record DeformationStages(int dentedPercent, int crushedPercent) {
        public DeformationStages {
            if (dentedPercent < 1 || crushedPercent <= dentedPercent || crushedPercent >= 100) {
                throw new IllegalArgumentException("mechanical deformation thresholds must increase within 1..99");
            }
        }

        public int stage(int maximum, int remaining) {
            if (maximum < 1 || maximum > MaterialProfile.MAX_INTEGRITY || remaining < 0 || remaining > maximum) {
                throw new IllegalArgumentException("invalid deformation integrity");
            }
            int loss = (maximum - remaining) * 100;
            if (loss >= crushedPercent * maximum) {
                return 2;
            }
            return loss >= dentedPercent * maximum ? 1 : 0;
        }
    }
}
