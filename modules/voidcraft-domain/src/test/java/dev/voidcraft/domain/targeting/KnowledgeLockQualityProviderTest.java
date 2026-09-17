package dev.voidcraft.domain.targeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.lock.LockSystem;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: guided weapons stop steering by geometry and start steering by knowledge.
 *
 * <p>The substantive claim these tests make is the one in the first case: under the range-falloff
 * provider this replaces, a hull at two hundred metres was maximally lockable whether or not
 * anybody had looked at it. Here it is not lockable at all until somebody has.
 */
class KnowledgeLockQualityProviderTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final ShipHandle FIRING_SHIP =
            new ShipHandle(SweepFixtures.OBSERVER_SHIP, ShipEpoch.INITIAL);
    private static final TargetRef TARGET = new TargetRef(SweepFixtures.TARGET_SHIP);

    private static SweepFixtures.World armed() {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(
                SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        return fixture;
    }

    private static KnowledgeLockQualityProvider providerFor(SweepFixtures.World fixture) {
        return providerFor(fixture, new TargetDesignationRegistry());
    }

    private static KnowledgeLockQualityProvider providerFor(
            SweepFixtures.World fixture, TargetDesignationRegistry designations) {
        return providerFor(fixture, designations, TargetSolutionTuning.DEFAULT);
    }

    private static KnowledgeLockQualityProvider providerFor(
            SweepFixtures.World fixture,
            TargetDesignationRegistry designations,
            TargetSolutionTuning tuning) {
        return new KnowledgeLockQualityProvider(
                fixture.ledger,
                new TargetSolutionService(fixture.ledger, fixture.discovered, tuning),
                designations,
                new LockRegistry(LockTuning.DEFAULT),
                LockTuning.DEFAULT);
    }

    @Test
    @DisplayName("a ship nobody has detected cannot be locked, however close it is")
    void anUndetectedTargetIsNotAShot() {
        SweepFixtures.World fixture = armed();
        fixture.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        assertEquals(LockQuality.NONE,
                providerFor(fixture).query(FIRING_SHIP, TARGET, new TickStamp(9L)).quality());
    }

    @Test
    @DisplayName("detecting it makes it lockable")
    void aDetectedTargetBecomesLockable() {
        SweepFixtures.World fixture = armed();
        fixture.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        fixture.sweep.tick(new TickStamp(10L));
        assertTrue(providerFor(fixture)
                .query(FIRING_SHIP, TARGET, new TickStamp(10L)).quality().partsPerThousand() > 0);
    }

    @Test
    @DisplayName("scanning it deeper makes the lock better")
    void depthImprovesTheLock() {
        SweepFixtures.World shallow = armed();
        shallow.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        shallow.sweep.tick(new TickStamp(10L));
        int detection = providerFor(shallow)
                .query(FIRING_SHIP, TARGET, new TickStamp(10L)).quality().partsPerThousand();

        SweepFixtures.World deep = armed();
        deep.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        deep.run(10L, 400);
        int analysis = providerFor(deep)
                .query(FIRING_SHIP, TARGET, new TickStamp(410L)).quality().partsPerThousand();

        assertTrue(analysis > detection, analysis + " should beat " + detection);
    }

    @Test
    @DisplayName("the ship's fire control has the whole bridge's picture, not one chair's")
    void theBestSeatOnTheShipSetsTheQuality() {
        SweepFixtures.World fixture = armed();
        ObserverContext tactical = SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
        ObserverContext science = SweepFixtures.observer(
                2L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
        fixture.ledger.register(tactical);
        fixture.sweep.tick(new TickStamp(10L));
        // Science sits down after the sweep, so only Tactical holds the contact.
        fixture.ledger.register(science);
        assertTrue(providerFor(fixture)
                .query(FIRING_SHIP, TARGET, new TickStamp(10L)).quality().partsPerThousand() > 0,
                "one seat holding the contact is enough for the ship to lock");
    }

    @Test
    @DisplayName("another ship's crew knowing about the target does not help this one shoot")
    void knowledgeDoesNotLeakBetweenHulls() {
        SweepFixtures.World fixture = armed();
        fixture.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        fixture.sweep.tick(new TickStamp(10L));
        ShipHandle other = new ShipHandle(SweepFixtures.ALLY_SHIP, ShipEpoch.INITIAL);
        assertEquals(LockQuality.NONE,
                providerFor(fixture).query(other, TARGET, new TickStamp(10L)).quality());
    }

    /**
     * Designating a subsystem has to change something a weapon can observe, or the whole targeting
     * path is decorative. An analysis that has aged past its freshness window degrades the lock the
     * ship can take with it.
     */
    @Test
    @DisplayName("a standing designation on a stale analysis degrades the ship's lock")
    void aStaleDesignationDegradesTheLock() {
        SweepFixtures.World fixture = armed();
        SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
        ObserverContext tactical = SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
        fixture.ledger.register(tactical);
        fixture.run(10L, 400);

        // A short freshness window rather than a long wait: the contact itself must still be fresh,
        // because the property under test is that the *analysis* ageing costs the lock, not that
        // the track did. In play the two come apart whenever the survey array stops looking while a
        // search array keeps the track.
        TargetSolutionTuning brief = new TargetSolutionTuning(400, 750, 1000, 8, 500, 5);
        TickStamp later = new TickStamp(412L);
        int undesignated = providerFor(fixture, new TargetDesignationRegistry(), brief)
                .query(FIRING_SHIP, TARGET, later).quality().partsPerThousand();
        assertTrue(undesignated > 0, "the contact itself is still fresh");

        TargetDesignationRegistry designations = new TargetDesignationRegistry();
        int mount = fixture.discovered
                .discoveryOf(tactical.id(), SweepFixtures.TARGET_SHIP).orElseThrow()
                .subsystems().stream()
                .filter(identity -> identity.disclosedAsMount())
                .findFirst().orElseThrow().index();
        designations.designate(tactical.id(), TargetDesignation.ofSubsystem(
                fixture.ledger.knowledgeOf(tactical.id()).orElseThrow()
                        .of(SweepFixtures.TARGET_SHIP).orElseThrow().token(),
                mount, later));
        int designated = providerFor(fixture, designations, brief)
                .query(FIRING_SHIP, TARGET, later).quality().partsPerThousand();

        assertTrue(designated < undesignated,
                "aiming at a stale analysis should cost the ship lock quality: "
                        + designated + " vs " + undesignated);
    }

    @Test
    @DisplayName("a lock decays as the knowledge behind it ages")
    void staleKnowledgeIsAWorseLock() {
        SweepFixtures.World fixture = armed();
        fixture.ledger.register(SweepFixtures.observer(
                1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical()));
        fixture.run(10L, 400);
        KnowledgeLockQualityProvider provider = providerFor(fixture);
        int fresh = provider.query(FIRING_SHIP, TARGET, new TickStamp(410L))
                .quality().partsPerThousand();
        int aged = provider.query(FIRING_SHIP, TARGET, new TickStamp(470L))
                .quality().partsPerThousand();
        assertTrue(aged < fresh, aged + " should be worse than " + fresh);
    }

    /**
     * Issue #36: a held lock is an upgrade over a shot taken without one, and electronic warfare
     * moves the number the weapon actually gets.
     */
    private static final class Locked {

        final SweepFixtures.World fixture = armed();
        final TargetDesignationRegistry designations = new TargetDesignationRegistry();
        final LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        final ObserverContext tactical;
        final LockSystem lockSystem;
        final KnowledgeLockQualityProvider provider;
        long tick = 410L;

        Locked() {
            SweepFixtures.equipTarget(fixture.registry, SweepFixtures.TARGET_SHIP);
            tactical = SweepFixtures.observer(
                    1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(tactical);
            fixture.run(10L, 400);
            TargetSolutionService service = new TargetSolutionService(
                    fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT);
            lockSystem = new LockSystem(
                    fixture.ledger, designations, service, locks, LockTuning.DEFAULT);
            provider = new KnowledgeLockQualityProvider(
                    fixture.ledger, service, designations, locks, LockTuning.DEFAULT);
        }

        Locked designate() {
            designations.designate(tactical.id(), TargetDesignation.ofHull(
                    fixture.ledger.knowledgeOf(tactical.id()).orElseThrow()
                            .of(SweepFixtures.TARGET_SHIP).orElseThrow().token(),
                    new TickStamp(tick)));
            return this;
        }

        Locked jam(int permille) {
            lockSystem.useInterference(new dev.voidcraft.domain.ewar.InterferenceIndex() {

                @Override
                public int againstLock(dev.voidcraft.model.sensor.ObserverId who,
                        dev.voidcraft.model.ship.ShipKey target, TickStamp now) {
                    return permille;
                }

                @Override
                public int againstSuite(dev.voidcraft.model.ship.ShipKey ship, TickStamp now) {
                    return permille;
                }
            });
            return this;
        }

        Locked advance(int ticks) {
            for (int step = 0; step < ticks; step++) {
                TickStamp now = new TickStamp(++tick);
                // The sensors keep running while a fire-control channel converges, which is both
                // what happens in play and what keeps this comparing a lock against an unlocked
                // shot rather than against a contact that has quietly gone stale in the meantime.
                fixture.sweep.tick(now);
                lockSystem.tick(now);
            }
            return this;
        }

        /** What this same ship would get, at this same tick, holding no lock at all. */
        int unlockedQuality() {
            KnowledgeLockQualityProvider unlocked = new KnowledgeLockQualityProvider(
                    fixture.ledger,
                    new TargetSolutionService(
                            fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT),
                    designations,
                    new LockRegistry(LockTuning.DEFAULT),
                    LockTuning.DEFAULT);
            return unlocked.query(FIRING_SHIP, TARGET, new TickStamp(tick))
                    .quality().partsPerThousand();
        }

        int quality() {
            return provider.query(FIRING_SHIP, TARGET, new TickStamp(tick))
                    .quality().partsPerThousand();
        }

        LockQualityView view() {
            return provider.query(FIRING_SHIP, TARGET, new TickStamp(tick));
        }
    }

    @Test
    @DisplayName("a shot taken without a lock is capped, so locking is worth the time")
    void unlockedIsCapped() {
        Locked scene = new Locked();
        assertTrue(scene.quality() <= LockTuning.DEFAULT.unlockedCeilingPermille());
    }

    @Test
    @DisplayName("a held lock beats what the same ship would get, at the same tick, without one")
    void aHeldLockBeatsTheUnlockedCeiling() {
        Locked scene = new Locked().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
        int unlocked = scene.unlockedQuality();
        assertEquals(LockTuning.DEFAULT.unlockedCeilingPermille(), unlocked,
                "the fixture's contact is good enough for the ceiling to be what binds");
        assertTrue(scene.quality() > unlocked,
                scene.quality() + " should beat the unlocked " + unlocked);
    }

    @Test
    @DisplayName("jamming degrades an unlocked shot too, so declining to lock is no way to dodge it")
    void jammingDegradesTheUnlockedPathAsWell() {
        Locked scene = new Locked();
        int clean = scene.unlockedQuality();
        KnowledgeLockQualityProvider jammed = new KnowledgeLockQualityProvider(
                scene.fixture.ledger,
                new TargetSolutionService(
                        scene.fixture.ledger, scene.fixture.discovered, TargetSolutionTuning.DEFAULT),
                scene.designations,
                new LockRegistry(LockTuning.DEFAULT),
                LockTuning.DEFAULT);
        jammed.useInterference(new dev.voidcraft.domain.ewar.InterferenceIndex() {

            @Override
            public int againstLock(dev.voidcraft.model.sensor.ObserverId who,
                    dev.voidcraft.model.ship.ShipKey target, TickStamp now) {
                return 900;
            }

            @Override
            public int againstSuite(dev.voidcraft.model.ship.ShipKey ship, TickStamp now) {
                return 900;
            }
        });
        int degraded = jammed.query(FIRING_SHIP, TARGET, new TickStamp(scene.tick))
                .quality().partsPerThousand();
        assertTrue(degraded < clean, degraded + " should be worse than " + clean);
    }

    @Test
    @DisplayName("an acquisition in progress guides nothing, so launching early launches unguided")
    void anAcquisitionDoesNotYetGuide() {
        Locked scene = new Locked().designate().advance(2);
        assertTrue(scene.quality() <= LockTuning.DEFAULT.unlockedCeilingPermille(),
                "an acquiring lock falls back to the unlocked path rather than guiding");
    }

    @Test
    @DisplayName("jamming a held lock degrades the number the weapon gets")
    void jammingDegradesWhatTheWeaponGets() {
        Locked scene = new Locked().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
        int clean = scene.quality();
        scene.jam(800).advance(1);
        assertTrue(scene.quality() < clean, scene.quality() + " should be worse than " + clean);
    }

    @Test
    @DisplayName("guidance is handed the believed position, never the real one")
    void guidanceSteersByBelief() {
        Locked scene = new Locked().designate().advance(LockTuning.DEFAULT.acquireTicks() + 2);
        LockQualityView view = scene.view();
        assertTrue(view.believedPosition().isPresent(), "a lock that guides believes something");
        assertEquals(
                scene.fixture.ledger.knowledgeOf(scene.tactical.id()).orElseThrow()
                        .of(SweepFixtures.TARGET_SHIP).orElseThrow().estimate().position(),
                view.believedPosition().orElseThrow());
    }

    /**
     * Regression for the inversion an independent review demonstrated. A targeted jammer is emitted
     * by the hull being shot at and contributes nothing to a <em>suite</em> measurement, so a field
     * that only answers {@code againstSuite} left the unlocked path undegraded — and a degraded
     * lock, delivering a fraction of a quality already below the hold threshold, came out worse
     * than no lock at all. Releasing the designation became the correct response to being jammed,
     * which is the very hole this issue exists to close.
     *
     * <p>The field here is one a real emitter can produce: targeted jamming only, exactly as
     * {@code EwarSystem} builds it. The earlier test hand-wrote a field answering 900 to both
     * questions, which no single emitter can ever do, and that is why it passed.
     */
    private static dev.voidcraft.domain.ewar.InterferenceIndex targetedOnly(int permille) {
        return new dev.voidcraft.domain.ewar.InterferenceIndex() {

            @Override
            public int againstLock(dev.voidcraft.model.sensor.ObserverId who,
                    dev.voidcraft.model.ship.ShipKey target, TickStamp now) {
                return permille;
            }

            @Override
            public int againstSuite(dev.voidcraft.model.ship.ShipKey ship, TickStamp now) {
                return 0;
            }
        };
    }

    @Test
    @DisplayName("targeted jamming degrades an unlocked shot, so declining to lock dodges nothing")
    void targetedJammingIsNotDodgedByNotLocking() {
        Locked scene = new Locked();
        int clean = scene.unlockedQuality();
        scene.provider.useInterference(targetedOnly(900));
        int jammed = scene.quality();
        assertTrue(jammed < clean, jammed + " should be worse than the unjammed " + clean);
    }

    @Test
    @DisplayName("holding a lock is never worse than not holding one, however hard the jamming")
    void aLockIsNeverAPenalty() {
        for (int jamming : new int[] {0, 200, 400, 600, 800, 1000}) {
            Locked scene = new Locked();
            scene.lockSystem.useInterference(targetedOnly(jamming));
            scene.provider.useInterference(targetedOnly(jamming));
            scene.designate().advance(LockTuning.DEFAULT.acquireTicks() + 4);
            int withLock = scene.quality();

            Locked bare = new Locked();
            bare.provider.useInterference(targetedOnly(jamming));
            bare.advance(LockTuning.DEFAULT.acquireTicks() + 4);
            int withoutLock = bare.quality();

            assertTrue(withLock >= withoutLock,
                    "at " + jamming + " permille a lock gave " + withLock
                            + " and no lock gave " + withoutLock
                            + "; releasing the designation must never be the better play");
        }
    }
}
