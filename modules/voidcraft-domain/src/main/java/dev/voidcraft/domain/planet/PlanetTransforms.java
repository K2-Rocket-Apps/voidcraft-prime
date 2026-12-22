package dev.voidcraft.domain.planet;

import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * Pure body/chart conversions for Issue #39. Only the reference point uses the radial projection; a hull is a rigid,
 * unit-scale object. Automatic orbital assistance is a separately named choice of velocity, never a hidden impulse.
 */
public final class PlanetTransforms {
    private static final double TICKS_PER_SECOND = 20;

    private PlanetTransforms() { }

    /** Subtract orbit/spin carry, then apply the radial projection's Jacobian to the point velocity. */
    public static SurfaceMotion toSurface(PlanetBinding binding, BodyFrame body, Motion motion) {
        return project(binding, body, motion, VelocityPolicy.COORDINATE_DERIVATIVE);
    }

    /** Inverse mathematical derivative at this body tick, including orbit/spin carry exactly once. */
    public static Motion toSpace(PlanetBinding binding, BodyFrame body, SurfaceMotion surface) {
        requirePolicy(surface, VelocityPolicy.COORDINATE_DERIVATIVE);
        return unproject(binding, body, surface);
    }

    /**
     * Choose the incoming pilot's speed as the relative speed, rotated into the chart without projection distortion.
     * The authoritative approach state supplies alreadyAssisted; a repeated capture is refused, not another impulse.
     */
    public static SurfaceMotion captureAssisted(PlanetBinding binding, BodyFrame body, Motion pilot,
            boolean alreadyAssisted) {
        if (alreadyAssisted) {
            throw new IllegalArgumentException("approach is already assisted");
        }
        return project(binding, body, pilot, VelocityPolicy.ASSISTED_PILOT);
    }

    /** Release the pilot's relative velocity onto current world axes, without inheriting orbital/spin carry. */
    public static Motion releaseAssisted(PlanetBinding binding, BodyFrame body, SurfaceMotion pilot) {
        requirePolicy(pilot, VelocityPolicy.ASSISTED_PILOT);
        return unproject(binding, body, pilot);
    }

    /**
     * A recorded pose for a hull whose centre of mass has moved since, because a block of hers changed.
     *
     * @param recorded the pose as recorded
     * @param anchor her centre of mass now
     * @return the same pose of every block of hers, anchored there
     */
    public static Motion anchoredAt(Motion recorded, ModelPoint anchor) {
        ShipFrame frame = recorded.frame();
        return anchor.equals(frame.modelAnchor()) ? recorded : new Motion(new ShipFrame(frame.dimension(), anchor,
                frame.toWorld(anchor), frame.rotation(), frame.scale()), recorded.linearVelocity(),
                recorded.angularVelocity());
    }

    /** Re-evaluate an assisted ship in space at the current body tick, adding carry once to its relative state. */
    public static Motion carryAssisted(PlanetBinding binding, BodyFrame body, SurfaceMotion pilot) {
        Motion relative = releaseAssisted(binding, body, pilot);
        WorldVector offset = relative.frame().worldAnchor().minus(body.centre());
        return new Motion(relative.frame(), relative.linearVelocity().plus(body.linearVelocity())
                .plus(body.angularVelocity().cross(offset)), relative.angularVelocity().plus(body.angularVelocity()));
    }

    /** Materialize a chart pose in its named surface world. Does not load or mutate anything. */
    public static ShipFrame surfaceFrame(PlanetBinding binding, SurfaceMotion surface) {
        binding.requireAddress(surface.address());
        requireHeight(binding, surface.height());
        WorldPoint centre = binding.chartCentre(surface.address().face());
        WorldPoint at = centre.plus(new WorldVector(surface.address().u(), surface.height(), surface.address().v()));
        return new ShipFrame(binding.surface(), surface.modelAnchor(), at, surface.rotation(), 1);
    }

    /** Body-relative position at this exact sampled pose; the vector's components are body axes. */
    public static WorldVector bodyPoint(BodyFrame body, WorldPoint world) {
        return unrotate(body.rotation(), world.minus(body.centre()));
    }

    /**
     * As {@link #bodyPoint(BodyFrame, WorldPoint)}, at the binding's surface scale: a body drawn smaller in space than
     * its surface (ADR-0176 D5a, Luna) has every space offset multiplied by surface over drawn half-extent, so heights,
     * bands and charts are the surface's. For every body drawn at its surface size the scale is 1.
     */
    public static WorldVector bodyPoint(PlanetBinding binding, BodyFrame body, WorldPoint world) {
        return bodyPoint(body, world).scaled(1 / spaceScale(binding));
    }

    /** @return drawn half-extent over surface half-extent: 1 except for a body drawn smaller in space (Luna) */
    public static double spaceScale(PlanetBinding binding) {
        return dev.voidcraft.model.planet.PlanetProfiles.byBody(binding.body())
                .map(p -> p.drawnRadius() / binding.radiusMetres()).orElse(1.0);
    }

    /** Canonical address, independent of the approach controller's hysteretic preparation face. */
    public static PlanetAddress addressOf(PlanetBinding binding, WorldVector bodyPoint) {
        CubeFace face = CubeFace.of(bodyPoint);
        double m = bodyPoint.dot(face.normal());
        return new PlanetAddress(binding.body(), binding.revision(), face,
                bodyPoint.dot(face.u()) / m * binding.radiusMetres(),
                bodyPoint.dot(face.v()) / m * binding.radiusMetres());
    }

    private static SurfaceMotion project(PlanetBinding binding, BodyFrame body, Motion motion, VelocityPolicy policy) {
        requireBody(binding, body);
        if (!motion.frame().dimension().equals(body.dimension()) || !motion.frame().isUnitScale()) {
            throw new IllegalArgumentException("planet transform requires a unit-scale ship in the body's dimension");
        }
        WorldVector offset = motion.frame().worldAnchor().minus(body.centre());
        double scale = spaceScale(binding);
        WorldVector b = unrotate(body.rotation(), offset).scaled(1 / scale);
        PlanetAddress address = addressOf(binding, b);
        CubeFace face = address.face();
        double m = b.dot(face.normal());
        boolean derivative = policy == VelocityPolicy.COORDINATE_DERIVATIVE;
        WorldVector velocity = motion.linearVelocity();
        WorldVector angular = motion.angularVelocity();
        if (derivative) {
            velocity = velocity.minus(body.linearVelocity()).minus(body.angularVelocity().cross(offset));
            angular = angular.minus(body.angularVelocity());
        }
        WorldVector db = unrotate(body.rotation(), velocity);
        WorldVector chartVelocity = chartVector(face, db);
        if (derivative) {
            db = db.scaled(1 / scale); // the coordinate derivative is of the surface-scale point; a pilot's is not
            double dh = db.dot(face.normal());
            chartVelocity = new WorldVector(binding.radiusMetres() / m
                    * (db.dot(face.u()) - b.dot(face.u()) / m * dh), dh,
                    binding.radiusMetres() / m * (db.dot(face.v()) - b.dot(face.v()) / m * dh));
        }
        Rotation shipToChart = compose(inverse(chartToBody(face)), compose(inverse(body.rotation()),
                motion.frame().rotation()));
        return new SurfaceMotion(address, m - binding.radiusMetres(), motion.frame().modelAnchor(), shipToChart,
                chartVelocity, chartVector(face, unrotate(body.rotation(), angular)), policy);
    }

    private static Motion unproject(PlanetBinding binding, BodyFrame body, SurfaceMotion surface) {
        requireBody(binding, body);
        binding.requireAddress(surface.address());
        double m = requireHeight(binding, surface.height());
        double radius = binding.radiusMetres();
        CubeFace face = surface.address().face();
        WorldVector radial = face.normal().plus(face.u().scaled(surface.address().u() / radius))
                .plus(face.v().scaled(surface.address().v() / radius));
        double scale = spaceScale(binding);
        WorldVector offset = rotate(body.rotation(), radial.scaled(m * scale));
        WorldVector db;
        boolean derivative = surface.policy() == VelocityPolicy.COORDINATE_DERIVATIVE;
        if (derivative) {
            WorldVector ds = surface.linearVelocity();
            db = radial.scaled(ds.y()).plus(face.u().scaled(ds.x() * m / radius))
                    .plus(face.v().scaled(ds.z() * m / radius)).scaled(scale);
        } else {
            db = bodyVector(face, surface.linearVelocity());
        }
        WorldVector velocity = rotate(body.rotation(), db);
        WorldVector angular = rotate(body.rotation(), bodyVector(face, surface.angularVelocity()));
        if (derivative) {
            velocity = velocity.plus(body.linearVelocity()).plus(body.angularVelocity().cross(offset));
            angular = angular.plus(body.angularVelocity());
        }
        Rotation rotation = compose(body.rotation(), compose(chartToBody(face), surface.rotation()));
        ShipFrame frame = new ShipFrame(body.dimension(), surface.modelAnchor(),
                body.centre().plus(offset), rotation, 1);
        return new Motion(frame, velocity, angular);
    }

    /**
     * Analytic circular-orbit derivative in world metres/second, plus the parent's world velocity. The phase follows
     * CelestialEphemeris.positionAt exactly; metre rounding of positions must never become a velocity estimate.
     */
    public static WorldVector orbitVelocity(OrbitElements orbit, long tick, long metresPerWorldMetre,
            WorldVector parentVelocity) {
        Objects.requireNonNull(orbit, "orbit");
        Objects.requireNonNull(parentVelocity, "parentVelocity");
        if (metresPerWorldMetre < 1) {
            throw new IllegalArgumentException("orbit world scale must be positive");
        }
        long phase = Math.floorMod(tick + orbit.phaseTicksAtEpoch(), orbit.periodTicks());
        double angle = 2 * StrictMath.PI * ((double) phase / orbit.periodTicks());
        double speed = ((double) orbit.radiusMetres() / metresPerWorldMetre)
                * (2 * StrictMath.PI * TICKS_PER_SECOND / orbit.periodTicks());
        double x = -speed * StrictMath.sin(angle);
        double z = speed * StrictMath.cos(angle);
        double inclination = orbit.inclinationMilliradians() / 1_000.0;
        double node = orbit.ascendingNodeMilliradians() / 1_000.0;
        double tiltedZ = z * StrictMath.cos(inclination);
        return parentVelocity.plus(new WorldVector(x * StrictMath.cos(node) + tiltedZ * StrictMath.sin(node),
                -z * StrictMath.sin(inclination), -x * StrictMath.sin(node) + tiltedZ * StrictMath.cos(node)));
    }

    /** The server equivalent of the sky's tilt-then-local-Y spin, before presentation quantisation. */
    public static BodyFrame spinningFrame(CelestialKey key, DimensionKey dimension, long tick, WorldPoint centre,
            WorldVector linearVelocity, BodyLook look) {
        double tilt = look.axialTiltMilliradians() / 1_000.0;
        double spin = 0;
        double rate = 0;
        long period = look.rotationPeriodTicks();
        if (period > 0) {
            spin = 2 * Math.PI * (look.rotationPhaseTicks() % period) / period
                    + 2 * Math.PI * Math.floorMod(tick, period) / period;
            rate = 2 * Math.PI * TICKS_PER_SECOND / period;
        }
        Rotation orientation = compose(Rotation.ofAxisAngle(1, 0, 0, tilt), Rotation.ofAxisAngle(0, 1, 0, spin));
        WorldVector omega = new WorldVector(0, Math.cos(tilt), Math.sin(tilt)).scaled(rate);
        return new BodyFrame(key, dimension, tick, centre, orientation, linearVelocity, omega);
    }

    private static void requireBody(PlanetBinding binding, BodyFrame body) {
        if (!binding.body().equals(body.body()) || binding.surface().equals(body.dimension())) {
            throw new IllegalArgumentException("body frame does not match the planet's space/surface binding");
        }
    }

    private static double requireHeight(PlanetBinding binding, double height) {
        double m = binding.radiusMetres() + height;
        if (!Double.isFinite(m) || m <= 0) {
            throw new IllegalArgumentException("surface height reaches or passes the body-centre singularity");
        }
        return m;
    }

    private static void requirePolicy(SurfaceMotion surface, VelocityPolicy policy) {
        if (surface.policy() != policy) {
            throw new IllegalArgumentException("expected velocity policy " + policy + ", got " + surface.policy());
        }
    }

    private static WorldVector chartVector(CubeFace face, WorldVector body) {
        return new WorldVector(body.dot(face.u()), body.dot(face.normal()), body.dot(face.v()));
    }

    private static WorldVector bodyVector(CubeFace face, WorldVector chart) {
        return face.u().scaled(chart.x()).plus(face.normal().scaled(chart.y())).plus(face.v().scaled(chart.z()));
    }

    private static WorldVector rotate(Rotation rotation, WorldVector body) {
        return rotation.rotate(new ModelVector(body.x(), body.y(), body.z()));
    }

    private static WorldVector unrotate(Rotation rotation, WorldVector world) {
        ModelVector body = rotation.unrotate(world);
        return new WorldVector(body.x(), body.y(), body.z());
    }

    private static Rotation chartToBody(CubeFace face) {
        return switch (face) {
            case POS_X -> new Rotation(-0.5, -0.5, -0.5, 0.5);
            case NEG_X -> new Rotation(0.5, -0.5, 0.5, 0.5);
            case POS_Y -> Rotation.IDENTITY;
            case NEG_Y -> new Rotation(1, 0, 0, 0);
            case POS_Z -> Rotation.ofAxisAngle(1, 0, 0, Math.PI / 2);
            case NEG_Z -> Rotation.ofAxisAngle(1, 0, 0, -Math.PI / 2);
        };
    }

    private static Rotation inverse(Rotation rotation) {
        return new Rotation(-rotation.x(), -rotation.y(), -rotation.z(), rotation.w());
    }

    /** Apply right first, then left. Private to this explicitly named frame-conversion boundary. */
    private static Rotation compose(Rotation left, Rotation right) {
        return Rotation.normalized(
                left.w() * right.x() + left.x() * right.w() + left.y() * right.z() - left.z() * right.y(),
                left.w() * right.y() - left.x() * right.z() + left.y() * right.w() + left.z() * right.x(),
                left.w() * right.z() + left.x() * right.y() - left.y() * right.x() + left.z() * right.w(),
                left.w() * right.w() - left.x() * right.x() - left.y() * right.y() - left.z() * right.z());
    }
}
