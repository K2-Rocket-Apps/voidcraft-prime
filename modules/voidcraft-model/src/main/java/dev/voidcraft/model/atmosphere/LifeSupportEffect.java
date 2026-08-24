package dev.voidcraft.model.atmosphere;

/**
 * What one compartment's life-support units did in one step.
 *
 * <p>Additions and removals are separate figures rather than a net one, because ADR-0034 D3's
 * conservation ledger has to close against a system that is deliberately not closed: gas enters
 * from a unit's reserves and leaves through a scrubber, and netting the two would hide both.
 *
 * @param oxygenAdded oxygen introduced, in moles, not negative
 * @param inertAdded inert gas introduced, in moles, not negative
 * @param inertScrubbed inert gas removed, in moles, not negative
 */
public record LifeSupportEffect(double oxygenAdded, double inertAdded, double inertScrubbed) {

    /** A unit that had nothing to do, or no watts to do it with. */
    public static final LifeSupportEffect IDLE = new LifeSupportEffect(0.0, 0.0, 0.0);

    public LifeSupportEffect {
        oxygenAdded = require(oxygenAdded, "oxygen added");
        inertAdded = require(inertAdded, "inert added");
        inertScrubbed = require(inertScrubbed, "inert scrubbed");
    }

    /** Whether this step moved no gas at all. */
    public boolean isIdle() {
        return oxygenAdded == 0.0 && inertAdded == 0.0 && inertScrubbed == 0.0;
    }

    /** Total gas introduced, for the conservation ledger. */
    public double addedMoles() {
        return oxygenAdded + inertAdded;
    }

    /** Total gas removed, for the conservation ledger. */
    public double removedMoles() {
        return inertScrubbed;
    }

    private static double require(double moles, String what) {
        if (!Double.isFinite(moles) || moles < 0.0) {
            throw new IllegalArgumentException(
                    what + " must be finite and not negative, got " + moles);
        }
        return moles == 0.0 ? 0.0 : moles;
    }
}
