package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionStepRing.Body;
import dev.voidcraft.model.collision.ContactBody;
import dev.voidcraft.model.collision.ContactInput;
import dev.voidcraft.model.collision.ContactMath;
import dev.voidcraft.model.collision.ContactSolution;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** First-step material resistance. Only immutable geometry crosses to the physics callback. */
final class YieldContact {
    record Face(BlockCell a, BlockCell b, double force) { }
    record Load(Body a, Body b, WorldPoint at, WorldVector onA) { }

    /** One forecast can bear once. Re-sweep at the actual substep, never apply at the forecast pose. */
    record Plan(Body a, Body b, List<Face> faces, double speedLimit, AtomicBoolean claimed) {
        Plan(Body a, Body b, List<Face> faces) {
            this(a, b, faces, dev.voidcraft.model.collision.CollisionCaps.SPEED_CEILING);
        }

        Plan(Body a, Body b, List<Face> faces, double speedLimit) {
            this(a, b, List.copyOf(faces), speedLimit, new AtomicBoolean());
        }

        Optional<Load> solve(List<Body> now) {
            if (claimed.get() || faces.isEmpty()) { return Optional.empty(); }
            var left = current(a, b, now, claimed);
            var right = b == null ? null : current(b, a, now, claimed);
            if (left == null || b != null && right == null) { return Optional.empty(); }
            var first = motion(left);
            var other = right != null ? motion(right) : ground(first.start());
            WorldVector relative = first.travel().minus(other.travel());
            CollisionSweep.Result hit = null;
            WorldPoint centre = null;
            double force = 0;
            for (var face : faces) {
                var sweep = CollisionSweep.first(first, BlockRegion.of(face.a), other, BlockRegion.of(face.b));
                if (sweep.status() != CollisionSweep.Status.HIT) { continue; }
                // A glancing pair can lose lateral overlap while other faces are still loaded.
                // Weight both the integrated load and its lever by the stroke each face actually sees.
                double weight = face.force * strokeShare(sweep, relative, first, other);
                if (!(weight > 0)) { continue; }
                if (hit == null || sweep.fraction() < hit.fraction() - 1e-6) {
                    hit = sweep;
                    centre = sweep.point();
                    force = weight;
                } else if (Math.abs(hit.fraction() - sweep.fraction()) <= 1e-6
                        && hit.normal().dot(sweep.normal()) > .999) {
                    force += weight;
                    centre = centre.plus(sweep.point().minus(centre).scaled(weight / force));
                }
            }
            if (hit == null) { return Optional.empty(); }
            var input = ContactInput.of(body(left), body(right), centre, hit.normal(), 0,
                    left.sample().callback());
            if (!(ContactMath.solve(input) instanceof ContactSolution.Solved solved)) { return Optional.empty(); }
            double speed = solved.trace().closingSpeed();
            double mass = solved.trace().effectiveNormalMassKg();
            // No more than one metre of material exists in a voxel. Do not apply enough
            // resistance before the time of impact to prevent reaching the loaded surface.
            double remaining = 1 - hit.fraction();
            double stroke = Math.min(1, speed * left.deltaSeconds() * remaining);
            double j = Math.min(mass * speed * remaining, impulse(mass, speed, force, stroke));
            if (!(j > 0 && speed <= speedLimit) || !claimed.compareAndSet(false, true)) { return Optional.empty(); }
            return Optional.of(new Load(left, right, centre, hit.normal().scaled(j)));
        }
    }

    private static double strokeShare(CollisionSweep.Result sweep, WorldVector relative,
            CollisionSweep.Motion a, CollisionSweep.Motion b) {
        if (sweep.exitBound() >= 1) { return 1; }
        var armA = sweep.point().minus(a.start().toWorld(a.pivot()));
        var armB = sweep.point().minus(b.start().toWorld(b.pivot()));
        double normalTravel = -relative.plus(a.spin().cross(armA)).minus(b.spin().cross(armB)).dot(sweep.normal());
        double full = Math.min(1, normalTravel * (1 - sweep.fraction()));
        if (!(full > 0)) { return 0; }
        // Apply the single-voxel cap before taking the ratio. A fast crossing can still traverse
        // a whole layer even if the two cubes separate before the callback ends.
        return Math.min(1, normalTravel * (sweep.exitBound() - sweep.fraction())) / full;
    }

    private static Body current(Body wanted, Body peer, List<Body> now, AtomicBoolean claimed) {
        var before = wanted.sample();
        for (var candidate : now) {
            var sample = candidate.sample();
            if (!sample.kinematics().ship().equals(before.kinematics().ship())) { continue; }
            // A stale forecast can outlive a brief claim. Retire it even if this body is frozen
            // or the other participant is unavailable for this particular callback.
            if (peer == null ? candidate.ownership().terrain()
                    : candidate.ownership().peers().contains(peer.sample().kinematics().ship())) {
                claimed.set(true);
                return null;
            }
            long age = sample.capturedNanos() - before.capturedNanos();
            if (age < 0 || age > 200_000_000L || candidate.loadFreeze() || candidate.unmodelledForces()
                    || candidate.motionGeneration() != wanted.motionGeneration()
                    || candidate.fixed() != wanted.fixed()
                    || !before.actuatorGeneration().equals(sample.actuatorGeneration())
                    || !before.kinematics().frame().dimension().equals(sample.kinematics().frame().dimension())
                    || !before.kinematics().mass().equals(sample.kinematics().mass())
                    || !before.kinematics().momentOfInertia().equals(sample.kinematics().momentOfInertia())) {
                return null;
            }
            return candidate;
        }
        return null;
    }

    private static ContactBody body(Body b) {
        return b == null || b.fixed() ? new ContactBody.Fixed()
                : ContactBody.Free.of(b.sample().kinematics(), b.sample().frameVersion());
    }

    private static CollisionSweep.Motion motion(Body body) {
        var k = body.sample().kinematics();
        double dt = body.fixed() ? 0 : body.deltaSeconds();
        return new CollisionSweep.Motion(k.frame(), k.mass().centreOfMassInModel(),
                k.linearVelocityMetresPerSecond().scaled(dt), k.angularVelocityRadiansPerSecond().scaled(dt));
    }

    private static CollisionSweep.Motion ground(ShipFrame pose) {
        var frame = new ShipFrame(pose.dimension(), ModelPoint.ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1);
        return new CollisionSweep.Motion(frame, ModelPoint.ORIGIN, WorldVector.ZERO, WorldVector.ZERO);
    }

    private YieldContact() { }

    /**
     * Solve W = J u - J²/(2m) on the dissipative (approaching) root. The rationalized form
     * stays accurate when one fitting yields under a very massive hull. No restitution here:
     * the native nonpenetration constraint still sees the remaining momentum.
     */
    static double impulse(double mass, double closing, double force, double stroke) {
        if (!(mass > 0 && force > 0 && stroke > 0 && closing > 0 && closing * closing > 2 * 9.80665 * .25)
                || !Double.isFinite(mass * closing * closing) || !Double.isFinite(force * stroke)) {
            return 0;
        }
        double energy = mass * closing * closing / 2;
        double work = Math.min(energy, force * stroke);
        double residual = closing * Math.sqrt(Math.max(0, 1 - work / energy));
        return 2 * work / (closing + residual);
    }
}
