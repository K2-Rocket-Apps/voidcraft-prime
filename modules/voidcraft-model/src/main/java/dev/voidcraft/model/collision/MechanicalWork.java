package dev.voidcraft.model.collision;

import dev.voidcraft.model.damage.MaterialProfile;
import java.util.Objects;

/** Pure per-cell work accounting over the integrity points shared with weapon damage. */
public final class MechanicalWork {
    public enum Mode { COMPRESSION, SHEAR }

    public enum Loading { STATIC, DYNAMIC }

    /** Force magnitude already apportioned to this cell, in N, and the loaded patch area in m². */
    public record Load(Mode mode, Loading loading, double forceNewtons, double areaSquareMetres) {
        public Load {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(loading, "loading");
            if (!Double.isFinite(forceNewtons) || forceNewtons < 0
                    || !Double.isFinite(areaSquareMetres) || areaSquareMetres <= 0) {
                throw new IllegalArgumentException("load needs finite nonnegative force and finite positive area");
            }
        }
    }

    /** Work consumed by retained damage and work still on the caller's ledger. */
    public record Result(boolean yielded, int before, int after, Joules consumed, Joules remaining) {
    }

    private MechanicalWork() {
    }

    public static Result resolve(
            MechanicalMaterialProfile profile, Load load, Joules authorized, int maximum, int before) {
        if (maximum < 1 || maximum > MaterialProfile.MAX_INTEGRITY || before < 1 || before > maximum) {
            throw new IllegalArgumentException("remaining integrity must be within the pristine limit");
        }
        long yieldPa = load.mode() == Mode.SHEAR ? profile.shearYieldPa()
                : load.loading() == Loading.STATIC ? profile.staticYieldPa() : profile.impactYieldPa();
        // Compare force with yield * area without dividing a subnormal force or overflowing at a huge area.
        double area = load.areaSquareMetres();
        boolean yielded = area <= Double.MAX_VALUE / yieldPa && Math.fma(area, yieldPa, -load.forceNewtons()) <= 0;
        if (load.mode() == Mode.SHEAR && load.loading() == Loading.DYNAMIC && load.forceNewtons() > 0) {
            // Issue #676 (C9): a sliding surface touches only at its asperity tips, whose real contact pressure is at
            // the material's yield whatever the nominal pressure (Archard). Any loaded slide abrades; the friction
            // work it was given and the shear work per cell decide how much, never the nominal pressure.
            yielded = true;
        }
        if (!yielded || load.loading() == Loading.STATIC || authorized.value() == 0) {
            return new Result(yielded, before, before, Joules.ZERO, authorized);
        }
        long work = (load.mode() == Mode.COMPRESSION ? profile.crushWork() : profile.shearWork()).value();
        long initial = work * before / maximum;
        long floor = initial - Math.min(initial, authorized.value());
        // Lowest remaining point count whose reserved work is still at least floor. The product is bounded
        // by MAX_WORK_JOULES * MAX_INTEGRITY. Differences telescope for repeat hits in the same mode.
        int after = (int) ((floor * maximum + work - 1) / work);
        long consumed = initial - work * after / maximum;
        return new Result(true, before, after, new Joules(consumed), new Joules(authorized.value() - consumed));
    }
}
