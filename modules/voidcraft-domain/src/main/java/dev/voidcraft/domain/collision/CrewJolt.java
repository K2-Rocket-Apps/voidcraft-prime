package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.gravity.DamperCapacity;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Objects;

/**
 * Issue #681 (D5, ADR-0079 Amendment 5): what a collision pulse does to one crew member, the one place the gravity
 * hold is allowed to leak. Pure: no player, no clock.
 *
 * <p>The input is the measured change of the hull's velocity over the pulse at the crew member's position, on her own
 * model axes: the centre's change plus the change of spin crossed with the lever arm. Never speed alone, never damage.
 * The damper serving that position takes what it can ({@link DamperCapacity#absorb}); what is left is the felt pulse.
 * Posture scales it (restrained in a seat feels least, weightless with no field feels most), and so does its direction:
 * a standing crew member takes a pulse along the deck's normal in the legs, and one across the deck off their feet.
 * The scaled pulse picks a tier: nothing, a camera jolt, a stagger, a knockdown or an injury.
 */
public final class CrewJolt {

    /** What a crew member's posture does to a pulse. */
    public enum Posture {
        /** In a command seat or console chair (ADR-0129): restrained. */
        SEATED,
        /** Standing, held to the deck by a gravity field. */
        STANDING,
        /** No field holds them: aboard, but weightless. */
        WEIGHTLESS
    }

    /** What a pulse does, mildest first. */
    public enum Tier { NONE, JOLT, STAGGER, KNOCKDOWN, INJURY }

    /**
     * The owner-tunable rules (D-09). Thresholds are felt velocity change after posture and direction, m/s.
     *
     * @param jolt the least felt pulse that shakes the camera
     * @param stagger the least that impairs movement briefly
     * @param knockdown the least that knocks a crew member down
     * @param injury the least that hurts
     * @param healthPerMetrePerSecond health lost per m/s above {@code injury}
     * @param maxHealth the most health one pulse may take
     * @param seated the factor a seat applies
     * @param weightless the factor no field applies
     * @param alongDeck the factor on the part of a standing crew member's pulse along the deck's normal
     * @param minimumPeak the least peak acceleration that is a pulse at all, m/s^2: a slow push never qualifies
     */
    public record Ratings(double jolt, double stagger, double knockdown, double injury,
            double healthPerMetrePerSecond, double maxHealth, double seated, double weightless, double alongDeck,
            double minimumPeak) {

        /** Placeholders, no tuning claimed: 0.5, 3, 8 and 15 m/s; 0.5 health a m/s, at most 12. */
        public static final Ratings DEFAULTS = new Ratings(0.5, 3.0, 8.0, 15.0, 0.5, 12.0, 0.35, 1.5, 0.6, 30.0);

        public Ratings {
            if (!(jolt > 0) || !(stagger > jolt) || !(knockdown > stagger) || !(injury > knockdown)) {
                throw new IllegalArgumentException("crew tiers must rise: jolt < stagger < knockdown < injury");
            }
            if (!(healthPerMetrePerSecond >= 0) || !(maxHealth >= 0) || !(seated > 0) || !(weightless > 0)
                    || !(alongDeck > 0) || !(minimumPeak >= 0)) {
                throw new IllegalArgumentException("crew factors must be positive");
            }
        }
    }

    /**
     * One pulse of one episode, measured on the hull.
     *
     * @param episode the episode
     * @param pulse its pulse ordinal
     * @param deltaVelocity the change of the centre of mass's velocity, model axes, m/s
     * @param deltaSpin the change of angular velocity, model axes, rad/s
     * @param centre the centre of mass, model coordinates
     * @param seconds the pulse's duration, above 0
     */
    public record Pulse(EpisodeId episode, long pulse, ModelVector deltaVelocity, ModelVector deltaSpin,
            ModelPoint centre, double seconds) {

        public Pulse {
            Objects.requireNonNull(episode, "episode");
            Objects.requireNonNull(deltaVelocity, "deltaVelocity");
            Objects.requireNonNull(deltaSpin, "deltaSpin");
            Objects.requireNonNull(centre, "centre");
            if (!(seconds > 0) || !Double.isFinite(seconds)) {
                throw new IllegalArgumentException("a pulse lasts a positive, finite time");
            }
        }

        /**
         * The pulse one hull took in a witnessed contact: her velocity and spin across the response, on her own axes.
         *
         * @param episode the episode
         * @param pulse its pulse ordinal
         * @param body the hull's side of the witness
         * @return the pulse, or empty when the samples are not consecutive in time
         */
        public static java.util.Optional<Pulse> of(EpisodeId episode, long pulse, CollisionWitness.Body body) {
            var before = body.beforeResponse();
            var after = body.after();
            long steps = after.callback() - before.callback();
            if (steps <= 0) {
                return java.util.Optional.empty();
            }
            ShipFrame frame = after.kinematics().frame();
            ModelVector dv = frame.toModel(after.kinematics().linearVelocityMetresPerSecond()
                    .minus(before.kinematics().linearVelocityMetresPerSecond()));
            ModelVector dw = frame.toModel(after.kinematics().angularVelocityRadiansPerSecond()
                    .minus(before.kinematics().angularVelocityRadiansPerSecond()));
            return java.util.Optional.of(new Pulse(episode, pulse, dv, dw,
                    after.kinematics().mass().centreOfMassInModel(), steps * GroundContactColumns.STEP_SECONDS));
        }

        /**
         * @param at a point aboard, model coordinates
         * @return the hull's change of velocity there: the centre's plus the spin's change crossed with the lever arm
         */
        public ModelVector deltaAt(ModelPoint at) {
            return deltaVelocity.plus(deltaSpin.cross(at.minus(centre)));
        }
    }

    /**
     * What one pulse did to one crew member.
     *
     * @param tier the tier it reached
     * @param felt the scaled felt pulse that chose it, m/s
     * @param absorbed what the damper took, m/s
     * @param health the health it takes, 0 below {@link Tier#INJURY}
     * @param direction the felt pulse's direction on the hull's axes (the way the crew member is thrown), or zero
     */
    public record Outcome(Tier tier, double felt, double absorbed, double health, ModelVector direction) {

        /** Nothing at all. */
        public static final Outcome NONE = new Outcome(Tier.NONE, 0, 0, 0, new ModelVector(0, 0, 0));
    }

    private CrewJolt() {
    }

    /**
     * @param pulse the measured pulse
     * @param at where the crew member stands, model coordinates
     * @param deckUp the deck's up on the hull's axes (the field's up), unit length or zero when weightless
     * @param posture their posture
     * @param damper the damper serving them, {@link DamperCapacity#NONE} when none does
     * @param headroom the damper's headroom, m/s
     * @param transientServed the share of the damper's transient the network served
     * @param ratings the rules
     * @return the outcome
     */
    public static Outcome assess(Pulse pulse, ModelPoint at, ModelVector deckUp, Posture posture,
            DamperCapacity damper, double headroom, double transientServed, Ratings ratings) {
        Objects.requireNonNull(damper, "damper");
        return assess(pulse, at, deckUp, posture, (size, peak) -> damper.absorb(size, peak, headroom,
                transientServed), ratings);
    }

    /** What a damper takes of the velocity change at one point; asked only for a pulse sharp enough to feel. */
    @FunctionalInterface
    public interface Absorber {

        /**
         * @param size the velocity change at the point, m/s
         * @param peak its peak acceleration, m/s^2
         * @return what was absorbed and what reached the crew
         */
        DamperCapacity.Absorption absorb(double size, double peak);
    }

    /**
     * As {@link #assess(Pulse, ModelPoint, ModelVector, Posture, DamperCapacity, double, double, Ratings)}, with the
     * damper's answer given by its owner (the {@link dev.voidcraft.domain.gravity.DamperBook} spends real headroom).
     *
     * @param pulse the measured pulse
     * @param at where the crew member stands, model coordinates
     * @param deckUp the deck's up on the hull's axes, unit length or zero when weightless
     * @param posture their posture
     * @param absorber the damper serving them
     * @param ratings the rules
     * @return the outcome
     */
    public static Outcome assess(Pulse pulse, ModelPoint at, ModelVector deckUp, Posture posture, Absorber absorber,
            Ratings ratings) {
        Objects.requireNonNull(absorber, "absorber");
        Objects.requireNonNull(pulse, "pulse");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(deckUp, "deckUp");
        Objects.requireNonNull(posture, "posture");
        Objects.requireNonNull(ratings, "ratings");
        ModelVector delta = pulse.deltaAt(at);
        double size = delta.length();
        if (!(size > 0) || !Double.isFinite(size)) {
            return Outcome.NONE;
        }
        double peak = size / pulse.seconds();
        if (peak < ratings.minimumPeak()) {
            return Outcome.NONE;
        }
        DamperCapacity.Absorption absorption = absorber.absorb(size, peak);
        // The crew member keeps going the way the hull was: thrown against the change of her velocity.
        ModelVector felt = delta.scaled(-absorption.felt() / size);
        double scaled = switch (posture) {
            case SEATED -> felt.length() * ratings.seated();
            case WEIGHTLESS -> felt.length() * ratings.weightless();
            case STANDING -> {
                double up = deckUp.length() > 1e-9 ? felt.dot(deckUp) / deckUp.length() : 0.0;
                ModelVector across = deckUp.length() > 1e-9 ? felt.minus(deckUp.scaled(up / deckUp.length()))
                        : felt;
                yield Math.hypot(across.length(), up * ratings.alongDeck());
            }
        };
        Tier tier = scaled >= ratings.injury() ? Tier.INJURY : scaled >= ratings.knockdown() ? Tier.KNOCKDOWN
                : scaled >= ratings.stagger() ? Tier.STAGGER : scaled >= ratings.jolt() ? Tier.JOLT : Tier.NONE;
        double health = tier == Tier.INJURY
                ? Math.min(ratings.maxHealth(), (scaled - ratings.injury()) * ratings.healthPerMetrePerSecond()) : 0;
        ModelVector direction = felt.length() > 1e-9 ? felt.scaled(1 / felt.length()) : new ModelVector(0, 0, 0);
        return new Outcome(tier, scaled, absorption.absorbed(), health, direction);
    }
}
