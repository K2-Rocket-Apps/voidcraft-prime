package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.BlastShell;
import dev.voidcraft.model.damage.ExplosionVolume;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarLedger.Bucket;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import dev.voidcraft.domain.projectile.NullstarContactHook;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;

class NullstarDetonationSystemTest {

    /**
     * The 250,000 EU round these cases were written against. ADR-0174 D6 reduced the capital round to 100,000 and
     * gave the 250,000 round, unchanged, to the strategic class, so the cases follow the round.
     */
    private static final ComponentGrade CAPITAL = ComponentGrade.STRATEGIC;
    private static final DimensionKey DIM = new DimensionKey("minecraft", "overworld");
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), ShipEpoch.INITIAL);
    private static final WorldPoint IMPACT = new WorldPoint(10.5, 64.5, 10.5);
    private static final WorldVector VEL = new WorldVector(3, 0, 0);
    private static final ProjectileKey KEY = new ProjectileKey(42L);

    /** Records requests; the "engine" answers each through a scripted account at submit. */
    static final class FakeEngine implements NullstarDamagePort {
        final List<DamageRequest> requests = new ArrayList<>();
        final List<Long> ticks = new ArrayList<>();
        long now;
        long seq;
        boolean gone;
        boolean refuseSubmit;
        boolean throwOnMint;
        Optional<dev.voidcraft.model.space.ShipFrame> frame = Optional.empty();

        @Override public Optional<dev.voidcraft.model.space.ShipFrame> boundFrame(ShipHandle ship) {
            return gone ? Optional.empty() : frame;
        }

        @Override public Optional<Long> boundFrameVersion(ShipHandle ship) {
            return gone ? Optional.empty() : Optional.of(1L);
        }
        @Override public long mintRequestSequence(ShipHandle ship) {
            if (throwOnMint) throw new IllegalStateException("boom");
            return ++seq;
        }
        @Override public DamageResult<?> submit(DamageRequest request) {
            if (refuseSubmit) {
                return DamageResult.unavailable(DamageFaultCode.INVALID_HIT);
            }
            requests.add(request);
            ticks.add(now);
            return DamageResult.of(request);
        }
        List<DamageRequest> requestsAtTick(long t) {
            List<DamageRequest> out = new ArrayList<>();
            for (int i = 0; i < requests.size(); i++) {
                if (ticks.get(i) == t) out.add(requests.get(i));
            }
            return out;
        }
    }

    private FakeEngine engine;
    private NullstarDetonationSystem sys;
    private final List<NullstarWaveRequest> waves = new ArrayList<>();
    private int answered;

    @BeforeEach void setUp() {
        engine = new FakeEngine();
        sys = new NullstarDetonationSystem(engine, 16);
        sys.useWaves(waves::add);
        answered = 0;
    }

    private static TickStamp t(long i) { return new TickStamp(100 + i); }

    private static EnergyAccount acct(int in, int shield, int field, int armor, int tough, int leftover, int pers) {
        int residual = in - shield - field;
        return new EnergyAccount(in, shield, 0, residual, armor, tough, leftover, 0, field, pers);
    }
    private static EnergyAccount spentArmor(int in) { return acct(in, 0, 0, in, 0, 0, 0); }
    private static EnergyAccount passThrough(int in) { return acct(in, 0, 0, 0, 0, in, 0); }

    /** Ticks once, then answers every new request with {@code answer} (as the engine drain would). */
    private void step(long i, Function<DamageRequest, Optional<EnergyAccount>> answer) {
        engine.now = t(i).tick();
        sys.tick(t(i));
        while (answered < engine.requests.size()) {
            DamageRequest r = engine.requests.get(answered++);
            sys.onOutcome(r.causeRef(), r.sequence(), answer.apply(r));
        }
        sys.ledger(KEY).ifPresent(l -> assertTrue(l.balanced(), "unbalanced at tick " + i));
    }

    private void contact(ComponentGrade g, int budget, Optional<ShipHandle> struck) {
        sys.onContact(KEY, g, budget, DIM, IMPACT, VEL, struck, Optional.empty(), t(-1));
    }

    @Test void capitalShipContactSubmitsTwentyFiveRayPulsesOnePerTick() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        for (int i = 0; i < 25; i++) {
            step(i, r -> Optional.of(spentArmor(r.energy())));
        }
        List<DamageRequest> rays = engine.requests;
        assertEquals(25, rays.size());
        assertTrue(rays.stream().allMatch(r -> r.kind() == DamageKind.RAY && r.ingress() == DamageIngress.PRIMARY
                && r.maxTravelCells() == 96 && r.energy() == 4_000 && r.causeRef().equals("nullstar:" + KEY)
                && r.blastRadiusCells() == 0 && r.blastCentre().isEmpty() && r.incoming().isPresent()));
        assertEquals(1, engine.requestsAtTick(t(3).tick()).size());
        assertTrue(rays.stream().allMatch(r -> r.shieldSource() == dev.voidcraft.model.shield.ShieldHitSource.NULLSTAR),
                "every pulse names the Nullstar to the shield");
        // centre pulse: impact half a cell before contact, origin two cells further back
        assertEquals(10.0, rays.get(0).impact().x(), 1e-9);
        assertEquals(8.0, rays.get(0).origin().x(), 1e-9);
    }

    /** A field box whose -x face is the contact plane, so the contact stands inside the bubble round it. */
    private static ShieldFieldGeometry fieldAhead() {
        return new ShieldFieldGeometry(new ModelPoint(40.5, 64.5, 10.5), new ModelVector(30, 30, 30),
                1.0e-9, 8.0, ShieldInteriorPolicy.CLASSIFY_BY_INCOMING, ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    private void shieldTheShip(ShieldFieldGeometry box) {
        sys.useShieldFields(ship -> Optional.of(
                new ShieldFieldLookup.Field(box, EnumSet.allOf(ShieldRegion.class))));
    }

    @Test void aRoundThatCrossedTheFieldPulsesFromOutsideItsBubble() {
        ShieldFieldGeometry box = fieldAhead();
        shieldTheShip(box);
        contact(CAPITAL, 250_000, Optional.of(SHIP));

        step(0, r -> Optional.of(spentArmor(r.energy())));

        ShieldBubbleShape bubble = ShieldBubbleShape.around(box);
        double skin = bubble.centre().x() - bubble.radii().x();
        assertTrue(engine.requests.get(0).origin().x() < skin,
                "its pulse comes from outside the bubble, so the shield meets it");
    }

    @Test void aRoundFromInsideTheBubblePulsesFromItsOwnPathNotOutsideTheField() {
        ShieldFieldGeometry box = fieldAhead();
        shieldTheShip(box);
        sys.onContact(KEY, CAPITAL, 250_000, DIM, IMPACT, VEL, Optional.of(SHIP), Optional.empty(), t(-1),
                new NullstarContactHook.Context(true, Optional.empty()));

        step(0, r -> Optional.of(spentArmor(r.energy())));

        ShieldBubbleShape bubble = ShieldBubbleShape.around(box);
        assertTrue(bubble.contains(new ModelPoint(IMPACT.x(), IMPACT.y(), IMPACT.z())), "the contact is inside it");
        WorldPoint origin = engine.requests.get(0).origin();
        assertTrue(bubble.contains(new ModelPoint(origin.x(), origin.y(), origin.z())),
                "it never met the field, so its pulse starts inside the bubble and the boundary lets it through");
        assertEquals(IMPACT.x() - 2.5, origin.x(), 1.0e-6);
    }

    @Test void anUnarmedGroundContactsWaveSparesItsLauncher() {
        ShipKey launcher = new ShipKey(99L);
        sys.onContact(KEY, CAPITAL, 250_000, DIM, IMPACT, VEL, Optional.empty(), Optional.empty(), t(-1),
                new NullstarContactHook.Context(false, Optional.of(launcher)));

        assertEquals(1, waves.size());
        assertEquals(Optional.of(launcher), waves.get(0).spared());
    }

    @Test void shieldThenFieldThenHullIsTheEnginesOrderAndLedgerMirrorsIt() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        List<EnergyAccount> script = List.of(
                acct(4000, 4000, 0, 0, 0, 0, 0),
                acct(4000, 2000, 2000, 0, 0, 0, 0),
                acct(4000, 0, 1000, 64, 2304, 632, 0));
        for (int i = 0; i < 3; i++) {
            EnergyAccount a = script.get(i);
            step(i, r -> Optional.of(a));
        }
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(6000, l.get(Bucket.SHIELD));
        assertEquals(3000, l.get(Bucket.FIELD));
        assertEquals(64, l.get(Bucket.ARMOR));
        assertEquals(2304, l.get(Bucket.INTEGRITY));
        assertEquals(250_000 - 12_000 + 632, l.pool());
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
    }

    @Test void refusedPulseIsDissipatedRefusedAndCorridorContinues() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        step(0, r -> Optional.empty());
        engine.refuseSubmit = true;
        step(1, r -> Optional.empty());
        engine.refuseSubmit = false;
        step(2, r -> Optional.of(spentArmor(r.energy())));
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(8_000, l.get(Bucket.DISSIPATED_REFUSED));
        assertEquals(4_000, l.get(Bucket.ARMOR));
        assertEquals(2, engine.requests.size());
        assertEquals(0, l.inFlight());
    }

    @Test void leftoverExitFeedsSplashWhichWalksTheBallBandByBandThenFeedsTerrainWave() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        int i = 0;
        for (; i < 25; i++) {
            step(i, r -> Optional.of(passThrough(r.energy())));
        }
        assertEquals(250_000, sys.ledger(KEY).orElseThrow().pool());
        List<BlastShell> bands = ExplosionVolume.shells(16, 1024);
        // Every splash pulse walks its whole band with energy to spare, so the next takes the next band.
        for (int j = 0; j < bands.size(); j++, i++) {
            step(i, r -> Optional.of(passThrough(r.energy())));
        }
        List<DamageRequest> splash = engine.requests.subList(25, engine.requests.size());
        assertEquals(bands.size(), splash.size());
        assertTrue(splash.stream().allMatch(r -> r.kind() == DamageKind.BLAST && r.energy() == 10_000
                && r.ingress() == DamageIngress.PRIMARY && r.blastRadiusCells() == 16
                && r.blastCentre().isPresent() && r.maxTravelCells() == 0));
        assertEquals(bands, splash.stream().map(r -> r.blastShell().orElseThrow()).toList(),
                "one pulse a band, nearest band first, covering the whole radius-16 ball");
        assertTrue(waves.isEmpty());
        step(i, r -> Optional.empty());
        assertEquals(1, waves.size(), "a gutted ball hands the pool to the wave");
        assertEquals(250_000, waves.get(0).pool());
        assertEquals(CAPITAL, waves.get(0).grade());
    }

    @Test void aPulseThatRanDryOrStoppedAtThePlanCeilingRepeatsItsBand() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        int i = 0;
        for (; i < 25; i++) {
            step(i, r -> Optional.of(passThrough(r.energy())));
        }
        // ran dry: every EU spent, leftover 0
        step(i++, r -> Optional.of(spentArmor(r.energy())));
        // stopped at the unit ceiling with energy left
        engine.now = t(i).tick();
        sys.tick(t(i));
        DamageRequest second = engine.requests.get(engine.requests.size() - 1);
        sys.onOutcome(second.causeRef(), second.sequence(), Optional.of(acct(10_000, 0, 0, 100, 0, 9_900, 0)),
                true, List.of());
        answered = engine.requests.size();
        step(++i, r -> Optional.of(passThrough(r.energy())));
        List<DamageRequest> splash = engine.requests.subList(25, engine.requests.size());
        assertEquals(3, splash.size());
        BlastShell first = ExplosionVolume.shells(16, 1024).get(0);
        assertTrue(splash.stream().allMatch(r -> r.blastShell().orElseThrow().equals(first)),
                "the band is left only once a pulse walked all of it with energy to spare");
    }

    @Test void splashCentresOnTheMiddleOfTheSpanTheCorridorStruck() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        // No frame from the port: ship-local space is the world's, so cells are world cells. The corridor runs +x
        // from x = 10.5 and strikes cells from x = 12 to x = 40.
        for (int i = 0; i < 25; i++) {
            engine.now = t(i).tick();
            sys.tick(t(i));
            DamageRequest r = engine.requests.get(i);
            sys.onOutcome(r.causeRef(), r.sequence(), Optional.of(acct(r.energy(), 0, 0, 72, 0, r.energy() - 72, 0)),
                    false, i == 0 ? List.of(new BlockCell(12, 64, 10), new BlockCell(40, 64, 10)) : List.of());
        }
        answered = engine.requests.size();
        engine.now = t(25).tick();
        sys.tick(t(25));
        DamageRequest pulse = engine.requests.get(25);
        // middle of 12.5 .. 40.5 along the axis: x = 26.5
        assertEquals(new WorldPoint(26.5, 64.5, 10.5), pulse.blastCentre().orElseThrow());
        assertTrue(pulse.origin().x() < IMPACT.x(), "the splash comes from outside the contact");
        assertEquals(12.5, pulse.impact().x(), 1e-9, "its boundary path ends at the first cell the corridor struck");
        assertEquals(26, sys.splashes(KEY).get(0).centre().x());
    }

    @Test void groundContactSkipsPunchAndSplash() {
        contact(CAPITAL, 250_000, Optional.empty());
        assertEquals(1, waves.size());
        assertEquals(250_000, waves.get(0).pool());
        for (int i = 0; i < 10; i++) step(i, r -> Optional.empty());
        assertTrue(engine.requests.isEmpty());
    }

    @Test void lightAndStandardUseTheirTables() {
        contact(ComponentGrade.LIGHT, 20_000, Optional.of(SHIP));
        for (int i = 0; i < 5; i++) step(i, r -> Optional.of(spentArmor(r.energy())));
        assertEquals(5, engine.requests.size());
        assertTrue(engine.requests.stream().allMatch(r -> r.energy() == 1600 && r.maxTravelCells() == 24));

        setUp();
        contact(ComponentGrade.STANDARD, 60_000, Optional.of(SHIP));
        for (int i = 0; i < 9; i++) step(i, r -> Optional.of(spentArmor(r.energy())));
        assertEquals(9, engine.requests.size());
        assertEquals(2672, engine.requests.get(0).energy());
        assertTrue(engine.requests.subList(1,
                9).stream().allMatch(r -> r.energy() == 2666 && r.maxTravelCells() == 48));
    }

    @Test void ledgerBalancesAtEveryTickAndInFlightZeroAfterClose() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        // every other pulse never answered → late at close
        int i = 0;
        for (; i < 120; i++) {
            step(i, r -> r.sequence() % 2 == 0 ? Optional.empty() : Optional.of(spentArmor(r.energy())));
        }
        assertEquals(0, sys.activeDetonations());
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
        assertEquals(0, sys.ledgerFaults());
    }

    @Test void unansweredPulsesAreBookedLateAtClose() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        for (int i = 0; i < 25; i++) {
            engine.now = t(i).tick();
            sys.tick(t(i)); // engine never answers
        }
        // splash: the centre waits for the corridor's outcomes, then one pulse goes out and is never answered; the
        // splash stops waiting after SPLASH_PENDING_TICKS and hands the pool on
        for (int i = 25; i < 120; i++) {
            engine.now = t(i).tick();
            sys.tick(t(i));
        }
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(26, engine.requests.size());
        assertEquals(0, l.inFlight());
        assertEquals(100_000 + 10_000, l.get(Bucket.DISSIPATED_LATE));
        assertEquals(1, waves.size());
        assertEquals(140_000, waves.get(0).pool());
        assertTrue(l.balanced());
    }

    @Test void struckShipGoneMidCorridorMovesRemainingPulsesToRadialPool() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        for (int i = 0; i < 10; i++) step(i, r -> Optional.of(spentArmor(r.energy())));
        engine.gone = true;
        step(10, r -> Optional.empty());
        assertEquals(10, engine.requests.size());
        assertEquals(1, waves.size());
        assertEquals(250_000 - 40_000, waves.get(0).pool());
    }

    @Test void withoutWaveSchedulerRemainderIsBookedUnloaded() {
        sys = new NullstarDetonationSystem(engine, 16);
        contact(CAPITAL, 250_000, Optional.empty());
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(250_000, l.get(Bucket.DISSIPATED_UNLOADED));
        assertTrue(l.balanced());
    }

    @Test void foreignCauseOutcomesAreIgnored() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        step(0, r -> Optional.of(spentArmor(r.energy())));
        sys.onOutcome("weapon:x", 1, Optional.of(spentArmor(4000)));
        sys.onOutcome("nullstar:projectile#999", 1, Optional.of(spentArmor(4000)));
        assertEquals(4_000, sys.ledger(KEY).orElseThrow().get(Bucket.ARMOR));
        assertEquals(NullstarTuning.of(CAPITAL).punchPulses(), 25);
    }

    @Test void lateOutcomeAfterHandOffWithoutWaveSinkIsBookedAndBalancedAtClose() {
        sys = new NullstarDetonationSystem(engine, 16);
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        for (int i = 0; i < 25; i++) { engine.now = t(i).tick(); sys.tick(t(i)); }
        // splash pulses go out unanswered; then the ship vanishes -> hand-off with no sink
        for (int i = 25; i < 28; i++) { engine.now = t(i).tick(); sys.tick(t(i)); }
        engine.gone = true;
        sys.tick(t(28));
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(0, l.pool());
        // late answers arrive after hand-off: full pass-through leftover
        for (DamageRequest r : engine.requests) {
            sys.onOutcome(r.causeRef(), r.sequence(), Optional.of(passThrough(r.energy())));
        }
        assertEquals(0, l.pool());
        assertTrue(l.balanced());
        for (int i = 29; i < 120; i++) sys.tick(t(i));
        assertEquals(0, sys.activeDetonations());
        assertEquals(0, l.pool());
        assertEquals(0, l.inFlight());
        assertEquals(250_000, l.get(Bucket.DISSIPATED_UNLOADED));
        assertTrue(l.balanced());
        assertEquals(0, sys.ledgerFaults());
    }

    @Test void runtimeFaultInStepIsCountedAndForceClosesWithoutThrowing() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        step(0, r -> Optional.of(spentArmor(r.energy())));
        engine.throwOnMint = true;
        sys.tick(t(1)); // must not throw
        assertTrue(sys.ledgerFaults() >= 1);
        assertEquals(0, sys.activeDetonations());
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(0, l.pool());
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
        assertEquals(1, engine.requests.size());
    }

    @Test void refusedLedgerSubmitSendsNoDamageRequest() {
        contact(CAPITAL, 250_000, Optional.of(SHIP));
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        l.spendFromPool(Bucket.TERRAIN, 250_000); // drain the pool behind the system's back
        sys.tick(t(0));
        assertTrue(engine.requests.isEmpty());
        assertEquals(1, sys.ledgerFaults());
        assertTrue(l.balanced());
    }

    /** A sink that reports ends, like the production wave scheduler. */
    static final class ReportingSink implements NullstarWaveRequest.Sink {
        final List<NullstarWaveRequest> got = new ArrayList<>();
        final List<Long> ticks = new ArrayList<>();
        @Override public void accept(NullstarWaveRequest r) { got.add(r); }
        @Override public void tick(TickStamp now) { ticks.add(now.tick()); }
        @Override public boolean reportsEnd() { return true; }
    }

    @Test void reportingSinkKeepsDetonationOpenUntilWaveEndsThenClosesAfterGrace() {
        ReportingSink sink = new ReportingSink();
        sys.useWaves(sink);
        contact(CAPITAL, 250_000, Optional.empty());
        assertEquals(1, sink.got.size());
        assertTrue(sink.got.get(0).provenance().isEmpty());
        NullstarLedger l = sink.got.get(0).ledger();
        for (int i = 0; i < 100; i++) step(i, r -> Optional.of(passThrough(r.energy())));
        assertEquals(1, sys.activeDetonations());
        assertEquals(100, sink.ticks.size());
        // wave splashes a ship it reached; leftover comes back to the pool live
        assertTrue(sys.submitSplash(KEY, SHIP, new dev.voidcraft.model.space.BlockCell(1, 2, 3), 10_000));
        assertEquals(10_000, l.inFlight());
        DamageRequest r = engine.requests.get(engine.requests.size() - 1);
        assertEquals(DamageKind.BLAST, r.kind());
        sys.onOutcome(r.causeRef(), r.sequence(), Optional.of(passThrough(10_000)));
        answered = engine.requests.size();
        assertEquals(250_000, l.pool());
        l.spendFromPool(Bucket.TERRAIN, 240_000);
        l.submit(5_000); // a splash still unanswered at wave end
        l.closeRemainder(Bucket.DISSIPATED_HELD);
        sys.waveEnded(KEY, t(100));
        for (int i = 101; i < 139; i++) step(i, x -> Optional.empty());
        assertEquals(1, sys.activeDetonations());
        step(140, x -> Optional.empty());
        assertEquals(0, sys.activeDetonations());
        assertEquals(5_000, l.get(Bucket.DISSIPATED_LATE));
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
        assertFalse(sys.submitSplash(KEY, SHIP, new dev.voidcraft.model.space.BlockCell(1, 2, 3), 1));
    }

    @Test void reportingSinkThatNeverReportsIsClosedAtDeadline() {
        ReportingSink sink = new ReportingSink();
        sys.useWaves(sink);
        contact(CAPITAL, 250_000, Optional.empty());
        for (int i = 0; i < 300; i++) step(i, r -> Optional.empty());
        assertEquals(0, sys.activeDetonations());
        assertTrue(sys.ledger(KEY).orElseThrow().balanced());
    }

    @Test void waveSinkThatThrowsOnAcceptBooksRemainderRefused() {
        sys.useWaves(new NullstarWaveRequest.Sink() {
            @Override public void accept(NullstarWaveRequest r) { throw new IllegalStateException("x"); }
            @Override public boolean reportsEnd() { return true; }
        });
        contact(CAPITAL, 250_000, Optional.empty());
        NullstarLedger l = sys.ledger(KEY).orElseThrow();
        assertEquals(250_000, l.get(Bucket.DISSIPATED_REFUSED));
        for (int i = 0; i < 45; i++) step(i, r -> Optional.empty());
        assertEquals(0, sys.activeDetonations());
    }

    @Test void aShipUnboundAtContactIsReanchoredInHerOwnSpaceBeforeTheFirstPulse() {
        contact(CAPITAL, 250_000, Optional.of(SHIP)); // no frame bound yet: geometry held in world space
        engine.frame = Optional.of(new dev.voidcraft.model.space.ShipFrame(DIM,
                new dev.voidcraft.model.space.ModelPoint(0, 0, 0), new WorldPoint(10, 0, 0),
                dev.voidcraft.model.space.Rotation.IDENTITY, 1.0));
        step(0, r -> Optional.of(spentArmor(r.energy())));
        // the centre pulse starts half a cell before the contact, in the world, not ten metres off it
        assertEquals(new WorldPoint(10.0, 64.5, 10.5), engine.requests.get(0).impact());
        engine.frame = Optional.of(new dev.voidcraft.model.space.ShipFrame(DIM,
                new dev.voidcraft.model.space.ModelPoint(0, 0, 0), new WorldPoint(13, 0, 0),
                dev.voidcraft.model.space.Rotation.IDENTITY, 1.0));
        step(1, r -> Optional.of(spentArmor(r.energy())));
        // and from then on follows her: she moved 3 m, so does the next corridor line (offset sideways, not along x)
        assertEquals(13.0, engine.requests.get(1).impact().x(), 1e-9);
    }
}
