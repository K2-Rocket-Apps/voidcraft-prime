package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * One event's contribution to a ship's shield bubble for one frame: where on the shell it started,
 * how far across the shell it has spread and may spread, and how bright it is.
 *
 * <p>The bubble is the whole field made visible for a moment. It never has a life of its own: every
 * bubble a client draws is the sum of these specs, and each spec comes from one committed shield
 * event on one region, so a bubble is only ever seen because a face took a hit, fell, or came back.
 *
 * <p>Distances across the shell are <em>fractions of the way round it</em> — 0 at the origin, 1 at
 * the point opposite — so the same spec spreads the same share of any ship's field whatever its size.
 *
 * @param kind what the event looks like on the shell
 * @param region the face the event is on
 * @param origin where it started, ship-local: the committed impact anchor
 * @param frontFraction how far round the shell the leading ring has travelled, {@code [0, 1]}
 * @param reachFraction the furthest this event lights the shell, {@code [0, 1]}; an impact never
 *     reaches 1, so a hit lights part of the bubble and not all of it
 * @param intensity overall brightness this frame, {@code [0, 1]}; a collapse's flicker is this value
 *     switching on and off
 * @param flare how bright the flash is at the point the shot met the bubble, {@code [0, 1]}: the
 *     hit itself, which flashes and dies faster than the glow it leaves
 * @param hotSpot how bright the bubble burns right where the shot met it, {@code [0, 1]}: a small
 *     concentrated patch far brighter than the thin field around it, lasting as long as the glow
 * @param originArgb the colour at the origin: the event's severity
 * @param fieldArgb the colour across the rest of the lit shell: the field's own
 * @param source what struck the face: the weapon or contact behind the strongest hit this effect
 *     stands for, the one that brought the face down for a collapse; {@link ShieldHitSource#OTHER}
 *     for a recovery, a strain glow, or a hit nothing names
 * @param energy how hard that hit was, {@code [0, 1]}: its absorbed energy on
 *     {@link ShieldHitEnergyScale}'s logarithmic scale, which spreads the game's real weapons out
 *     (a handheld phaser at 0, a class-1 beam near 0.22, a torpedo near 0.58, a supercapital spinal
 *     near 1); 0 for a recovery or a strain glow, which no hit drives
 */
public record ShieldBubbleSpec(
        Kind kind,
        ShieldRegion region,
        ModelPoint origin,
        double frontFraction,
        double reachFraction,
        double intensity,
        double flare,
        double hotSpot,
        int originArgb,
        int fieldArgb,
        ShieldHitSource source,
        double energy) {

    /** What an event looks like on the shell. */
    public enum Kind {
        /** A hit the field absorbed: a ring spreading from the impact, part of the way round. */
        IMPACT,
        /** A face falling: the whole shell flickers on and off, burning on the face that fell. */
        COLLAPSE,
        /** A face coming back: the shell re-forms outward from that face. */
        RECOVERY,
        /** A face under sustained load: a dim glow over it that breathes with the strain. */
        STRAIN
    }

    /**
     * A spec with no named source: {@link ShieldHitSource#OTHER}, its energy taken from its
     * intensity. Kept so code that predates the source and energy reads the same.
     */
    public ShieldBubbleSpec(
            Kind kind,
            ShieldRegion region,
            ModelPoint origin,
            double frontFraction,
            double reachFraction,
            double intensity,
            double flare,
            double hotSpot,
            int originArgb,
            int fieldArgb) {
        this(
                kind,
                region,
                origin,
                frontFraction,
                reachFraction,
                intensity,
                flare,
                hotSpot,
                originArgb,
                fieldArgb,
                ShieldHitSource.OTHER,
                intensity);
    }

    public ShieldBubbleSpec {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(origin, "origin");
        requireUnit(frontFraction, "front");
        requireUnit(reachFraction, "reach");
        requireUnit(intensity, "intensity");
        requireUnit(flare, "flare");
        requireUnit(hotSpot, "hot spot");
        requireUnit(energy, "energy");
        if ((kind == Kind.IMPACT || kind == Kind.STRAIN) && reachFraction >= 1.0) {
            throw new IllegalArgumentException(kind + " lights part of the shell, never all of it");
        }
    }

    private static void requireUnit(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            throw new IllegalArgumentException(what + " must be in [0, 1], got " + value);
        }
    }
}
