package dev.voidcraft.engine.solver;

import java.util.Arrays;

/**
 * Finds the speeds at the end of a short time in which bodies push each other through patches that can only push so
 * hard. Each patch pushes with all it has while the two still close at the end, and with just what is needed when that
 * is enough to stop them. So nothing ever pushes two bodies apart.
 *
 * <p>These speeds are the lowest point of one bowl-shaped sum: the bodies' reluctance to change speed, plus for each
 * patch its most push times the speed the two still close with. A bowl has one lowest point, so the answer does not
 * depend on the order of the bodies or the patches. It is found with Newton's method.
 */
final class PushSolve {

    /** A patch that can hold does so with a closing speed below this, in metres a second. */
    static final double SOFT = 1e-4;
    /** How stiff a patch is that never gives, as a multiple of the weight it has to stop. */
    private static final double STIFF = 1e5;
    private static final double EXACT = 1e-9;
    private static final int MOST_ROUNDS = 100;

    /** The place of each body in the unknowns, or -1 for one that never moves. */
    private final int[] place;
    private final int size;
    private final double[] target;
    private final double[] speeds;
    /** The reluctance of the bodies and their drag. */
    private final double[] heavy;
    private final double[] bowl;
    private final double[] slope;
    private final double[] step;
    /** Scratch for one patch. Only one pair of arms is needed during assembly. */
    private final double[] firstLever = new double[18];
    private final double[] secondLever = new double[18];

    int count;
    int[] one = new int[64];
    int[] two = new int[64];
    /** The way from the centre of mass of each of the two bodies to the patch, three numbers a patch. */
    double[] armOne = new double[3 * 64];
    double[] armTwo = new double[3 * 64];
    /** The way the first body pushes the second. */
    double[] normal = new double[3 * 64];
    /** The most a patch can push, in newton seconds; infinite for one that never gives. */
    double[] most = new double[64];
    /** The most it can hold sideways, in newton seconds. */
    double[] mostSlide = new double[64];
    /** A withdrawing tooth shares one shear limit between parting and slip. */
    boolean[] shear = new boolean[64];
    /** A speed that counts on top of how fast the two move past each other, so that a clamp closes a gap. */
    double[] lead = new double[3 * 64];
    /** What it pushed, in newton seconds, and how hard it held the first body back sideways. */
    double[] push = new double[64];
    double[] slide = new double[3 * 64];
    private double[] stiff = new double[64];
    /** Closing speed, sliding speed and how both change along the step that is tried. */
    private double[] now = new double[4 * 64];
    private double[] change = new double[4 * 64];

    PushSolve(Mover[] movers) {
        place = new int[movers.length];
        int moving = 0;
        for (int index = 0; index < movers.length; index++) {
            place[index] = movers[index].still ? -1 : 6 * moving++;
        }
        size = 6 * moving;
        target = new double[size];
        speeds = new double[size];
        heavy = new double[size * size];
        bowl = new double[size * size];
        slope = new double[size];
        step = new double[size];
    }

    void clear() {
        count = 0;
    }

    /**
     * Sets one body.
     *
     * @param free     speed and spin at the end if there were no contacts and no drag
     * @param inertia  about the region's axes
     * @param straight newton seconds of drag for each metre a second, about the region's axes
     * @param turning  the same for turning
     */
    void body(int index, double kilograms, double[] inertia, double[] free, double[] straight, double[] turning,
            double[] guess) {
        int at = place[index];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                heavy[(at + row) * size + at + column] = (row == column ? kilograms : 0.0)
                        + straight[3 * row + column];
                heavy[(at + 3 + row) * size + at + 3 + column] = inertia[3 * row + column] + turning[3 * row + column];
            }
        }
        for (int row = 0; row < 3; row++) {
            target[at + row] = kilograms * free[row];
            target[at + 3 + row] = inertia[3 * row] * free[3] + inertia[3 * row + 1] * free[4]
                    + inertia[3 * row + 2] * free[5];
        }
        System.arraycopy(guess, 0, speeds, at, 6);
    }

    /** Adds a patch and gives its number. */
    int patch(int first, int second, double nx, double ny, double nz, double mostPush) {
        if (count == one.length) {
            int more = 2 * count;
            one = Arrays.copyOf(one, more);
            two = Arrays.copyOf(two, more);
            armOne = Arrays.copyOf(armOne, 3 * more);
            armTwo = Arrays.copyOf(armTwo, 3 * more);
            normal = Arrays.copyOf(normal, 3 * more);
            most = Arrays.copyOf(most, more);
            mostSlide = Arrays.copyOf(mostSlide, more);
            shear = Arrays.copyOf(shear, more);
            lead = Arrays.copyOf(lead, 3 * more);
            push = Arrays.copyOf(push, more);
            slide = Arrays.copyOf(slide, 3 * more);
            stiff = Arrays.copyOf(stiff, more);
            now = Arrays.copyOf(now, 4 * more);
            change = Arrays.copyOf(change, 4 * more);
        }
        one[count] = first;
        two[count] = second;
        normal[3 * count] = nx;
        normal[3 * count + 1] = ny;
        normal[3 * count + 2] = nz;
        most[count] = mostPush;
        mostSlide[count] = 0.0;
        shear[count] = false;
        Arrays.fill(lead, 3 * count, 3 * count + 3, 0.0);
        return count++;
    }

    void arm(double[] arms, int patch, double x, double y, double z) {
        arms[3 * patch] = x;
        arms[3 * patch + 1] = y;
        arms[3 * patch + 2] = z;
    }

    /** The speed of a body's point, for speeds given as six numbers from some place on; adds it, times a sign. */
    private static void pointSpeed(double[] from, int at, double[] arms, int patch, double sign, double[] out) {
        double x = arms[3 * patch];
        double y = arms[3 * patch + 1];
        double z = arms[3 * patch + 2];
        out[0] += sign * (from[at] + from[at + 4] * z - from[at + 5] * y);
        out[1] += sign * (from[at + 1] + from[at + 5] * x - from[at + 3] * z);
        out[2] += sign * (from[at + 2] + from[at + 3] * y - from[at + 4] * x);
    }

    /** Closing speed and sliding speed of every patch for some speeds of the bodies, or for a change of them. */
    private void relative(double[] from, double[] out) {
        double[] v = new double[3];
        for (int patch = 0; patch < count; patch++) {
            Arrays.fill(v, 0.0);
            if (from == speeds) {
                System.arraycopy(lead, 3 * patch, v, 0, 3);
            }
            int a = place[one[patch]];
            int b = place[two[patch]];
            if (a >= 0) {
                pointSpeed(from, a, armOne, patch, 1.0, v);
            }
            if (b >= 0) {
                pointSpeed(from, b, armTwo, patch, -1.0, v);
            }
            double nx = normal[3 * patch];
            double ny = normal[3 * patch + 1];
            double nz = normal[3 * patch + 2];
            double closing = v[0] * nx + v[1] * ny + v[2] * nz;
            out[4 * patch] = closing;
            out[4 * patch + 1] = v[0] - closing * nx;
            out[4 * patch + 2] = v[1] - closing * ny;
            out[4 * patch + 3] = v[2] - closing * nz;
        }
    }

    private void stiffness(double[] kilograms, double[][] inverseInertia) {
        for (int patch = 0; patch < count; patch++) {
            double light = lightness(one[patch], armOne, patch, kilograms, inverseInertia)
                    + lightness(two[patch], armTwo, patch, kilograms, inverseInertia);
            stiff[patch] = light == 0.0 ? 0.0 : STIFF / light;
        }
    }

    /** Newton seconds that stop two bodies at a patch where they close this fast, if nothing else pushes them. */
    double stops(int patch, double closing) {
        return closing * stiff[patch] / STIFF;
    }

    private double lightness(int body, double[] arms, int patch, double[] kilograms, double[][] inverseInertia) {
        if (place[body] < 0) {
            return 0.0;
        }
        double x = arms[3 * patch + 1] * normal[3 * patch + 2] - arms[3 * patch + 2] * normal[3 * patch + 1];
        double y = arms[3 * patch + 2] * normal[3 * patch] - arms[3 * patch] * normal[3 * patch + 2];
        double z = arms[3 * patch] * normal[3 * patch + 1] - arms[3 * patch + 1] * normal[3 * patch];
        double[] i = inverseInertia[body];
        return 1.0 / kilograms[body] + x * (i[0] * x + i[1] * y + i[2] * z) + y * (i[3] * x + i[4] * y + i[5] * z)
                + z * (i[6] * x + i[7] * y + i[8] * z);
    }

    private double pushAt(int patch, double closing) {
        if (closing <= 0.0) {
            return 0.0;
        }
        if (most[patch] == Double.POSITIVE_INFINITY) {
            return stiff[patch] * closing;
        }
        return closing >= SOFT ? most[patch] : most[patch] * closing / SOFT;
    }

    /** Solves, and leaves the speeds of each body and what each patch pushed. Speeds are written to {@code after}. */
    void solve(Mover[] movers, double[] kilograms, double[][] inverseInertia) {
        stiffness(kilograms, inverseInertia);
        relative(speeds, now);
        for (int round = 0; round < MOST_ROUNDS; round++) {
            gather();
            if (!factor() || !tryStep()) {
                break;
            }
        }
        relative(speeds, now);
        for (int patch = 0; patch < count; patch++) {
            double closing = now[4 * patch];
            double held;
            if (shear[patch]) {
                double out = Math.max(0, closing);
                held = most[patch] / Math.max(withdrawal(patch, out), SOFT);
                push[patch] = held * out;
            } else {
                push[patch] = pushAt(patch, closing);
                double sliding = length(now, 4 * patch + 1);
                held = mostSlide[patch] == 0.0 ? 0.0 : mostSlide[patch] / Math.max(sliding, SOFT);
            }
            slide[3 * patch] = held * now[4 * patch + 1];
            slide[3 * patch + 1] = held * now[4 * patch + 2];
            slide[3 * patch + 2] = held * now[4 * patch + 3];
        }
        for (int index = 0; index < movers.length; index++) {
            if (place[index] >= 0) {
                System.arraycopy(speeds, place[index], movers[index].after, 0, 6);
            }
        }
    }

    private static double length(double[] from, int at) {
        return Math.sqrt(from[at] * from[at] + from[at + 1] * from[at + 1] + from[at + 2] * from[at + 2]);
    }

    /** The slope and the shape of the bowl at the speeds that are tried now. */
    private void gather() {
        System.arraycopy(heavy, 0, bowl, 0, heavy.length);
        for (int row = 0; row < size; row++) {
            double sum = -target[row];
            for (int column = 0; column < size; column++) {
                sum += heavy[row * size + column] * speeds[column];
            }
            slope[row] = sum;
        }
        double[] t = new double[9];
        double[] f = new double[3];
        for (int patch = 0; patch < count; patch++) {
            double closing = now[4 * patch];
            if (shear[patch]) {
                traction(patch, closing, f, t);
                continue;
            }
            double pushing = pushAt(patch, closing);
            double rising = closing <= 0.0 ? 0.0 : most[patch] == Double.POSITIVE_INFINITY ? stiff[patch]
                    : closing < SOFT ? most[patch] / SOFT : 0.0;
            double sliding = length(now, 4 * patch + 1);
            double held = mostSlide[patch] == 0.0 ? 0.0 : mostSlide[patch] / Math.max(sliding, SOFT);
            if (pushing == 0.0 && rising == 0.0 && held == 0.0) {
                continue;
            }
            // A saturated normal impulse is constant. It affects the slope but adds no curvature.
            if (rising == 0.0 && held == 0.0) {
                for (int row = 0; row < 3; row++) {
                    f[row] = pushing * normal[3 * patch + row];
                }
                add(patch, f, null);
                continue;
            }
            for (int row = 0; row < 3; row++) {
                double n = normal[3 * patch + row];
                f[row] = pushing * n + held * now[4 * patch + 1 + row];
                for (int column = 0; column < 3; column++) {
                    double m = normal[3 * patch + column];
                    double side = (row == column ? 1.0 : 0.0) - n * m;
                    if (sliding > SOFT) {
                        side -= now[4 * patch + 1 + row] * now[4 * patch + 1 + column] / (sliding * sliding);
                    }
                    t[3 * row + column] = rising * n * m + held * side;
                }
            }
            add(patch, f, t);
        }
    }

    private double withdrawal(int patch, double out) {
        double squared = out * out;
        for (int k = 4 * patch + 1; k < 4 * patch + 4; k++) {
            squared += now[k] * now[k];
        }
        return Math.sqrt(squared);
    }

    /**
     * One rounded norm for the whole withdrawal velocity. Its slope is parallel to the motion out of
     * the bite. Outside the soft interval the force can turn but cannot grow along its own direction.
     */
    private void traction(int patch, double closing, double[] f, double[] t) {
        double out = Math.max(0, closing);
        double speed = withdrawal(patch, out);
        double scale = most[patch] / Math.max(speed, SOFT);
        for (int i = 0; i < 3; i++) {
            f[i] = now[4 * patch + 1 + i] + out * normal[3 * patch + i];
        }
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                double side = i == j ? 1.0 : 0.0;
                if (closing <= 0) {
                    side -= normal[3 * patch + i] * normal[3 * patch + j];
                }
                if (speed > SOFT) {
                    side -= f[i] * f[j] / (speed * speed);
                }
                t[3 * i + j] = scale * side;
            }
        }
        for (int i = 0; i < 3; i++) {
            f[i] *= scale;
        }
        add(patch, f, t);
    }

    /** Adds the push f and the shape t of one patch, both about the point where it is, to the two bodies. */
    private void add(int patch, double[] f, double[] t) {
        int a = place[one[patch]];
        int b = place[two[patch]];
        double[] first = a < 0 ? null : lever(firstLever, armOne, patch, 1.0);
        double[] second = b < 0 ? null : lever(secondLever, armTwo, patch, -1.0);
        if (first != null) {
            slope(a, first, f);
            if (t != null) {
                shape(bowl, size, a, first, a, first, t);
            }
        }
        if (second != null) {
            slope(b, second, f);
            if (t != null) {
                shape(bowl, size, b, second, b, second, t);
            }
        }
        if (t != null && first != null && second != null) {
            if (a > b) {
                shape(bowl, size, a, first, b, second, t);
            } else {
                shape(bowl, size, b, second, a, first, t);
            }
        }
    }

    /** Three rows of six: how the speed of a point follows from a body's speed and spin. */
    private static double[] lever(double[] out, double[] arms, int patch, double s) {
        double x = s * arms[3 * patch];
        double y = s * arms[3 * patch + 1];
        double z = s * arms[3 * patch + 2];
        // The other nine entries are structural zeros throughout the life of the scratch array.
        out[0] = s;
        out[4] = z;
        out[5] = -y;
        out[7] = s;
        out[9] = -z;
        out[11] = x;
        out[14] = s;
        out[15] = y;
        out[16] = -x;
        return out;
    }

    private void slope(int at, double[] lever, double[] f) {
        for (int k = 0; k < 6; k++) {
            slope[at + k] += lever[k] * f[0] + lever[6 + k] * f[1] + lever[12 + k] * f[2];
        }
    }

    /** Apply R^T T C in the order of the dense product, skipping structural zeros in the two levers. */
    static void shape(double[] bowl, int size, int rowAt, double[] r, int columnAt, double[] c, double[] t) {
        int row = rowAt * size + columnAt;
        boolean full = rowAt != columnAt;
        // The translations are signed unit vectors. Only the lower triangle of a diagonal block is read.
        double s = r[0];
        put(bowl, row, c, full ? 6 : 1, s * t[0], s * t[1], s * t[2]);
        put(bowl, row + size, c, full ? 6 : 2, s * t[3], s * t[4], s * t[5]);
        put(bowl, row + 2 * size, c, full ? 6 : 3, s * t[6], s * t[7], s * t[8]);
        // Spin about one axis affects only the other two components of the velocity at a point.
        put(bowl, row + 3 * size, c, full ? 6 : 4, r[9] * t[3] + r[15] * t[6],
                r[9] * t[4] + r[15] * t[7], r[9] * t[5] + r[15] * t[8]);
        put(bowl, row + 4 * size, c, full ? 6 : 5, r[4] * t[0] + r[16] * t[6],
                r[4] * t[1] + r[16] * t[7], r[4] * t[2] + r[16] * t[8]);
        put(bowl, row + 5 * size, c, 6, r[5] * t[0] + r[11] * t[3],
                r[5] * t[1] + r[11] * t[4], r[5] * t[2] + r[11] * t[5]);
    }

    private static void put(double[] bowl, int row, double[] c, int end, double x, double y, double z) {
        bowl[row] += x * c[0];
        if (end >= 2) {
            bowl[row + 1] += y * c[7];
        }
        if (end >= 3) {
            bowl[row + 2] += z * c[14];
        }
        if (end >= 4) {
            bowl[row + 3] += y * c[9] + z * c[15];
        }
        if (end >= 5) {
            bowl[row + 4] += x * c[4] + z * c[16];
        }
        if (end == 6) {
            bowl[row + 5] += x * c[5] + y * c[11];
        }
    }

    /** Finds the step to the lowest point of the bowl as it looks from here. */
    private boolean factor() {
        for (int column = 0; column < size; column++) {
            double diagonal = bowl[column * size + column];
            for (int k = 0; k < column; k++) {
                diagonal -= bowl[column * size + k] * bowl[column * size + k];
            }
            if (!(diagonal > 0.0)) {
                return false;
            }
            double root = Math.sqrt(diagonal);
            bowl[column * size + column] = root;
            for (int row = column + 1; row < size; row++) {
                double sum = bowl[row * size + column];
                for (int k = 0; k < column; k++) {
                    sum -= bowl[row * size + k] * bowl[column * size + k];
                }
                bowl[row * size + column] = sum / root;
            }
        }
        for (int row = 0; row < size; row++) {
            double sum = -slope[row];
            for (int k = 0; k < row; k++) {
                sum -= bowl[row * size + k] * step[k];
            }
            step[row] = sum / bowl[row * size + row];
        }
        for (int row = size - 1; row >= 0; row--) {
            double sum = step[row];
            for (int k = row + 1; k < size; k++) {
                sum -= bowl[k * size + row] * step[k];
            }
            step[row] = sum / bowl[row * size + row];
        }
        return true;
    }

    /** Goes down the step as far as it leads down. Returns false when the lowest point is reached. */
    private boolean tryStep() {
        relative(step, change);
        double biggest = 0.0;
        for (int k = 0; k < size; k += 6) {
            biggest = Math.max(biggest, length(step, k));
        }
        for (int patch = 0; patch < count; patch++) {
            biggest = Math.max(biggest, Math.abs(change[4 * patch]) + length(change, 4 * patch + 1));
        }
        if (!(biggest > EXACT)) {
            advance(1.0);
            return false;
        }
        double steady = 0.0;
        double growing = 0.0;
        for (int row = 0; row < size; row++) {
            double here = -target[row];
            double along = 0.0;
            for (int column = 0; column < size; column++) {
                here += heavy[row * size + column] * speeds[column];
                along += heavy[row * size + column] * step[column];
            }
            steady += here * step[row];
            growing += along * step[row];
        }
        double end = down(1.0, steady, growing);
        // If the slope is still downhill, a full step already satisfies the line search.
        // Only an uphill endpoint needs another pass over the contacts for the starting slope.
        advance(end > 0 ? shorten(end, steady, growing) : 1.0);
        return true;
    }

    private double shorten(double end, double steady, double growing) {
        double start = down(0.0, steady, growing);
        if (!(end > 0.1 * Math.abs(start))) {
            return 1.0;
        }
        double length = 1.0;
        double low = 0.0;
        double high = 1.0;
        for (int half = 0; half < 30; half++) {
            length = 0.5 * (low + high);
            double here = down(length, steady, growing);
            if (Math.abs(here) <= 0.02 * Math.abs(start)) {
                break;
            }
            if (here > 0.0) {
                high = length;
            } else {
                low = length;
            }
        }
        return length;
    }

    private void advance(double length) {
        for (int k = 0; k < size; k++) {
            speeds[k] += length * step[k];
        }
        for (int k = 0; k < 4 * count; k++) {
            now[k] += length * change[k];
        }
    }

    /** How steeply the bowl rises some way along the step. */
    private double down(double length, double steady, double growing) {
        double sum = steady + length * growing;
        for (int patch = 0; patch < count; patch++) {
            double closing = now[4 * patch] + length * change[4 * patch];
            if (shear[patch]) {
                int at = 4 * patch;
                double out = Math.max(0, closing);
                double along = out * change[at];
                double squared = out * out;
                for (int k = at + 1; k < at + 4; k++) {
                    double speed = now[k] + length * change[k];
                    squared += speed * speed;
                    along += speed * change[k];
                }
                sum += most[patch] / Math.max(Math.sqrt(squared), SOFT) * along;
                continue;
            }
            sum += pushAt(patch, closing) * change[4 * patch];
            if (mostSlide[patch] != 0.0) {
                double x = now[4 * patch + 1] + length * change[4 * patch + 1];
                double y = now[4 * patch + 2] + length * change[4 * patch + 2];
                double z = now[4 * patch + 3] + length * change[4 * patch + 3];
                double sliding = Math.sqrt(x * x + y * y + z * z);
                sum += mostSlide[patch] / Math.max(sliding, SOFT) * (x * change[4 * patch + 1]
                        + y * change[4 * patch + 2] + z * change[4 * patch + 3]);
            }
        }
        return sum;
    }


    /** How fast the two still close at a patch at the end, as the last solve left them. */
    double closing(int patch) {
        return now[4 * patch];
    }

    /** How fast the first body's point moves away from the second's at a patch, for these speeds of the two. */
    double[] apart(int patch, double[] first, double[] second) {
        double[] speed = new double[3];
        apart(patch, first, second, speed);
        return speed;
    }

    void apart(int patch, double[] first, double[] second, double[] speed) {
        Arrays.fill(speed, 0.0);
        pointSpeed(first, 0, armOne, patch, 1.0, speed);
        pointSpeed(second, 0, armTwo, patch, -1.0, speed);
    }
}
