package dev.voidcraft.application.devcommand;

import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitEnergyScale;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * What {@code /voidcraftdev shield show} shows, and when: the schedule of one weapon's hit, or of every weapon's
 * in turn, on a ship's shield, so its look can be judged in game without flying a battle.
 *
 * <p>Pure: which steps a request names, the cue list they expand to, where on the field the caller's side is, and
 * a {@link Run} that hands each cue out on its tick. The server half sends, for each cue, the very packets a real
 * hit sends to the players a real hit reaches, and changes nothing else: no damage, no shield charge, no power and
 * no shield state.
 *
 * <p>A {@link Step#FALL} leaves a client drawing a collapsed, dark face until a recovery arrives, so a fall is
 * always followed by its {@link Step#RETURN}: {@link #stepsFor} adds it to a fall asked for alone, and
 * {@link Run#stop} hands it back when a show is stopped or replaced between the two.
 */
public final class ShieldShow {

    /** Ticks between the start of one step and the next: about four seconds. */
    public static final int SLOT_TICKS = 80;

    /** Ticks between two hits of a held weapon (beam, phaser, a grinding collision). */
    public static final int HELD_INTERVAL_TICKS = 5;

    /** How long a held weapon is held, ticks: about 1.4 s. */
    public static final int HELD_TICKS = 28;

    /** How many pellets of a flak burst reach the face. */
    public static final int FLAK_PELLETS = 5;

    /** Ticks between two flak pellets. */
    public static final int FLAK_INTERVAL_TICKS = 1;

    /** The word that shows every step. */
    public static final String ALL = "all";

    /** The word that ends a show. */
    public static final String STOP = "stop";

    /**
     * Where each flak pellet lands, along the face's two tangents from the aim, metres. The first is the aim, so
     * one flash marks the very spot the other weapons strike.
     */
    private static final double[][] PELLET_OFFSETS = {
        {0.0, 0.0}, {1.5, 0.8}, {-1.2, 1.4}, {0.6, -1.6}, {-1.7, -0.5},
    };

    private ShieldShow() {
    }

    /** How a step's hits fall in time. */
    public enum Pattern {
        /** One hit. */
        SINGLE,
        /** The same hit again every {@link #HELD_INTERVAL_TICKS} for {@link #HELD_TICKS}, as a held weapon. */
        HELD,
        /** {@link #FLAK_PELLETS} small hits around the aim. */
        PELLETS,
        /** The face collapses. */
        COLLAPSE,
        /** The face comes back. */
        RECOVERY
    }

    /** One thing a show can show, in the order {@code all} shows them. */
    public enum Step {
        BEAM(ShieldHitSource.BEAM, 0.55, Pattern.HELD),
        PHASER(ShieldHitSource.PHASER, 0.55, Pattern.HELD),
        SPINAL(ShieldHitSource.SPINAL, 0.95, Pattern.SINGLE),
        TORPEDO(ShieldHitSource.TORPEDO, 0.8, Pattern.SINGLE),
        MISSILE(ShieldHitSource.MISSILE, 0.55, Pattern.SINGLE),
        NULLSTAR(ShieldHitSource.NULLSTAR, 1.0, Pattern.SINGLE),
        FLAK(ShieldHitSource.FLAK, 0.2, Pattern.PELLETS),
        COLLISION(ShieldHitSource.COLLISION, 0.7, Pattern.HELD),
        /** The shield's fall: what a collapse edge sends. */
        FALL(ShieldHitSource.OTHER, 0.0, Pattern.COLLAPSE),
        /** Its return: what a recovery edge sends. */
        RETURN(ShieldHitSource.OTHER, 0.0, Pattern.RECOVERY);

        private final ShieldHitSource source;
        private final double defaultEnergy;
        private final Pattern pattern;

        Step(ShieldHitSource source, double defaultEnergy, Pattern pattern) {
            this.source = source;
            this.defaultEnergy = defaultEnergy;
            this.pattern = pattern;
        }

        /** @return the source a real hit of this weapon names; {@code OTHER} for the fall and the return */
        public ShieldHitSource source() {
            return source;
        }

        /** @return how hard its hit is when no energy is given, 0 to 1 */
        public double defaultEnergy() {
            return defaultEnergy;
        }

        /** @return how its hits fall in time */
        public Pattern pattern() {
            return pattern;
        }

        /** @return its name in the command */
        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What a cue does. */
    public enum CueKind {
        /** A step starts: say which, and aim anew at the side facing the caller. */
        ANNOUNCE,
        /** One impact. */
        HIT,
        /** The aimed face collapses. */
        COLLAPSE,
        /** The collapsed face recovers. */
        RECOVERY
    }

    /**
     * One thing to do on one tick of a show.
     *
     * @param tick ticks after the show started
     * @param kind what to do
     * @param step the step it belongs to
     * @param energy how hard, 0 to 1; 0 for anything but a hit
     * @param pellet which flak pellet, so where around the aim; 0 for every other hit
     */
    public record Cue(int tick, CueKind kind, Step step, double energy, int pellet) {
        public Cue {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(step, "step");
            if (tick < 0 || pellet < 0 || pellet >= FLAK_PELLETS || !(energy >= 0.0 && energy <= 1.0)) {
                throw new IllegalArgumentException("cue out of range: tick " + tick + " pellet " + pellet
                        + " energy " + energy);
            }
        }
    }

    /**
     * Who asked for a show: where she stands, for the side the hits land on, and where she is told which weapon is
     * being shown. Read again at each step, so a caller who walks round the ship sees the next one on her new side.
     */
    public interface Caller {
        /** @return the dimension she is in */
        DimensionKey dimension();

        /** @return where she stands now; where she last stood once she is gone */
        WorldPoint position();

        /** Tells her one line, on the action bar where she has one. */
        void announce(String line);
    }

    /** @return every word the weapon argument takes, for tab completion */
    public static List<String> words() {
        List<String> words = new ArrayList<>();
        words.add(ALL);
        for (Step step : Step.values()) {
            words.add(step.word());
        }
        words.add(STOP);
        return List.copyOf(words);
    }

    /**
     * The steps a request names.
     *
     * @param word the weapon word, or empty for every step
     * @return every step for none or {@code all}; a fall and its return for {@code fall}; else the one named
     * @throws DevCommandGatewayException for a word that names no step
     */
    public static List<Step> stepsFor(Optional<String> word) {
        Objects.requireNonNull(word, "word");
        String named = word.map(w -> w.trim().toLowerCase(Locale.ROOT)).orElse(ALL);
        if (named.isEmpty() || ALL.equals(named)) {
            return List.of(Step.values());
        }
        for (Step step : Step.values()) {
            if (step.word().equals(named)) {
                return step == Step.FALL ? List.of(Step.FALL, Step.RETURN) : List.of(step);
            }
        }
        throw new DevCommandGatewayException("unknown weapon '" + named + "'; expected one of "
                + String.join(", ", words()));
    }

    /**
     * Every cue of a show, in tick order.
     *
     * @param steps the steps, one per {@link #SLOT_TICKS}
     * @param energy how hard every hit is, 0 to 1; empty for each weapon's default
     * @return the cues
     */
    public static List<Cue> schedule(List<Step> steps, OptionalDouble energy) {
        Objects.requireNonNull(steps, "steps");
        Objects.requireNonNull(energy, "energy");
        List<Cue> cues = new ArrayList<>();
        for (int slot = 0; slot < steps.size(); slot++) {
            Step step = Objects.requireNonNull(steps.get(slot), "step");
            int start = slot * SLOT_TICKS;
            double strength = clamp01(energy.orElse(step.defaultEnergy()));
            cues.add(new Cue(start, CueKind.ANNOUNCE, step, 0.0, 0));
            switch (step.pattern()) {
                case SINGLE -> cues.add(new Cue(start, CueKind.HIT, step, strength, 0));
                case HELD -> {
                    for (int at = 0; at < HELD_TICKS; at += HELD_INTERVAL_TICKS) {
                        cues.add(new Cue(start + at, CueKind.HIT, step, strength, 0));
                    }
                }
                case PELLETS -> {
                    for (int pellet = 0; pellet < FLAK_PELLETS; pellet++) {
                        cues.add(new Cue(start + pellet * FLAK_INTERVAL_TICKS, CueKind.HIT, step, strength, pellet));
                    }
                }
                case COLLAPSE -> cues.add(new Cue(start, CueKind.COLLAPSE, step, 0.0, 0));
                case RECOVERY -> cues.add(new Cue(start, CueKind.RECOVERY, step, 0.0, 0));
                default -> throw new IllegalStateException("unhandled pattern " + step.pattern());
            }
        }
        return List.copyOf(cues);
    }

    /**
     * The energy, EU, a face must absorb to read as this strength: {@link ShieldHitEnergyScale#of} run backwards,
     * since the wire carries the absorbed energy and the client puts it on that scale.
     *
     * @param energy the strength, 0 to 1; clamped
     * @return the absorbed energy, EU
     */
    public static int absorbedEnergyFor(double energy) {
        double strength = clamp01(energy);
        double floor = ShieldHitEnergyScale.FLOOR_ENERGY;
        double full = ShieldHitEnergyScale.FULL_ENERGY;
        return (int) Math.round(floor * Math.pow(full / floor, strength));
    }

    /**
     * The face of a field box that faces a point: the one whose outward axis the point lies furthest along, in
     * proportion to the box's size that way, as the classifier picks a face for an exterior point.
     *
     * @param geometry the field box
     * @param viewer the point, in the same model space
     * @return the face
     */
    public static ShieldRegion facingRegion(ShieldFieldGeometry geometry, ModelPoint viewer) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(viewer, "viewer");
        ModelVector offset = viewer.minus(geometry.origin());
        ModelVector half = geometry.halfExtents();
        ShieldRegion best = geometry.tieOrder().get(0);
        double bestReach = Double.NEGATIVE_INFINITY;
        for (ShieldRegion region : geometry.tieOrder()) {
            ModelVector out = region.outwardAxis();
            double reach = offset.dot(out) / extentAlong(half, out);
            if (reach > bestReach) {
                bestReach = reach;
                best = region;
            }
        }
        return best;
    }

    /**
     * Where on a face the hits land: on the face, at the point nearest the caller, but no further from its middle
     * than half way to each edge, so a ripple is never cut small by an edge the caller happens to stand past.
     *
     * @param geometry the field box
     * @param region the face
     * @param viewer the caller, in the same model space
     * @return the aim point, on the face
     */
    public static ModelPoint aimPoint(ShieldFieldGeometry geometry, ShieldRegion region, ModelPoint viewer) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(viewer, "viewer");
        ModelVector out = region.outwardAxis();
        ModelVector tangentU = ShieldImpactSurface.tangentU(region);
        ModelVector tangentV = ShieldImpactSurface.tangentV(region);
        ModelVector half = geometry.halfExtents();
        ModelVector offset = viewer.minus(geometry.origin());
        double halfU = 0.5 * extentAlong(half, tangentU);
        double halfV = 0.5 * extentAlong(half, tangentV);
        double alongU = Math.max(-halfU, Math.min(halfU, offset.dot(tangentU)));
        double alongV = Math.max(-halfV, Math.min(halfV, offset.dot(tangentV)));
        return geometry.origin().plus(out.scaled(extentAlong(half, out)))
                .plus(tangentU.scaled(alongU)).plus(tangentV.scaled(alongV));
    }

    private static double extentAlong(ModelVector half, ModelVector axis) {
        return Math.abs(axis.x()) * half.x() + Math.abs(axis.y()) * half.y() + Math.abs(axis.z()) * half.z();
    }

    /**
     * Where one flak pellet lands: the aim moved along the face's two tangents, never off its plane.
     *
     * @param region the struck face
     * @param aim the aim point
     * @param pellet which pellet, {@code 0} to {@code FLAK_PELLETS - 1}
     * @return the point
     */
    public static ModelPoint pelletPoint(ShieldRegion region, ModelPoint aim, int pellet) {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(aim, "aim");
        double[] offset = PELLET_OFFSETS[Math.floorMod(pellet, PELLET_OFFSETS.length)];
        return aim.plus(ShieldImpactSurface.tangentU(region).scaled(offset[0]))
                .plus(ShieldImpactSurface.tangentV(region).scaled(offset[1]));
    }

    /**
     * How far a point is from a hull's blocks, metres: zero inside them. Measured in the ship's own model space,
     * so it is the distance to her rotated world bounds.
     *
     * @param hull the ship's block extent
     * @param point the point, in her model space
     * @return the distance, never negative
     */
    public static double distanceToHull(BlockRegion hull, ModelPoint point) {
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(point, "point");
        double dx = outside(point.x(), hull.min().x(), hull.max().x() + 1.0);
        double dy = outside(point.y(), hull.min().y(), hull.max().y() + 1.0);
        double dz = outside(point.z(), hull.min().z(), hull.max().z() + 1.0);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double outside(double value, double min, double max) {
        return value < min ? min - value : value > max ? value - max : 0.0;
    }

    private static double clamp01(double value) {
        return Double.isNaN(value) ? 0.0 : Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * One running show: hands out each cue on its tick, and remembers whether a fall was shown whose return was
     * not, so that a stop or a replacement can send it.
     */
    public static final class Run {

        private final List<Cue> cues;
        private int next;
        private int tick = -1;
        private boolean owesRecovery;
        private boolean stopped;

        /** @param cues the show's cues, in tick order */
        public Run(List<Cue> cues) {
            this.cues = List.copyOf(Objects.requireNonNull(cues, "cues"));
        }

        /**
         * Moves one tick on.
         *
         * @return the cues due on this tick, in order; none once finished
         */
        public List<Cue> advance() {
            if (finished()) {
                return List.of();
            }
            tick++;
            List<Cue> due = new ArrayList<>();
            while (next < cues.size() && cues.get(next).tick() <= tick) {
                Cue cue = cues.get(next++);
                if (cue.kind() == CueKind.COLLAPSE) {
                    owesRecovery = true;
                } else if (cue.kind() == CueKind.RECOVERY) {
                    owesRecovery = false;
                }
                due.add(cue);
            }
            return List.copyOf(due);
        }

        /** @return whether every cue has been handed out, or the show was stopped */
        public boolean finished() {
            return stopped || next >= cues.size();
        }

        /** @return whether a fall has been shown and its return has not */
        public boolean owesRecovery() {
            return owesRecovery;
        }

        /**
         * Ends the show.
         *
         * @return the return still owed for a fall already shown, once; empty when none is
         */
        public Optional<Cue> stop() {
            stopped = true;
            if (!owesRecovery) {
                return Optional.empty();
            }
            owesRecovery = false;
            return Optional.of(new Cue(Math.max(0, tick), CueKind.RECOVERY, Step.RETURN, 0.0, 0));
        }
    }
}
