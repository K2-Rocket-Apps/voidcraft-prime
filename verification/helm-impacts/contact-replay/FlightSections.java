package dev.voidcraft.verification.contact;

/** Client only. Rank already scheduled mesh jobs on a short sweep of the helm ship. */
public record FlightSections(double x, double y, double z, double vx, double vy, double vz) {
    // Two section widths around the flight line, up to twelve sections ahead.
    private static final double RADIUS = 32;
    private static final double LOOKAHEAD = 192;
    private static final double SECONDS = 1.5;

    public FlightSections tracked(FlightSections previous, double seconds) {
        // Client tick transforms can coincide while the interpolated ship
        // still crosses several sections. Use measured render displacement
        // only to extend a short prediction, never to change ship motion.
        if (previous == null || !(seconds > 0 && seconds <= .5)) return this;
        double dx = (x - previous.x) / seconds;
        double dy = (y - previous.y) / seconds;
        double dz = (z - previous.z) / seconds;
        double speed2 = dx * dx + dy * dy + dz * dz;
        // A jump of an entire lookahead in one simulation tick cannot
        // establish a continuous path between the two render samples.
        if (!(speed2 > vx * vx + vy * vy + vz * vz
                && speed2 * .05 * .05 < LOOKAHEAD * LOOKAHEAD
                && speed2 * seconds * seconds < LOOKAHEAD * LOOKAHEAD)) return this;
        return new FlightSections(x, y, z, dx, dy, dz);
    }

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

    // Diagnostic only. Called on the render thread, immediately after
    // vanilla polls its queue and before light propagation. Preserve
    // FIFO order and never schedule a second propagation pass.
    public int lighting(java.util.Deque<Runnable> jobs, int radius, double seconds, int processed,
                        java.util.function.LongSupplier clock) {
        return lighting(jobs, radius, seconds, processed, clock, null);
    }

    public int lighting(java.util.Deque<Runnable> jobs, int radius, double seconds, int processed,
                        java.util.function.LongSupplier clock, FlightSections previous) {
        if (radius < 1 || processed < 0 || !Double.isFinite(seconds) || seconds <= 0) return 0;
        double travel = (Math.abs(vx) + Math.abs(vz)) * Math.min(.25, seconds);
        if (previous != null) {
            double motion = Math.abs(x - previous.x) + Math.abs(z - previous.z);
            if (motion <= radius * 16.0) travel = Math.max(travel, motion);
        }
        // Crossing one column admits at most a strip of 2r+1 chunks.
        double arriving = travel * (2.0 * radius + 1) / 16;
        // Existing jobs must also fit in the travel time to half the
        // view radius. The other half is for mesh compilation and upload.
        double backlog = (jobs.size() + (double) processed) * travel / (8.0 * radius);
        double demand = Math.max(arriving, backlog);
        if (!Double.isFinite(demand) || demand <= processed) return 0;
        int count = Math.min(jobs.size(), (int) Math.ceil(demand) - processed);
        long started = clock.getAsLong();
        int done = 0;
        while (done < count && clock.getAsLong() - started < 1_000_000L) {
            var job = jobs.pollFirst();
            if (job == null) break;
            job.run();
            done++;
        }
        return done;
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
