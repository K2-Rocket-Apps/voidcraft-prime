package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionLayerKind;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Issue #672 (C5), ADR-0161 D1: an energized shield bubble is a physical barrier to another ship's hull, until the face
 * it meets overloads.
 *
 * <p><b>Detection.</b> Once a tick, for each shielded ship A and each other ship B in her dimension, the point of B's
 * hull box (its occupied extent, in its own axes) nearest A's bubble centre is carried into A's axes and tested against
 * A's bubble, the ellipsoid {@link ShieldBubbleShape#around} fits round her field box, which is where weapons meet the
 * shield and what clients draw. The test looks {@link #LOOKAHEAD_SECONDS} ahead along their relative motion, so a fast
 * hull is met before it is through the shell. A hull whose centre of mass is already inside the bubble is inside it
 * (it launched from there, or got through an overloaded face) and is not resisted, as a shot fired from inside is not;
 * a hull the bubble was holding a moment ago is still an intruder, even if its centre has crept across the shell.
 *
 * <p><b>The law.</b> The resistance cancels the closing speed {@code v} along the bubble's outward normal at the
 * contact, and nothing more: it is perfectly inelastic, so the pair's kinetic energy can only fall. The energy that
 * takes is the pair's normal kinetic energy {@code mu v^2 / 2} ({@code mu} the reduced mass), converted to EU by the
 * server's one calibration ({@link MechanicalToGameEnergy}, layer {@link CollisionLayerKind#SHIELD}) and spent from the
 * face through the shield system's own impact accounting ({@code planImpact}/{@code commitImpact}): drain, heat,
 * collapse and recovery follow the existing rules. When the face's charge holds all of it, the closing speed goes to
 * zero. When it does not, the face collapses by the existing collapse rule and the hull keeps the speed the absorbed
 * energy could not take, {@code sqrt(v^2 - 2 E / mu)}, which is the ordinary hull contact's (C2's) remaining energy.
 * Nothing is returned as rebound, so no rebound energy is ever counted again as hull damage.
 *
 * <p><b>The force.</b> The impulse {@code mu (v - v')} is applied along the normal at both centres of mass, equal and
 * opposite, as each ship's {@code ActuatorFrame} one-time impulse: the physics thread applies it on the first step it
 * reads the frame and never again, so a late game thread cannot repeat it (an ordinary frame is held for up to
 * fifteen steps). Applied at the centres of mass it adds no spin. Contacts in one tick are resisted one after another,
 * each seeing the velocity the earlier impulses leave, and an impulse still in flight to the physics thread is counted
 * until physics has observed it, so a lagging server neither cancels the same closing speed twice nor lets a second
 * hull through behind the first.
 *
 * <p><b>Exemptions.</b> Only Issue #664's controlled contacts within their tolerance pass: a craft launching from or
 * recovered into her carrier's bay (against that carrier only) and a level tractor DOCK. A teleport, a spawn or a pad
 * grant does not. Frequency matching applies as it does to a weapon (ADR-0161 D2, which supersedes the issue's section
 * 3.10): the hull meets the bubble at her own raised face's frequency, and the bypassed share passes; a hull with no
 * raised face meets it unmatched. A cloaked ship has no shield (ADR-0148) and so
 * no barrier; she is still solid to Valkyrien Skies.
 *
 * <p>Server only; nothing a client sends reaches it. Bounded: at most {@link #MAX_PAIRS_PER_TICK} pair tests and
 * {@link #MAX_CONTACTS_PER_TICK} resisted contacts a tick, and {@link #MAX_REMEMBERED} remembered faces.
 */
public final class KineticShieldBarrier implements ExternalWrenchSource {

    /** One server tick, seconds: the window a tick's impulse stands for. */
    public static final double TICK_SECONDS = 0.05;
    /** How far ahead along the relative motion a hull is tested against a bubble. */
    public static final double LOOKAHEAD_SECONDS = 0.1;
    /** Below this closing speed (m/s) a hull resting on a bubble is not pushed. */
    public static final double MIN_CLOSING = 0.05;
    /**
     * The fastest a held hull that crept through the shell is eased back out, m/s. Never faster than it was closing,
     * and never a bounce: a deep first contact is stopped, not thrown back.
     */
    public static final double MAX_EASE = 0.25;
    /**
     * Physics steps after the one observed when an impulse was staged during which it is counted as still on its way:
     * the step that consumes the frame can be the second after the observation.
     */
    public static final long IMPULSE_IN_FLIGHT_STEPS = 2;
    /** Pair tests a tick. */
    public static final int MAX_PAIRS_PER_TICK = 1_024;
    /** Resisted contacts a tick. */
    public static final int MAX_CONTACTS_PER_TICK = 32;
    /** Remembered faces (defender, intruder). */
    public static final int MAX_REMEMBERED = 4_096;
    /** How long a remembered face answers {@link #holds}. */
    public static final long HOLD_MEMORY_TICKS = 40;
    /** Recent outcomes kept for {@code inspect}. */
    public static final int RECENT = 16;

    /** What the barrier reads and spends; the composition root binds it to the live systems. */
    public interface World {
        /** @return the active ships, in a stable order */
        List<ShipHandle> active();

        /** @return a ship's latest kinematics and occupied extent, empty when either is unavailable */
        Optional<Body> body(ShipHandle ship);

        /** @return a ship's shield bank, empty when she has none */
        Optional<ShieldBankSnapshot> bank(ShipKey ship);

        /**
         * Plans a drain of one face through the shield system's own impact accounting. Commits nothing.
         *
         * @return the plan, empty when the shield system refuses it
         */
        Optional<Plan> plan(ShipHandle ship, ShieldRegion region, ModelPoint localImpact, int energy, int frequency);

        /**
         * Whether a controlled contact (Issue #664) lets these two ships through each other's bubble now.
         *
         * @param defender the bubble's ship
         * @param intruder the hull's ship
         * @param closing the closing speed, m/s
         * @param tiltDegrees the angle between the two ships' up axes, for a dock's alignment
         * @param now the simulation tick
         */
        boolean exempt(ShipKey defender, ShipKey intruder, double closing, double tiltDegrees, long now);
    }

    /** One planned face drain. */
    public interface Plan {
        /** @return what the shield system resolved */
        ShieldImpactOutcome outcome();

        /** @return whether the drain committed */
        boolean commit(TickStamp tick);
    }

    /**
     * @param kinematics the latest physics observation
     * @param extent the occupied cells, in the ship's own axes
     */
    public record Body(ShipKinematics kinematics, BlockRegion extent) {
        public Body {
            Objects.requireNonNull(kinematics, "kinematics");
            Objects.requireNonNull(extent, "extent");
        }
    }

    /** What happened at one contact. */
    public enum Result {
        /** The face took the whole closing energy; the hull stopped at the bubble. */
        HELD,
        /** The face could not; it collapsed, and the hull kept the speed it had left. */
        OVERLOADED,
        /** A controlled contact passed (bay or tractor dock). */
        EXEMPT,
        /** The face was down (collapsed, disabled, uncharged or without emitters): nothing resisted. */
        FACE_DOWN,
        /** The shield system refused the drain, or it failed to commit: nothing resisted. */
        REFUSED
    }

    /**
     * One contact, as {@code inspect} prints it.
     *
     * @param defender the bubble's ship
     * @param intruder the hull's ship
     * @param region the face met
     * @param closing the closing speed along the normal, m/s
     * @param joules the pair's normal kinetic energy
     * @param energy the EU it converts to
     * @param absorbed the EU the face absorbed
     * @param impulse the impulse applied, N s
     * @param remaining the closing speed left after it, m/s
     * @param result what happened
     * @param tick the tick
     */
    public record Contact(ShipKey defender, ShipKey intruder, ShieldRegion region, double closing, long joules,
            long energy, int absorbed, double impulse, double remaining, Result result, long tick) {
        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT,
                    "shield %s %s face=%s closing=%.2f joules=%d eu=%d absorbed=%d impulse=%.1f remaining=%.2f"
                            + " intruder=%s tick=%d", result, defender, region, closing, joules, energy, absorbed,
                    impulse, remaining, intruder, tick);
        }
    }

    /**
     * The law, pure: the speed a hull keeps after a face absorbed some of its normal kinetic energy.
     *
     * @param closing the closing speed, m/s, positive
     * @param reducedMass the pair's reduced mass, kg
     * @param absorbedJoules the joules the face took
     * @return the remaining closing speed, between zero and {@code closing}
     */
    public static double remainingSpeed(double closing, double reducedMass, double absorbedJoules) {
        if (!(closing > 0.0) || !(reducedMass > 0.0)) {
            return 0.0;
        }
        double left = closing * closing - 2.0 * Math.max(0.0, absorbedJoules) / reducedMass;
        return left <= 0.0 ? 0.0 : Math.min(closing, Math.sqrt(left));
    }

    /**
     * @param a one mass, kg
     * @param b the other, kg
     * @return the reduced mass
     */
    public static double reducedMass(double a, double b) {
        return a * b / (a + b);
    }

    /**
     * The attacker frequency at which a drain meets no frequency match: the end of the design range farthest from the
     * face's own. A hull with no raised shield of her own meets the bubble at this frequency.
     *
     * @param face the face
     * @return a frequency in tenths of a GHz
     */
    public static int unmatchedFrequency(ShieldRegionState face) {
        int own = ShieldFrequencyMath.clampDeciGhz(ShieldFrequencyMath.toDeciGhz(face.frequency()));
        return own - ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ - own
                ? ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ : ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ;
    }

    /**
     * ADR-0161 D2 (register D-13): a ship body meets the bubble at her own shield's frequency, so a matched hull is
     * resisted only as weakly as a matched weapon. Her frequency is the one her own face toward the defender radiates
     * while it is raised (enabled, with emitters); a hull with no raised face there has none, and meets the bubble
     * unmatched.
     */
    private Optional<Integer> bodyFrequency(ShipHandle intruder, Body a, Body b) {
        Optional<ShieldBankSnapshot> own = world.bank(intruder.ship());
        if (own.isEmpty()) {
            return Optional.empty();
        }
        ModelPoint towardDefender = b.kinematics().frame().toModel(
                a.kinematics().frame().toWorld(a.kinematics().mass().centreOfMassInModel()));
        return ShieldClassifier.classifyLocalPoint(own.get().geometry(), towardDefender)
                .map(side -> own.get().regions().get(side))
                .filter(face -> face != null && face.enabled() && !face.collapsed() && !face.emitters().isEmpty())
                .map(face -> ShieldFrequencyMath.clampDeciGhz(ShieldFrequencyMath.toDeciGhz(face.frequency())));
    }

    /** @return the angle between two ships' up axes, in degrees */
    static double tilt(Body a, Body b) {
        ModelVector up = new ModelVector(0, 1, 0);
        WorldVector upA = a.kinematics().frame().rotation().rotate(up);
        WorldVector upB = b.kinematics().frame().rotation().rotate(up);
        double cosine = upA.dot(upB) / Math.max(1.0e-12, upA.length() * upB.length());
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine))));
    }

    /** @return whether a face can resist anything */
    public static boolean resists(ShieldRegionState face) {
        return face.enabled() && !face.collapsed() && !face.emitters().isEmpty() && face.capacity() > 0
                && Math.floor(face.charge()) >= 1.0;
    }

    private record PairKey(ShipKey defender, ShipKey intruder) { }

    private record Remembered(ShieldRegion region, long tick) { }

    /** What a ship's staged impulses will change her velocity by, and the observation they were staged against. */
    private record InFlight(long observedStep, WorldVector velocity) { }

    private record Geometry(ShieldRegion region, WorldVector normal, ModelPoint localContact, double closing,
            boolean touching, boolean inside, double depth) { }

    private final World world;
    private final Supplier<CollisionConfig> config;
    private final Map<ShipHandle, ModelVector> impulses = new HashMap<>();
    /** Velocity changes staged but not yet seen in a physics observation, per ship (review finding: lag). */
    private final Map<ShipHandle, InFlight> inFlight = new HashMap<>();
    private final Map<PairKey, Remembered> remembered = new LinkedHashMap<>();
    private final Deque<Contact> recent = new ArrayDeque<>();
    private TickStamp stamped = new TickStamp(0L);
    private long pairsTested;
    private long held;
    private long overloaded;
    private long exempted;
    private long faceDown;
    private long refused;
    private long insideOrigin;
    private long truncated;
    private long uncalibrated;

    /**
     * @param world the live systems
     * @param config the collision configuration
     */
    public KineticShieldBarrier(World world, Supplier<CollisionConfig> config) {
        this.world = Objects.requireNonNull(world, "world");
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Finds this tick's bubble contacts, spends their faces and stages each ship's impulse for P10. Runs after the
     * damage commit, so a face is planned and committed against the same bank revision.
     *
     * @param tick the tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void step(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        impulses.clear();
        stamped = tick;
        CollisionConfig current = config.get();
        long now = tick.tick();
        if (!current.gates().contains(CollisionGate.KINETIC_SHIELDS)) {
            return;
        }
        Optional<CollisionCalibration> calibration = current.calibration();
        if (calibration.isEmpty()) {
            uncalibrated++;
            return;
        }
        MechanicalToGameEnergy energy = current.energy();
        List<ShipHandle> ships = world.active();
        Map<ShipHandle, Body> bodies = new HashMap<>();
        Map<ShipHandle, ShieldBankSnapshot> banks = new LinkedHashMap<>();
        for (ShipHandle ship : ships) {
            world.body(ship).ifPresent(body -> bodies.put(ship, body));
            world.bank(ship.ship()).filter(bank -> bank.regionList().stream().anyMatch(KineticShieldBarrier::resists))
                    .ifPresent(bank -> banks.put(ship, bank));
        }
        // A ship's impulses staged on an earlier tick count as already applied until a physics observation after
        // the step that consumed them: a lagging server re-reading the old velocity must not resist the same closing
        // speed twice.
        inFlight.entrySet().removeIf(entry -> {
            Body body = bodies.get(entry.getKey());
            return body == null || body.kinematics().physTickIndex()
                    > entry.getValue().observedStep() + IMPULSE_IN_FLIGHT_STEPS;
        });
        Map<ShipHandle, WorldVector> staged = new HashMap<>();
        inFlight.forEach((ship, flight) -> staged.put(ship, flight.velocity()));
        List<ShipHandle> defenders = rotated(new ArrayList<>(banks.keySet()), now);
        List<ShipHandle> intruders = rotated(new ArrayList<>(ships), now);
        int tests = 0;
        int contacts = 0;
        for (ShipHandle defender : defenders) {
            ShieldBankSnapshot bank = banks.get(defender);
            Body a = bodies.get(defender);
            if (a == null || !current.allows(CollisionGate.KINETIC_SHIELDS, a.kinematics().frame().dimension())) {
                continue;
            }
            for (ShipHandle intruder : intruders) {
                if (intruder.equals(defender) || !bodies.containsKey(intruder)) {
                    continue;
                }
                Body b = bodies.get(intruder);
                if (!a.kinematics().frame().dimension().equals(b.kinematics().frame().dimension())) {
                    continue;
                }
                if (tests >= MAX_PAIRS_PER_TICK || contacts >= MAX_CONTACTS_PER_TICK) {
                    truncated++;
                    continue;
                }
                tests++;
                pairsTested++;
                PairKey pair = new PairKey(defender.ship(), intruder.ship());
                Remembered last = remembered.get(pair);
                boolean wasHeld = last != null && now - last.tick <= HOLD_MEMORY_TICKS;
                // Sequential impulses: each pair is judged on the velocities the impulses already staged will give,
                // so two bubbles never both cancel one closing speed, and one bubble can hold several hulls.
                WorldVector relative = velocity(b, staged.get(intruder)).minus(velocity(a, staged.get(defender)));
                Optional<Geometry> found = contact(bank, a, b, relative, wasHeld);
                if (found.isEmpty()) {
                    continue;
                }
                Geometry geometry = found.get();
                if (geometry.inside) {
                    insideOrigin++;
                    remembered.remove(pair);
                    continue;
                }
                if (!geometry.touching) {
                    continue;
                }
                // Through the shell, any closing at all is resisted; short of it, only a real approach.
                boolean tooSlow = geometry.depth > 0.0 ? !(geometry.closing > 0.0) : geometry.closing < MIN_CLOSING;
                if (tooSlow) {
                    if (wasHeld) {
                        remember(pair, geometry.region, now);
                    }
                    continue;
                }
                contacts++;
                Contact outcome = resist(defender, intruder, bank, a, b, geometry, energy, calibration.get(), tick,
                        staged);
                if (outcome.result() == Result.HELD) {
                    remember(pair, geometry.region, now);
                } else {
                    // Only a bubble that held a hull holds it off: through a face that is down, overloaded or
                    // exempt, the hull is through, and a later recovered face does not count it as outside.
                    remembered.remove(pair);
                }
                record(outcome);
            }
        }
        staged.forEach((ship, velocity) -> {
            Body body = bodies.get(ship);
            InFlight earlier = inFlight.get(ship);
            if (body != null && (earlier == null || !earlier.velocity().equals(velocity))) {
                inFlight.put(ship, new InFlight(body.kinematics().physTickIndex(), velocity));
            }
        });
    }

    private static WorldVector velocity(Body body, WorldVector staged) {
        WorldVector observed = body.kinematics().linearVelocityMetresPerSecond();
        return staged == null ? observed : observed.plus(staged);
    }

    /** Starts the list at a different place each tick, so a cap never starves the same ships for good. */
    private static <T> List<T> rotated(List<T> list, long now) {
        if (list.size() > 1) {
            java.util.Collections.rotate(list, (int) Math.floorMod(now, (long) list.size()));
        }
        return list;
    }

    private Contact resist(ShipHandle defender, ShipHandle intruder, ShieldBankSnapshot bank, Body a, Body b,
            Geometry geometry, MechanicalToGameEnergy energy, CollisionCalibration calibration, TickStamp tick,
            Map<ShipHandle, WorldVector> staged) {
        long now = tick.tick();
        double closing = geometry.closing;
        ShieldRegionState face = bank.regions().get(geometry.region);
        if (face == null || !resists(face)) {
            faceDown++;
            return new Contact(defender.ship(), intruder.ship(), geometry.region, closing, 0, 0, 0, 0.0, closing,
                    Result.FACE_DOWN, now);
        }
        if (world.exempt(defender.ship(), intruder.ship(), closing, tilt(a, b), now)) {
            exempted++;
            return new Contact(defender.ship(), intruder.ship(), geometry.region, closing, 0, 0, 0, 0.0, closing,
                    Result.EXEMPT, now);
        }
        double mu = reducedMass(a.kinematics().mass().massKg(), b.kinematics().mass().massKg());
        double kinetic = 0.5 * mu * closing * closing;
        long joules = kinetic >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) Math.floor(kinetic);
        long eu = 0;
        if (joules > 0) {
            MechanicalToGameEnergy.Result converted = energy.convert(new Joules(joules), CollisionLayerKind.SHIELD);
            if (!(converted instanceof MechanicalToGameEnergy.Converted granted)) {
                uncalibrated++;
                return new Contact(defender.ship(), intruder.ship(), geometry.region, closing, joules, 0, 0, 0.0,
                        closing, Result.REFUSED, now);
            }
            // A hold is never free: a contact worth less than one EU still costs one.
            eu = Math.max(1L, granted.eu());
        }
        int spend = (int) Math.min(Integer.MAX_VALUE, eu);
        int absorbed = 0;
        boolean whole = true;
        if (spend > 0) {
            Optional<Plan> plan = world.plan(defender, geometry.region, geometry.localContact, spend,
                    bodyFrequency(intruder, a, b).orElseGet(() -> unmatchedFrequency(face)));
            if (plan.isEmpty() || !plan.get().commit(tick)) {
                refused++;
                return new Contact(defender.ship(), intruder.ship(), geometry.region, closing, joules, eu, 0, 0.0,
                        closing, Result.REFUSED, now);
            }
            ShieldImpactOutcome outcome = plan.get().outcome();
            absorbed = outcome.absorbedEnergy();
            whole = outcome.overflowEnergy() == 0 && outcome.bypassedEnergy() == 0 && spend == eu;
        }
        double remaining;
        if (whole) {
            // A held hull already a little through the shell (it crept in under steady thrust between ticks) is
            // eased back out, never faster than it was closing and never faster than MAX_EASE: its speed only falls,
            // so no energy is made, and a deep first contact is stopped rather than thrown back.
            remaining = -Math.min(Math.min(closing, MAX_EASE), geometry.depth / TICK_SECONDS);
        } else {
            long absorbedJoules = Math.min(joules, MechanicalToGameEnergy.joulesFor(calibration, absorbed));
            remaining = remainingSpeed(closing, mu, absorbedJoules);
        }
        double impulse = mu * (closing - remaining);
        WorldVector push = geometry.normal.scaled(impulse);
        add(intruder, b.kinematics().frame(), push);
        add(defender, a.kinematics().frame(), push.scaled(-1.0));
        staged.merge(intruder, push.scaled(1.0 / b.kinematics().mass().massKg()), WorldVector::plus);
        staged.merge(defender, push.scaled(-1.0 / a.kinematics().mass().massKg()), WorldVector::plus);
        Result result = whole ? Result.HELD : Result.OVERLOADED;
        if (whole) {
            held++;
        } else {
            overloaded++;
        }
        return new Contact(defender.ship(), intruder.ship(), geometry.region, closing, joules, eu, absorbed, impulse,
                remaining, result, now);
    }

    private void add(ShipHandle ship, ShipFrame frame, WorldVector worldImpulse) {
        impulses.merge(ship, frame.toModel(worldImpulse), ModelVector::plus);
    }

    /**
     * Where B's hull meets A's bubble, if it does or will within the lookahead.
     */
    private static Optional<Geometry> contact(ShieldBankSnapshot bank, Body a, Body b, WorldVector relative,
            boolean wasHeld) {
        ShipFrame frameA = a.kinematics().frame();
        ShipFrame frameB = b.kinematics().frame();
        if (!frameA.isUnitScale() || !frameB.isUnitScale()) {
            return Optional.empty();
        }
        ShieldBubbleShape bubble = ShieldBubbleShape.around(bank.geometry());
        WorldPoint centre = frameA.toWorld(bubble.centre());
        BlockRegion extent = b.extent();
        ModelPoint low = new ModelPoint(extent.min().x(), extent.min().y(), extent.min().z());
        ModelPoint high = new ModelPoint(extent.max().x() + 1.0, extent.max().y() + 1.0, extent.max().z() + 1.0);
        double reach = Math.max(bubble.radii().x(), Math.max(bubble.radii().y(), bubble.radii().z()))
                + 0.5 * high.minus(low).length() + relative.length() * LOOKAHEAD_SECONDS;
        WorldPoint centreB = frameB.toWorld(b.kinematics().mass().centreOfMassInModel());
        if (centreB.minus(centre).length() > reach + high.minus(low).length()) {
            return Optional.empty();
        }
        if (!wasHeld && bubble.contains(frameA.toModel(centreB))) {
            return Optional.of(new Geometry(ShieldRegion.values()[0], WorldVector.ZERO, bubble.centre(), 0.0, false,
                    true, 0.0));
        }
        ModelPoint toward = frameB.toModel(centre);
        if (toward.x() >= low.x() && toward.x() <= high.x() && toward.y() >= low.y() && toward.y() <= high.y()
                && toward.z() >= low.z() && toward.z() <= high.z()) {
            // Her box holds the bubble's centre: whatever the hull's shape, there is no outside to push her toward.
            return Optional.of(new Geometry(ShieldRegion.values()[0], WorldVector.ZERO, bubble.centre(), 0.0, false,
                    true, 0.0));
        }
        ModelPoint nearest = new ModelPoint(clamp(toward.x(), low.x(), high.x()), clamp(toward.y(), low.y(), high.y()),
                clamp(toward.z(), low.z(), high.z()));
        ModelPoint inA = frameA.toModel(frameB.toWorld(nearest));
        ModelVector travel = frameA.toModel(relative).scaled(LOOKAHEAD_SECONDS);
        ModelPoint ahead = inA.plus(travel);
        ModelPoint onShell;
        double depth = 0.0;
        if (bubble.contains(inA)) {
            onShell = bubble.project(inA);
            depth = onShell.minus(inA).length();
        } else {
            Optional<double[]> span = bubble.segmentSpan(inA, ahead);
            if (span.isEmpty() || !(span.get()[0] >= 0.0) || span.get()[0] > 1.0) {
                return Optional.empty();
            }
            double t = span.get()[0];
            onShell = new ModelPoint(inA.x() + travel.x() * t, inA.y() + travel.y() * t, inA.z() + travel.z() * t);
        }
        Optional<ShieldRegion> region = ShieldClassifier.classifyLocalPoint(bank.geometry(), onShell);
        if (region.isEmpty()) {
            return Optional.empty();
        }
        WorldVector normal = frameA.toWorld(bubble.normal(onShell));
        double closing = -relative.dot(normal);
        return Optional.of(new Geometry(region.get(), normal, onShell, closing, true, false, depth));
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }

    private void remember(PairKey key, ShieldRegion region, long now) {
        remembered.remove(key);
        remembered.put(key, new Remembered(region, now));
        while (remembered.size() > MAX_REMEMBERED) {
            remembered.remove(remembered.keySet().iterator().next());
        }
    }

    private void record(Contact contact) {
        recent.addLast(contact);
        while (recent.size() > RECENT) {
            recent.removeFirst();
        }
    }

    /**
     * Whether the defender's bubble still stands between her hull and the intruder: the face the intruder last met
     * (within {@link #HOLD_MEMORY_TICKS}) still resists. Hull contact through a face that holds is not crush damage;
     * through a face that is down, it is (issue section 3.7).
     *
     * @param defender the bubble's ship
     * @param intruder the hull's ship
     * @param now the simulation tick
     * @return true while that face holds
     */
    public boolean holds(ShipKey defender, ShipKey intruder, long now) {
        Remembered last = remembered.get(new PairKey(defender, intruder));
        if (last == null || now - last.tick > HOLD_MEMORY_TICKS) {
            return false;
        }
        return world.bank(defender).map(bank -> bank.regions().get(last.region)).filter(KineticShieldBarrier::resists)
                .isPresent();
    }

    @Override
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public Optional<ExternalWrench> externalWrench(ShipHandle ship, TickStamp tick) {
        ModelVector impulse = impulses.get(ship);
        if (impulse == null || !tick.equals(stamped)) {
            return Optional.empty();
        }
        return Optional.of(new ExternalWrench(ship, stamped, new Wrench(impulse, ModelVector.ZERO)));
    }

    /** @return the recent contacts, oldest first */
    public List<Contact> recent() {
        return List.copyOf(recent);
    }

    /** @return one line for {@code collision episodes} and {@code inspect collision} */
    public String describe() {
        return "kinetic shields #672: held=" + held + " overloaded=" + overloaded + " exempt=" + exempted
                + " face-down=" + faceDown + " refused=" + refused + " inside=" + insideOrigin + " pairs="
                + pairsTested + " truncated=" + truncated + " uncalibrated=" + uncalibrated + " remembered="
                + remembered.size();
    }

    /** @return the ships holding an impulse this tick (for tests and diagnostics) */
    public List<ShipHandle> impulsed() {
        return new ArrayList<>(impulses.keySet());
    }
}
