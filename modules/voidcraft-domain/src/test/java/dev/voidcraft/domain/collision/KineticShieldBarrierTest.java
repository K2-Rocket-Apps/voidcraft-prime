package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #672 (C5): a shield bubble resists a hull, drains, overloads, and never adds energy. */
class KineticShieldBarrierTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ShipHandle A = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
    private static final ShipHandle B = new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL);
    private static final double MASS_A = 1_000_000.0;
    private static final double MASS_B = 100_000.0;
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1_000, 0, 0, 0, 1_000, 0, 0, 0, 1_000);
    private static final CollisionCalibration RATE = new CollisionCalibration(1, 1, 1_000, 1_000_000_000L);
    private static final CollisionConfig ON = new CollisionConfig(EnumSet.of(CollisionGate.KINETIC_SHIELDS),
            EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.of(RATE));
    private static final double RADIUS = ShieldBubbleShape.around(ShieldFieldGeometry.standard()).radii().x();
    /** Where the shell crosses the +x axis through B's line: the bubble's centre need not be A's origin. */
    private static final double SHELL_X = ShieldBubbleShape.around(ShieldFieldGeometry.standard()).centre().x()
            + RADIUS;

    /** A one-cell intruder east of the defender's bubble, closing west, and a bank that can be drained. */
    private static final class Scene implements KineticShieldBarrier.World {
        final Map<ShipHandle, ShipKinematics> kinematics = new HashMap<>();
        final Map<ShipKey, ShieldBankSnapshot> banks = new HashMap<>();
        boolean exempt;
        int commits;
        CollisionConfig config = ON;
        final KineticShieldBarrier barrier = new KineticShieldBarrier(this, () -> config);

        Scene(double capacity, double gap, double velocity) {
            this(capacity, gap, velocity, MASS_B);
        }

        Scene(double capacity, double gap, double velocity, double massB) {
            place(A, new WorldPoint(0, 0, 0), WorldVector.ZERO, MASS_A);
            place(B, new WorldPoint(RADIUS + gap, -0.5, -0.5), new WorldVector(velocity, 0, 0), massB);
            banks.put(A.ship(), KineticShieldBarrierTest.bank(capacity, capacity));
        }

        /** Further hulls beyond A and B. */
        final List<ShipHandle> extra = new java.util.ArrayList<>();
        /** Physics steps so far: three a tick, as at 60 Hz. */
        long step = 1;

        void place(ShipHandle ship, WorldPoint at, WorldVector velocity, double mass) {
            ShipFrame frame = new ShipFrame(SPACE, ModelPoint.ORIGIN, at, Rotation.IDENTITY, 1);
            kinematics.put(ship, new ShipKinematics(ship, frame, new MassProperties(mass,
                    new ModelPoint(0.5, 0.5, 0.5)), INERTIA, velocity, WorldVector.ZERO, new TickStamp(1), step));
        }

        WorldVector velocity(ShipHandle ship) {
            return kinematics.get(ship).linearVelocityMetresPerSecond();
        }

        /** @return B's nearest box point to A's bubble centre in shell radii: 1 on the shell, under 1 inside */
        double shellRadius() {
            ShieldBubbleShape bubble = ShieldBubbleShape.around(ShieldFieldGeometry.standard());
            WorldPoint anchorA = kinematics.get(A).frame().worldAnchor();
            WorldPoint anchorB = kinematics.get(B).frame().worldAnchor();
            double[] centre = {anchorA.x() + bubble.centre().x(), anchorA.y() + bubble.centre().y(),
                anchorA.z() + bubble.centre().z()};
            double[] low = {anchorB.x(), anchorB.y(), anchorB.z()};
            double[] radii = {bubble.radii().x(), bubble.radii().y(), bubble.radii().z()};
            double sum = 0.0;
            for (int i = 0; i < 3; i++) {
                double near = Math.max(low[i], Math.min(low[i] + 1.0, centre[i]));
                double d = (near - centre[i]) / radii[i];
                sum += d * d;
            }
            return Math.sqrt(sum);
        }

        double x(ShipHandle ship) {
            return kinematics.get(ship).frame().worldAnchor().x();
        }

        /** Moves both bodies one tick and applies the impulses the barrier staged, as the physics thread would. */
        void advance(TickStamp tick, WorldVector pushOnB) {
            step += 3;
            for (ShipHandle ship : List.of(A, B)) {
                ShipKinematics k = kinematics.get(ship);
                double mass = k.mass().massKg();
                WorldVector v = k.linearVelocityMetresPerSecond();
                Optional<ExternalWrenchSource.ExternalWrench> impulse = barrier.externalWrench(ship, tick);
                if (impulse.isPresent()) {
                    v = v.plus(k.frame().toWorld(impulse.get().wrench().forceNewtons()).scaled(1.0 / mass));
                }
                if (ship.equals(B)) {
                    v = v.plus(pushOnB.scaled(KineticShieldBarrier.TICK_SECONDS / mass));
                }
                place(ship, k.frame().worldAnchor().plus(v.scaled(KineticShieldBarrier.TICK_SECONDS)), v, mass);
            }
        }

        @Override
        public List<ShipHandle> active() {
            List<ShipHandle> all = new java.util.ArrayList<>(List.of(A, B));
            all.addAll(extra);
            return all;
        }

        @Override
        public Optional<KineticShieldBarrier.Body> body(ShipHandle ship) {
            return Optional.ofNullable(kinematics.get(ship)).map(k -> new KineticShieldBarrier.Body(k,
                    BlockRegion.of(new BlockCell(0, 0, 0))));
        }

        @Override
        public Optional<ShieldBankSnapshot> bank(ShipKey ship) {
            return Optional.ofNullable(banks.get(ship));
        }

        @Override
        public Optional<KineticShieldBarrier.Plan> plan(ShipHandle ship, ShieldRegion region, ModelPoint localImpact,
                int energy, int frequency) {
            ShieldRegionState face = banks.get(ship.ship()).region(region);
            ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(face, ShieldTuning.defaults(),
                    ShieldFrequencyTuning.defaults(), energy, frequency);
            return Optional.of(new KineticShieldBarrier.Plan() {
                @Override
                public ShieldImpactOutcome outcome() {
                    return outcome;
                }

                @Override
                public boolean commit(TickStamp tick) {
                    commits++;
                    ShieldBankSnapshot bank = banks.get(ship.ship());
                    Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(bank.regions());
                    regions.put(region, outcome.next());
                    banks.put(ship.ship(), new ShieldBankSnapshot(ship.ship(), bank.revision() + 1, bank.geometry(),
                            regions));
                    return true;
                }
            });
        }

        @Override
        public boolean exempt(ShipKey defender, ShipKey intruder, double closing, double tiltDegrees, long now) {
            return exempt;
        }

        ShieldRegionState east() {
            return banks.get(A.ship()).region(ShieldRegion.PORT);
        }
    }

    static ShieldBankSnapshot bank(double capacity, double charge) {
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, new ShieldRegionState(region, capacity, charge, true, false,
                    ShieldRegionState.DEFAULT_FREQUENCY_GHZ, List.of(new ComponentKey(region.ordinal() + 1L))));
        }
        return new ShieldBankSnapshot(A.ship(), 1L, ShieldFieldGeometry.standard(), regions);
    }

    private static double kinetic(Scene scene) {
        double total = 0.0;
        for (ShipHandle ship : List.of(A, B)) {
            double v = scene.velocity(ship).length();
            total += 0.5 * scene.kinematics.get(ship).mass().massKg() * v * v;
        }
        return total;
    }

    @Test
    @DisplayName("review: a lagging server that re-reads the old velocity does not resist the same closing twice")
    void aLaggingServerDoesNotPushTwice() {
        Scene scene = new Scene(1.0e9, 0.05, -10.0);
        scene.barrier.step(new TickStamp(1));
        double drained = 1.0e9 - scene.east().charge();
        assertTrue(drained > 0);
        // The physics thread has not run: the next tick observes the same step and the same velocity.
        scene.barrier.step(new TickStamp(2));
        assertTrue(scene.barrier.externalWrench(B, new TickStamp(2)).isEmpty(), "no second impulse");
        assertEquals(drained, 1.0e9 - scene.east().charge(), "no second drain");
        assertEquals(1, scene.barrier.recent().size());
        // Tick 2's frame overwrote tick 1's before physics read it, so the impulse was never applied: once physics
        // has moved on past its window, the hull still closing is resisted again rather than let through.
        scene.advance(new TickStamp(2), WorldVector.ZERO);
        scene.barrier.step(new TickStamp(3));
        assertEquals(2, scene.barrier.recent().size(), "a lost impulse is resisted again, not lost for good");
    }

    @Test
    @DisplayName("review: a hull the bubble is holding does not let a second hull through, nor shelter it")
    void aSecondHullIsResistedToo() {
        Scene scene = new Scene(1.0e9, 0.05, -1.0);
        ShipHandle c = new ShipHandle(new ShipKey(3L), ShipEpoch.INITIAL);
        scene.place(c, new WorldPoint(-RADIUS - 1.05 + SHELL_X - RADIUS, -0.5, -0.5), new WorldVector(30.0, 0, 0),
                MASS_B);
        scene.extra.add(c);
        scene.barrier.step(new TickStamp(1));
        assertTrue(scene.barrier.externalWrench(B, new TickStamp(1)).isPresent(), "the first hull is held");
        assertTrue(scene.barrier.externalWrench(c, new TickStamp(1)).isPresent(),
                "the second, at 30 m/s, is resisted as well: " + scene.barrier.recent());
        assertTrue(scene.barrier.holds(A.ship(), c.ship(), 1));
        assertFalse(scene.barrier.holds(A.ship(), new ShipKey(99), 1), "nothing it never held");
    }

    @Test
    @DisplayName("review: a deep first contact is stopped, not thrown back")
    void aDeepFirstContactIsNotABounce() {
        Scene scene = new Scene(1.0e9, -0.4, -20.0);
        scene.barrier.step(new TickStamp(1));
        KineticShieldBarrier.Contact contact = scene.barrier.recent().get(0);
        assertEquals(KineticShieldBarrier.Result.HELD, contact.result());
        assertTrue(contact.remaining() >= -KineticShieldBarrier.MAX_EASE, "eased out slowly at most: " + contact);
    }

    @Test
    @DisplayName("ADR-0161 D2: a hull whose own raised face matches the bubble's frequency is partly let through")
    void aMatchedHullIsResistedOnlyAsAMatchedWeaponIs() {
        Scene matched = new Scene(1.0e9, 0.05, -10.0);
        matched.banks.put(B.ship(), bank(1.0e9, 1.0e9));
        matched.barrier.step(new TickStamp(1));
        KineticShieldBarrier.Contact contact = matched.barrier.recent().get(0);
        assertEquals(KineticShieldBarrier.Result.OVERLOADED, contact.result(), "the bypassed share passes");
        assertTrue(contact.absorbed() < contact.energy(), "only the unbypassed share drains the face: " + contact);
        assertTrue(contact.remaining() > 0.0, "the hull keeps the bypassed share's speed: " + contact);

        Scene unshielded = new Scene(1.0e9, 0.05, -10.0);
        unshielded.barrier.step(new TickStamp(1));
        assertEquals(KineticShieldBarrier.Result.HELD, unshielded.barrier.recent().get(0).result(),
                "a hull with no shield of her own meets the bubble unmatched");
    }

    @Test
    @DisplayName("Stage 1 table: 5, 30 and 100 m/s, light and capital intruders, held and overloaded faces")
    void theStageOneTable() {
        StringBuilder table = new StringBuilder("speed massB capacity result depthM energyRatio reversals drainEu\n");
        for (double speed : new double[] {5, 30, 100}) {
            for (double massB : new double[] {1.0e5, 1.0e8}) {
                for (double capacity : new double[] {1.0e9, 1_000}) {
                    Scene scene = new Scene(capacity, 0.05, -speed, massB);
                    double before = kinetic(scene);
                    double deepest = Double.MAX_VALUE;
                    int reversals = 0;
                    double previous = scene.velocity(B).x() - scene.velocity(A).x();
                    for (long tick = 1; tick <= 40; tick++) {
                        scene.barrier.step(new TickStamp(tick));
                        scene.advance(new TickStamp(tick), WorldVector.ZERO);
                        deepest = Math.min(deepest, scene.shellRadius());
                        double relative = scene.velocity(B).x() - scene.velocity(A).x();
                        if (relative * previous < -1e-9) {
                            reversals++;
                        }
                        previous = relative;
                    }
                    double after = kinetic(scene);
                    double drained = capacity - scene.east().charge();
                    String result = !scene.barrier.describe().contains(" overloaded=0 ") ? "OVERLOADED"
                            : scene.barrier.recent().isEmpty() ? "none" : "HELD";
                    double depth = Math.max(0.0, (1.0 - deepest) * RADIUS);
                    table.append(String.format(java.util.Locale.ROOT, "%.0f %.0e %.0e %s %.3f %.6f %d %.0f%n", speed,
                            massB, capacity, result, depth, after / before, reversals, drained));
                    assertTrue(after <= before * (1 + 1e-9), "no energy gained: " + table);
                    assertEquals(0, reversals, "no rebound: " + table);
                    if (capacity > 1.0e6) {
                        assertTrue(depth < 0.05, "a held hull stops at the shell: " + table);
                    }
                }
            }
        }
        System.out.println("KINETIC-SHIELD-TABLE\n" + table);
    }

    private static double mu() {
        return KineticShieldBarrier.reducedMass(MASS_A, MASS_B);
    }

    @Test
    @DisplayName("a hull at 10 m/s into a charged face is stopped; the face drains exactly its energy")
    void aChargedFaceHolds() {
        Scene scene = new Scene(10_000, 0.5, -10.0);
        double before = scene.east().charge();
        TickStamp tick = new TickStamp(5);
        scene.barrier.step(tick);
        var contact = scene.barrier.recent().get(0);
        assertEquals(KineticShieldBarrier.Result.HELD, contact.result());
        assertEquals(ShieldRegion.PORT, contact.region(), "the face toward +x");
        long joules = (long) Math.floor(0.5 * mu() * 100.0);
        assertEquals(joules, contact.joules());
        assertEquals(joules / 1_000, contact.energy());
        assertEquals(before - joules / 1_000, scene.east().charge(), 1e-9, "drained through the impact accounting");
        assertEquals(mu() * 10.0, contact.impulse(), 1e-6);
        double kineticBefore = kinetic(scene);
        scene.advance(tick, WorldVector.ZERO);
        double closing = scene.velocity(A).minus(scene.velocity(B)).x();
        assertEquals(0.0, closing, 1e-9, "the closing speed is gone");
        assertTrue(kinetic(scene) < kineticBefore, "perfectly inelastic: energy only falls");
        assertTrue(scene.barrier.holds(A.ship(), B.ship(), 6), "the face that held still stands");
        for (ShieldRegion other : ShieldRegion.values()) {
            if (other != ShieldRegion.PORT) {
                assertEquals(10_000.0, scene.banks.get(A.ship()).region(other).charge(), "other faces unchanged");
            }
        }
    }

    @Test
    @DisplayName("faster than the face can take: it collapses and the hull keeps the speed the charge could not take")
    void anOverloadedFaceCollapsesAndPassesTheRemainder() {
        Scene scene = new Scene(1_000, 0.5, -10.0);
        TickStamp tick = new TickStamp(5);
        scene.barrier.step(tick);
        var contact = scene.barrier.recent().get(0);
        assertEquals(KineticShieldBarrier.Result.OVERLOADED, contact.result());
        assertEquals(1_000, contact.absorbed());
        assertTrue(scene.east().collapsed(), "the existing collapse rule");
        double expected = Math.sqrt(100.0 - 2.0 * 1_000_000.0 / mu());
        assertEquals(expected, contact.remaining(), 1e-9);
        scene.advance(tick, WorldVector.ZERO);
        assertEquals(expected, scene.velocity(A).minus(scene.velocity(B)).x(), 1e-9,
                "the hull goes on toward hull contact with only the remaining energy");
        assertFalse(scene.barrier.holds(A.ship(), B.ship(), 6), "a collapsed face no longer stands: C2 takes over");
        assertEquals(1_000.0, scene.banks.get(A.ship()).region(ShieldRegion.STARBOARD).charge(),
                "other faces unchanged");
        scene.barrier.step(new TickStamp(6));
        assertEquals(KineticShieldBarrier.Result.FACE_DOWN, scene.barrier.recent().get(1).result());
    }

    @Test
    @DisplayName("nothing is returned as rebound: the shield never pushes a hull away faster than it came")
    void noReboundNoEnergyGain() {
        for (double speed : new double[] {0.2, 5.0, 30.0, 100.0}) {
            Scene scene = new Scene(1.0e9, 0.2, -speed);
            for (long tick = 1; tick <= 40; tick++) {
                double before = kinetic(scene);
                scene.barrier.step(new TickStamp(tick));
                scene.advance(new TickStamp(tick), WorldVector.ZERO);
                assertTrue(kinetic(scene) <= before + 1e-6, speed + " m/s tick " + tick);
                assertTrue(scene.velocity(B).x() - scene.velocity(A).x() <= 1e-9,
                        "never separating faster than zero at " + speed + " m/s");
            }
        }
    }

    @Test
    @DisplayName("2,000 ticks of pushing at low thrust: held at the bubble, no oscillation, no energy gain")
    void lowThrustAgainstABubbleForTwoThousandTicks() {
        Scene scene = new Scene(1.0e9, 0.3, -0.5);
        WorldVector thrust = new WorldVector(-MASS_B * 0.5, 0, 0);
        double work = 0.0;
        double closest = Double.MAX_VALUE;
        double previousX = scene.x(B);
        int reversals = 0;
        double previousStep = 0.0;
        double firstHeld = Double.NaN;
        for (long tick = 1; tick <= 2_000; tick++) {
            scene.barrier.step(new TickStamp(tick));
            if (Double.isNaN(firstHeld) && !scene.barrier.recent().isEmpty()) {
                firstHeld = scene.x(B) - scene.x(A);
            }
            scene.advance(new TickStamp(tick), thrust);
            double step = scene.x(B) - previousX;
            work += Math.abs(thrust.x() * step);
            if (step * previousStep < -1e-12) {
                reversals++;
            }
            previousStep = step;
            previousX = scene.x(B);
            closest = Math.min(closest, scene.shellRadius());
        }
        double initial = 0.5 * MASS_B * 0.25;
        assertTrue(kinetic(scene) <= initial + work + 1e-6, "no energy the thrust did not put in");
        assertEquals(0, reversals, "the hull never bounces back: no oscillation");
        assertTrue(firstHeld < SHELL_X + 0.5, "met at the bubble: " + firstHeld + " against " + SHELL_X);
        // The shell is frictionless, so the hull slides round it under the thrust's tangential part. A straight
        // slide between ticks cuts a chord of the curved shell, and the outward easing is capped by the closing speed
        // so no energy is made: the hull may sit a little into the shell, never through it.
        assertTrue(closest > 0.9, "held on the shell, not crept through it: " + closest + " "
                + scene.barrier.describe());
    }

    @Test
    @DisplayName("the ship lost power mid-contact: resistance ends with the charge")
    void resistanceEndsWithTheCharge() {
        Scene scene = new Scene(1.0e9, 0.05, -1.0);
        scene.barrier.step(new TickStamp(1));
        assertEquals(KineticShieldBarrier.Result.HELD, scene.barrier.recent().get(0).result());
        scene.banks.put(A.ship(), bank(1.0e9, 0.0));
        scene.place(B, scene.kinematics.get(B).frame().worldAnchor(), new WorldVector(-1.0, 0, 0), MASS_B);
        scene.barrier.step(new TickStamp(2));
        assertEquals(1, scene.barrier.recent().size(), "a bank with no face up is no barrier at all");
        assertTrue(scene.barrier.externalWrench(B, new TickStamp(2)).isEmpty(), "no impulse from an empty face");
        assertFalse(scene.barrier.holds(A.ship(), B.ship(), 2));
    }

    @Test
    @DisplayName("a cloaked or lowered shield (no face up) is no barrier; the hull is still solid to the engine")
    void aLoweredShieldIsNoBarrier() {
        Scene scene = new Scene(1.0e9, 0.3, -5.0);
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegionState face : scene.banks.get(A.ship()).regionList()) {
            regions.put(face.region(), new ShieldRegionState(face.region(), face.capacity(), face.charge(), false,
                    false, face.frequency(), face.emitters()));
        }
        scene.banks.put(A.ship(), new ShieldBankSnapshot(A.ship(), 2L, ShieldFieldGeometry.standard(), regions));
        scene.barrier.step(new TickStamp(1));
        assertTrue(scene.barrier.recent().isEmpty());
        assertTrue(scene.barrier.impulsed().isEmpty());
    }

    @Test
    @DisplayName("the gate off, or no calibration, resists nothing")
    void gatedAndUncalibrated() {
        Scene off = new Scene(10_000, 0.3, -10.0);
        off.config = CollisionConfig.GATES_OFF;
        off.barrier.step(new TickStamp(1));
        assertTrue(off.barrier.impulsed().isEmpty());
        Scene uncalibrated = new Scene(10_000, 0.3, -10.0);
        uncalibrated.config = new CollisionConfig(EnumSet.of(CollisionGate.KINETIC_SHIELDS),
                EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.empty());
        uncalibrated.barrier.step(new TickStamp(1));
        assertTrue(uncalibrated.barrier.impulsed().isEmpty());
        assertEquals(0, uncalibrated.commits, "no face spent");
    }

    @Test
    @DisplayName("a hull whose centre is already inside the bubble is inside it, and is not pushed out")
    void insideOriginPasses() {
        Scene scene = new Scene(10_000, -RADIUS / 2, -3.0);
        scene.barrier.step(new TickStamp(1));
        assertTrue(scene.barrier.impulsed().isEmpty());
        assertEquals(10_000.0, scene.east().charge());
    }

    @Test
    @DisplayName("a controlled contact (bay or tractor dock, Issue #664) passes without spending the face")
    void exemptionsPass() {
        Scene scene = new Scene(10_000, 0.1, -2.0);
        scene.exempt = true;
        scene.barrier.step(new TickStamp(1));
        assertEquals(KineticShieldBarrier.Result.EXEMPT, scene.barrier.recent().get(0).result());
        assertTrue(scene.barrier.impulsed().isEmpty());
        assertEquals(0, scene.commits);
    }

    @Test
    @DisplayName("a hull far from the bubble, or moving away, is not touched")
    void farOrSeparatingIsUntouched() {
        Scene far = new Scene(10_000, 50.0, -10.0);
        far.barrier.step(new TickStamp(1));
        assertTrue(far.barrier.recent().isEmpty());
        Scene leaving = new Scene(10_000, 0.3, 10.0);
        leaving.barrier.step(new TickStamp(1));
        assertTrue(leaving.barrier.impulsed().isEmpty());
    }

    @Test
    @DisplayName("an impulse is stamped for its own tick only: a later publish never repeats it")
    void anImpulseIsForItsOwnTick() {
        Scene scene = new Scene(10_000, 0.3, -10.0);
        scene.barrier.step(new TickStamp(9));
        assertTrue(scene.barrier.externalWrench(B, new TickStamp(9)).isPresent());
        assertTrue(scene.barrier.externalWrench(B, new TickStamp(10)).isEmpty());
        ModelVector onA = scene.barrier.externalWrench(A, new TickStamp(9)).orElseThrow().wrench().forceNewtons();
        ModelVector onB = scene.barrier.externalWrench(B, new TickStamp(9)).orElseThrow().wrench().forceNewtons();
        assertEquals(0.0, onA.plus(onB).length(), 1e-9, "equal and opposite");
        assertEquals(ModelVector.ZERO, scene.barrier.externalWrench(B, new TickStamp(9)).orElseThrow().wrench()
                .torqueNewtonMetres(), "applied at the centres of mass: no spin");
    }

    @Test
    @DisplayName("the law: the remaining speed and the unmatched frequency")
    void theLaw() {
        assertEquals(0.0, KineticShieldBarrier.remainingSpeed(10, 100, 5_000), 1e-12);
        assertEquals(0.0, KineticShieldBarrier.remainingSpeed(10, 100, 1e9), 1e-12);
        assertEquals(Math.sqrt(50), KineticShieldBarrier.remainingSpeed(10, 100, 2_500), 1e-12);
        assertEquals(10.0, KineticShieldBarrier.remainingSpeed(10, 100, 0), 1e-12);
        ShieldRegionState low = new ShieldRegionState(ShieldRegion.FORWARD, 1, 1, true, false, 2.0, List.of());
        ShieldRegionState high = new ShieldRegionState(ShieldRegion.FORWARD, 1, 1, true, false, 90.0, List.of());
        assertEquals(ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ, KineticShieldBarrier.unmatchedFrequency(low));
        assertEquals(ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, KineticShieldBarrier.unmatchedFrequency(high));
    }
}
