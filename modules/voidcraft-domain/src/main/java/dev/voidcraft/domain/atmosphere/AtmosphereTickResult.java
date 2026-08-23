package dev.voidcraft.domain.atmosphere;

/**
 * Per-call metrics of one P2 mirror update.
 *
 * @param sampled authoritative block samples read this call
 * @param writes cell classifications actually applied to a mirror
 * @param minted breach cells minted from committed damage this call
 * @param healed breach cells retired because their cell stopped being air
 * @param completed resample jobs that finished
 * @param deferred jobs left in place because their region was not resident
 * @param pending jobs still queued after this call
 * @param degraded ships whose queued work collapsed to a whole-ship rebuild
 */
public record AtmosphereTickResult(
        int sampled,
        int writes,
        int minted,
        int healed,
        int completed,
        int deferred,
        int pending,
        int degraded) {

    /** The result of a call that had nothing to do. */
    public static AtmosphereTickResult idle(int pending, int degraded) {
        return new AtmosphereTickResult(0, 0, 0, 0, 0, 0, pending, degraded);
    }
}
