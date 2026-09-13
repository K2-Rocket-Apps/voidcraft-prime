package dev.voidcraft.model.sensor;

/**
 * How one sensor array is being run.
 *
 * <p>A mode is a trade, not an upgrade. Every constant below pays for what it gains: a wider arc
 * costs range, a longer reach costs arc, and anything that reaches {@link ScanTier#DEEP} costs
 * heat. Expressing the trade as a table of permille multipliers rather than as branches in the
 * aggregation is what keeps balance data-driven — retuning a mode is editing this table, not
 * editing {@link SensorSuiteMath}.
 *
 * <p>{@link #PASSIVE} is capped at {@link ScanTier#BETTER} and that cap is the point of it. A
 * suite that only listens cannot resolve a hull's internals, so a crew that wants an analysis has
 * to illuminate the target and accept being loud about it. Encoding the ceiling here rather than
 * in the sweep keeps "what can this mode ever earn" answerable without reading the scanner.
 */
public enum SensorMode {

    /** Listening only: wide, cheap, silent, and blind to anything deeper than a classification. */
    PASSIVE(400, 1400, 700, 2000, 1000, 0, ScanTier.BETTER),

    /** Illuminating: the tuned envelope, and the heat that goes with it. */
    ACTIVE(1000, 1000, 1000, 1000, 1000, 1000, ScanTier.DEEP),

    /** Narrow and hot: reach and fast analysis, bought with most of the arc. */
    FOCUSED(1700, 350, 1250, 700, 600, 1800, ScanTier.DEEP);

    private final int rangePermille;
    private final int arcPermille;
    private final int qualityPermille;
    private final int revisitPermille;
    private final int deepScanPermille;
    private final int heatPermille;
    private final ScanTier ceiling;

    SensorMode(
            int rangePermille,
            int arcPermille,
            int qualityPermille,
            int revisitPermille,
            int deepScanPermille,
            int heatPermille,
            ScanTier ceiling) {
        this.rangePermille = rangePermille;
        this.arcPermille = arcPermille;
        this.qualityPermille = qualityPermille;
        this.revisitPermille = revisitPermille;
        this.deepScanPermille = deepScanPermille;
        this.heatPermille = heatPermille;
        this.ceiling = ceiling;
    }

    /** @return the fraction of the array's tuned range this mode reaches, in permille */
    public int rangePermille() {
        return rangePermille;
    }

    /** @return the fraction of the array's tuned arc this mode covers, in permille */
    public int arcPermille() {
        return arcPermille;
    }

    /** @return the fraction of a perfect return's quality this mode produces, in permille */
    public int qualityPermille() {
        return qualityPermille;
    }

    /** @return the fraction of the array's tuned revisit interval this mode needs, in permille */
    public int revisitPermille() {
        return revisitPermille;
    }

    /** @return the fraction of the array's tuned analysis time this mode needs, in permille */
    public int deepScanPermille() {
        return deepScanPermille;
    }

    /** @return the fraction of the array's tuned per-sweep heat this mode makes, in permille */
    public int heatPermille() {
        return heatPermille;
    }

    /**
     * The deepest tier this mode can ever earn, whatever the array is tuned for.
     *
     * @return the ceiling
     */
    public ScanTier ceiling() {
        return ceiling;
    }
}
