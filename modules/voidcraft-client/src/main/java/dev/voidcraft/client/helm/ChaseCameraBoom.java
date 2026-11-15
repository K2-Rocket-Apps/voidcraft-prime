package dev.voidcraft.client.helm;

/** #518: immediate safe retraction and elapsed-time outward recovery, relative to the current hull anchor. */
public final class ChaseCameraBoom {

    private double distance = Double.NaN;
    private double previousTime;

    /**
     * @param clearDistance farthest safe extension this frame, metres
     * @param seconds monotonic frame time, seconds
     * @return extension, never beyond this frame's safe distance
     */
    public double update(double clearDistance, double seconds) {
        if (Double.isNaN(distance) || clearDistance < distance) {
            distance = clearDistance;
        } else {
            double elapsed = Math.max(0, Math.min(0.1, seconds - previousTime));
            distance += (clearDistance - distance) * -Math.expm1(-6 * elapsed);
        }
        previousTime = seconds;
        return distance;
    }

    /** A new view, ship or dimension must not inherit another camera's compressed boom. */
    public void reset() {
        distance = Double.NaN;
    }
}
