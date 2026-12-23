package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.Coast;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Bodies that coast: nobody steps them, their place follows from where they began to coast, their speed and the time.
 *
 * <p>A body may coast when nothing pushes it, it does not touch the ground, its crash is over, the caller says that
 * nobody is near, and its way is clear for the next {@link #AHEAD} seconds. Once a second its way is looked at again.
 * That is for other bodies that are not stepped either; one that is awake is tested against it in every step, as
 * against a body at rest. Bodies that touch or hang on each other and move as one coast as one, for they may never come
 * apart.
 */
final class Coasts {

    /** How far ahead the way of a body has to be clear, in seconds. */
    static final double AHEAD = 2.0;
    /** Steps between two looks at it. */
    static final int LOOK = RegionConfig.STEPS_PER_SECOND;
    /** With more places than this to look at on the way of two bodies, they may touch. They soon part or meet. */
    private static final int MOST_PLACES = 240;
    /** Bodies of one clump move as one when no block of them moves faster against the rest, in m/s. */
    private static final double AS_ONE = 0.01;

    private Coasts() {
    }

    /** How a body flies on that nothing holds: straight, and turning about the axis it has. */
    static Coast alone(EngineBody body) {
        return new Coast(body.motion(), centre(body), body.motion().velocity(), 0, LOOK);
    }

    /**
     * How bodies fly on that touch or hang on each other, or nothing when they still move against each other.
     *
     * @param loose whether two of them have no hook between them. Then they may only turn so slowly that it would not
     *              pull them apart in the two seconds after which a crash is over
     */
    static Optional<List<Coast>> together(List<EngineBody> bodies, boolean loose) {
        if (bodies.size() == 1) {
            return Optional.of(List.of(alone(bodies.get(0))));
        }
        WorldPoint first = centre(bodies.get(0));
        WorldVector place = WorldVector.ZERO;
        WorldVector push = WorldVector.ZERO;
        double kilograms = 0.0;
        for (EngineBody body : bodies) {
            double mass = body.mass().kilograms();
            kilograms += mass;
            place = place.plus(centre(body).minus(first).scaled(mass));
            push = push.plus(body.motion().velocity().scaled(mass));
        }
        WorldPoint middle = first.plus(place.scaled(1.0 / kilograms));
        WorldVector speed = push.scaled(1.0 / kilograms);
        double[] all = new double[9];
        WorldVector turning = WorldVector.ZERO;
        for (EngineBody body : bodies) {
            double mass = body.mass().kilograms();
            WorldVector arm = centre(body).minus(middle);
            double[] r = new double[9];
            Vec.matrix(body.motion().rotation(), r);
            double[] own = Vec.inertia(r, body.mass());
            WorldVector spin = body.motion().spin();
            turning = turning.plus(times(own, spin))
                    .plus(arm.cross(body.motion().velocity().minus(speed)).scaled(mass));
            double[] at = {arm.x(), arm.y(), arm.z()};
            for (int row = 0; row < 3; row++) {
                for (int column = 0; column < 3; column++) {
                    all[3 * row + column] += own[3 * row + column] + mass * ((row == column ? arm.dot(arm) : 0.0)
                            - at[row] * at[column]);
                }
            }
        }
        WorldVector spin = times(Vec.inverse(all), turning);
        List<Coast> coasts = new ArrayList<>();
        for (EngineBody body : bodies) {
            WorldVector velocity = speed.plus(spin.cross(centre(body).minus(middle)));
            BodyMotion now = body.motion();
            double outwards = spin.dot(spin) * (centre(body).minus(middle).length() + radius(body, List.of()));
            if (loose && outwards * WorkShares.OVER * RegionConfig.STEP > AS_ONE) {
                return Optional.empty();
            }
            // The speeds are those of the middle of the last step. One that turns has turned on for half a step since.
            double behind = 0.5 * RegionConfig.STEP * outwards;
            if (velocity.minus(now.velocity()).length() + spin.minus(now.spin()).length() * radius(body, List.of())
                    > AS_ONE + behind) {
                return Optional.empty();
            }
            coasts.add(new Coast(new BodyMotion(now.pivot(), now.rotation(), velocity, spin), middle, speed, 0, LOOK));
        }
        return Optional.of(coasts);
    }

    private static WorldVector times(double[] m, WorldVector v) {
        return new WorldVector(m[0] * v.x() + m[1] * v.y() + m[2] * v.z(), m[3] * v.x() + m[4] * v.y() + m[5] * v.z(),
                m[6] * v.x() + m[7] * v.y() + m[8] * v.z());
    }

    private static WorldPoint centre(EngineBody body) {
        return body.motion().toRegion(body.mass().centre());
    }

    /** How far the farthest corner of a body and of the shields round it is from its centre. */
    private static double radius(EngineBody body, List<Shield> shields) {
        double[] centre = {body.mass().centre().x(), body.mass().centre().y(), body.mass().centre().z()};
        double squared = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            double most = Math.max(body.end(axis) - centre[axis], centre[axis] - body.low(axis));
            for (Shield shield : shields) {
                most = Math.max(most, Math.max(shield.high[axis] - centre[axis], centre[axis] - shield.low[axis]));
            }
            squared += most * most;
        }
        return Math.sqrt(squared);
    }

    /** Where a body that coasts is, some seconds after its last step. */
    private static BodyMotion after(Coast coast, BodyMass mass, double seconds) {
        double time = coast.steps() * RegionConfig.STEP + seconds;
        BodyMotion from = coast.from();
        WorldVector arm = from.toRegion(mass.centre()).minus(coast.middle());
        Rotation turned = FreeMotion.rotate(from.rotation(), from.spin(), time);
        WorldVector now = FreeMotion.rotate(Rotation.IDENTITY, from.spin(), time)
                .rotate(new ModelVector(arm.x(), arm.y(), arm.z()));
        WorldVector own = turned.rotate(new ModelVector(mass.centre().x(), mass.centre().y(), mass.centre().z()));
        return new BodyMotion(coast.middle().plus(coast.speed().scaled(time)).plus(now).plus(own.scaled(-1.0)), turned,
                coast.speed().plus(from.spin().cross(now)), from.spin());
    }

    /** Takes a body that coasts to the end of the step. */
    static void step(EngineBody body) {
        Coast coast = body.coast().orElseThrow();
        Coast next = coast.later(coast.steps() + 1, (coast.untilLook() == 0 ? LOOK : coast.untilLook()) - 1);
        body.coasted(after(next, body.mass(), 0.0), next);
    }

    /** Something came to lie still, or the ground changed: whoever coasts looks at the way again in the next step. */
    static void lookNow(Collection<EngineBody> bodies) {
        for (EngineBody body : bodies) {
            body.coast().ifPresent(coast -> body.coasted(body.motion(), coast.later(coast.steps(), 0)));
        }
    }

    /** What a body may sweep in the time that is looked ahead. */
    static final class Way {

        private final EngineBody body;
        private final Outside outside;
        /** How it flies when nothing holds or pushes it, or null when something does. */
        private final Coast coast;
        private final WorldPoint middle;
        private final WorldVector speed;
        private final double radius;
        private final Reach box;

        /**
         * @param shields what is round it; nobody coasts who has shields
         * @param coast   how it is going to coast, or null when it does not
         */
        Way(EngineBody body, List<Shield> shields, Outside outside, Coast coast) {
            this.body = body;
            this.outside = outside;
            this.coast = body.fixed() || outside.pushes() ? null
                    : coast != null ? coast : body.coast().orElseGet(() -> alone(body));
            WorldPoint centre = centre(body);
            if (this.coast == null) {
                this.middle = centre;
                this.speed = body.fixed() ? WorldVector.ZERO : body.motion().velocity();
                this.radius = radius(body, shields);
            } else {
                this.middle = this.coast.middle().plus(this.coast.speed().scaled(
                        this.coast.steps() * RegionConfig.STEP));
                this.speed = this.coast.speed();
                this.radius = radius(body, shields) + centre.minus(middle).length();
            }
            boolean straight = this.coast == null
                    || this.coast.from().toRegion(body.mass().centre()).equals(this.coast.middle());
            this.box = straight ? Reach.of(body, shields, outside, AHEAD, true)
                    : Reach.ball(middle, radius, speed.scaled(AHEAD));
        }

        BodyMotion at(double seconds) {
            if (body.fixed() || seconds == 0.0) {
                return body.motion();
            }
            return coast != null ? after(coast, body.mass(), seconds)
                    : new FreeMotion(body.motion(), body.mass(), seconds, outside, true).finish();
        }

        boolean near(GroundCells ground) {
            return box.near(ground);
        }

        /** Whether two bodies stay apart, by boxes and balls round them. False says nothing yet. */
        boolean clearOf(Way other) {
            if (!box.meets(other.box)) {
                return true;
            }
            if (outside.pushes() || other.outside.pushes()) {
                return false;
            }
            WorldVector apart = other.middle.minus(middle);
            WorldVector closing = other.speed.minus(speed);
            double squared = closing.dot(closing);
            double when = squared == 0.0 ? 0.0 : Math.max(0.0, Math.min(AHEAD, -apart.dot(closing) / squared));
            WorldVector nearest = apart.plus(closing.scaled(when));
            double both = radius + other.radius;
            return nearest.dot(nearest) > both * both;
        }

        /** How fast the skin of the body moves at most besides its speed. */
        private double turning() {
            return body.fixed() ? 0.0 : body.motion().spin().length() * radius;
        }

        /**
         * At how many places on their way two bodies have to be looked at, or -1 when there are too many. The other one
         * is null for the ground.
         */
        int places(Way other) {
            double fast = other == null ? speed.length() + turning()
                    : other.speed.minus(speed).length() + turning() + other.turning();
            double places = Math.ceil(fast * AHEAD / GroupStep.TRAVEL);
            return places > MOST_PLACES ? -1 : (int) places;
        }
    }
}
