package dev.voidcraft.model.collision;

import dev.voidcraft.model.collision.ContactSolution.Refusal;
import dev.voidcraft.model.collision.ContactSolution.Refused;
import dev.voidcraft.model.collision.ContactSolution.Solved;
import dev.voidcraft.model.collision.ContactTrace.Basis;
import dev.voidcraft.model.collision.ContactTrace.ImpulseAgreement;
import dev.voidcraft.model.collision.ContactTrace.Motion;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Deterministic two-body contact kinematics, ideal normal impulse and the physics joule ledger (Issue #646, A3; master
 * plan sections 3.1 to 3.3, 5.2 and Appendix A). Pure: no engine type, no world read, no mutation, no shared state.
 * It computes physics; it authorizes nothing by itself. Nothing in the game reads it yet.
 *
 * <h2>Formulas</h2>
 * <pre>
 * r_X          = p - c_X                         (contact point minus world centre of mass)
 * v_X,contact  = v_X + omega_X x r_X
 * v_rel        = v_A,contact - v_B,contact
 * u            = max(0, -v_rel . n)              (n from B toward A; zero below the resting noise floor)
 * slip         = |v_rel - (v_rel . n) n|         (kept for shear, never normal crush)
 * mu           = mA mB / (mA + mB)               (translational reduced mass; mA against a fixed B)
 * 1/m_eff      = 1/mA + 1/mB + (rA x n) . IA^-1 (rA x n) + (rB x n) . IB^-1 (rB x n)
 * J_n          = (1 + e) m_eff u                 (ideal isolated impulse; +J n on A, -J n on B)
 * E_n          = 1/2 m_eff u^2                   (ideal normal energy available; NOT a damage budget)
 * rebound      = e^2 E_n
 * dissipated   = 1/2 m_eff u^2 (1 - e^2)
 * </pre>
 * A fixed body (terrain, or a hull the engine holds static) has inverse mass and inverse inertia exactly zero and zero
 * velocity; it is never a pretend giant ship.
 *
 * <h2>Inertia convention</h2>
 * {@link dev.voidcraft.model.ship.ShipKinematics}'s tensor is about the centre of mass on <b>model</b> axes, row-major.
 * Every lever-arm product is taken in model space: {@code c = r x n} is rotated onto model axes by the inverse of the
 * body's rotation and {@code c_m . I_m^-1 c_m} is evaluated by the adjugate. That equals the plan's world-space
 * {@code c . I_w^-1 c} with {@code I_w = R I_m R^T}; {@code ContactMathRotationTest} checks it against an independently
 * rotated world tensor. Angular velocity is on world axes.
 *
 * <h2>Authorization</h2>
 * The ledger's {@code authorizedDissipated} is the ceiling on crush work any later solver may assign to the patch, A
 * and B together ({@link ContactWorkBudget}). With no measurement it is the ideal isolated loss. With a measurement
 * ({@link ContactObservation}) it is the smaller of the ideal loss and the measured loss; measured loss beyond the
 * ideal model is reported as unattributed (friction, shear, damping, other patches) and never authorized; a measured
 * energy gain authorizes nothing. A patch that is not closing faster than the resting noise floor authorizes exactly
 * zero, whatever was measured. The restitution is a candidate tuning, not the engine's response; a measured impulse is
 * compared with the ideal one and reported ({@link ContactTrace.ImpulseCheck}), and never replaces it.
 *
 * <h2>Simultaneous patches</h2>
 * Each call is one isolated patch. Two simultaneous patches of the same bodies each report the ideal energy of their
 * own patch, and their sum can exceed what the bodies have: dividing one body's loss between patches is C4 #671's
 * constrained solver. Do not sum traces.
 *
 * <h2>Numeric policy</h2>
 * Doubles throughout. Inputs are bounded ({@link #MAX_MASS_KG}, {@link #MAX_SPEED}, {@link #MAX_ANGULAR_SPEED},
 * {@link #MAX_LEVER_ARM}, {@link #MAX_COORDINATE}), so every intermediate is finite: the largest point speed is
 * {@code 1e4 + 100 * 1e5 ~ 1e7} m/s, the largest energy about {@code 1e26} J and the largest impulse about
 * {@code 2e19} N·s. A damaged Cosco (1.2e9 kg) at 1,000 m/s onto rock is 6e14 J, far inside double range, with relative
 * error near {@code 1e-15}. A measured impulse whose implied restitution is not finite is reported as outside, with no
 * implied value. Joules floor toward less damage and saturate at
 * {@code Long.MAX_VALUE}, flagged. Lever arms are differences of world points: at 3e7 m from the origin a coordinate
 * carries about 4e-9 m of rounding, so even at 100 rad/s a point speed carries under 1e-6 m/s of it, well below
 * {@link #RESTING_NOISE_FLOOR}. One solve is about 300 floating-point operations and allocates only its immutable
 * output; it is O(1) and reads no scene, voxel or block.
 */
public final class ContactMath {

    /**
     * Closing speed at or below which a patch is resting noise and does no new kinetic crash work, m/s. From A1's
     * measurement, not chosen: a hull at rest on the pad for 1,200 ticks showed at most 0.00006 m/s on Krunch Classic
     * and 0.00000 on Jolt (ADR-0166, "Resting"). A2's tracker admits a witness only above 0.35 m/s, so a validated
     * witness is always far above this.
     */
    public static final double RESTING_NOISE_FLOOR = 6.0e-5;

    /**
     * The lightest body accepted, kg. A tenth of a gram: far below any hull (one block is hundreds of kilograms), and
     * far above the masses whose inverse overflows a double.
     */
    public static final double MIN_MASS_KG = 1.0e-4;

    /** The heaviest body accepted, kg: about 800 times a damaged Cosco. */
    public static final double MAX_MASS_KG = 1.0e12;

    /** The fastest centre-of-mass speed accepted, m/s: ten times the fastest the A6 range launched. */
    public static final double MAX_SPEED = 1.0e4;

    /** The fastest spin accepted, rad/s. */
    public static final double MAX_ANGULAR_SPEED = 100;

    /** The largest coordinate accepted for a contact point or centre of mass, m. */
    public static final double MAX_COORDINATE = 1.0e8;

    /** The longest lever arm accepted, m. */
    public static final double MAX_LEVER_ARM = 1.0e5;

    /** How far the normal's length may be from one: {@link CollisionWitness}'s own tolerance. */
    public static final double NORMAL_UNIT_TOLERANCE = 1.0e-8;

    /** How asymmetric a tensor may be, relative to its trace. */
    public static final double SYMMETRY_RELATIVE_TOLERANCE = 1.0e-9;

    /** Relative tolerance of the measured ledger against the larger of the energies before and after. */
    public static final double MEASURED_RELATIVE_TOLERANCE = 1.0e-6;

    /** Absolute tolerance of the measured ledger, J. */
    public static final double MEASURED_ABSOLUTE_TOLERANCE = 1.0;

    /** How far the ledger's identities may drift, relative to the available normal energy. */
    public static final double IDENTITY_RELATIVE_TOLERANCE = 1.0e-12;

    /** How far outside [0, 1] an implied restitution may fall before it is reported as outside. */
    public static final double RESTITUTION_REPORT_TOLERANCE = 0.05;

    /** Absolute tolerance on a witness's own point velocity and closing speed, m/s (plus 1e-9 relative). */
    public static final double WITNESS_VELOCITY_TOLERANCE = 1.0e-6;

    private static final double TWO_TO_THE_63 = 9.223372036854775807e18;

    private ContactMath() {
    }

    /**
     * Solve one contact patch.
     *
     * @param input the contact
     * @return the trace, or a typed refusal; never throws for bad numbers
     */
    public static ContactSolution solve(ContactInput input) {
        Objects.requireNonNull(input, "input");
        Refused refused = validate(input);
        if (refused != null) {
            return refused;
        }
        WorldVector n = input.normalBToA();
        double nx = n.x();
        double ny = n.y();
        double nz = n.z();
        WorldPoint p = input.point();
        ContactBody a = input.bodyA();
        ContactBody b = input.bodyB();

        WorldVector rA = leverArm(a, p);
        WorldVector rB = leverArm(b, p);
        WorldVector vA = pointVelocity(a, rA);
        WorldVector vB = pointVelocity(b, rB);
        double rx = vA.x() - vB.x();
        double ry = vA.y() - vB.y();
        double rz = vA.z() - vB.z();
        double signedNormal = rx * nx + ry * ny + rz * nz;
        double approach = -signedNormal;
        Motion motion = approach > RESTING_NOISE_FLOOR ? Motion.CLOSING
                : approach > 0 ? Motion.RESTING_NOISE : Motion.SEPARATING;
        double u = motion == Motion.CLOSING ? approach : 0;

        double inverseA = inverseMass(a);
        double inverseB = inverseMass(b);
        double complianceA = compliance(a, rA, nx, ny, nz);
        double complianceB = compliance(b, rB, nx, ny, nz);
        if (!(complianceA >= 0) || !(complianceB >= 0) || !Double.isFinite(complianceA + complianceB)) {
            return new Refused(Refusal.INVALID_INERTIA, "angular compliance " + complianceA + ", " + complianceB);
        }
        double reducedMass = 1 / (inverseA + inverseB);
        double effectiveMass = 1 / (inverseA + inverseB + complianceA + complianceB);

        double tx = rx - signedNormal * nx;
        double ty = ry - signedNormal * ny;
        double tz = rz - signedNormal * nz;
        double slip = Math.sqrt(tx * tx + ty * ty + tz * tz);
        double tangentialMass = 0;
        double tangentialAvailable = 0;
        if (slip > 0) {
            double ux = tx / slip;
            double uy = ty / slip;
            double uz = tz / slip;
            double tangentialA = compliance(a, rA, ux, uy, uz);
            double tangentialB = compliance(b, rB, ux, uy, uz);
            if (!(tangentialA >= 0) || !(tangentialB >= 0) || !Double.isFinite(tangentialA + tangentialB)) {
                return new Refused(Refusal.INVALID_INERTIA,
                        "tangential compliance " + tangentialA + ", " + tangentialB);
            }
            tangentialMass = 1 / (inverseA + inverseB + tangentialA + tangentialB);
            tangentialAvailable = 0.5 * tangentialMass * slip * slip;
        }

        double e = input.restitution();
        double impulse = (1 + e) * effectiveMass * u;
        double available = 0.5 * effectiveMass * u * u;
        double rebound = e * e * available;
        double dissipated = 0.5 * effectiveMass * u * u * (1 - e * e);

        Optional<ContactTrace.Observed> observed = Optional.empty();
        double measuredLoss = Double.NaN;
        if (input.observation().isPresent()) {
            ContactObservation o = input.observation().get();
            double pre = kinetic(a) + kinetic(b);
            double post = kinetic(o.afterA()) + kinetic(o.afterB());
            double work = o.externalWorkJoules();
            measuredLoss = pre + work - post;
            double tolerance = MEASURED_RELATIVE_TOLERANCE * Math.max(pre + Math.abs(work), post)
                    + MEASURED_ABSOLUTE_TOLERANCE;
            observed = Optional.of(new ContactTrace.Observed(pre, post, work, measuredLoss, tolerance, 0));
        }

        Basis basis;
        double authorized;
        if (u == 0) {
            basis = Basis.NOT_CLOSING;
            authorized = 0;
        } else if (observed.isEmpty()) {
            basis = Basis.IDEAL_ONLY;
            authorized = dissipated;
        } else if (measuredLoss < -observed.get().tolerance()) {
            basis = Basis.ENERGY_GAINED;
            authorized = 0;
        } else {
            double loss = Math.max(0, measuredLoss);
            authorized = Math.min(dissipated, loss);
            double tolerance = observed.get().tolerance();
            basis = Math.abs(loss - dissipated) <= tolerance ? Basis.CONSISTENT
                    : loss < dissipated ? Basis.MEASURED_BELOW_IDEAL : Basis.IDEAL_BELOW_MEASURED;
        }
        if (observed.isPresent()) {
            ContactTrace.Observed o = observed.get();
            double unattributed = basis == Basis.ENERGY_GAINED || measuredLoss < -o.tolerance()
                    ? 0 : Math.max(0, measuredLoss) - authorized;
            observed = Optional.of(new ContactTrace.Observed(o.preKinetic(), o.postKinetic(), o.externalWork(),
                    o.observedDissipated(), o.tolerance(), unattributed));
        }
        boolean saturated = authorized >= TWO_TO_THE_63;
        Joules joules = new Joules(saturated ? Long.MAX_VALUE : (long) Math.floor(authorized));
        var ledger = new ContactTrace.Ledger(available, rebound, dissipated, tangentialAvailable, observed, basis,
                authorized, joules, saturated);

        ContactTrace.ImpulseCheck check;
        if (input.measuredNormalImpulseOnA().isPresent() && u > 0) {
            double measured = input.measuredNormalImpulseOnA().getAsDouble();
            double implied = measured / (effectiveMass * u) - 1;
            boolean within = implied >= -RESTITUTION_REPORT_TOLERANCE && implied <= 1 + RESTITUTION_REPORT_TOLERANCE;
            check = new ContactTrace.ImpulseCheck(OptionalDouble.of(measured),
                    Double.isFinite(implied) ? OptionalDouble.of(implied) : OptionalDouble.empty(),
                    within ? ImpulseAgreement.WITHIN_RESTITUTION_RANGE : ImpulseAgreement.OUTSIDE_RESTITUTION_RANGE);
        } else {
            check = new ContactTrace.ImpulseCheck(input.measuredNormalImpulseOnA(), OptionalDouble.empty(),
                    ImpulseAgreement.NOT_MEASURED);
        }

        WorldVector impulseOnA = new WorldVector(impulse * nx, impulse * ny, impulse * nz);
        var sideA = side(a, inverseA, rA, vA, complianceA, impulseOnA);
        var sideB = side(b, inverseB, rB, vB, complianceB, impulseOnA.scaled(-1));
        return new Solved(new ContactTrace(input.contactStep(), n, sideA, sideB, new WorldVector(rx, ry, rz),
                signedNormal, motion, u, new WorldVector(tx, ty, tz), slip, reducedMass, effectiveMass, tangentialMass,
                e, impulse, ledger, check));
    }

    /**
     * Solve the patch one A2 witness describes, from the witness's own pre-contact samples, placed by its frame at
     * first contact. A witness body with no derived impulse is one the engine held fixed (A2 records none for it) and
     * is solved as fixed; terrain is fixed. The derived impulse on A along the normal, which is the whole step's net
     * response and shared by every patch of the step, is the measured impulse compared with the ideal one. The
     * witness's own point velocities and closing speed must agree with the bodies, or the witness is refused.
     *
     * @param witness the witness
     * @param restitution the candidate restitution
     * @return the trace or a refusal
     */
    public static ContactSolution solve(CollisionWitness witness, double restitution) {
        Objects.requireNonNull(witness, "witness");
        CollisionWitness.Body first = witness.bodyA();
        ContactBody a = body(first);
        ContactBody b = witness.bodyB() instanceof CollisionWitness.Body other ? body(other) : new ContactBody.Fixed();
        ContactInput input = ContactInput.of(a, b, witness.point(), witness.normal(), restitution,
                first.before().callback());
        OptionalDouble measured = measuredImpulse(witness);
        if (measured.isPresent()) {
            input = input.withMeasuredNormalImpulse(measured.getAsDouble());
        }
        ContactSolution solution = solve(input);
        if (!(solution instanceof Solved solved)) {
            return solution;
        }
        ContactTrace trace = solved.trace();
        if (!agrees(trace.bodyA().pointVelocity(), first.preContactPointVelocity())
                || witness.bodyB() instanceof CollisionWitness.Body other
                && !agrees(trace.bodyB().pointVelocity(), other.preContactPointVelocity())) {
            return new Refused(Refusal.WITNESS_INCONSISTENT, "point velocity disagrees with the witness bodies");
        }
        double approach = -trace.signedNormalVelocity();
        if (Math.abs(approach - witness.closingSpeed())
                > WITNESS_VELOCITY_TOLERANCE + 1.0e-9 * Math.abs(witness.closingSpeed())) {
            return new Refused(Refusal.WITNESS_INCONSISTENT,
                    "closing speed " + approach + " against the witness's " + witness.closingSpeed());
        }
        return solution;
    }

    private static ContactBody body(CollisionWitness.Body body) {
        if (body.derivedImpulse().isEmpty()) {
            return new ContactBody.Fixed();
        }
        var sample = body.before();
        return ContactBody.Free.of(sample.kinematics(), body.contactFrame(), sample.frameVersion());
    }

    private static OptionalDouble measuredImpulse(CollisionWitness witness) {
        WorldVector n = witness.normal();
        if (witness.bodyA().derivedImpulse().isPresent()) {
            return OptionalDouble.of(witness.bodyA().derivedImpulse().get().dot(n));
        }
        if (witness.bodyB() instanceof CollisionWitness.Body other && other.derivedImpulse().isPresent()) {
            return OptionalDouble.of(-other.derivedImpulse().get().dot(n));
        }
        return OptionalDouble.empty();
    }

    private static boolean agrees(WorldVector computed, WorldVector witnessed) {
        return computed.minus(witnessed).length() <= WITNESS_VELOCITY_TOLERANCE + 1.0e-9 * witnessed.length();
    }

    private static Refused validate(ContactInput input) {
        ContactBody a = input.bodyA();
        ContactBody b = input.bodyB();
        if (a instanceof ContactBody.Absent absent) {
            return new Refused(Refusal.PHYSICS_VIEW_ABSENT, "body A: " + absent.why());
        }
        if (b instanceof ContactBody.Absent absent) {
            return new Refused(Refusal.PHYSICS_VIEW_ABSENT, "body B: " + absent.why());
        }
        if (a instanceof ContactBody.Fixed && b instanceof ContactBody.Fixed) {
            return new Refused(Refusal.NO_FREE_BODY, "both bodies are fixed");
        }
        double e = input.restitution();
        if (!Double.isFinite(e)) {
            return new Refused(Refusal.NON_FINITE_INPUT, "restitution " + e);
        }
        if (e < 0 || e > 1) {
            return new Refused(Refusal.RESTITUTION_OUT_OF_RANGE, "restitution " + e);
        }
        if (input.contactStep() <= 0) {
            return new Refused(Refusal.INVALID_STEP, "contact step " + input.contactStep());
        }
        if (!bounded(input.point())) {
            return new Refused(Refusal.OUT_OF_RANGE, "contact point " + input.point());
        }
        double length = input.normalBToA().length();
        if (!(Math.abs(length - 1) <= NORMAL_UNIT_TOLERANCE)) {
            return new Refused(Refusal.DEGENERATE_NORMAL, "normal length " + length);
        }
        if (input.measuredNormalImpulseOnA().isPresent()
                && !Double.isFinite(input.measuredNormalImpulseOnA().getAsDouble())) {
            return new Refused(Refusal.NON_FINITE_INPUT, "measured impulse");
        }
        Refused refused = validate(a, "A", input.point());
        if (refused == null) {
            refused = validate(b, "B", input.point());
        }
        if (refused != null || input.observation().isEmpty()) {
            return refused;
        }
        ContactObservation o = input.observation().get();
        if (o.afterA().kind() != a.kind() || o.afterB().kind() != b.kind()) {
            return new Refused(Refusal.OBSERVATION_INCONSISTENT,
                    "observed " + o.afterA().kind() + "/" + o.afterB().kind() + " for " + a.kind() + "/" + b.kind());
        }
        if (!Double.isFinite(o.externalWorkJoules())) {
            return new Refused(Refusal.NON_FINITE_INPUT, "external work " + o.externalWorkJoules());
        }
        refused = validate(o.afterA(), "A after", null);
        return refused != null ? refused : validate(o.afterB(), "B after", null);
    }

    private static Refused validate(ContactBody body, String label, WorldPoint point) {
        if (!(body instanceof ContactBody.Free free)) {
            return null;
        }
        double mass = free.massKg();
        if (!Double.isFinite(mass)) {
            return new Refused(Refusal.NON_FINITE_INPUT, label + " mass " + mass);
        }
        if (mass <= 0) {
            return new Refused(Refusal.NON_POSITIVE_MASS, label + " mass " + mass);
        }
        if (mass < MIN_MASS_KG || mass > MAX_MASS_KG) {
            return new Refused(Refusal.OUT_OF_RANGE, label + " mass " + mass);
        }
        if (free.frameVersion() <= 0) {
            return new Refused(Refusal.INVALID_STEP, label + " frame version " + free.frameVersion());
        }
        if (!bounded(free.centreOfMass())) {
            return new Refused(Refusal.OUT_OF_RANGE, label + " centre of mass " + free.centreOfMass());
        }
        if (!(free.linearVelocity().length() <= MAX_SPEED)) {
            return new Refused(Refusal.OUT_OF_RANGE, label + " speed " + free.linearVelocity().length());
        }
        if (!(free.angularVelocity().length() <= MAX_ANGULAR_SPEED)) {
            return new Refused(Refusal.OUT_OF_RANGE, label + " spin " + free.angularVelocity().length());
        }
        if (point != null && !(point.minus(free.centreOfMass()).length() <= MAX_LEVER_ARM)) {
            return new Refused(Refusal.OUT_OF_RANGE, label + " lever arm " + point.minus(free.centreOfMass()).length());
        }
        String tensor = tensorFault(free.inertiaInModel());
        return tensor == null ? null : new Refused(Refusal.INVALID_INERTIA, label + " " + tensor);
    }

    /**
     * Symmetric within tolerance, and its symmetric part positive definite by Sylvester's criterion and invertible at
     * its own scale. The quadratic forms read only the symmetric part {@code (I + I^T)/2}, so that is the matrix
     * tested: a tiny permitted asymmetry must not turn an indefinite tensor's leading minor positive.
     */
    private static String tensorFault(InertiaTensor t) {
        double scale = Math.abs(t.trace());
        if (!(scale > 0) || !Double.isFinite(scale)) {
            return "inertia trace " + t.trace();
        }
        double asymmetry = Math.max(Math.abs(t.ixy() - t.iyx()),
                Math.max(Math.abs(t.ixz() - t.izx()), Math.abs(t.iyz() - t.izy())));
        if (!(asymmetry <= SYMMETRY_RELATIVE_TOLERANCE * scale)) {
            return "inertia asymmetric by " + asymmetry;
        }
        // Halved before adding, so two components near Double.MAX_VALUE cannot overflow to infinity.
        double xy = t.ixy() / 2 + t.iyx() / 2;
        double xz = t.ixz() / 2 + t.izx() / 2;
        double yz = t.iyz() / 2 + t.izy() / 2;
        var symmetric = InertiaTensor.rowMajor(t.ixx(), xy, xz, xy, t.iyy(), yz, xz, yz, t.izz());
        double minor = t.ixx() * t.iyy() - xy * xy;
        if (!(t.ixx() > 0) || !(t.iyy() > 0) || !(t.izz() > 0) || !(minor > 0)
                || !(symmetric.determinant() > 0) || !symmetric.invertible() || !t.invertible()) {
            return "inertia not positive definite or singular: " + t;
        }
        return null;
    }

    private static boolean bounded(WorldPoint point) {
        return Math.abs(point.x()) <= MAX_COORDINATE && Math.abs(point.y()) <= MAX_COORDINATE
                && Math.abs(point.z()) <= MAX_COORDINATE;
    }

    private static WorldVector leverArm(ContactBody body, WorldPoint point) {
        return body instanceof ContactBody.Free free ? point.minus(free.centreOfMass()) : WorldVector.ZERO;
    }

    private static WorldVector pointVelocity(ContactBody body, WorldVector arm) {
        return body instanceof ContactBody.Free free
                ? free.linearVelocity().plus(free.angularVelocity().cross(arm)) : WorldVector.ZERO;
    }

    private static double inverseMass(ContactBody body) {
        return body instanceof ContactBody.Free free ? 1 / free.massKg() : 0;
    }

    /** {@code (r x d) . I^-1 (r x d)}, with the cross product rotated onto model axes. Zero for a fixed body. */
    private static double compliance(ContactBody body, WorldVector arm, double dx, double dy, double dz) {
        if (!(body instanceof ContactBody.Free free)) {
            return 0;
        }
        double cx = arm.y() * dz - arm.z() * dy;
        double cy = arm.z() * dx - arm.x() * dz;
        double cz = arm.x() * dy - arm.y() * dx;
        return form(free, cx, cy, cz, true);
    }

    /** {@code 1/2 m v.v + 1/2 omega . I omega}, with omega rotated onto model axes. Zero for a fixed body. */
    private static double kinetic(ContactBody body) {
        if (!(body instanceof ContactBody.Free free)) {
            return 0;
        }
        WorldVector v = free.linearVelocity();
        WorldVector w = free.angularVelocity();
        return 0.5 * free.massKg() * v.dot(v) + 0.5 * form(free, w.x(), w.y(), w.z(), false);
    }

    /**
     * {@code x_m . I x_m} or {@code x_m . I^-1 x_m} for a world vector x, where {@code x_m = R^-1 x}. The rotation is
     * {@link Rotation#unrotate}'s, inlined so the hot path allocates nothing; the inverse is the adjugate of
     * {@link InertiaTensor#inverseTimes}, over the determinant.
     */
    private static double form(ContactBody.Free free, double x, double y, double z, boolean inverse) {
        Rotation q = free.axes();
        double qx = q.x();
        double qy = q.y();
        double qz = q.z();
        double qw = q.w();
        double cx = -qy * z + qz * y;
        double cy = -qz * x + qx * z;
        double cz = -qx * y + qy * x;
        double ccx = -qy * cz + qz * cy;
        double ccy = -qz * cx + qx * cz;
        double ccz = -qx * cy + qy * cx;
        double mx = x + 2.0 * (qw * cx + ccx);
        double my = y + 2.0 * (qw * cy + ccy);
        double mz = z + 2.0 * (qw * cz + ccz);
        InertiaTensor t = free.inertiaInModel();
        double a = t.ixx();
        double b = t.ixy();
        double c = t.ixz();
        double d = t.iyx();
        double e = t.iyy();
        double f = t.iyz();
        double g = t.izx();
        double h = t.izy();
        double i = t.izz();
        if (!inverse) {
            return mx * (a * mx + b * my + c * mz) + my * (d * mx + e * my + f * mz) + mz * (g * mx + h * my + i * mz);
        }
        double ox = (e * i - f * h) * mx + (c * h - b * i) * my + (b * f - c * e) * mz;
        double oy = (f * g - d * i) * mx + (a * i - c * g) * my + (c * d - a * f) * mz;
        double oz = (d * h - e * g) * mx + (b * g - a * h) * my + (a * e - b * d) * mz;
        return (mx * ox + my * oy + mz * oz) / t.determinant();
    }

    private static ContactTrace.Side side(ContactBody body, double inverseMass, WorldVector arm, WorldVector velocity,
            double compliance, WorldVector impulse) {
        if (body instanceof ContactBody.Free free) {
            return new ContactTrace.Side(ContactBody.Kind.FREE, free.frameVersion(), OptionalDouble.of(free.massKg()),
                    inverseMass, Optional.of(free.centreOfMass()), arm, velocity, compliance, impulse);
        }
        return new ContactTrace.Side(ContactBody.Kind.FIXED, 0, OptionalDouble.empty(), 0, Optional.empty(),
                WorldVector.ZERO, WorldVector.ZERO, 0, impulse);
    }
}
