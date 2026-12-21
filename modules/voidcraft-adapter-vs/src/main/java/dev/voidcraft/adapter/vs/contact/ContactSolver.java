package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.Manifold.Body;
import dev.voidcraft.adapter.vs.contact.Manifold.Node;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Physics-thread contact solve for one isolated pair. The adapter supplies
 * surveyed cells, live body poses and an optional read-only preflight.
 * Trials are provisional. A rejected solve publishes no new failures.
 * Ownership, defense reservations, delivery and release belong to the caller.
 */
class ContactSolver {
    // Trial bulk mass per cubic metre. Valid only for the surveyed terrain catalog.
    static double density(String state) {
        // Only the registry path identifies the material. Property names
        // such as "snowy" occur even on bare soil. Avoid substring objects
        // in the force loop.
        int first = state.indexOf(':') + 1;
        int end = state.indexOf('}', first);
        if (end < 0) end = state.length();
        if (end - first >= 7 && state.startsWith("_leaves", end - 7)) return 10;
        if (end - first >= 4 && state.startsWith("_log", end - 4)) return 600;
        if (path(state, first, end, "snow") || path(state, first, end, "snow_block")
                || path(state, first, end, "powder_snow")) return 100;
        if (path(state, first, end, "ice") || path(state, first, end, "packed_ice")
                || path(state, first, end, "blue_ice") || path(state, first, end, "frosted_ice")) return 950;
        if (path(state, first, end, "dirt") || path(state, first, end, "grass_block")
                || path(state, first, end, "coarse_dirt") || path(state, first, end, "rooted_dirt")
                || path(state, first, end, "gravel")) return 1600;
        return 2700;
    }

    private static boolean path(String state, int first, int end, String path) {
        return end - first == path.length() && state.startsWith(path, first);
    }

    final Vector3d rockMomentum = new Vector3d(),
            groundMomentum = new Vector3d(),
            rockMoment = new Vector3d(),
            groundMoment = new Vector3d();
    double debrisEnergy, inelastic, sweptMass;

    // The same 2 cm travel floor as CollisionWitnessTracker.
    // A stale pose is a break in the measured trajectory. Do not feed the
    // other ship's intervening travel into the crush work equation.
    static boolean stalled(Body previous, Body current, double dt) {
        return stalled(previous, current, dt, null);
    }

    static boolean stalled(Body previous, Body current, double dt, Envelope.Box hull) {
        // Load freezes can keep integrating forces. Neither thrust nor a
        // quaternion sign change proves a new sample of swept material.
        var a = previous.q;
        var b = current.q;
        if (!a.equals(b) && !(a.x == -b.x && a.y == -b.y && a.z == -b.z && a.w == -b.w))
            return false;
        // When edits move the native centre, compare the world positions
        // of the same material point. In orbit164 a stationary hull gained
        // 19 cm of apparent motion just from the mass rebuild.
        if (current.origin.equals(previous.origin)) {
            if (!previous.p.equals(current.p)) return false;
        } else {
            var shifted = current.origin.sub(previous.origin, new Vector3d()).rotate(a).add(previous.p);
            if (!(shifted.distance(current.p) <= ShedMass.ORIGIN_PRECISION)) return false;
        }
        double rotation = hull == null ? 0 : hull.turn(previous, dt);
        return previous.v.length() * dt + rotation > .02;
    }

    static final double EPS = 1e-8;

    static class TrialCell {
        static final double Y = .002;
        Node q;
        int id;
        private int receiptPlusOne;
        Object prepared;
        private boolean active, open;
        double radius;
        Vector3d x, y, size, offset;
        double left;

        TrialCell(Node q) {
            this(q, false);
        }

        TrialCell(Node q, boolean defer) {
            this.q = q;
            if (!defer) allocate();
        }

        private void allocate() {
            x = new Vector3d();
            y = new Vector3d();
            size = new Vector3d();
            offset = new Vector3d();
        }

        void set(Body a, Pose k) {
            if (x == null) allocate();
            q.place(a);
            retry(a, k);
        }

        // During one cached candidate search the starting pose and committed
        // shape stay fixed. Restore every trial cut and recompute the moving
        // endpoint. A new candidate search always calls set() first.
        void retry(Body a, Pose k) {
            left = q.left;
            size.set(q.size);
            offset.set(q.shift);
            x.set(q.center);
            y.set(q.c.x() + .5, q.c.y() + .5, q.c.z() + .5)
                    .sub(a.origin)
                    .add(offset)
                    .rotate(k.rot)
                    .add(k.p);
        }

        double radius(Vector3d axis, Vector3d[] basis) {
            return .5
                    * (size.x * Math.abs(axis.dot(basis[0]))
                            + size.y * Math.abs(axis.dot(basis[1]))
                            + size.z * Math.abs(axis.dot(basis[2])));
        }

        int face(Vector3d axis, Vector3d[] basis) {
            int k = 0;
            for (int j = 1; j < 3; j++)
                if (Math.abs(basis[j].dot(axis)) > Math.abs(basis[k].dot(axis))) k = j;
            return k;
        }

        double span(int k, Vector3d axis, Pose p) {
            return Math.abs(p.end[k].dot(axis));
        }

        // The strain reference is the undeformed thickness on this
        // axis. Empty space inside a block is never plastic deformation.
        double ramp(int axis, double width) {
            double initial = q.c.width(axis);
            return initial * ramp(width / initial);
        }

        double yieldAt(int axis, double width, double reload) {
            double initial = q.c.width(axis);
            return initial * yieldAt(width / initial, reload / initial);
        }

        double ramp(double w) {
            double headroom = Math.max(0, 2 * w - left / q.price);
            // Keep the reload interval at least one yield strain of the surviving layer.
            // The work integral below still terminates exactly at the remaining joules.
            return Math.max(w * Y, Math.min(Y, .5 * headroom));
        }

        double yieldAt(double w, double ramp) {
            double high = left / q.price;
            double spare = 2 * w - high - ramp;
            return Math.max(1 - w, (high - w) * w / Math.max(1e-16, spare));
        }

        double slope(int k, double proj) {
            double w = size.get(k);
            double r = ramp(k, w);
            return slope(w, proj, r, yieldAt(k, w, r));
        }

        double slope(double w, double proj, double ramp, double stress) {
            return 2 * left / ((w * w + stress * (2 * w - ramp)) * proj * proj);
        }

        double trim(int k, Vector3d axis, Pose p, double d, double sign) {
            if (d <= 0) return 0;
            double w = size.get(k), r = ramp(k, w);
            return trim(k, axis, p, d, sign, span(k, axis, p), w, r, yieldAt(k, w, r));
        }

        double cost(double d, double projection, double w, double ramp, double stress) {
            if (d <= 0) return 0;
            double len = d / projection;
            if (len >= w - 1e-12) return left;
            double plastic = len < ramp ? len * len / ramp : 2 * len - ramp;
            return left * (plastic * stress + len * len) / (w * w + (2 * w - ramp) * stress);
        }

        double trim(int k, Vector3d axis, Pose p, double d, double sign,
                    double projection, double w, double ramp, double stress) {
            return trim(k, axis, p, d, sign, projection, w, ramp, stress, 1);
        }

        double trim(int k, Vector3d axis, Pose p, double d, double sign,
                    double projection, double w, double ramp, double stress, double fraction) {
            if (d <= 0) return 0;
            double len = d / projection;
            if (len >= w - 1e-12) {
                double spend = left;
                left = 0;
                return spend;
            }
            double shift = -.5 * Math.copySign(len, sign * p.end[k].dot(axis));
            double work = fraction * cost(d, projection, w, ramp, stress);
            left -= work;
            size.setComponent(k, w - len);
            offset.setComponent(k, offset.get(k) + shift);
            x.fma(shift, p.start[k]);
            y.fma(shift, p.end[k]);
            return work;
        }
    }

    static class Pose {
        Vector3d[] start = new Vector3d[3], end = new Vector3d[3];
        Vector3d p = new Vector3d(), v = new Vector3d(), w = new Vector3d(), arm = new Vector3d();
        Quaterniond rot = new Quaterniond();

        // Effective velocity alone suffices for the work equation, but not for swept orientation.
        // The native Classic mode integrates the turning lever and normalizes every substep.
        record Drive(
                Vector3d initialSpin,
                Vector3d lever,
                Vector3d scaledForce,
                Vector3d angularChange, HostLoads scheduled, double inertia) {
            Drive(Vector3d initialSpin, Vector3d lever, Vector3d scaledForce, Vector3d angularChange) {
                this(initialSpin, lever, scaledForce, angularChange, null, 0);
            }
        }

        Drive drive;
        // Angular rate at the same instant as rot. The work calculation
        // uses a different velocity and must not supply this rate.
        final Vector3d terminalSpin = new Vector3d();

        final Vector3d modelArm = new Vector3d(), jump = new Vector3d();
        private final Vector3d offset = new Vector3d(), sweep = new Vector3d(), rate = new Vector3d();
        final Vector3d displacement = new Vector3d();

        private final Vector3d initial = new Vector3d();
        boolean measured;

        void track(ShedMass.Frame frame, org.joml.Vector3dc hostVelocity) {
            track(frame);
            initial.set(hostVelocity);
            measured = true;
        }

        Vector3d incoming() {
            return new Vector3d(initial);
        }

        void track(ShedMass.Frame frame) {
            measured = false;
            modelArm.set(frame.arm());
            jump.set(frame.jump());
        }

        // VS advances the native centre with one constant force, then
        // rotates the arm to the surviving centre. Its end velocity can
        // be exact even when extrapolating the survivor would miss the
        // actual surface by centimetres. Mirror VsSurvivor.map on every
        // trial before computing any swept contacts. The host advances
        // 21/40 of its change in velocity, including the origin jump and
        // the compensation for the terminal spin on the turning arm.
        private void followHost(Body body, double dt) {
            displacement.zero();
            if (modelArm.lengthSquared() == 0 && jump.lengthSquared() == 0) return;
            body.q.transform(modelArm, offset);
            rot.transform(modelArm, sweep).sub(offset);
            w.cross(offset, rate).fma(.475, jump);
            displacement.set(sweep).fma(-dt, rate).fma(-.525 * dt, terminalSpin.cross(sweep, rate));
            p.add(displacement);
        }

        private void predictOrientation(
                Body body, double dt, Vector3d angularImpulse, double sign) {
            if (drive == null) {
                // Historical trials and the isolated fixed-mass control used a single mean spin.
                terminalSpin.set(w);
                rot.set(body.q).integrate(dt, w.x, w.y, w.z).normalize();
                return;
            }
            var change = body.inverse.transform(angularImpulse, new Vector3d()).mul(sign);
            terminalSpin.set(endSpin(drive, change, dt, rot.set(body.q)));
        }

        // Predict the native rate as well as the pose. A direct angular
        // impulse sum omits normalization and the moving drive lever.
        static Vector3d endSpin(Drive drive, Vector3d change, double dt, Quaterniond rot) {
            var omega = new Vector3d(drive.initialSpin());
            if (drive.scheduled() != null)
                return drive.scheduled().integrate(omega, change, dt, drive.inertia(), rot);
            var lever = new Vector3d(drive.lever());
            var force = drive.scaledForce();
            var torque =
                    new Vector3d(drive.angularChange()).sub(lever.cross(force, new Vector3d()));
            var sum = new Vector3d();
            var step = new Quaterniond();
            int substeps = 20;
            double halfStep = dt / (2 * substeps);
            for (int k = 0; k < substeps; k++) {
                omega.fma(1.0 / substeps, lever.cross(force, sum).add(torque).add(change));
                step.set(halfStep * omega.x, halfStep * omega.y, halfStep * omega.z, 1).normalize();
                rot.premul(step);
                omega.mul(1 / Math.sqrt(1 + halfStep * halfStep * omega.lengthSquared()));
                step.transform(lever);
                step.transform(torque);
            }
            rot.normalize();
            return omega;
        }

        void set(Body h, double dt, Vector3d j, Vector3d spin, double sign) {
            v.set(h.v).fma(sign * .525 / h.mass, j);
            w.set(h.spin).fma(sign * .525, h.inverse.transform(spin, new Vector3d()));
            p.set(h.p).fma(dt, v);
            predictOrientation(h, dt, spin, sign);
            followHost(h, dt);
            // Angular momentum uses the orbital arm at the complementary integration weight.
            arm.set(h.p).fma(.475 * dt, h.v);
            // For quadratic kinetic energy the impulse works against the mean of
            // incoming and outgoing velocities. Do not bill the native position
            // integrator's right-endpoint bias as additional heat.
            v.set(h.v).fma(sign * .5 / h.mass, j);
            w.set(h.spin).fma(sign * .5, h.inverse.transform(spin, new Vector3d()));
            for (int k = 0; k < 3; k++) {
                start[k] = new Vector3d().setComponent(k, 1).rotate(h.q);
                end[k] = new Vector3d().setComponent(k, 1).rotate(rot);
            }
        }
    }

    Manifold grid, before;
    final Pose u = new Pose(), v = new Pose();
    final TrialCell[] l, r, lookup;

    // Dense indexing for compact contacts. For sparse hulls keep the same visitation order
    // but allocate only occupied 8x8x8 tiles. Do not multiply the entire world volume.
    record Tile(int x, int y, int z) {}
    private static final int MAX_REFERENCES = 131072;
    // A regional survey needs only one directory entry per 512 cells. Keep a
    // sparse fallback when even this directory would span mostly empty space.
    private final TrialCell[][] pages;
    private final int rows, columns;

    // One bit per target lattice site, rounded up at the end of each Z row.
    // Skip empty runs during sweeps without changing contact order. The native
    // release check still needs all original cells, including failed ones.
    private final long[] occupied, original;
    private final int stride;

    void retire(ContactMaterial.Cell c) {
        if (occupied == null || c.side() != 1) return;
        int z = c.z() - grid.lz;
        int row = (c.x() - grid.lx) * grid.ny + c.y() - grid.ly;
        occupied[row * stride + (z >>> 6)] &= ~(1L << z);
    }

    int nextTarget(int x, int y, int first, int last) {
        return next(occupied, x, y, first, last);
    }

    int nextOriginal(int x, int y, int first, int last) {
        return next(original, x, y, first, last);
    }

    private int next(long[] bitsByRow, int x, int y, int first, int last) {
        if (bitsByRow == null || first > last) return first;
        int row = (x * grid.ny + y) * stride;
        int word = first >>> 6;
        long bits = bitsByRow[row + word] & (-1L << first);
        while (bits == 0) {
            if (++word > (last >>> 6)) return last + 1;
            bits = bitsByRow[row + word];
        }
        return (word << 6) + Long.numberOfTrailingZeros(bits);
    }
    private final Map<Tile, TrialCell[]> tiles = new HashMap<>();

    private int pageIndex(int x, int y, int z) {
        return (x * rows + y) * columns + z;
    }

    private static int tilesFor(int size) {
        return 1 + ((size - 1) >>> 3);
    }

    private int tx = -1, ty = -1, tz = -1;
    private TrialCell[] lastTile;

    private static int offset(int i, int j, int k) {
        return ((i & 7) << 6) | ((j & 7) << 3) | (k & 7);
    }

    // Read only the immutable directory and a write-once receipt. Never
    // use at() here: its last-tile cache belongs to the physics thread.
    // The consumer must first acquire the published batch and use its
    // exclusive end. That publication also makes the preceding writes visible.
    int terrainReceipt(int x, int y, int z, int end) {
        int i = x - grid.lx, j = y - grid.ly, k = z - grid.lz;
        if (i < 0 || i >= grid.nx || j < 0 || j >= grid.ny || k < 0 || k >= grid.nz) return -1;
        TrialCell cell;
        if (lookup != null) {
            cell = lookup[grid.index(i, j, k)];
        } else {
            int a = i >> 3, b = j >> 3, c = k >> 3;
            var page = pages != null ? pages[pageIndex(a, b, c)] : tiles.get(new Tile(a, b, c));
            cell = page == null ? null : page[offset(i, j, k)];
        }
        int receipt = cell == null ? -1 : cell.receiptPlusOne - 1;
        return receipt < end ? receipt : -1;
    }

    // Single server producer. Detach one finite batch per trial to avoid
    // following a stream of game-thread changes indefinitely inside a pass.
    private record SoilChange(ContactMaterial.Cell cell, SoilChange previous) {}
    private final AtomicReference<SoilChange> pending = new AtomicReference<>();
    private boolean invalidSurvey;

    void projectSoil(ContactMaterial.Cell sample) {
        if (!soil(sample)) throw new IllegalArgumentException("invalid soil projection");
        pending.updateAndGet(head -> new SoilChange(sample, head));
    }

    private boolean interrupted() {
        return current != published || pending.get() != null;
    }

    private boolean refreshSoil() {
        if (invalidSurvey) return false;
        if (pending.get() == null) return true;
        var changes = new ArrayDeque<ContactMaterial.Cell>();
        for (var item = pending.getAndSet(null); item != null; item = item.previous())
            changes.push(item.cell());
        while (!changes.isEmpty()) {
            if (!reviseSoil(changes.pop())) {
                // This survey can no longer support a new reaction. Already
                // published receipts remain valid for server revalidation.
                invalidSurvey = true;
                return false;
            }
        }
        return true;
    }

    private static boolean soil(ContactMaterial.Cell cell) {
        if (cell.side() != 1 || cell.protectedTerrain() || !cell.fullCube()) return false;
        return switch (cell.state()) {
            case "Block{minecraft:dirt}", "Block{minecraft:grass_block}[snowy=false]",
                    "Block{minecraft:grass_block}[snowy=true]" -> true;
            default -> false;
        };
    }

    // Physics thread only, between solves. The server has resampled an existing
    // terrain cell. Retain plastic work and shape. No new failure can be
    // authorized here and an issued failure can never be resurrected.
    boolean reviseSoil(ContactMaterial.Cell next) {
        if (!soil(next)) return false;
        int i = next.x() - grid.lx, j = next.y() - grid.ly, k = next.z() - grid.lz;
        if (i < 0 || i >= grid.nx || j < 0 || j >= grid.ny || k < 0 || k >= grid.nz) return false;
        var cell = at(i, j, k);
        if (cell == null || !soil(cell.q.c) || cell.receiptPlusOne != 0) return false;
        var prior = cell.q;
        if (!(prior.left > 0 && prior.left <= prior.price)) return false;
        if (prior.c.equals(next)) return true;
        double remaining = prior.left + (next.cost() - prior.c.cost());
        if (!(remaining > 0 && remaining <= next.cost())) return false;
        var updated = new Node(next, prior.center == null);
        updated.left = remaining;
        if (prior.center != null) {
            updated.size.set(prior.size);
            updated.shift.set(prior.shift);
        }
        // Both separating-axis snapshots share this array. The cell identity
        // and occupied bits stay fixed because both materials fill one cube.
        grid.right[cell.id - l.length] = cell.q = updated;
        cell.prepared = null;
        continuousFloor = false;
        return true;
    }

    TrialCell at(int i, int j, int k) {
        if (lookup != null) return lookup[grid.index(i, j, k)];
        int x = i >> 3, y = j >> 3, z = k >> 3;
        if (x != tx || y != ty || z != tz) {
            tx = x;
            ty = y;
            tz = z;
            lastTile = pages != null ? pages[pageIndex(x, y, z)] : tiles.get(new Tile(x, y, z));
        }
        return lastTile == null ? null : lastTile[offset(i, j, k)];
    }

    List<TrialCell> all = new ArrayList<>();
    int failureCount;

    // Ordered, committed failures from this solver only. A loaded replay may
    // already contain broken cells. Never publish those as fresh edits.
    private final List<ContactMaterial.Cell> failed = new ArrayList<>();

    int receiptCount() {
        return failed.size();
    }

    ContactMaterial.Cell failure(int index) {
        return failed.get(index);
    }

    // One game-thread producer publishes complete, immutable snapshots. No world
    // access, locks or per-cell volatile reads inside the physics iterations.
    private record Door(int side, int x, int y, int z) {}
    private final Map<Door, Integer> doorIndex = new HashMap<>();
    private final List<TrialCell> doors = new ArrayList<>();
    private volatile boolean[] published;
    private boolean[] current;

    // Read once when binding the moving hull to the server projection
    // listener. Never read trial geometry on the game thread.
    List<ContactMaterial.Cell> movingDoors() {
        return doors.stream().map(c -> c.q.c).filter(c -> c.side() == 0).toList();
    }

    boolean projectDoor(int side, int x, int y, int z, String state) {
        var slot = doorIndex.get(new Door(side, x, y, z));
        if (slot == null) return false;
        var original = doors.get(slot).q.c.state();
        String type = original.substring(0, original.indexOf('}') + 1);
        boolean open = state.equals(type + "[open=true]");
        if (!open && !state.equals(type + "[open=false]")) return false;
        var old = published;
        if (old[slot] != open) {
            var next = old.clone();
            next[slot] = open;
            published = next;
        }
        return true;
    }

    private void refreshDoors() {
        var next = published;
        if (current == next) return;
        for (int i = 0; i < next.length; i++) doors.get(i).open = next[i];
        current = next;
    }

    private record Location(int x, int y, int z) {}

    final Envelope.Box boundsA, boundsB;

    final boolean excavate;
    private boolean continuousFloor;

    // At handoff only the surviving local material crosses into the next
    // episode. Build a fresh solver before publishing, so a stale or incomplete
    // survey cannot partially overwrite either body's deformation history.
    static ContactSolver resume(
            Node[] survivors,
            List<ContactMaterial.Cell> survey,
            boolean excavate,
            java.util.function.BiPredicate<ContactMaterial.Cell, String> matches) {
        var next = new ContactSolver(survey, excavate);
        restore(survivors, next.grid.left, matches);
        return next;
    }

    // The caller associates each source with its new side by ship identity.
    // No previous impulse, contact planes or failure queue crosses episodes.
    static ContactSolver resumePair(
            Node[] first, Node[] second, List<ContactMaterial.Cell> survey,
            java.util.function.BiPredicate<ContactMaterial.Cell, String> matches) {
        if (first == second) throw new IllegalArgumentException("same source on both sides");
        var next = new ContactSolver(survey);
        restore(first, next.grid.left, matches);
        restore(second, next.grid.right, matches);
        return next;
    }

    private static void checkSurvivor(Node node) {
        node.expand();
        if (!(node.left > 0 && node.left <= node.price)
                || !node.size.isFinite() || !node.shift.isFinite())
            throw new IllegalArgumentException("invalid surviving material");
        // A trim can move either face inward. It cannot grow a new face
        // outside the surveyed box. Allow rounding of accumulated shifts.
        for (int k = 0; k < 3; k++) {
            double width = node.size.get(k);
            double displacement = Math.abs(node.shift.get(k) - node.c.shift(k));
            if (!(width > 0 && width + 2 * displacement <= node.c.width(k) + 1e-10))
                throw new IllegalArgumentException("invalid surviving shape");
        }
    }

    static void restore(
            Node[] survivors, Node[] targets,
            java.util.function.BiPredicate<ContactMaterial.Cell, String> matches) {
        var byLocation = new HashMap<Location, Node>();
        for (Node node : survivors) {
            if (node.left == 0) continue;
            checkSurvivor(node);
            var c = node.c;
            if (byLocation.put(new Location(c.x(), c.y(), c.z()), node) != null)
                throw new IllegalArgumentException("duplicate source cell");
        }
        for (Node target : targets) {
            var c = target.c;
            var source = byLocation.remove(new Location(c.x(), c.y(), c.z()));
            if (source == null || !source.c.resistance().equals(c.resistance())
                    || !source.c.shape().equals(c.shape()) || !matches.test(source.c, c.state()))
                throw new IllegalArgumentException("changed survivor " + c);
            target.left = source.left;
            target.shift.set(source.shift);
            target.size.set(source.size);
        }
        if (!byLocation.isEmpty()) throw new IllegalArgumentException("incomplete survivor survey");
    }

    ContactSolver(List<ContactMaterial.Cell> cells) {
        this(cells, true);
    }

    ContactSolver(List<ContactMaterial.Cell> cells, boolean excavate) {
        this(cells, excavate, false);
    }

    static ContactSolver terrain(List<ContactMaterial.Cell> cells, boolean excavate) {
        return new ContactSolver(cells, excavate, true);
    }

    private ContactSolver(List<ContactMaterial.Cell> cells, boolean excavate, boolean terrain) {
        this.excavate = excavate;
        grid = new Manifold(cells, terrain);
        // The target lookup checks the other side while indexing it.
        var seen = new HashSet<Location>();
        for (var node : grid.left) {
            var c = node.c;
            if (!seen.add(new Location(c.x(), c.y(), c.z())))
                throw new IllegalArgumentException("duplicate source cell");
        }
        boundsA = Envelope.Box.of(grid.left);
        boundsB = Envelope.Box.of(grid.right);
        before = new Manifold(grid);
        l = Arrays.stream(grid.left).map(TrialCell::new).toArray(TrialCell[]::new);
        // A paged survey can contain millions of unvisited terrain cells.
        // Keep their committed state and receipt index available. Only
        // the physics thread materializes trial vectors on the first sweep.
        boolean paged = (long) grid.nx * grid.ny > MAX_REFERENCES / grid.nz;
        r = Arrays.stream(grid.right).map(n -> new TrialCell(n, terrain || paged)).toArray(TrialCell[]::new);
        continuousFloor = grid.ny == 1 && (long) grid.nx * grid.nz == r.length && r.length > 0
                && Arrays.stream(r).allMatch(c -> c.q.c.fullCube()
                        && r[0].q.c.state().equals(c.q.c.state())
                        && r[0].q.c.protectedTerrain() == c.q.c.protectedTerrain()
                        && r[0].q.c.resistance().equals(c.q.c.resistance()));
        lookup = !paged
                ? new TrialCell[grid.nx * grid.ny * grid.nz] : null;
        stride = 1 + ((grid.nz - 1) >>> 6);
        // Keep both row masks when their combined size is at most 16 bytes
        // per measured target, even beyond the small-survey allowance.
        // Divide first so sparse, distant cells cannot overflow the product.
        occupied = (long) grid.nx * grid.ny <= Math.max(MAX_REFERENCES, r.length) / stride
                ? new long[grid.nx * grid.ny * stride] : null;
        int planes = tilesFor(grid.nx);
        rows = tilesFor(grid.ny);
        columns = tilesFor(grid.nz);
        pages = lookup == null && (long) planes * rows <= MAX_REFERENCES / columns
                ? new TrialCell[planes * rows * columns][] : null;
        for (TrialCell c : r) {
            var t = c.q.c;
            int i = t.x() - grid.lx, j = t.y() - grid.ly, k = t.z() - grid.lz;
            TrialCell[] page = lookup;
            int slot;
            if (page != null) {
                slot = grid.index(i, j, k);
            } else {
                if (pages != null) {
                    int index = pageIndex(i >> 3, j >> 3, k >> 3);
                    if (pages[index] == null) pages[index] = new TrialCell[512];
                    page = pages[index];
                } else {
                    var key = new Tile(i >> 3, j >> 3, k >> 3);
                    page = tiles.computeIfAbsent(key, ignored -> new TrialCell[512]);
                }
                slot = offset(i, j, k);
            }
            if (page[slot] != null) throw new IllegalArgumentException("duplicate target cell");
            page[slot] = c;
            if (occupied != null)
                occupied[(i * grid.ny + j) * stride + (k >>> 6)] |= 1L << k;
        }
        original = occupied == null ? null : occupied.clone();
        all.addAll(Arrays.asList(l));
        all.addAll(Arrays.asList(r));
        for (int i = 0; i < all.size(); i++) {
            var cell = all.get(i);
            cell.id = i;
            var c = cell.q.c;
            String state = c.state();
            if (!state.startsWith("Block{voidcraft:pressure_door}")
                    && !state.startsWith("Block{voidcraft:blast_door}")) continue;
            if (doorIndex.put(new Door(c.side(), c.x(), c.y(), c.z()), doors.size()) != null)
                throw new IllegalArgumentException("duplicate door");
            doors.add(cell);
        }
        var initial = new boolean[doors.size()];
        for (int i = 0; i < initial.length; i++)
            initial[i] = doors.get(i).q.c.state().endsWith("[open=true]");
        published = initial;
        refreshDoors();
    }

    record Pair(TrialCell x, TrialCell y, double toi) {}

    final List<Pair> pairs = new ArrayList<>();
    final Vector3d delta = new Vector3d(), last = new Vector3d(), normal = new Vector3d();
    final ContactIndex contacts = new ContactIndex();
    boolean routing;
    final Vector3d shearPlane = new Vector3d();
    double depth, depart;
    private boolean initiallyEmbedded;
    final Vector3d shallow = new Vector3d();

    static final class Axis {
        Vector3d first, last;
        int slot;
        final double[] weight = new double[12];

        void row(int index, Vector3d d, Vector3d[] axes) {

            for (int i = 0; i < 3; i++) weight[index + i] = Math.abs(d.dot(axes[i]));
        }

        void set(int h, Vector3d f, Vector3d l, Pose a, Pose b) {
            slot = h;
            first = f;
            last = l;
            row(0, f, a.start);
            row(3, f, b.start);
            row(6, l, a.end);
            row(9, l, b.end);
        }

        double radius(int index, Vector3d size) {
            return .5
                    * (size.x * weight[index]
                            + size.y * weight[index + 1]
                            + size.z * weight[index + 2]);
        }
    }

    Axis[] axes = new Axis[36];
    int directions;

    void prepare() {
        if (axes[0] == null) Arrays.setAll(axes, i -> new Axis());
        directions = 0;
        bearingCount = 0;
        for (int h = 0; h < 30; h++) {
            var set = h < 15 ? before : grid;
            int i = h % 15;
            if (set.span[i] == 0) continue;
            boolean moving =
                    before.span[i] > 0
                            && grid.span[i] > 0
                            && before.axes[i].dot(grid.axes[i]) > .99;
            if (moving && h >= 15) continue;
            var k = moving ? grid.axes[i] : set.axes[i];
            axes[directions++].set(h, moving ? before.axes[i] : k, k, u, v);
        }
        for (int i = 0; i < 6; i++) axes[30 + i].set(i, before.axes[i], before.axes[i], u, v);
    }

    // Only a solved, previously engaged pair can carry compression into
    // the next pose. Reset on every iteration, including rejected trials.
    final Map<Pair, Double> reloading = new HashMap<>();

    double reloadStroke(double initial, double end, double ramp) {
        if (end <= initial) return 0;
        if (end >= ramp || initial <= 0) return end;
        // Leave a decreasing part of the inherited elastic overlap, not
        // another full cut on the first infinitesimal closing step. The
        // residual vanishes with zero slope when the added closure reaches
        // the preload or exhausts the remaining elastic travel. The fraction
        // retired has zero slope at BOTH ends. A square-root onset amplifies
        // infinitesimal closure and turns quadratic work divided by travel
        // into a discontinuous impulse on nearly co-moving plates.
        double span = Math.min(initial, ramp - initial);
        double added = end - initial;
        if (added >= span) return end;
        double t = added / span;
        return added + initial * (t * t * (3 - 2 * t));
    }

    private boolean resolveTies;
    private final Vector3d blendedNormal = new Vector3d();

    // At first touch a face and an edge can reach the same pair of
    // bearing surfaces together. A difference d in their approach
    // takes d^2 / ramp equivalent plastic travel on the rising curve.
    // Share their normals until the difference is resolvable. Keep the
    // latest actual entry, and never merge distinct cutting faces.
    private void shareEntry(TrialCell x, TrialCell y, double entry) {
        int i = x.face(normal, u.end), j = y.face(normal, v.end);
        double sx = normal.dot(u.end[i]), sy = normal.dot(v.end[j]);
        double ramp = x.ramp(i, x.size.get(i)) * Math.abs(sx) + y.ramp(j, y.size.get(j)) * Math.abs(sy);
        if (depth >= ramp) return;
        double band = Math.sqrt(EPS * ramp);
        blendedNormal.zero();
        double stroke = 0, total = 0;
        boolean independent = false;
        for (int n = 0; n < directions; n++) {
            var axis = axes[n];
            double s = delta.dot(axis.first);
            double begin = Math.abs(s) - axis.radius(0, x.size) - axis.radius(3, y.size);
            if (begin < 0) continue;
            double sign = Math.copySign(1, s);
            double end = sign * last.dot(axis.last) - axis.radius(6, x.size) - axis.radius(9, y.size);
            if (end >= -EPS) continue;
            double interval = begin - end;
            double diff = Math.max(0, entry * interval - begin);
            if (diff >= band || x.face(axis.last, u.end) != i || y.face(axis.last, v.end) != j
                    || sign * sx * axis.last.dot(u.end[i]) <= 0 || sign * sy * axis.last.dot(v.end[j]) <= 0) continue;
            double weight = 1 - diff / band;
            independent |= Math.abs(normal.dot(axis.last)) < 1 - EPS;
            total += weight;
            blendedNormal.fma(weight * sign, axis.last);
            // diff is the closure already present on this secondary
            // projection at the latest entry. Average actual depth at
            // departure, or the earlier edge's closure is lost.
            stroke += weight * ((depart - entry) * interval + diff);
        }
        if (independent && total > 1) {
            normal.set(blendedNormal).normalize();
            depth = stroke / total;
        }
    }

    double sweep(TrialCell x, TrialCell y) {
        if (x.left == 0 || y.left == 0) return 2;
        y.x.sub(x.x, delta);
        y.y.sub(x.y, last);
        long key = ((long) x.id << 32) | y.id;
        int selected = routing ? contacts.plane(key) : -1;
        int choice = -1;
        double thin = Double.MAX_VALUE;
        double lo = -1e300, hi = 1, gap = -Double.MAX_VALUE, terminal = 0;
        for (int index = 0; index < directions; index++) {
            var axis = axes[index];
            int h = axis.slot, i = h % 15;
            var k = axis.last;
            double s = delta.dot(axis.first), e = last.dot(k);
            double w = axis.radius(0, x.size) + axis.radius(3, y.size),
                    z = axis.radius(6, x.size) + axis.radius(9, y.size);
            for (int dir = -1; dir <= 1; dir += 2) {
                double begin = dir * s - w, end = dir * e - z;
                if (h < 15 && begin > gap) {
                    gap = begin;
                    terminal = end;
                    shallow.set(k).mul(dir);
                }
                int plane = 2 * h + (dir + 1) / 2;
                // On the stalled two-hull retry a lateral face can start
                // just inside its reload ramp before longitudinal entry.
                // Its quadratic work is below the spatial resolution when
                // penetration² / yield travel <= EPS. Allow it as a shear
                // plane only while closing. Keep the exact entry test below.
                boolean shallowEntry = resolveTies && end < begin && begin * begin <= EPS * TrialCell.Y;
                // A closing edge can enter just before a face. On a stalled
                // pair, keep its shallow shear plane available even when the
                // face wins the next entry-time comparison. A positive gap
                // needs no preload allowance. Both projections must stay
                // within the yield ramp. The exact sweep still gates entry.
                boolean edgeEntry = resolveTies && begin >= 0 && begin < TrialCell.Y;
                if ((i < 6 || ((shallowEntry || edgeEntry) && -end < TrialCell.Y))
                        && end < -EPS
                        && (selected < 0
                                ? ((begin >= -EPS || end == begin || shallowEntry)
                                        && Math.max(-begin, -end) < thin)
                                : plane == selected)) {
                    choice = plane;
                    thin = Math.max(-begin, -end);
                    shearPlane.set(k).mul(dir);
                }
                if (begin >= -EPS && end >= -EPS) {
                    if (!routing) {
                        rejectedAxis = h == index && h < FACES
                                ? FIXED_START + h + (dir < 0 ? FACES : 0) : index;
                    }
                    return 2;
                }
                if (end >= -EPS) hi = Math.min(hi, begin / (begin - end));
                else if (begin > end && begin / (begin - end) > lo) {
                    lo = begin / (begin - end);
                    normal.set(k).mul(dir);
                    depth = -end;
                }
                if (lo >= hi) return 2;
            }
        }
        if (hi <= 0) return 2;
        depart = hi;
        initiallyEmbedded = gap < -EPS;
        if (initiallyEmbedded) {
            if (terminal >= gap) return 2;
            normal.set(shallow);
            if (routing && resolveTies && Double.isFinite(rightBody.mass)) {
                // A face and edge cross axis can trade the shallowest gap
                // between iterations. For the same two bearing faces prefer
                // the least terminal cut within the reload resolution.
                // Compare every axis to the original maximum, never chain ties.
                double peakGap = gap;
                int i = x.face(shallow, u.end), j = y.face(shallow, v.end);
                for (int n = 0; n < directions; n++) {
                    var axis = axes[n];
                    if (axis.slot >= 15) continue;
                    double s = delta.dot(axis.first);
                    double begin = Math.abs(s) - (axis.radius(0, x.size) + axis.radius(3, y.size));
                    double diff = peakGap - begin;
                    if (diff * diff > EPS * TrialCell.Y) continue;
                    double sign = Math.copySign(1, s);
                    double end = sign * last.dot(axis.last)
                            - (axis.radius(6, x.size) + axis.radius(9, y.size));
                    if (end <= terminal || end >= begin || x.face(axis.last, u.end) != i
                            || y.face(axis.last, v.end) != j
                            || shallow.dot(u.end[i]) * sign * axis.last.dot(u.end[i]) <= 0
                            || shallow.dot(v.end[j]) * sign * axis.last.dot(v.end[j]) <= 0) continue;
                    normal.set(axis.last).mul(sign);
                    gap = begin;
                    terminal = end;
                }
            }
            // Fixed terrain uses its own foundation and ejecta response.
            depth = rightBody != null && Double.isFinite(rightBody.mass)
                    ? bearingDepth(x, y, -gap, gap - terminal, hi, 0)
                    : -(gap + (terminal - gap) * hi);
            if (routing && Double.isFinite(rightBody.mass)) {
                int i = x.face(normal, u.end), j = y.face(normal, v.end);
                double ramp = x.ramp(i, x.size.get(i)) * Math.abs(normal.dot(u.end[i]))
                        + y.ramp(j, y.size.get(j)) * Math.abs(normal.dot(v.end[j]));
                if (resolveTies && -gap >= ramp && x.q.left < x.q.price && y.q.left < y.q.price) {
                    // Do not repay the inherited elastic deflection at arbitrarily
                    // small approach speeds. Require any remaining preload to
                    // return inside the elastic allowance in this same step.
                    double stroke = reloadStroke(-gap, depth, -2 * gap);
                    if (stroke <= 0) return 2;
                    // A tilted pair may start beyond the projected yield
                    // travel. While still closing, include the excess in
                    // the paid trim. Never increase the available stroke
                    // or certify the remainder without the final SAT check.
                    if (hi == 1 && stroke < depth) {
                        double excess = -terminal - ramp;
                        if (excess <= depth) {
                            stroke = Math.max(stroke, excess);
                            double residual = Math.min(ramp, -terminal - stroke);
                            if (residual > 0) reloading.put(new Pair(x, y, 0), residual);
                        }
                    }
                    depth = stroke;
                } else if (depth < ramp) {
                    double stroke = reloadStroke(-gap, depth, ramp);
                    if (stroke <= 0) return 2;
                    // Rotation can switch the limiting axis. Use the same
                    // projected stroke as the pressure solve, not the larger
                    // penetration along the original face. The final SAT
                    // check must independently fit within this smaller bound.
                    double residual = depth - stroke;
                    if (hi == 1 && residual > 0 && residual < -gap)
                        reloading.put(new Pair(x, y, 0), residual);
                    depth = stroke;
                }
            }
            return 0;
        }
        if (lo < -1e250) return 2;
        if (hi < 1) depth *= 1 - (1 - hi) / (1 - lo);
        if (routing && selected < 0 && thin < Math.min(1, depth)) {
            selected = choice;
            contacts.slide(key, selected);
        }
        if (selected < 0
                ? thin < Math.min(1, depth)
                : thin < Double.MAX_VALUE) {
            depth = thin;
            normal.set(shearPlane);
        }
        double entry = Math.max(0, lo);
        if (routing && selected < 0 && excavate && Double.isInfinite(rightBody.mass)
                && entry > 0 && hi == 1 && !y.q.c.protectedTerrain())
            terrainCorner(x, y, entry);
        if (routing && resolveTies && selected < 0 && depth < 2 * TrialCell.Y
                && Double.isFinite(rightBody.mass) && entry > 0 && hi > entry)
            shareEntry(x, y, entry);
        if (routing && Double.isFinite(rightBody.mass) && hi > entry)
            depth = entryStroke(x, y, depth, entry, hi);
        return entry;
    }

    // Two edge projections can close within the same unresolved part
    // of the yield ramp. Keep the latest actual entry. Release through
    // the shorter cut, as for sliding faces, instead of switching which
    // terrain mass is swept on each nonlinear correction. Once an edge
    // closes by more than the reload resolution it is no longer tied.
    private void terrainCorner(TrialCell x, TrialCell y, double entry) {
        for (int n = 0; n < directions; n++) {
            var axis = axes[n];
            if (axis.slot % 15 < 6) continue;
            double start = delta.dot(axis.first);
            double begin = Math.abs(start) - (axis.radius(0, x.size) + axis.radius(3, y.size));
            if (begin <= 0) continue;
            double sign = Math.copySign(1, start);
            double cut = axis.radius(6, x.size) + axis.radius(9, y.size) - sign * last.dot(axis.last);
            if (cut <= EPS || cut >= depth) continue;
            double overlap = entry * (begin + cut) - begin;
            if (overlap * overlap > EPS * TrialCell.Y) continue;
            normal.set(axis.last).mul(sign);
            depth = cut;
        }
    }

    // A newly loaded face can slide across an edge before the end of
    // this interval. Interpolate auxiliary projections from first contact.
    double entryStroke(TrialCell x, TrialCell y, double stroke, double entry, double exit) {
        double portion = (exit - entry) / (1 - entry);
        double cut = bearingDepth(x, y, 0, stroke / portion, portion, entry);
        if (!resolveTies || exit >= 1) return cut;

        // During the stalled retry a departing edge can alternate between a complete
        // face cut and a miss. Bound the stroke by the strip still carrying
        // pressure over the contact lifetime. Only a transverse face that
        // actually clears in this step qualifies. Keep the full check on
        // surviving geometry before publishing the solution.
        int i = x.face(normal, u.end), j = y.face(normal, v.end);
        for (int k = 0; k < 6; k++) {
            if (k == i || k == 3 + j) continue;
            var axis = axes[k];
            double sign = Math.signum(last.dot(axis.last));
            double end = axis.radius(6, x.size) + axis.radius(9, y.size) - sign * last.dot(axis.last);
            if (end >= 0) continue;
            double ax = axis.radius(0, x.size), by = axis.radius(3, y.size);
            double start = ax + by - sign * delta.dot(axis.first);
            if (start <= 0) continue;
            double first = start + entry * (end - start);
            double remaining = start + exit * (end - start);
            double strip = departingFraction(first, remaining, 2 * Math.min(ax, by));
            cut = Math.min(cut, stroke * strip);
        }
        return cut;
    }

    // Integrate a linearly narrowing strip, capped at the smaller projected
    // face width. A full-width interval can precede the triangular taper.
    static double departingFraction(double first, double last, double width) {
        if (last >= width) return 1;
        last = Math.max(0, last);
        if (first <= width) return (Math.max(0, first) + last) / (2 * width);
        double missing = width - last;
        return 1 - .5 * (missing / width) * (missing / (first - last));
    }

    // For one pair of trial orientations the geometric projections depend only
    // on the exact pressure normal. Keep cell size, stroke, shifts and overlap
    // out of this table. prepare() invalidates it on every trial, even on retry.
    static final class Bearing {
        final Vector3d direction = new Vector3d();
        final int[] indices = new int[30];
        final double[] sign = new double[30], cosine = new double[30];
        int count;
    }

    private final Bearing[] bearings = new Bearing[8];
    int bearingCount;

    Bearing bearing(TrialCell x, TrialCell y) {
        for (int i = 0; i < bearingCount; i++)
            if (bearings[i].direction.equals(normal)) return bearings[i];
        int slot = Math.min(bearingCount, bearings.length - 1);
        if (bearings[slot] == null) bearings[slot] = new Bearing();
        if (bearingCount < bearings.length) bearingCount++;
        var out = bearings[slot];
        out.direction.set(normal);
        out.count = 0;
        var cutX = u.end[x.face(normal, u.end)];
        var cutY = v.end[y.face(normal, v.end)];
        double scaleX = cutX.dot(normal), scaleY = cutY.dot(normal);
        for (int index = 0; index < directions; index++) {
            var axis = axes[index];
            double projection = axis.last.dot(normal);
            double cosine = Math.abs(projection);
            if (cosine <= EPS || cosine >= 1 - EPS) continue;
            double sign = Math.signum(projection);
            // trim moves each surface along its own local face axis.
            // The projected clearance must hold even if either side
            // takes the entire stroke. An orthogonal cut cannot unload
            // this constraint at all.
            double guaranteed = Math.min(sign * cutX.dot(axis.last) / scaleX,
                    sign * cutY.dot(axis.last) / scaleY);
            if (guaranteed <= EPS) continue;
            cosine = Math.min(cosine, guaranteed);
            out.indices[out.count] = index;
            out.sign[out.count] = sign;
            out.cosine[out.count++] = cosine;
        }
        return out;
    }

    // An inherited contact may change its limiting feature as it turns.
    // Retain the original normal. Project the displacement needed to clear
    // each other axis onto it. While the other overlap is growing its
    // maximum is at exit. While shrinking it bounds the peak at the
    // intersection of the two linear depth histories. Only shorten the
    // stroke, never extend the contact duration or erase the initial gap.
    private double bearingDepth(TrialCell x, TrialCell y, double initial, double rate, double exit, double entry) {
        double peak = initial + rate * exit;
        var planes = bearing(x, y);
        for (int i = 0; i < planes.count; i++) {
            var axis = axes[planes.indices[i]];
            double sign = planes.sign[i], cosine = planes.cosine[i];
            double start = axis.radius(0, x.size) + axis.radius(3, y.size) - sign * delta.dot(axis.first);
            double end = axis.radius(6, x.size) + axis.radius(9, y.size) - sign * last.dot(axis.last);
            if (entry > 0) {
                // At the limiting edge, entry = start / (start - end).
                // Cancellation can leave a negative ulp and toggle the entire
                // edge reaction on successive iterations. Correct only the
                // roundoff of the interpolation, never a resolved separation.
                double change = (end - start) * entry;
                double error = 4 * Math.ulp(Math.max(Math.abs(start), Math.abs(change)));
                start += change;
                if (Math.abs(start) <= error) start = 0;
            }
            if (start < initial * cosine) continue;
            double limit;
            if (end >= start) {
                limit = (start + (end - start) * exit) / cosine;
            } else {
                double crossing = (start - initial * cosine) / (start - end + rate * cosine);
                limit = initial + rate * crossing;
            }
            peak = Math.min(peak, limit);
        }
        double full = initial + rate * exit;
        if (peak >= full) return full;
        // The shared edge supports a fraction of the face pressure on
        // the same linear reload ramp used by trim. Once the two layers
        // bear full pressure the original plastic stroke is unchanged.
        int i = x.face(normal, u.start);
        int j = y.face(normal, v.start);
        double reload = x.ramp(i, x.size.get(i)) * Math.abs(normal.dot(u.start[i]))
                + y.ramp(j, y.size.get(j)) * Math.abs(normal.dot(v.start[j]));
        if (peak >= reload) return full;
        return peak + (peak / reload) * (full - peak);
    }

    final Vector3d j = new Vector3d(), torqueA = new Vector3d(), torqueB = new Vector3d();
    static final double PAD = .12;
    final List<Pair> close = new ArrayList<>();
    // Each trial cell belongs to exactly one solver. Keep insertion order for identical
    // receipt IDs without allocating a linked map node on every candidate rebuild.
    static final class ActiveCells implements Iterable<TrialCell> {
        private final List<TrialCell> ordered = new ArrayList<>();

        void add(TrialCell cell) {
            if (cell.active) return;
            ordered.add(cell);
            cell.active = true;
        }

        boolean contains(TrialCell cell) {
            return cell.active;
        }

        void clear() {
            for (TrialCell cell : ordered) cell.active = false;
            ordered.clear();
        }

        @Override
        public Iterator<TrialCell> iterator() {
            return ordered.iterator();
        }
    }

    final ActiveCells active = new ActiveCells();
    double radiusA, radiusB, leverA, leverB;
    boolean cached;
    final Vector3d pa = new Vector3d(), pb = new Vector3d();
    final Quaterniond qa = new Quaterniond(), qb = new Quaterniond();

    private static double turnBound(Quaterniond q, Pose candidate, double radius) {
        return 2 * radius * Math.sqrt(Math.max(0, 1 - Math.pow(q.dot(candidate.rot), 2)))
                + 1e-10 * radius;
    }

    boolean near(TrialCell x, TrialCell y) {
        y.x.sub(x.x, delta);
        y.y.sub(x.y, last);
        for (int i = 0; i < 6; i++) {
            var k = before.axes[i];
            double s = delta.dot(k), e = last.dot(k);
            var axis = axes[30 + i];
            double w = axis.radius(0, x.size) + axis.radius(3, y.size);
            if (Math.abs(s) < w - EPS) continue;
            double z = axis.radius(6, x.size) + axis.radius(9, y.size);
            if (Math.copySign(1, s) * e > z + PAD) return false;
        }
        return true;
    }

    void sample(TrialCell x, TrialCell y) {
        // Entry times only fix the ordering within a single physics callback.
        // The work pass must always sweep again against the latest clipped cells.
        long key = ((long) x.id << 32) | y.id;
        Pair entry = contacts.entry(key);
        if (entry == null) {
            rejectedAxis = -1;
            double toi = sweep(x, y);
            if (toi > 1) return;
            entry = new Pair(x, y, toi);
            contacts.enter(key, entry);
        }
        pairs.add(entry);
    }

    private static double extent(double origin, int low, int count) {
        return Math.max(Math.abs(low - origin), Math.abs((double) low + count - origin));
    }

    private final List<Pair> waiting = new ArrayList<>();
    private byte[] separators = new byte[64];
    private int rejectedAxis;

    static final int FIXED_START = 30;
    private static final int FACES = 6;

    // A wait list lives only inside one cached search. retry restores the
    // committed geometry before every ordering sweep. Slots 0..5 start on
    // the original hull faces even when their end axes change. Retain the
    // separating sign there and always test the new endpoint. Other axes
    // can move between slots, so their hints still require both endpoints.
    // The work sweep never uses these hints.
    boolean stillSeparate(TrialCell x, TrialCell y, int index) {
        if (index >= FIXED_START) {
            int signed = index - FIXED_START;
            int face = signed < FACES ? signed : signed - FACES;
            if (face >= FACES || face >= directions || axes[face].slot != face) return false;
            var axis = axes[face];
            double e = y.y.sub(x.y, last).dot(axis.last);
            double z = axis.radius(6, x.size) + axis.radius(9, y.size);
            return (signed < FACES ? e : -e) - z >= -EPS;
        }
        if (index < 0 || index >= directions) return false;
        var axis = axes[index];
        double s = y.x.sub(x.x, delta).dot(axis.first);
        double e = y.y.sub(x.y, last).dot(axis.last);
        double w = axis.radius(0, x.size) + axis.radius(3, y.size);
        double z = axis.radius(6, x.size) + axis.radius(9, y.size);
        return (s - w >= -EPS && e - z >= -EPS) || (-s - w >= -EPS && -e - z >= -EPS);
    }
    // A previously missed pair can enter at a time already occupied by another.
    // Restore exactly the original x-array, then y-lattice order for ties.
    private static final Comparator<Pair> ENTRY_ORDER = Comparator.comparingDouble(Pair::toi)
            .thenComparingInt(pair -> pair.x.id)
            .thenComparingInt(pair -> pair.y.q.c.x())
            .thenComparingInt(pair -> pair.y.q.c.y())
            .thenComparingInt(pair -> pair.y.q.c.z());

    // near() compares both endpoints along the initial target axes. A full
    // cube contains every clipped survivor, including its centre offset.
    // At the end the lattice axes have rotated. For any point in the old
    // search box, its distance from "to" is at most the segment length
    // plus the box padding diagonal. Cauchy-Schwarz bounds the difference
    // between its initial-axis projection and its final grid coordinate.
    double sweepPad(double support, double drift, double range) {
        return Math.min(1.75, support + drift * range + 1e-5) + PAD;
    }

    private final Vector3d cube = new Vector3d(1);
    private final Vector3d supportWidth = new Vector3d();
    private final Vector3d axisDrift = new Vector3d();

    void pairs(Body a, Body b) {
        var ra = new Quaterniond(a.q);
        var rb = new Quaterniond(b.q);
        a.q.set(u.rot);
        b.q.set(v.rot);
        grid.axes(a, b);
        a.q.set(ra);
        b.q.set(rb);
        prepare();
        // Both the grid search and near() use relative endpoints. Motion
        // common to both endpoints cancels. Each independent rotation can
        // still move a surviving corner through the full angular bound.
        boolean reuse = cached && u.p.sub(pa, delta).distance(v.p.sub(pb, last))
                + turnBound(qa, u, radiusA) + turnBound(qb, v, radiusB) <= PAD;
        if (reuse) {
            for (var c : active) c.retry(c.q.c.side() == 0 ? a : b, c.q.c.side() == 0 ? u : v);
            int oldSize = pairs.size();
            int keep = 0;
            for (int i = 0; i < waiting.size(); i++) {
                Pair pair = waiting.get(i);
                int index = separators[i];
                if (!stillSeparate(pair.x, pair.y, index)) {
                    int count = pairs.size();
                    sample(pair.x, pair.y);
                    if (pairs.size() != count) continue;
                    index = rejectedAxis;
                }
                separators[keep] = (byte) index;
                waiting.set(keep++, pair);
            }
            if (keep < waiting.size()) waiting.subList(keep, waiting.size()).clear();
            if (pairs.size() != oldSize) pairs.sort(ENTRY_ORDER);
            return;
        }
        cached = true;
        pairs.clear();
        waiting.clear();
        close.clear();
        active.clear();
        pa.set(u.p);
        qa.set(u.rot);
        pb.set(v.p);
        qb.set(v.rot);
        radiusA = leverA = leverB = 0;
        // An enclosing box provides a conservative rotation bound without transforming
        // untouched target cells (including an entire stationary terrain volume).
        radiusB = new Vector3d(
                extent(b.origin.x, grid.lx, grid.nx),
                extent(b.origin.y, grid.ly, grid.ny),
                extent(b.origin.z, grid.lz, grid.nz)).length();
        Object pass = new Object();
        var from = new Vector3d();
        var to = new Vector3d();
        for (int i = 0; i < 3; i++) {
            Axis axis = axes[33 + i];
            supportWidth.setComponent(i, Math.max(
                    axis.radius(0, cube) + axis.radius(3, cube),
                    axis.radius(6, cube) + axis.radius(9, cube)));
            axisDrift.setComponent(i, axis.first.distance(v.end[i]));
        }
        for (var x : l)
            if (!x.open && x.q.left > 0) {

                // Candidate set uses original cell centres, never the surviving fraction as a grid
                // key.
                from.set(x.q.c.x() + .5, x.q.c.y() + .5, x.q.c.z() + .5).sub(a.origin);
                radiusA = Math.max(radiusA, from.length() + 2);
                to.set(from);
                from.rotate(a.q).add(a.p).sub(b.p);
                b.q.transformInverse(from);
                from.add(b.origin).sub(grid.lx + .5, grid.ly + .5, grid.lz + .5);
                to.rotate(u.rot).add(u.p).sub(v.p);
                v.rot.transformInverse(to);
                to.add(b.origin).sub(grid.lx + .5, grid.ly + .5, grid.lz + .5);
                double range = from.distance(to) + Math.sqrt(3) * (1.75 + PAD);
                // Z is the bitset row. Reject an empty interval once per
                // moving cell instead of probing it at every projected X/Y.
                double dz = sweepPad(supportWidth.z, axisDrift.z, range);
                int z0 = Math.max(0, (int) Math.ceil(Math.min(from.z, to.z) - dz));
                int z1 = Math.min(grid.nz - 1, (int) Math.floor(Math.max(from.z, to.z) + dz));
                if (z0 > z1) continue;
                double dx = sweepPad(supportWidth.x, axisDrift.x, range);
                int x0 = Math.max(0, (int) Math.ceil(Math.min(from.x, to.x) - dx));
                int x1 = Math.min(grid.nx - 1, (int) Math.floor(Math.max(from.x, to.x) + dx));
                if (x0 > x1) continue;
                double dy = sweepPad(supportWidth.y, axisDrift.y, range);
                int y0 = Math.max(0, (int) Math.ceil(Math.min(from.y, to.y) - dy));
                int y1 = Math.min(grid.ny - 1, (int) Math.floor(Math.max(from.y, to.y) + dy));
                if (y0 > y1) continue;
                for (int i = x0; i <= x1; i++)
                    for (int h = y0; h <= y1; h++)
                        for (int k = nextTarget(i, h, z0, z1); k <= z1;
                                k = k == z1 ? z1 + 1 : nextTarget(i, h, k + 1, z1)) {
                            TrialCell y = at(i, h, k);
                            if (y == null || y.open || y.q.left == 0) continue;
                            if (x.prepared != pass) {
                                x.set(a, u);
                                x.prepared = pass;
                            }
                            if (y.prepared != pass) {
                                y.set(b, v);
                                y.prepared = pass;
                            }
                            if (!near(x, y)) continue;
                            leverA = Math.max(leverA, x.x.distance(a.p) + 2);
                            leverB = Math.max(leverB, y.x.distance(b.p) + 2);
                            Pair candidate = new Pair(x, y, 0);
                            close.add(candidate);
                            active.add(x);
                            active.add(y);
                            int count = pairs.size();
                            sample(x, y);
                            if (pairs.size() == count) {
                                if (waiting.size() == separators.length)
                                    separators = Arrays.copyOf(separators, separators.length * 2);
                                separators[waiting.size()] = (byte) rejectedAxis;
                                waiting.add(candidate);
                            }
                        }
            }
        pairs.sort(Comparator.comparingDouble(Pair::toi));
    }

    final Vector3d at = new Vector3d(), aa = new Vector3d(), ab = new Vector3d();
    final Vector3d slip = new Vector3d(), dir = new Vector3d();

    static double shear(TrialCell c) {
        return c.q.c.resistance().slip();
    }

    final Vector3d side = new Vector3d();

    // The pressure point changes during alternating projections. The two
    // interpolated boxes stay fixed for the duration of this search only.
    private static final class Projection {
        private final Vector3d center = new Vector3d(), offset = new Vector3d();
        private final Vector3d[] axes = {new Vector3d(), new Vector3d(), new Vector3d()};

        void prepare(TrialCell cell, Pose pose, double t) {
            center.set(cell.x).lerp(cell.y, t);
            for (int i = 0; i < 3; i++)
                axes[i].set(pose.start[i]).lerp(pose.end[i], t).normalize();
        }

        void apply(Vector3d point, Vector3d size) {
            point.sub(center, offset);
            for (int i = 0; i < 3; i++) {
                var axis = axes[i];
                double dot = offset.dot(axis), w = .5 * size.get(i);
                point.fma(Math.min(w, Math.max(-w, dot)) - dot, axis);
            }
        }
    }

    private final Projection firstBox = new Projection(), secondBox = new Projection();

    void projectPair(TrialCell x, Pose a, TrialCell y, Pose b, double t, int rounds) {
        firstBox.prepare(x, a, t);
        secondBox.prepare(y, b, t);
        for (int k = 0; k < rounds; k++) {
            long px = Double.doubleToRawLongBits(at.x);
            long py = Double.doubleToRawLongBits(at.y);
            long pz = Double.doubleToRawLongBits(at.z);
            firstBox.apply(at, x.size);
            secondBox.apply(at, y.size);
            // The boxes do not change within this search. Only an exact
            // fixed point of the complete round proves the rest identical.
            if (px == Double.doubleToRawLongBits(at.x) && py == Double.doubleToRawLongBits(at.y)
                    && pz == Double.doubleToRawLongBits(at.z)) break;
        }
    }

    final Vector3d transport = new Vector3d();

    static double projectedVariance(TrialCell block, Pose pose, Vector3d grad) {
        double sum = 0;
        for (int k = 0; k < 3; k++) {
            double span = grad.dot(pose.start[k]) * block.size.get(k);
            sum += span * span;
        }
        return sum / 12;
    }

    void shiftPressureCenter(
            TrialCell x, TrialCell y, double t, Vector3d grad, double shift, double goal) {
        double vn =
                normal.dot(u.v)
                        - normal.dot(v.v)
                        + at.sub(u.arm, aa).cross(normal).dot(u.w)
                        - at.sub(v.arm, ab).cross(normal).dot(v.w);
        if (grad.lengthSquared() > 1e-18 && vn < goal) {
            // For linear resistance on a bearing face, pressure is proportional
            // to local approach speed. Its first moment scales with the
            // transverse second moment of the face, not the fastest corner.
            double g2 = grad.lengthSquared();
            double v2 = Math.min(projectedVariance(x, u, grad), projectedVariance(y, v, grad));
            double move = vn > 0 ? v2 / vn : goal - vn;
            pressurePoint.set(at);
            double distance = Math.min(2, Math.min(move, goal - vn) / Math.sqrt(g2));
            at.fma(distance / Math.sqrt(g2), grad);
            at.fma(-shift, transport);
            projectPair(x, u, y, v, t, 3);
            at.fma(shift, transport);
            // Projection onto two almost parallel faces can continue to
            // drift even for zero requested shift. Bound the resulting
            // lever change by the pressure moment that requested it.
            double moved = at.distance(pressurePoint);
            if (moved > distance) at.lerp(pressurePoint, 1 - distance / moved);
        }
    }

    void direction(double vn, double ratio) {
        double speed = Math.hypot(Math.max(0, vn), ratio * slip.length());
        if (speed == 0) {
            dir.zero();
            return;
        }
        dir.set(normal).mul(Math.max(0, vn) / speed).fma(ratio * ratio / speed, slip);
    }

    final double[][] matrix = new double[9][9], lu = new double[9][9];
    final Vector3d ia = new Vector3d(),
            ib = new Vector3d(),
            px = new Vector3d(),
            py = new Vector3d(),
            axis = new Vector3d(),
            ax = new Vector3d(),
            ay = new Vector3d();
    Body leftBody, rightBody;
    private static final org.joml.Matrix3dc FIXED = new org.joml.Matrix3d().zero();
    int columnsInLoad;

    void beginLoads(Body a, Body b) {
        leftBody = a;
        rightBody = b;
        columnsInLoad = Double.isInfinite(b.mass) && b.inverse.equals(FIXED, 0) ? 6 : 9;
    }

    final double[] lvec = new double[9],
            rvec = new double[9];

    // Form I + sum(scale * l * r^T) once per trial. Accumulating the
    // outer products avoids an inverse update per contact direction.
    // The angular coordinates are scaled by 15 for conditioning.
    void updateCompliance(double scale, Vector3d d, Vector3d a, Vector3d b) {
        leftBody.inverse.transform(a, ia);
        rightBody.inverse.transform(b, ib);
        double m = 1 / leftBody.mass + 1 / rightBody.mass;
        for (int i = 0; i < 3; i++) {
            lvec[i] = d.get(i);
            lvec[i + 3] = a.get(i) / 15;
            lvec[i + 6] = b.get(i) / 15;
            rvec[i] = m * d.get(i);
            rvec[i + 3] = ia.get(i) * 15;
            rvec[i + 6] = ib.get(i) * 15;
        }
        for (int i = 0; i < 9; i++) {
            var row = matrix[i];
            double left = scale * lvec[i];
            for (int k = 0; k < columnsInLoad; k++) row[k] += left * rvec[k];
        }
    }

    // One pivoted solve for the nine impulse and torque corrections.
    // Keep the matrix intact so independent residuals can be checked.
    boolean direct(double[] res) {
        for (int i = 0; i < 9; i++) System.arraycopy(matrix[i], 0, lu[i], 0, 9);
        for (int i = 0; i < 9; i++) {
            int pivot = i;
            for (int j = i + 1; j < 9; j++) if (Math.abs(lu[j][i]) > Math.abs(lu[pivot][i])) pivot = j;
            var row = lu[pivot];
            if (!(Math.abs(row[i]) > 0 && Double.isFinite(row[i]))) return false;
            lu[pivot] = lu[i];
            lu[i] = row;
            double value = res[pivot];
            res[pivot] = res[i];
            res[i] = value;
            for (int j = i + 1; j < 9; j++) {
                var target = lu[j];
                double factor = target[i] / row[i];
                for (int k = i + 1; k < 9; k++) target[k] -= factor * row[k];
                res[j] -= factor * value;
            }
        }
        for (int j = 8; j >= 0; j--) {
            for (int k = j + 1; k < 9; k++) res[j] -= lu[j][k] * res[k];
            res[j] /= lu[j][j];
            if (!Double.isFinite(res[j])) return false;
        }
        return true;
    }

    // Project the normal and shear compliances into the shared impulse and two torque vectors.
    // This affects the search direction only. Each trial recomputes actual swept contacts and work.
    void preconditionContact(double scale, double ratio) {
        at.sub(u.arm, px);
        at.sub(v.arm, py);
        for (int k = 0; k < 3; k++) {
            axis.zero().setComponent(k, ratio);
            axis.fma((1 - ratio) * normal.get(k), normal);
            updateCompliance(scale, axis, px.cross(axis, ax), py.cross(axis, ay));
        }
    }

    private void clearLoads() {
        reloading.clear();
        j.zero();
        torqueA.zero();
        torqueB.zero();
        rockMomentum.zero();
        groundMomentum.zero();
        rockMoment.zero();
        groundMoment.zero();
        debrisEnergy = inelastic = sweptMass = 0;
    }

    // The solver owns these vectors for the duration of a contact evaluation.
    private final Vector3d gradient = new Vector3d();
    private final Vector3d lever = new Vector3d();
    private final Vector3d spinVelocity = new Vector3d();

    private final Vector3d pressurePoint = new Vector3d();

    // Projected support changes side at the zero of the interpolated
    // axis. Integrating a linearly rising pressure over the loaded interval
    // puts fraction^2 of the impulse on the initial corner.
    static double supportSign(double first, double last) {
        if (first == 0) return Math.signum(last);
        if (last == 0 || Math.signum(first) == Math.signum(last)) return Math.signum(first);
        double fraction = first / (first - last);
        return Math.signum(first) * (2 * fraction * fraction - 1);
    }

    // The rotating hull can load a floor through a corner while the nominal
    // centre of pressure is already lifting. Project the leading support point
    // into the common footprint. Move only as far as the observed gap closure
    // requires. Never turn vanishing tangential slip into a normal load.
    private void floorPressure(TrialCell x, TrialCell y, double t, double speed, double goal) {
        if (!(speed < goal)) return;
        pressurePoint.set(at);
        boolean onPlane = false;
        if (continuousFloor && depart < 1 && Math.abs(normal.dot(v.end[1])) > 1 - EPS) {
            // The deformed cell stays within its initial one-metre cube.
            // Allow for its full radius when checking the edge of the survey.
            x.y.sub(v.p, lever);
            v.rot.transformInverse(lever);
            lever.add(rightBody.origin).sub(grid.lx, grid.ly, grid.lz);
            onPlane = lever.x >= 1 && lever.z >= 1 && lever.x <= grid.nx - 1 && lever.z <= grid.nz - 1;
        }
        at.set(x.x).lerp(x.y, t);
        for (int k = 0; k < 3; k++) {
            side.set(u.start[k]).lerp(u.end[k], t).normalize();
            double first = side.dot(normal);
            // On a uniform protected plane leaving one tile does not unload
            // the face at an internal seam. Stop at departure on broken terrain.
            double last = u.end[k].dot(normal);
            if (depart < 1 && !onPlane) last = first + (depart - t) / (1 - t) * (last - first);
            double sign = supportSign(first, last);
            at.fma(sign * .5 * x.size.get(k), side);
        }
        projectPair(y, v, x, u, t, 4);
        double gain = gradient.dot(at.sub(pressurePoint, lever));
        if (gain > 0) at.lerp(pressurePoint, 1 - Math.min(1, (goal - speed) / gain));
        else at.set(pressurePoint);
    }

    private final Vector3d leading = new Vector3d(), entryPressure = new Vector3d();
    private final Vector3d[] features = {new Vector3d(), new Vector3d(), new Vector3d()};
    private final double[] featureSpeeds = new double[3];

    // For peeling faces the trailing portion can be opening. A uniform
    // plastic pressure over the closing portion of a linear speed ramp
    // acts at its midpoint. Search both leading features and the direction
    // of maximum speed increase, projected into the common contact region.
    private void closingPatch(TrialCell x, TrialCell y, double t, double shift, double speed,
            double peak, double duration) {
        double target = .5 * peak;
        if (speed >= target || gradient.lengthSquared() <= 1e-12) return;
        pressurePoint.set(at);
        leading.set(at);
        double best = speed;
        for (int i = 0; i < 3; i++) {
            if (i < 2) {
                TrialCell block = i == 0 ? x : y;
                Pose pose = i == 0 ? u : v;
                at.set(block.x).lerp(block.y, t);
                for (int k = 0; k < 3; k++) {
                    side.set(pose.start[k]).lerp(pose.end[k], t).normalize();
                    double sign = (i == 0 ? 1 : -1) * Math.signum(side.dot(normal));
                    at.fma(sign * .5 * block.size.get(k), side);
                }
            } else {
                at.set(pressurePoint).fma(-shift, transport).fma(2 / gradient.length(), gradient);
            }
            projectPair(y, v, x, u, t, 4);
            at.fma(shift, transport);
            double candidate = relativeSpeed();
            features[i].set(at);
            featureSpeeds[i] = candidate;
            best = Math.max(best, candidate);
        }
        at.set(pressurePoint);
        if (best <= speed) return;
        // A line of equal-speed support has no unique fastest corner.
        // If the difference in normal travel cannot be resolved by the
        // sweep, share the load continuously across the tied features.
        // Otherwise an arbitrarily small rotation can move the lever
        // across the entire edge and reverse the next torque correction.
        double band = Math.min(best - speed, EPS / duration);
        double total = 0, gain = 0;
        for (int i = 0; i < features.length; i++) {
            double weight = band - (best - featureSpeeds[i]);
            if (weight <= 0) continue;
            total += weight;
            if (total == weight) leading.set(features[i]);
            else leading.lerp(features[i], weight / total);
            gain += weight * (featureSpeeds[i] - speed);
        }
        double resolved = resolvedFraction((best - speed) * duration);
        if (gain > 0) at.lerp(leading, Math.min(resolved, (target - speed) * total / gain));
    }

    double resolvedFraction(double extraTravel) {
        // Include the current pressure point in the tie. If the fastest
        // projected corner gains less than the sweep resolution, moving the
        // entire load there would give a finite torque jump at zero gain.
        return Math.min(1, extraTravel / EPS);
    }

    private double relativeSpeed() {
        slip.set(u.v)
                .sub(v.v)
                .add(u.w.cross(at.sub(u.arm, lever), spinVelocity))
                .sub(v.w.cross(at.sub(v.arm, lever), spinVelocity));
        return slip.dot(normal);
    }

    // Historical replay controls override this only to compare previously measured work.
    boolean retainMateWork() {
        return true;
    }

    void firstFailure(double depth, double a, double b, double maxA, double maxB,
                      double hullForce, double rockForce) {}

    static double strokeAt(double force, double k, double bias, double ramp, double limit) {
        if (force < k * ramp + bias) return force / (k + bias / ramp);
        return Math.min(limit, (force - bias) / k);
    }

    // At first failure the other layer is still under the same force.
    // Its unknown stroke also changes the velocity of the excavated mass.
    // The solid force grows monotonically. Adding the increasing rock
    // flux or subtracting the decreasing flux on the hull preserves that
    // property, so the remaining stroke is bracketed by [0, limit].
    static double mateStroke(double force, double slope, double flow, double ramp,
                             double limit, double failed, double inertia, boolean rock) {
        if (inertia == 0) return strokeAt(force, slope, flow, ramp, limit);
        double lo = 0, hi = limit;
        for (int i = 0; i < 40; i++) {
            double d = (lo + hi) * .5;
            double fraction = (rock ? d : failed) / (failed + d);
            double flux = inertia * fraction * fraction;
            double reaction = slope * d + flow * Math.min(1, d / ramp) + (rock ? flux : -flux);
            if (reaction < force) lo = d;
            else hi = d;
        }
        return (lo + hi) * .5;
    }

    // A fixed, unbroken top surface has no vertical faces between its tiles.
    // Enclose the swept cube at both ends before discarding those internal edges.
    private boolean insideFloor(Vector3d point, Vector3d position, Quaterniond orientation) {
        point.sub(position, lever);
        orientation.transformInverse(lever);
        lever.add(rightBody.origin).sub(grid.lx, grid.ly, grid.lz);
        return lever.x >= 1 && lever.z >= 1 && lever.x <= grid.nx - 1 && lever.z <= grid.nz - 1;
    }

    // A hill or launch platform elsewhere in the survey cannot turn the
    // seams of an intact local bearing surface into independent edges.
    // Cover the entire swept centre segment plus the hull cell's bounding
    // radius. Fall back to individual tiles at steps, holes and long sweeps.
    private boolean localPlane(TrialCell x, TrialCell y) {
        if (excavate) return false;
        var c = y.q.c;
        int j = c.y() - grid.ly;
        x.x.sub(rightBody.p, lever);
        rightBody.q.transformInverse(lever);
        double sx = lever.x, sz = lever.z;
        x.y.sub(v.p, lever);
        v.rot.transformInverse(lever);
        if (Math.abs(sx - lever.x) > 1 || Math.abs(sz - lever.z) > 1) return false;
        int x0 = (int) Math.floor(Math.min(sx, lever.x) + rightBody.origin.x - grid.lx - 1);
        int x1 = (int) Math.floor(Math.max(sx, lever.x) + rightBody.origin.x - grid.lx + 1);
        int z0 = (int) Math.floor(Math.min(sz, lever.z) + rightBody.origin.z - grid.lz - 1);
        int z1 = (int) Math.floor(Math.max(sz, lever.z) + rightBody.origin.z - grid.lz + 1);
        if (x0 < 0 || x1 >= grid.nx || z0 < 0 || z1 >= grid.nz) return false;
        for (int i = x0; i <= x1; i++) {
            for (int k = z0; k <= z1; k++) {
                var cell = at(i, j, k);
                if (cell == null || cell.open || cell.q.left != cell.q.price
                        || !cell.q.c.fullCube() || !c.state().equals(cell.q.c.state())
                        || !c.resistance().equals(cell.q.c.resistance())
                        || c.protectedTerrain() != cell.q.c.protectedTerrain()
                        || j + 1 < grid.ny && at(i, j + 1, k) != null) return false;
            }
        }
        return true;
    }

    private boolean onTop(TrialCell x, TrialCell y) {
        if (x.x.sub(y.x, lever).dot(v.start[1]) < .5) return false;
        if (!continuousFloor) return localPlane(x, y);
        return insideFloor(x.x, rightBody.p, rightBody.q)
                && insideFloor(x.y, v.p, v.rot);
    }

    // Integrate positive linear pressure max(depth - a*x - b*y, 0)
    // over a unit face measured from its deepest corner. Return the
    // first moment along the requested tangent in signed half widths.
    static double partialCentroid(double rise, double other, double depth) {
        double a = Math.abs(rise), b = Math.abs(other);
        if (a == 0) return 0;
        if (depth >= a + b) return planeCentroid(rise, depth - .5 * (a + b));
        double position;
        if (depth <= Math.min(a, b)) {
            // Triangular patch. Pressure vanishes at both intercepts.
            position = 1 - depth / (2 * a);
        } else if (depth <= Math.max(a, b)) {
            // Trapezoid. Integrate across the steep tangent first. Work
            // in units of depth to avoid differencing nearly equal powers.
            double r = Math.min(a, b) / depth;
            double area = 1 - r + r * r / 3;
            if (a > b) {
                double moment = (1 - .5 * r) * (1 - r + .5 * r * r);
                position = 1 - 2 * depth * moment / (3 * a * area);
            } else {
                position = r * (2 - r) / (6 * area);
            }
        } else {
            // Only the far corner is unloaded. Add back the negative
            // triangle in the integral over the whole rectangle.
            double gap = a + b - depth;
            double missing = gap * (gap / a) * (gap / b) / 6;
            double mean = depth - .5 * (a + b);
            position = (a / 6 - missing * (1 - gap / (2 * a))) / (mean + missing);
        }
        return Math.copySign(position, rise);
    }

    // For a fully loaded rectangular face with linear bearing pressure,
    // the first moment of a tangent divided by load and half-width is
    // the edge-to-edge rise divided by six times the mean indentation.
    static double planeCentroid(double rise, double meanDepth) {
        return rise / (6 * meanDepth);
    }

    // Select the loaded face when the patch first touches. At a 45-degree
    // crossing, choosing by trial end rotation can make a whole row switch
    // between its intact and compressed axes on every iteration. Keep the
    // end projection for stroke, work and the final geometry check.
    private int planeFace(TrialCell cell, double t) {
        int face = cell.face(normal, u.end);
        double best = 0;
        for (int k = 0; k < 3; k++) {
            double end = normal.dot(u.end[k]);
            double entry = (1 - t) * normal.dot(u.start[k]) + t * end;
            if (Math.abs(entry) > best && entry * end > EPS) {
                face = k;
                best = Math.abs(entry);
            }
        }
        return face;
    }

    private double planeContact(TrialCell x, TrialCell y) {
        normal.set(v.end[1]).negate();
        double start = x.x.sub(y.x, lever).dot(v.start[1]) - .5 - x.radius(v.start[1], u.start);
        double end = x.y.sub(y.y, lever).dot(v.end[1]) - .5 - x.radius(v.end[1], u.end);
        if (end >= -EPS) return 2;
        if (end >= start) {
            // A compressed corner can cross an internal seam while it
            // lifts. The next tile has no previous overlap, but the same
            // continuous bearing plane does. Retain only the measured
            // residual within this cell's previously loaded yield ramp.
            int face = x.face(v.start[1], u.start);
            double projection = v.start[1].dot(u.start[face]);
            double width = x.size.get(face);
            double paid = .5 * (x.q.c.width(face) - width)
                    + Math.signum(projection) * (x.q.shift.get(face) - x.q.c.shift(face));
            double allowance = Math.min(paid, x.ramp(face, width)) * Math.abs(projection);
            if (end > start && -start <= allowance && x.q.left < x.q.price && x.left == x.q.left)
                reloading.put(new Pair(x, y, 0), -end);
            return 2;
        }
        depth = -end;
        depart = 1;
        double t = Math.max(0, start / (start - end));
        // Clipping to the first tile would depend on where the floor grid starts.
        // A flat loaded face cannot jump a full width between opposing
        // corners in response to infinitesimal changes of angular velocity.
        int face = planeFace(x, t);
        double spread = 0;
        for (int k = 0; k < 3; k++) {
            if (k != face) spread += Math.abs(u.end[k].dot(normal)) * x.size.get(k);
        }
        at.set(x.x).lerp(x.y, t);
        for (int k = 0; k < 3; k++) {
            side.set(u.start[k]).lerp(u.end[k], t).normalize();
            double rise = u.end[k].dot(normal) * x.size.get(k);
            double sign = k == face ? supportSign(side.dot(normal), u.end[k].dot(normal))
                    : partialCentroid(rise, spread - Math.abs(rise), depth);
            at.fma(.5 * sign * x.size.get(k), side);
        }
        return t;
    }

    private double elasticDepth(TrialCell x, TrialCell y) {
        int a = x.face(normal, u.end), b = y.face(normal, v.end);
        return x.ramp(a, x.size.get(a)) * Math.abs(normal.dot(u.end[a]))
                + y.ramp(b, y.size.get(b)) * Math.abs(normal.dot(v.end[b]));
    }

    static double manifoldScale(double paid, double realized, boolean bearing) {
        return bearing && realized > 0 ? paid / realized : Double.NaN;
    }

    double solve(double dt) {
        return solve(dt, null);
    }

    private double solve(double dt, ClassicCompression path) {
        clearLoads();
        boolean freeTrial = path == null && trialPasses == 1;
        if (freeTrial) reloadOnly = true;
        double paid = 0, realized = 0;
        boolean shared = false, bearing = false;
        boolean endpoint = false;
        for (int cursor = 0; cursor < pairs.size(); ) {
            var pair = pairs.get(cursor);
            TrialCell x = pair.x, y = pair.y;
            if (path != null && !endpoint) {
                path.peak(x, y);
                endpoint = path.revisitEndpoint();
            } else if (endpoint) {
                path.endpoint(x, y);
                endpoint = false;
            }
            if (!endpoint) cursor++;
            double t = sweep(x, y);
            if (t > 1) continue;
            if (path != null) depth = path.stroke(x, y, depart, depth);
            boolean floor = Double.isInfinite(rightBody.mass)
                    && (!excavate || y.q.c.protectedTerrain());
            boolean plane = floor && onTop(x, y);
            double shift = (.475 - t) * dt;
            if (plane) {
                t = planeContact(x, y);
                if (t > 1) continue;
            } else {
                at.set(x.x).lerp(x.y, t).mul(.5).fma(.5 * (1 - t), y.x).fma(.5 * t, y.y);
                projectPair(x, u, y, v, t, 4);
                // Transfer load to the approaching side of an angular contact.
                // The expected secant velocity follows directly from the gap variation.
                normal.cross(u.w.sub(v.w, spinVelocity), gradient);
                at.fma(shift, transport);
                shiftPressureCenter(x, y, t, gradient, shift, depth / ((depart - t) * dt));
            }
            // Direction of slip at the common impulse point. The shear component opposes
            // local relative sliding and is limited by the shear/normal flow resistance.
            double normalSpeed = relativeSpeed();
            if (floor && !plane) {
                double duration = (depart - t) * dt;
                // The contact can end mid-step. Use its measured duration
                // for both velocity bounds, preserving the limit as the
                // exit time approaches the end of the interval.
                floorPressure(x, y, t, normalSpeed, depth / duration);
                normalSpeed = relativeSpeed();
                // A previously loaded ledge can only compress
                // through the current pressure point's normal approach.
                if (normalSpeed <= 0) continue;
                double approach = normalSpeed;
                if (!initiallyEmbedded && normalSpeed * duration < depth) {
                    // The leading corner can sweep farther than the pressure
                    // centre for any entry time. A tiny positive time must
                    // give the same bound as a touch at the start. Exclude
                    // pre-existing penetration to avoid recharging old work.
                    // Bound the measured closure by the fastest advancing
                    // material on the surviving box. Its normal velocity is
                    // affine in the lever with gradient n cross omega.
                    // Retain the common pressure point for torque and work.
                    double end = gradient.dot(x.y.sub(at, lever)) + x.radius(gradient, u.end);
                    // The earlier support can be faster as the hull rolls
                    // away. Bound the same affine velocity field over both
                    // endpoint boxes of the linear sweep. This cannot extend
                    // the cut past the measured closure or move the load.
                    double start = gradient.dot(x.x.sub(at, lever)) + x.radius(gradient, u.start);
                    approach += Math.max(0, Math.max(start, end));
                }
                depth = Math.min(depth, approach * duration);
            } else if (!Double.isInfinite(rightBody.mass)) {
                double duration = (depart - t) * dt;
                closingPatch(x, y, t, shift, normalSpeed, depth / duration, duration);
                normalSpeed = relativeSpeed();
                // During a full interval of rolling contact, the original
                // patch can already be separating while another part of
                // the same faces carries the new compression. Sample the
                // other endpoint in the same momentum frame. Move the
                // pressure centre only as far as the midpoint of the
                // closing speed ramp requires, without increasing stroke.
                double target = .5 * depth / duration;
                if (resolveTies && t == 0 && depart == 1 && slip.lengthSquared() < target * target
                        && x.q.left < x.q.price && y.q.left < y.q.price
                        && depth <= elasticDepth(x, y)) {
                    entryPressure.set(at);
                    double endShift = -.525 * dt;
                    at.set(x.y).lerp(y.y, .5);
                    projectPair(x, u, y, v, 1, 4);
                    at.fma(endShift, transport);
                    closingPatch(x, y, 1, endShift, relativeSpeed(), depth / duration, duration);
                    double gain = relativeSpeed() - normalSpeed;
                    if (gain > 0) at.lerp(entryPressure, 1 - Math.min(1, (target - normalSpeed) / gain));
                    else at.set(entryPressure);
                    normalSpeed = relativeSpeed();
                }
            }
            slip.fma(-normalSpeed, normal);
            double ratio = Math.min(shear(x), shear(y));
            // During a turn, net normal speed can already be negative
            // despite positive compression earlier in the interval.
            direction(path == null ? normalSpeed : Math.max(normalSpeed, depth / dt), ratio);
            at.sub(u.arm, aa).cross(dir);
            at.sub(v.arm, ab).cross(dir);
            double travel = dt * (dir.dot(u.v) - dir.dot(v.v) + aa.dot(u.w) - ab.dot(v.w));
            // On a stalled hull pair the native sweep of a rebased, rotating
            // remnant can still close while the velocity used for impulse
            // work is already separating. A reload costs work proportional
            // to stroke squared. Project that stiffness onto the actual
            // dissipative motion instead of dividing by vanishing slip.
            double netTravel = travel;
            double weight = 1;
            if (resolveTies && !initiallyEmbedded && Double.isFinite(rightBody.mass)
                    && x.q.left < x.q.price && y.q.left < y.q.price
                    && depth <= elasticDepth(x, y)) {
                // A fresh entry has no preload. The mean speed follows
                // the linear reload ramp from zero to the swept closure
                // rate. Embedded faces use their existing preload law.
                double bound = .5 * depth / (depart - t);
                if (travel < bound) {
                    if (travel < 0) return Double.NaN;
                    weight = travel / bound;
                    travel = bound;
                    shared = true;
                }
            }
            // During reversal net motion can be much smaller than the maximum
            // stroke. Use the latter for the mean compressive force. Account
            // for the signed work of this force on the entire moving pair below.
            if (path != null) travel = Math.max(travel, depth / path.loadedFraction(depart - t));
            if (travel <= 0) return Double.NaN;
            int a = plane ? planeFace(x, t) : x.face(normal, u.end), b = y.face(normal, v.end);
            double ca = x.span(a, normal, u), cb = y.span(b, normal, v);

            // A cut of length lb sweeps perMeter*lb kg of stationary material.
            // The interface follows the fraction of closure taken by that cut.
            // With no terrain body, the original two-hull pressure law is unchanged.
            double speed = travel / dt;
            double perMeter =
                    Double.isInfinite(rightBody.mass)
                            ? density(y.q.c.state())
                                    * y.size.get((b + 1) % 3)
                                    * y.size.get((b + 2) % 3)
                                    / cb
                            : 0;
            double inertial = perMeter * speed * speed;
            // The pressure solve and the cut use exactly the same starting
            // widths. Recompute after each cut, never across solver retries.
            double wa = x.size.get(a), wb = y.size.get(b);
            double rampA = x.ramp(a, wa), rampB = y.ramp(b, wb);
            double stressA = x.yieldAt(a, wa, rampA), stressB = y.yieldAt(b, wb, rampB);
            double ka = x.slope(wa, ca, rampA, stressA), kb = y.slope(wb, cb, rampB, stressB);
            double ra = rampA * ca, rb = rampB * cb;
            double flowA = ka * stressA * ca, flowB = kb * stressB * cb;
            double slopeA = ka, slopeB = kb, pa = flowA, pb = flowB;
            {
                double qa = depth - ra, qb = depth - rb;
                boolean lowA =
                        ka * ra + pa
                                >= kb * qa
                                        + pb * Math.min(1, qa / rb)
                                        + inertial * Math.pow(Math.max(0, qa) / depth, 2);
                boolean lowB =
                        kb * rb + pb + inertial * Math.pow(Math.min(1, rb / depth), 2)
                                >= ka * qb + pa * Math.min(1, qb / ra);
                if (ra > 0 && lowA) {
                    ka += pa / ra;
                    pa = 0;
                }
                if (rb > 0 && lowB) {
                    kb += pb / rb;
                    pb = 0;
                }
            }
            double la = Math.max(0, Math.min(depth, (kb * depth + pb - pa) / (ka + kb))),
                    lb = depth - la;
            if (inertial > 0) {
                // Balance face forces with the terrain momentum flux. Solve for the
                // fraction f of closure on the terrain side using the positive root
                // of inertial*f^2 + rate*f = deficit, avoiding cancellation.
                double deficit = Math.max(0, ka * depth + pa - pb);
                double rate = (ka + kb) * depth;
                double fraction =
                        2 * deficit / (rate + Math.sqrt(rate * rate + 4 * inertial * deficit));
                lb = depth * Math.min(1, fraction);
                la = depth - lb;
            }
            double limitA = wa * ca, limitB = wb * cb;
            // A protected floor can transmit momentum without yielding or ejecting matter.
            // Once the current hull layer has failed the swept candidates behind it take load.
            if (floor) {
                la = Math.min(limitA, depth);
                lb = 0;
            } else if (inertial > 0 && (la >= limitA || lb >= limitB)) {
                double forceA = slopeA * limitA + flowA, forceB = slopeB * limitB + flowB;
                double fraction = limitB / (limitA + limitB);
                if (forceA <= forceB + inertial * fraction * fraction) {
                    la = limitA;
                    lb = mateStroke(forceA, slopeB, flowB, rb, limitB, la, inertial, true);
                } else {
                    lb = limitB;
                    la = mateStroke(forceB, slopeA, flowA, ra, limitA, lb, inertial, false);
                }
            } else if (Double.isFinite(rightBody.mass) && retainMateWork()
                    && (la >= limitA || lb >= limitB)) {
                // Follow common force up to first failure. The opposite face has
                // already deformed at that load, possibly still on its reload ramp.
                double forceA = slopeA * limitA + flowA, forceB = slopeB * limitB + flowB;
                if (forceA <= forceB) {
                    la = limitA;
                    lb = strokeAt(forceA, slopeB, flowB, rb, limitB);
                } else {
                    lb = limitB;
                    la = strokeAt(forceB, slopeA, flowA, ra, limitA);
                }
                // At coincident failure a nanometre remnant can alternately
                // carry the next layer on either hull. On the stalled retry
                // treat the two failures as simultaneous only within the
                // measured model-centre precision, and only when the sweep
                // actually covers both complete strokes. Both trims still
                // charge the full remaining work before publication.
                if (resolveTies && depth >= limitA + limitB
                        && limitA - la <= ShedMass.ORIGIN_PRECISION * ca
                        && limitB - lb <= ShedMass.ORIGIN_PRECISION * cb) {
                    la = limitA;
                    lb = limitB;
                }
            } else if (la >= limitA || lb >= limitB) {
                if (x.left <= y.left + inertial * limitB * Math.min(1, limitB / depth)
                                && depth >= limitA
                        || depth < limitB) {
                    la = limitA;
                    lb = 0;
                } else {
                    la = 0;
                    lb = limitB;
                }
            }
            if (!floor && inertial > 0 && (la >= limitA || lb >= limitB)) {
                double ratioB = lb / (la + lb);
                firstFailure(depth, la, lb, limitA, limitB,
                        slopeA * la + flowA * Math.min(1, la / ra),
                        slopeB * lb + flowB * Math.min(1, lb / rb) + inertial * ratioB * ratioB);
            }
            // A hardened remnant can carry a large instantaneous force
            // despite having very little fracture work left. During a
            // resolved turn compare the two admissible modes at the peak.
            // Through-fracture needs enough projected stroke to cross the
            // entire remnant and must pay its full remaining quote. Keep
            // ordinary dual-face yielding on ties and at first failure.
            if (path != null && la < limitA && lb < limitB && (depth >= limitA || depth >= limitB)) {
                double joint = x.cost(la, ca, wa, rampA, stressA) + y.cost(lb, cb, wb, rampB, stressB);
                boolean fractureA = x.left < x.q.price && depth >= limitA && x.left < joint;
                boolean fractureB = y.left < y.q.price && depth >= limitB && y.left < joint;
                if (fractureA && (!fractureB || x.left < y.left)) {
                    la = limitA;
                    lb = 0;
                } else if (fractureB && (!fractureA || y.left < x.left)) {
                    la = 0;
                    lb = limitB;
                }
            }
            if (freeTrial && (la >= ra || lb >= rb)) reloadOnly = false;
            // Use the footprint integral only if the free motion stays in
            // the reload regime. Never prorate a fracture or a plastic cut.
            double fraction = path != null && reloadOnly && la < ra && lb < rb
                            && la < limitA && lb < limitB
                    ? path.pressureFraction(x, a, y, b, depth) : 1;
            double wx = x.trim(a, normal, u, la, 1, ca, wa, rampA, stressA, fraction);
            double wy = y.trim(b, normal, v, lb, -1, cb, wb, rampB, stressB, fraction);
            // Split the impulse into the foundation reaction and momentum of ejecta.
            // Only the latter carries kinetic energy. Impact losses and irreversible
            // work in the solid materials are distinct entries.
            double swept = perMeter * lb;
            // After first failure only the stroke to that instant belongs
            // to this pair. Subsequent travel is resolved by the next layer.
            double interfaceSpeed = swept > 0 ? speed * (lb / (la + lb)) : 0;
            double momentum = swept * interfaceSpeed;
            double kinetic = .5 * swept * interfaceSpeed * interfaceSpeed * dir.lengthSquared();
            double extraction = momentum * speed;
            sweptMass += swept;
            debrisEnergy += kinetic;
            inelastic += extraction - kinetic;
            rockMomentum.fma(momentum, dir);
            rockMoment.fma(momentum, ab);
            groundMomentum.fma(weight * (wx + wy) / speed, dir);
            groundMoment.fma(weight * (wx + wy) / speed, ab);
            double amount = weight * dt * (wx + wy + extraction) / travel;
            if (weight == 1 && amount > 0) bearing = true;
            if (path != null) {
                realized += netTravel * amount / dt;
                shared = true;
            } else realized += weight * weight * (wx + wy);
            if (amount > 0) preconditionContact(.525 * dt * amount / travel, ratio);
            j.fma(amount, dir);
            torqueA.fma(amount, aa);
            torqueB.fma(amount, ab);
            paid += wx + wy + extraction;
        }
        if (shared) {
            // One rigid pair has a common generalized velocity. Normalize
            // its entire compressive reaction to pay the actual cuts. Both
            // force and moment must scale together. Without a load-bearing
            // contact there is no source of work and no admissible trim.
            double scale = manifoldScale(paid, realized, bearing);
            if (!Double.isFinite(scale)) return Double.NaN;
            j.mul(scale);
            torqueA.mul(scale);
            torqueB.mul(scale);
            groundMomentum.mul(scale);
            groundMoment.mul(scale);
        }
        return paid;
    }

    double receipts() {
        double sum = 0;
        for (TrialCell c : all) sum += c.q.price - c.q.left;
        return sum;
    }

    // An angular impulse cannot be added to a linear impulse. Test the actual
    // integrated pose across the entire padded contact set and the defect in the work equation.
    // Keep the full hull radii for invalidating the broad phase above. Remote non-candidates
    // must not dictate the precision of this local solve.
    boolean precise(Body a, Body b, double dt, Vector3d p, Vector3d q, Vector3d z) {
        Vector3d dv = j.sub(p, new Vector3d());
        Vector3d da = a.inverse.transform(torqueA.sub(q, new Vector3d()));
        Vector3d db = b.inverse.transform(torqueB.sub(z, new Vector3d()));
        double motion =
                dv.length() * (1 / a.mass + 1 / b.mass)
                        + da.length() * leverA
                        + db.length() * leverB;
        double work =
                Math.abs(j.dot(dv)) * (1 / a.mass + 1 / b.mass)
                        + Math.abs(torqueA.dot(da))
                        + Math.abs(torqueB.dot(db));
        return .525 * dt * motion < 1e-12 && .525 * work < 1e-5;
    }

    private static boolean usable(Body body, Pose.Drive drive, boolean allowFoundation) {
        if (!body.p.isFinite() || !body.origin.isFinite() || !body.v.isFinite() || !body.spin.isFinite()
                || !body.I.isFinite() || !body.inverse.isFinite()
                || !(Math.abs(body.q.lengthSquared() - 1) < 1e-6)) return false;
        if (body.mass == Double.POSITIVE_INFINITY)
            return allowFoundation && drive == null && body.v.lengthSquared() == 0
                    && body.spin.lengthSquared() == 0 && body.inverse.equals(new org.joml.Matrix3d().zero());
        if (!(body.mass > 0 && Double.isFinite(body.energy()))) return false;
        return drive == null || (drive.initialSpin().isFinite() && drive.lever().isFinite()
                && drive.scaledForce().isFinite() && drive.angularChange().isFinite());
    }

    // Translate into the pair frame to keep submillimetre deformations independent of world
    // position.
    // Gravity is an external force. In static equilibrium its impulse and
    // the support impulse cancel over the same interval, doing zero work.
    // A moving wreck or unsupported load still requires a dynamic solve.
    StepResult holdAgainstGravity(Body a, Body b, double gravity, double dt) {
        clearLoads();
        if (!(dt > 0 && dt <= .1 && b.mass == Double.POSITIVE_INFINITY)
                || b.v.lengthSquared() != 0 || b.spin.lengthSquared() != 0
                || b.p.distanceSquared(b.origin) != 0 || !b.q.equals(new Quaterniond())
                || !Support.holds(this, a, grid.ly + 1, gravity)) return null;
        groundMomentum.set(0, -a.mass * gravity * dt, 0);
        j.set(groundMomentum);
        a.p.sub(b.p, groundMoment).cross(groundMomentum);
        torqueB.set(groundMoment);
        return new StepResult(0, 0, 0, receiptCount(), receiptCount());
    }

    StepResult step(Body a, Body b, double dt, int budget) {
        return step(a, b, dt, budget, work -> true);
    }

    @FunctionalInterface
    interface CutCheck {
        boolean allow(ContactMaterial.Cell cell, double before, double remaining);
    }

    @FunctionalInterface
    interface Decision {
        boolean allow(double work, Cuts cuts);
    }

    /** A read-only, single-pass view of this trial, on the calling physics thread only. */
    static final class Cuts {
        private final Thread owner = Thread.currentThread();
        private ActiveCells cells;
        private boolean accepted;

        private Cuts(ActiveCells cells) {
            this.cells = cells;
        }

        boolean check(CutCheck check) {
            if (Thread.currentThread() != owner || cells == null)
                throw new IllegalStateException("expired contact trial");
            var proposed = cells;
            cells = null;
            for (TrialCell c : proposed) {
                if (c.q.left > 0 && c.left != c.q.left
                        && !check.allow(c.q.c, c.q.left, c.left)) return false;
            }
            accepted = true;
            return true;
        }
    }

    // The predicate must not mutate a world or submit a response. A concurrent
    // projection can still invalidate the proposal and require a new trial.
    StepResult step(Body a, Body b, double dt, int budget, Decision decision) {
        return step(a, b, dt, budget, decision, work -> true);
    }

    // Submit once after the last revision check. A refusal terminates this
    // callback with no deformation, receipt or pose change. Later projections
    // belong to the next interval, including those arriving during submission.
    StepResult step(Body a, Body b, double dt, int budget, Decision decision,
            java.util.function.DoublePredicate submit) {
        return solveStep(a, b, dt, budget, work -> {
            var cuts = new Cuts(active);
            try {
                return decision.allow(work, cuts) && cuts.accepted;
            } finally {
                cuts.cells = null;
            }
        }, new Submission(submit));
    }

    private static final class Submission {
        private final java.util.function.DoublePredicate send;
        private boolean attempted;

        Submission(java.util.function.DoublePredicate send) {
            this.send = send;
        }

        boolean accept(double work) {
            if (attempted) throw new IllegalStateException("duplicate contact response");
            attempted = true;
            return send.test(work);
        }
    }

    // Read-only preflight of the converged proposal. The caller may inspect
    // j, torqueA/B and u/v here, including a coasting interval with no work.
    // Never submit a host command from the predicate. A changed door
    // projection can invalidate it and force another trial.
    StepResult step(Body a, Body b, double dt, int budget, java.util.function.DoublePredicate authorize) {
        return solveStep(a, b, dt, budget, authorize, null);
    }

    private StepResult solveStep(Body a, Body b, double dt, int budget,
            java.util.function.DoublePredicate authorize, Submission submission) {
        // Bad host state can turn all separating-axis comparisons into misses. Reject
        // before transforming the work set, even when the two bodies appear far apart.
        if (!(dt > 0 && Double.isFinite(dt)) || !usable(a, u.drive, false) || !usable(b, v.drive, true)) {
            clearLoads();
            return null;
        }
        Vector3d pa = new Vector3d(a.p), pb = new Vector3d(b.p);
        Vector3d offset = pb.sub(pa, new Vector3d()).mul(.5);
        a.p.set(offset).negate();
        b.p.set(offset);
        StepResult result = null;
        try {
            int used = 0;
            ClassicCompression path = null;
            while (used < budget) {
                refreshDoors();
                if (!refreshSoil()) return null;
                retryTurn = false;
                result = local(a, b, dt, budget - used, authorize, submission, path);
                if (result != null)
                    return used == 0 ? result : result.afterRetries(used);
                if (submission != null && submission.attempted) return null;
                if (retryTurn && path == null) path = new ClassicCompression(this);
                else if (!interrupted()) return null;
                used += trialPasses;
            }
            return null;
        } finally {
            if (result == null) {
                clearLoads();
                a.p.set(pa);
                b.p.set(pb);
            } else {
                a.p.add(offset).add(pa);
                b.p.sub(offset).add(pb);
            }
        }
    }

    // While waiting for native geometry to catch up, keep checking for renewed
    // contact. Enclose even the original, unbroken cells at every rotation about
    // the current mass centres. End-point disjointness alone would miss crossings.
    private boolean separated(Body a, Body b, double dt) {
        double range = boundsA.middle().distance(a.origin) + boundsA.half().length()
                + boundsB.middle().distance(b.origin) + boundsB.half().length();
        double reach = range * (1 + 2e-6) + a.v.distance(b.v) * dt + 1e-7;
        reach += u.displacement.distance(v.displacement);
        return a.p.distance(b.p) > reach && Double.isFinite(reach);
    }

    private int trialPasses;
    private boolean retryTurn;
    private boolean reloadOnly;

    private StepResult local(Body a, Body b, double dt, int budget,
            java.util.function.DoublePredicate authorize, Submission submission, ClassicCompression path) {
        if (Double.isInfinite(b.mass)) {
            transport.zero();
        } else {
            transport.set(a.v).mul(a.mass).fma(b.mass, b.v).div(a.mass + b.mass);
        }

        var p = new Vector3d();
        var q = new Vector3d();
        var z = new Vector3d();
        double[][] H = new double[9][9];
        double[] lastX = new double[9], lastF = new double[9];
        for (int i = 0; i < 9; i++) H[i][i] = 1;
        // For a purely reloading contact the accepted endpoint proposal
        // is a close initial guess. It has not been submitted to the host.
        if (path != null && reloadOnly) {
            p.set(j);
            q.set(torqueA);
            z.set(torqueB);
        }
        beginLoads(a, b);
        double delta = 0;
        resolveTies = false;
        double best = Double.POSITIVE_INFINITY;
        boolean damp = false;
        boolean dampRestart = false;
        double initial = 0;
        int improved = 0, firstSecant = 2, falling = 0;
        double previousDelta = Double.POSITIVE_INFINITY;
        // A rolling wreck can still carry most of its weight. Start from
        // the last measured reaction only if it opposes downward motion
        // without predicting lift over the integrated step. The other
        // estimate is reserved for one restart. Neither is applied.
        // Mixed protected tiles can carry a persistent load as well. This
        // enables the initial guess only. Each surface still uses its own
        // geometry and resistance, including the exposed sides of steps.
        boolean supported = (continuousFloor || !excavate) && Double.isInfinite(b.mass)
                && j.lengthSquared() > 0 && j.isFinite() && torqueA.isFinite();
        var previousResidual = supported ? new Vector3d() : null;
        var previousMomentResidual = supported ? new Vector3d() : null;
        var inverseMoment = supported ? new Vector3d() : null;
        boolean wasLoaded = false;
        boolean bearing = supported && j.y < 0 && a.v.y <= .525 * j.y / a.mass;
        Vector3d previousImpulse = supported ? new Vector3d(j) : null;
        Vector3d previousMoment = supported ? new Vector3d(torqueA) : null;
        if (bearing) {
            p.set(previousImpulse);
            q.set(previousMoment);
            previousImpulse.zero();
            previousMoment.zero();
        }
        contacts.clear();
        cached = false;
        before.axes(a, b);
        for (int pass = 1; pass <= budget; pass++) {
            trialPasses = pass;
            u.set(a, dt, p, q, -1);
            v.set(b, dt, p, z, 1);
            if (pass == 1 && !bearing && separated(a, b, dt)) {
                clearLoads();
                pairs.clear();
                active.clear();
                waiting.clear();
                close.clear();
                if (interrupted() || !u.p.isFinite() || !v.p.isFinite()
                        || !u.rot.isFinite() || !v.rot.isFinite()) return null;
                if (!authorize.test(0) || interrupted()) return null;
                if (submission != null && !submission.accept(0)) return null;
                a.p.set(u.p);
                b.p.set(v.p);
                a.q.set(u.rot);
                b.q.set(v.rot);
                return new StepResult(0, pass, 0, receiptCount(), receiptCount());
            }
            if (path == null) pairs(a, b);
            else path.candidates(a, b, path.predict(q, z, dt));
            for (int i = 0; i < 9; i++) {
                Arrays.fill(matrix[i], 0);
                matrix[i][i] = 1;
            }
            routing = true;
            double work = path == null ? solve(dt) : solve(dt, path);
            if (path != null) path.place(-1);
            routing = false;
            if (interrupted()) return null;
            // A rolling wreck can lose the last bearing point on a trial.
            // The free pose has no contact stiffness. Bracket the edge with
            // the last loaded trial instead of using a secant across the
            // discontinuity. A genuinely free first prediction still exits.
            boolean lostSupport = supported && wasLoaded && work == 0 && pass >= firstSecant;
            if (!Double.isFinite(work) || lostSupport) {
                if (pass < firstSecant) return null;
                p.lerp(new Vector3d(lastX[0], lastX[1], lastX[2]), .5);
                q.lerp(new Vector3d(lastX[3], lastX[4], lastX[5]).mul(15), .5);
                z.lerp(new Vector3d(lastX[6], lastX[7], lastX[8]).mul(15), .5);
                continue;
            }
            wasLoaded = work > 0;
            if (supported) {
                // A small change in rotation can shift most of the load to a
                // different corner. If the trial crossed the solution and
                // magnified the previous residual by over two doublings along
                // its own direction, bisect before updating the secant history.
                double rx = p.x - j.x, ry = p.y - j.y, rz = p.z - j.z;
                // A sign flip in a correction smaller than the geometric
                // resolution carries no evidence that a corner crossed the
                // contact. Keep refining the measured force and moment
                // instead of bisecting until the warm start is discarded.
                // Compare the complete response in the kinetic energy metric.
                // The force alone may cross zero while the rolling moment
                // dominates and still points in its previous direction.
                double mx = q.x - torqueA.x, my = q.y - torqueA.y, mz = q.z - torqueA.z;
                a.inverse.transform(previousMomentResidual, inverseMoment).mul(a.mass);
                double norm2 = previousResidual.lengthSquared() + previousMomentResidual.dot(inverseMoment);
                double projection = previousResidual.dot(rx, ry, rz) + inverseMoment.dot(mx, my, mz);
                if (pass >= firstSecant && .525 * dt * Math.sqrt(norm2) > EPS * a.mass
                        && projection < -4 * norm2) {
                    p.lerp(new Vector3d(lastX[0], lastX[1], lastX[2]), .5);
                    q.lerp(new Vector3d(lastX[3], lastX[4], lastX[5]).mul(15), .5);
                    continue;
                }
                previousResidual.set(rx, ry, rz);
                previousMomentResidual.set(mx, my, mz);
            }
            // A fixed foundation receives angular momentum but its moment
            // cannot change a trial pose. Its lever depends on the arbitrary
            // terrain origin. Exclude those three dependent components from
            // the search, retaining the full reaction from the final solve.
            delta = p.distance(j) + q.distance(torqueA);
            if (columnsInLoad == 9) delta += z.distance(torqueB);
            if (delta > 1e-5 && (!precise(a, b, dt, p, q, z))) {
                // If a full correction history makes no progress, restart
                // once, independently of the remaining iteration budget.
                // Do not use secants across the change of starting point
                // or across a change of the selected bearing planes.
                // An older minimum can be a single unusually accurate
                // trial. If the residual has fallen for a majority of the
                // recent half-history, keep refining the same planes.
                // Restarting here discarded a converging correction in
                // the sustained 30 m/s pair, just before the pass limit.
                // At the first full pair history, look for a correction
                // that has stopped contracting. Fewer than five halvings
                // in nine passes and a modest reversal indicate a slow
                // oscillation. Large jumps can mean a change of contact
                // face and still go through the ordinary restart path.
                // Try the new bearing planes at full scale first. Only
                // backtrack an oscillating pair if the first correction
                // after restarting is worse than the original prediction.
                // A local increase alone can still give a useful secant.
                if (resolveTies && damp && !dampRestart && pass == firstSecant && delta > initial) {
                    dampRestart = true;
                    p.lerp(new Vector3d(lastX[0], lastX[1], lastX[2]), .75);
                    q.lerp(new Vector3d(lastX[3], lastX[4], lastX[5]).mul(15), .75);
                    z.lerp(new Vector3d(lastX[6], lastX[7], lastX[8]).mul(15), .75);
                    continue;
                }
                if (pass == 1) initial = delta;
                if (Double.isFinite(b.mass) && pass == H.length && delta > best && delta < 2 * best
                        && best > Math.scalb(initial, -(H.length + 1) / 2))
                    damp = true;
                falling = delta < previousDelta ? falling + 1 : 0;
                previousDelta = delta;
                if (delta < best) {
                    best = delta;
                    improved = pass;
                } else if (firstSecant == 2
                        && ((supported && pass - improved >= H.length)
                                || (Double.isFinite(b.mass) && pass >= H.length
                                        && pass - improved > H.length / 2 && falling <= H.length / 4))) {
                    // Interlocked hulls can alternate between bearing faces. A single
                    // better trial between oscillations can reset the stall counter.
                    // After a full history, restart if the entire recent half failed
                    // to improve. Keep the original budget and tolerances intact.
                    if (supported) {
                        p.set(previousImpulse);
                        q.set(previousMoment);
                        z.zero();
                        contacts.clear();
                        cached = false;
                    } else {
                        resolveTies = true;
                        dampRestart = work == 0;
                    }
                    firstSecant = pass + 2;
                    for (int i = 0; i < H.length; i++) {
                        Arrays.fill(H[i], 0);
                        H[i][i] = 1;
                    }
                    continue;
                }
                double[] point = {
                    p.x, p.y, p.z, q.x / 15, q.y / 15, q.z / 15, z.x / 15, z.y / 15, z.z / 15
                };
                double[] val = {
                    j.x,
                    j.y,
                    j.z,
                    torqueA.x / 15,
                    torqueA.y / 15,
                    torqueA.z / 15,
                    torqueB.x / 15,
                    torqueB.y / 15,
                    torqueB.z / 15
                };
                {
                    var res = new double[9];
                    for (int i = 0; i < 9; i++) res[i] = val[i] - point[i];
                    if (!direct(res)) return null;
                    for (int i = 0; i < 9; i++) val[i] = point[i] + res[i];
                }
                double[] dx = new double[9], df = new double[9];
                double norm = 0;
                for (int i = 0; i < 9; i++) {
                    val[i] = point[i] - val[i];
                    dx[i] = point[i] - lastX[i];
                    df[i] = i < columnsInLoad ? val[i] - lastF[i] : 0;
                    lastX[i] = point[i];
                    lastF[i] = val[i];
                    norm += df[i] * df[i];
                }
                if (pass >= firstSecant && norm > 1e-22) {
                    for (int i = 0; i < 9; i++) {
                        double change = dx[i];
                        for (int h = 0; h < 9; h++) change -= H[i][h] * df[h];
                        for (int h = 0; h < 9; h++) H[i][h] += change * df[h] / norm;
                    }
                }
                // The previous bearing impulse can move a rolling corner
                // entirely out of load on the first correction. Bisect that
                // trial until we have a measured secant. This changes only
                // the search point, never the converged impulse or work.
                double relaxation = bearing && pass == 1 ? .5 : 1;
                // A restarted pair can alternate between unloaded and
                // bearing faces even after the first three corrections.
                // While above the best residual, shorten the search step.
                // A new minimum takes the full step. Neither the physical
                // load nor the convergence tolerance changes.
                if ((dampRestart && delta > best) || (damp && pass > improved && pass - improved <= 3))
                    relaxation = .25;
                for (int i = 0; i < 9; i++)
                    for (int h = 0; h < 9; h++) point[i] -= relaxation * H[i][h] * val[h];
                p.set(point[0], point[1], point[2]);
                q.set(point[3], point[4], point[5]).mul(15);
                z.set(point[6], point[7], point[8]).mul(15);
                continue;
            }
            // Convergence of the impulse alone does not prove kinematic feasibility.
            // Check all survivors (including missed candidates) before publishing any edits.
            if (intersections(a, b, Geometry.PROPOSED) != 0) return null;
            if (path != null) {
                if (!clearPath(path, a, b)) return null;
            } else if (work > 0 && Double.isFinite(b.mass)
                    && ClassicCompression.scheduled(u) && ClassicCompression.scheduled(v)) {
                // A rolling hull can still compress one edge after its centre
                // has begun to recede. Check the loaded surfaces themselves.
                var check = new ClassicCompression(this);
                check.predict(q, z, dt);
                if (!clearPath(check, a, b)) {
                    retryTurn = true;
                    return null;
                }
            }
            // A projection during the trial invalidates the proposed impulse and every cut.
            // Until this point both inputs still hold their unmodified pair-frame poses.
            if (interrupted() || !authorize.test(work) || interrupted()) return null;
            if (submission != null && !submission.accept(work)) return null;
            var wa = a.inverse.transform(torqueA, new Vector3d());
            var wb = b.inverse.transform(torqueB, new Vector3d());
            a.p.set(u.p);
            b.p.set(v.p);
            a.q.set(u.rot);
            b.q.set(v.rot);
            a.v.fma(-1 / a.mass, j);
            b.v.fma(1 / b.mass, j);
            a.spin.sub(wa);
            b.spin.add(wb);
            // A failed iteration can leave tentative values outside the rebuilt candidate set.
            // Only the final set was initialized and permitted to deform on this pass.
            int firstReceipt = receiptCount();
            double materialWork = 0;
            for (TrialCell c : active)
                if (c.q.left > 0) {
                    if (c.left == 0) {
                        failed.add(c.q.c);
                        c.receiptPlusOne = failed.size();
                        failureCount++;
                        retire(c.q.c);
                    }
                    materialWork += c.q.left - c.left;
                    c.q.left = c.left;
                    c.q.shift.set(c.offset);
                    c.q.size.set(c.size);
                }
            return new StepResult(work, pass, materialWork, firstReceipt, receiptCount());
        }
        return null;
    }

    private boolean clearPath(ClassicCompression path, Body a, Body b) {
        try {
            for (int i = ClassicCompression.COUNT - 2; i >= 0; i--) {
                path.place(i);
                if (scan(a, b, Geometry.PROPOSED).raw() != 0) return false;
            }
            return true;
        } finally {
            path.place(-1);
        }
    }

    static void placeCube(TrialCell c, Body b) {
        c.q.expand();
        c.q.center
                .set(c.q.c.x() + .5, c.q.c.y() + .5, c.q.c.z() + .5)
                .sub(b.origin)
                .rotate(b.q)
                .add(b.p);
    }

    int nativeOverlaps(Body a, Body b) {
        return intersections(a, b, Geometry.NATIVE);
    }

    int localOverlaps(Body a, Body b) {
        return intersections(a, b, Geometry.SURVIVING);
    }

    record OverlapCounts(int raw, int unresolved) {}

    OverlapCounts inspect(Body a, Body b) {
        return scan(a, b, Geometry.UNRESOLVED);
    }

    int unresolved(Body a, Body b) {
        return intersections(a, b, Geometry.UNRESOLVED);
    }

    // Evaluate only with the final converged poses. Preserve the raw intersection count for
    // audit and native release. A previously compressed pair can remain within
    // its reload strain while opening. Driving it apart or charging its old
    // closure again would inject momentum or spend the same work twice.
    boolean unloading(TrialCell x, TrialCell y, Set<Pair> candidates) {
        if (!candidates.contains(new Pair(x, y, 0))) return false;
        if (!active.contains(x) || !active.contains(y)) return false;
        return openingDepth(x, y) > 0;
    }

    private double openingDepth(TrialCell x, TrialCell y) {
        var startDelta = y.x.sub(x.x, new Vector3d());
        var endDelta = y.y.sub(x.y, new Vector3d());
        double first = Double.POSITIVE_INFINITY;
        double lastDepth = Double.POSITIVE_INFINITY;
        int closest = -1;
        for (int i = 0; i < 15; i++) {
            if (before.span[i] > 0) {
                var n = before.axes[i];
                double distance = x.radius(n, u.start) + y.radius(n, v.start)
                        - Math.abs(startDelta.dot(n));
                if (distance < first) {
                    first = distance;
                    closest = i;
                }
            }
            if (grid.span[i] > 0) {
                var n = grid.axes[i];
                lastDepth = Math.min(lastDepth, x.radius(n, u.end) + y.radius(n, v.end)
                        - Math.abs(endDelta.dot(n)));
            }
        }
        // During renewed loading the trim also changes the entry shape.
        // Compare against the measured depth before either cut instead.
        if (!reloading.isEmpty() && lastDepth > 0) {
            Double residual = reloading.get(new Pair(x, y, 0));
            if (residual != null && lastDepth <= residual + EPS) return lastDepth;
        }
        if (!(first > lastDepth && lastDepth > 0) || closest < 0 || grid.span[closest] == 0)
            return 0;
        var axis = before.axes[closest];
        var end = grid.axes[closest];
        if (axis.dot(end) < .99 || startDelta.dot(axis) * endDelta.dot(end) <= 0) return 0;
        int i = x.face(axis, u.start);
        int j = y.face(axis, v.start);
        double allowance = x.ramp(i, x.size.get(i)) * Math.abs(axis.dot(u.start[i]))
                + y.ramp(j, y.size.get(j)) * Math.abs(axis.dot(v.start[j]));
        double remaining = x.radius(end, u.end) + y.radius(end, v.end) - Math.abs(endDelta.dot(end));
        if (!(remaining < first)) return 0;
        if (first > allowance) {
            // A previously crushed contact can arrive above the ramp while both crushed
            // faces are withdrawing. Do not turn old penetration into a tensile
            // impulse. Require the same support features through the entire sweep.
            // Centre separation alone must recover the excess, independently
            // of any reduction in projected width caused by neighbouring cuts.
            double separation = Math.abs(endDelta.dot(end)) - Math.abs(startDelta.dot(axis));
            if (!(x.q.left < x.q.price && y.q.left < y.q.price)
                    || !(first - separation <= allowance)
                    || !(closest < 6 ? sameCorner(closest, before.axes, grid.axes)
                            : sameEdges(closest, before.axes, grid.axes))) return 0;
            if (remaining > allowance) {
                // A rotating supporting corner can regain a small projection
                // even after the centres have recovered the entire overload.
                // Only classify an unresolved change of projection as such.
                // Use the rising-curve work resolution from shareEntry and
                // never exceed the combined unprojected elastic travel.
                // Keep the full depth in the raw overlap and release checks.
                if (closest >= 6 || !Double.isFinite(rightBody.mass)) return 0;
                double leftRamp = x.ramp(i, x.size.get(i)), rightRamp = y.ramp(j, y.size.get(j));
                double projected = Math.min(allowance, leftRamp * Math.abs(end.dot(u.end[i]))
                        + rightRamp * Math.abs(end.dot(v.end[j])));
                double excess = remaining - projected;
                if (!(remaining <= leftRamp + rightRamp && excess * excess <= EPS * projected)) return 0;
            }
            return lastDepth;
        }
        if (Math.abs(endDelta.dot(end)) > Math.abs(startDelta.dot(axis))) return lastDepth;
        // A rotating corner can withdraw from a face even when the two
        // centres approach. For a face axis, track the same supporting
        // feature on the opposite box. With unchanged signs the projected
        // support is linear in the swept-axis model. The signed overlap of
        // that corner already decreased above. For edge axes check that
        // both supporting edges persist throughout the sweep.
        if (closest >= 6) return sameEdges(closest, before.axes, grid.axes) ? lastDepth : 0;
        Pose opposite = closest < 3 ? v : u;
        for (int k = 0; k < 3; k++) {
            double from = axis.dot(opposite.start[k]);
            double to = end.dot(opposite.end[k]);
            if (Math.signum(from) != Math.signum(to)) return 0;
        }
        return lastDepth;
    }

    // A receding face must keep the same opposing corner. Both the
    // normal and the opposite basis rotate. Their dot products are
    // quadratic in the swept-axis interpolation, so checking just the
    // endpoints can miss an intermediate sign reversal.
    static boolean sameCorner(int face, Vector3d[] start, Vector3d[] end) {
        int other = face < 3 ? 3 : 0;
        for (int k = other; k < other + 3; k++) {
            double a = start[face].dot(start[k]);
            double sign = Math.signum(a);
            double middle = start[face].dot(end[k]) + end[face].dot(start[k]);
            if (!(Math.abs(a) > EPS && sign * middle > 2 * EPS
                    && sign * end[face].dot(end[k]) > EPS)) return false;
        }
        return true;
    }

    // The two generating directions are perpendicular to their cross
    // product by construction. Each of the other four signs selects one
    // side of a supporting edge. With linearly interpolated directions
    // the unnormalized projection is a cubic. Require all four Bernstein
    // coefficients to have the same strict sign, including the interior
    // controls, to rule out a switch or parallel edges between endpoints.
    static boolean sameEdges(int axis, Vector3d[] start, Vector3d[] end) {
        int a = (axis - 6) / 3, b = 3 + (axis - 6) % 3;
        var first = start[a].cross(start[b], new Vector3d());
        var middle = start[a].cross(end[b], new Vector3d()).add(end[a].cross(start[b], new Vector3d()));
        var last = end[a].cross(end[b], new Vector3d());
        for (int k = 0; k < 6; k++) {
            if (k == a || k == b) continue;
            double p = first.dot(start[k]);
            double sign = Math.signum(p);
            if (!(Math.abs(p) > EPS && sign * last.dot(end[k]) > EPS
                    && sign * (first.dot(end[k]) + middle.dot(start[k])) > 3 * EPS
                    && sign * (last.dot(start[k]) + middle.dot(end[k])) > 3 * EPS)) return false;
        }
        return true;
    }

    enum Geometry { NATIVE, SURVIVING, UNRESOLVED, PROPOSED }

    // Return the centre of the relevant geometry, or null for a failed cell. An
    // earlier iteration may have populated trial fields outside the final set.
    Vector3d center(TrialCell c, Body body, Pose pose, Geometry mode) {
        if (c.q.left <= 0 || c.open) return null;
        c.q.expand();
        if (mode == Geometry.PROPOSED) {
            if (active.contains(c)) return c.left > 0 ? c.y : null;
            return c.q.center.set(c.q.c.x() + .5, c.q.c.y() + .5, c.q.c.z() + .5)
                    .sub(body.origin).add(c.q.shift).rotate(pose.rot).add(pose.p);
        }
        if (mode == Geometry.NATIVE) placeCube(c, body);
        else c.q.place(body);
        return c.q.center;
    }

    private final Axis[] scanAxes = new Axis[15];

    private void projectScanAxes(boolean proposed) {
        if (scanAxes[0] == null) Arrays.setAll(scanAxes, i -> new Axis());
        for (int i = 0; i < scanAxes.length; i++) {
            if (grid.span[i] <= 0) continue;
            var axis = grid.axes[i];
            var weights = scanAxes[i];
            for (int k = 0; k < 6; k++) weights.weight[k] = Math.abs(axis.dot(grid.axes[k]));
            // Preserve the trial's own basis for active cells. The grid axes
            // have been normalized separately, which can change a grazing test.
            if (proposed) {
                weights.row(6, axis, u.end);
                weights.row(9, axis, v.end);
            }
        }
    }

    private double radius(TrialCell c, int k, int offset, boolean proposed) {
        if (proposed && active.contains(c)) return scanAxes[k].radius(6 + offset, c.size);
        return scanAxes[k].radius(offset, c.q.size);
    }

    private int intersections(Body a, Body b, Geometry mode) {
        return scan(a, b, mode).unresolved();
    }

    private OverlapCounts scan(Body a, Body b, Geometry mode) {
        boolean proposed = mode == Geometry.PROPOSED;
        boolean nativeCubes = mode == Geometry.NATIVE;
        boolean checkOpening = proposed || mode == Geometry.UNRESOLVED;
        Set<Pair> candidates = null;
        // pairs() already set the candidate axes for the final trial.
        if (!proposed && separated(a, b, 0)) return new OverlapCounts(0, 0);
        if (!proposed) grid.axes(a, b);
        if (!nativeCubes) projectScanAxes(proposed);
        // All candidate pairs in this scan share one target pose. Use a
        // fresh identity, independent of the preparation pass in pairs().
        Object placement = new Object();
        int count = 0, raw = 0;
        var at = new Vector3d();
        for (TrialCell x : l) {
            var cx = center(x, a, u, mode);
            if (cx == null) continue;
            // Any remaining piece is contained by its original cube. Enclose it in B's lattice.
            cx.sub(proposed ? v.p : b.p, at);
            (proposed ? v.rot : b.q).transformInverse(at);
            at.add(b.origin).sub(grid.lx + .5, grid.ly + .5, grid.lz + .5);
            int k0 = Math.max(0, (int) Math.ceil(at.z - grid.span[5])),
                    k1 = Math.min(grid.nz - 1, (int) Math.floor(at.z + grid.span[5]));
            if (k0 > k1) continue;
            int i0 = Math.max(0, (int) Math.ceil(at.x - grid.span[3])),
                    i1 = Math.min(grid.nx - 1, (int) Math.floor(at.x + grid.span[3]));
            if (i0 > i1) continue;
            int j0 = Math.max(0, (int) Math.ceil(at.y - grid.span[4])),
                    j1 = Math.min(grid.ny - 1, (int) Math.floor(at.y + grid.span[4]));
            if (j0 > j1) continue;
            for (int i = i0; i <= i1; i++)
                for (int j = j0; j <= j1; j++)
                    next:
                    for (int k2 = nextTarget(i, j, k0, k1); k2 <= k1;
                            k2 = k2 == k1 ? k1 + 1 : nextTarget(i, j, k2 + 1, k1)) {
                        TrialCell y = at(i, j, k2);
                        if (y == null) continue;
                        Vector3d cy;
                        if (y.prepared == placement) {
                            // A proposed cut moves the trial centre, never the committed one.
                            cy = proposed && active.contains(y) ? y.y : y.q.center;
                        } else {
                            cy = center(y, b, v, mode);
                            if (cy == null) continue;
                            y.prepared = placement;
                        }
                        if (cx.distanceSquared(cy) >= 3) continue;
                        cx.sub(cy, delta);
                        for (int k = 0; k < 15; k++)
                            if (grid.span[k] > 0
                                    && Math.abs(delta.dot(grid.axes[k]))
                                            >= (nativeCubes
                                                    ? grid.span[k] - 1e-9
                                                    : radius(x, k, 0, proposed)
                                                            + radius(y, k, 3, proposed)
                                                            - 1e-7)) continue next;
                        // Count geometry before applying the unloading exemption.
                        // The proposed mode only needs a single counterexample.
                        raw++;
                        if (checkOpening) {
                            if (candidates == null) candidates = new HashSet<>(close);
                            if (unloading(x, y, candidates)) continue;
                            if (proposed) {
                                // A later cut by a neighbour also changes the trial
                                // cell's start centre. It cannot add material. Prove
                                // withdrawal on the uncut pair and retain its bound
                                // only for this iteration of this exact contact.
                                var key = new Pair(x, y, 0);
                                if (!candidates.contains(key) || !active.contains(x) || !active.contains(y)
                                        || !(x.left < x.q.left || y.left < y.q.left)) return new OverlapCounts(raw, 1);
                                var first = new TrialCell(x.q);
                                var second = new TrialCell(y.q);
                                first.set(a, u);
                                second.set(b, v);
                                double bound = openingDepth(first, second);
                                if (!(bound > 0)) return new OverlapCounts(raw, 1);
                                reloading.put(key, bound);
                                continue;
                            }
                        }
                        count++;
                    }
        }
        return new OverlapCounts(raw, count);
    }
}
