package dev.voidcraft.verification.contact;

/** Client only. Rank already scheduled mesh jobs on a short sweep of the helm ship. */
public record FlightSections(double x, double y, double z, double vx, double vy, double vz) {
    // Two section widths around the flight line, up to twelve sections ahead.
    private static final double RADIUS = 32;
    private static final double LOOKAHEAD = 192;
    private static final double SECONDS = 1.5;

    public boolean near(int originX, int originY, int originZ) {
        return separationSquared(originX, originY, originZ) <= RADIUS * RADIUS;
    }

    // The high priority heap compares squared distance at task creation.
    // Keep the nearer of the actual camera and the swept flight line.
    public double rank(int originX, int originY, int originZ, double cameraSquared) {
        if (vx == 0 && vy == 0 && vz == 0) return cameraSquared;
        double d = separationSquared(originX, originY, originZ);
        return d <= RADIUS * RADIUS ? Math.min(cameraSquared, d) : cameraSquared;
    }

    private double separationSquared(int originX, int originY, int originZ) {
        double a = originX + 8.0 - x, b = originY + 8.0 - y, c = originZ + 8.0 - z;
        double speed2 = vx * vx + vy * vy + vz * vz;
        if (!Double.isFinite(speed2)) return Double.POSITIVE_INFINITY;
        double t = 0;
        if (speed2 > 0) {
            double end = Math.min(SECONDS, LOOKAHEAD / Math.sqrt(speed2));
            t = Math.max(0, Math.min(end, (a * vx + b * vy + c * vz) / speed2));
        }
        a -= t * vx;
        b -= t * vy;
        c -= t * vz;
        return a * a + b * b + c * c;
    }
}
