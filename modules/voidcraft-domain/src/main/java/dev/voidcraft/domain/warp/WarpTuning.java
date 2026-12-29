package dev.voidcraft.domain.warp;

/**
 * The warp state machine's fixed numbers (ADR-0171 D3). Play figures, chosen so a crew has time to see each phase and
 * act on it, not physics.
 *
 * @param maxEngageSpeed the fastest a ship may be moving to form a bubble, m/s
 * @param spinUpTicks how long ENGAGING holds her before the bubble carries her away
 * @param bleedPermillePerSecond how fast an unfed or stood-down field bleeds, permille of a full field a second
 * @param lowPowerFraction below this fraction of the sustain load served, a transit tick counts as short of power
 * @param lowPowerDropTicks consecutive short ticks after which a transit drops out
 * @param cooldownHeatMicro coil heat below which a cooldown ends, millionths of the limit
 * @param idleCoolingFactor how much faster idle coils cool than working ones (they carry no load)
 */
public record WarpTuning(double maxEngageSpeed, int spinUpTicks,
        int bleedPermillePerSecond, double lowPowerFraction, int lowPowerDropTicks, long cooldownHeatMicro,
        int idleCoolingFactor) {

    public WarpTuning {
        if (!(maxEngageSpeed > 0) || spinUpTicks < 1 || bleedPermillePerSecond < 0
                || !(lowPowerFraction > 0 && lowPowerFraction <= 1) || lowPowerDropTicks < 1
                || cooldownHeatMicro < 0 || cooldownHeatMicro >= WarpRecord.HEAT_LIMIT || idleCoolingFactor < 1) {
            throw new IllegalArgumentException("invalid warp tuning");
        }
    }

    /**
     * @param way which way she goes to warp
     * @return how long ENGAGING holds her: transwarp's hole needs longer to open than a bubble does to form
     */
    public int spinUpTicks(dev.voidcraft.model.warp.Warp.Kind way) {
        return switch (way) {
            case NORMAL -> spinUpTicks;
            case TRANSWARP -> spinUpTicks + 8;
            case RIPTIDE -> spinUpTicks + 2;
        };
    }

    /** @return the standard numbers: 40 m/s, a 3 s spin-up, 5% a second, 50% for 3 s, cool below 30% */
    public static WarpTuning standard() {
        return new WarpTuning(40.0, 60, 50, 0.5, 60, 300_000L, 2);
    }
}
