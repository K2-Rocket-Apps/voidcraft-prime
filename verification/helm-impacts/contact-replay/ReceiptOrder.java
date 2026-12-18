package dev.voidcraft.adapter.vs.contact;

import java.util.BitSet;

/** One server-thread consumer. An id is visible only after the solver publishes its batch. */
public final class ReceiptOrder {
    public interface Lookup {
        int find(int x, int y, int z);
    }

    private final Lookup lookup;
    private final BitSet applied = new BitSet();
    private final BitSet queued = new BitSet();
    private int[] urgent = new int[128];
    private int head, end, read, size;

    public ReceiptOrder(Lookup lookup) {
        this.lookup = lookup;
    }

    public void begin(int limit) {
        if (limit < end) throw new IllegalArgumentException("publication went backwards");
        end = limit;
        while (read < size) queued.clear(urgent[read++]);
        size = read = 0;
    }

    public boolean done(int id) {
        return applied.get(id);
    }

    public int next() {
        if (read < size) return urgent[read];
        return head < end ? head : -1;
    }

    /** Only after the real server edit succeeded and the world state was checked. */
    public void confirm(int id) {
        if (id < 0 || id != next()) throw new IllegalStateException("unexpected receipt");
        if (read < size) {
            read++;
            queued.clear(id);
        }
        applied.set(id);
        if (head == id) head = applied.nextClearBit(head);
    }

    /** Predict from a known place on deck when the server player pose trails
     * the physics callback. Angular velocity is expressed in world space. */
    public void deck(org.joml.Vector3dc local, org.joml.Vector3dc origin, org.joml.Quaterniondc rotation,
                     org.joml.Vector3dc center, org.joml.Vector3dc linear, org.joml.Vector3dc spin,
                     double radius, double height) {
        if (head >= end) return;
        var arm = local.sub(origin, new org.joml.Vector3d()).rotate(rotation);
        var velocity = spin.cross(arm, new org.joml.Vector3d()).add(linear);
        var at = arm.add(center);
        project(at.x, at.y, at.z, velocity.x, velocity.y, velocity.z, radius, height);
    }

    // Walk the next three game ticks in half-block increments. A forecast only changes
    // commit order. It never creates an edit, authorizes removal or pays damage.
    public void project(double x, double y, double z, double vx, double vy, double vz,
                        double radius, double height) {
        double speed = Math.max(Math.abs(vx), Math.max(Math.abs(vy), Math.abs(vz)));
        if (head >= end || !(radius > 0 && radius <= 2 && height > 0 && height <= 4)
                || !(Math.abs(x) < 1e9 && Math.abs(y) < 1e9 && Math.abs(z) < 1e9) || !Double.isFinite(speed)) return;
        int n = Math.max(1, Math.min(128, (int) Math.ceil(.3 * speed)));
        double dt = Math.min(.15 / n, .5 / Math.max(speed, 1));
        double dx = dt * vx, dy = dt * vy, dz = dt * vz;
        for (int i = 0; i < n; i++, x += dx, y += dy, z += dz) {
            int lx = (int) Math.floor(Math.min(x, x + dx) - radius);
            // Include the first 0.08 m of vanilla player fall if deck gravity cuts out.
            int ly = (int) Math.floor(Math.min(y, y + dy) - .04 - .08);
            int lz = (int) Math.floor(Math.min(z, z + dz) - radius);
            int hx = (int) Math.floor(Math.max(x, x + dx) + radius);
            int hy = (int) Math.floor(Math.max(y, y + dy) + height + .04);
            int hz = (int) Math.floor(Math.max(z, z + dz) + radius);
            // Keep the nearest half-step first. Within that slice protect
            // the centre of the body before the fringe and fall allowance.
            double middle = y + .5 * (height + dy);
            int up = (int) Math.floor(middle), down = up - 1;
            while (down >= ly || up <= hy) {
                // Merge the two runs in order of distance to the
                // torso. The fall allowance must not precede the feet.
                int b = down < ly || up <= hy && up + .5 - middle <= middle - (down + .5)
                        ? up++ : down--;
                for (int a = lx; a <= hx; a++)
                    for (int c = lz; c <= hz; c++) {
                        int id = lookup.find(a, b, c);
                        if (id < 0 || id >= end || applied.get(id) || queued.get(id)) continue;
                        if (size == urgent.length) urgent = java.util.Arrays.copyOf(urgent, size * 2);
                        urgent[size++] = id;
                        queued.set(id);
                    }
            }
        }
    }
}
