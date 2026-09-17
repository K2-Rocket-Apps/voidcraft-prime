package dev.voidcraft.model.ewar;

/**
 * What an electronic-warfare emitter is currently doing, as a table of permille multipliers over
 * its own tuning.
 *
 * <p>Expressing the trade as a table rather than as branches is what keeps balance a server setting:
 * retuning what barrage jamming costs is editing this enum, not editing the solver. It is the same
 * shape {@code SensorMode} uses for sensor arrays, and for the same reason.
 *
 * <p>The two working modes do different jobs and deliberately cannot be combined in one emitter.
 * {@link #BARRAGE} is noise: it is wide, it degrades what anyone scanning this hull earns, and it
 * cares nothing about who is looking. {@link #TARGETED} is a beam: narrow, stronger, and pointed at
 * one contact whose locks and guidance it interferes with. An emitter that did both at once would
 * make fitting a second one pointless, which is the building decision this trade exists to create.
 */
public enum EwarMode {

    /** Powered down. No emission, no heat, and nothing for a counter-detection sweep to hear. */
    STANDBY(0, 0, 0, 0, false, false),

    /**
     * Wide-area noise against anybody scanning this hull.
     *
     * <p>The arc multiplier takes the emitter's base cone to a full sphere. This mode's own
     * description is that it "is wide... and cares nothing about who is looking", and a noise floor
     * that existed only in the hemisphere an emitter happened to be bolted facing is not that. It
     * also made a placed jammer array useless in the commonest engagement there is: with the
     * discovery rule's upward boresight and a 180 degree cone, a hull at the emitter's own altitude
     * sat exactly on the arc edge and anything below it was outside the cone entirely, so a player
     * who built one and fought level with somebody jammed nobody. {@link #TARGETED} keeps its beam,
     * because a beam is supposed to be aimed.
     */
    BARRAGE(600, 1000, 2000, 1000, true, false),

    /** A narrow, strong beam against one contact's locks and the rounds guiding on them. */
    TARGETED(1000, 1400, 250, 1400, false, true);

    private final int strengthPermille;
    private final int rangeMultiplierPermille;
    private final int arcMultiplierPermille;
    private final int heatMultiplierPermille;
    private final boolean degradesScans;
    private final boolean disruptsLocks;

    EwarMode(
            int strengthPermille,
            int rangeMultiplierPermille,
            int arcMultiplierPermille,
            int heatMultiplierPermille,
            boolean degradesScans,
            boolean disruptsLocks) {
        this.strengthPermille = strengthPermille;
        this.rangeMultiplierPermille = rangeMultiplierPermille;
        this.arcMultiplierPermille = arcMultiplierPermille;
        this.heatMultiplierPermille = heatMultiplierPermille;
        this.degradesScans = degradesScans;
        this.disruptsLocks = disruptsLocks;
    }

    /**
     * The fraction of the emitter's tuned strength this mode produces.
     *
     * @return permille, 0 to 1000
     */
    public int strengthPermille() {
        return strengthPermille;
    }

    /**
     * How this mode scales the emitter's tuned range.
     *
     * @return permille, where 1000 leaves the range unchanged
     */
    public int rangeMultiplierPermille() {
        return rangeMultiplierPermille;
    }

    /**
     * How this mode scales the emitter's tuned arc.
     *
     * @return permille, where 1000 leaves the arc unchanged
     */
    public int arcMultiplierPermille() {
        return arcMultiplierPermille;
    }

    /**
     * How this mode scales the emitter's tuned heat production.
     *
     * @return permille, where 1000 leaves the heat unchanged
     */
    public int heatMultiplierPermille() {
        return heatMultiplierPermille;
    }

    /**
     * Whether this mode weakens what an observer's scan of the emitting hull earns.
     *
     * @return true for barrage jamming
     */
    public boolean degradesScans() {
        return degradesScans;
    }

    /**
     * Whether this mode interferes with a lock and with the rounds guiding on it.
     *
     * @return true for targeted jamming
     */
    public boolean disruptsLocks() {
        return disruptsLocks;
    }

    /**
     * Whether this mode emits at all.
     *
     * @return true for anything but {@link #STANDBY}
     */
    public boolean emitting() {
        return this != STANDBY;
    }
}
