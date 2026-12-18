package dev.voidcraft.verification.contact;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Forecast for one isolated ground pair. Never send the forecast as a host force.
 * Indexing follows the six recorder slots per 60 Hz interval in this rig.
 */
final class GroundPrediction {
    private final LoadHistory history = new LoadHistory();
    private final Vector3d withoutAir = new Vector3d();
    private long expected;
    private double massOverDt;

    void reset() {
        massOverDt = 0;
        history.reset();
    }

    Vector3d start(long step, Vector3dc observed, Vector3dc reported) {
        if (step != expected || massOverDt == 0) reset();
        else history.observe(observed.sub(withoutAir, new Vector3d()).mul(massOverDt));
        massOverDt = 0;
        var out = new Vector3d(reported);
        history.forecast(out);
        return out;
    }

    void end(long step, double mass, Vector3dc afterContact, double dt) {
        if (!(mass > 0 && Double.isFinite(mass) && afterContact.isFinite()
                && Math.abs(dt - 1. / 60) < 1e-9)) {
            reset();
            return;
        }
        expected = step + 6;
        massOverDt = mass / dt;
        withoutAir.set(afterContact);
    }
}
