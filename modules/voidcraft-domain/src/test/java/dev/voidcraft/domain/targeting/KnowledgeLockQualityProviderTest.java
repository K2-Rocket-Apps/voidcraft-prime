package dev.voidcraft.domain.targeting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.model.lock.LockQuality;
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
        return new KnowledgeLockQualityProvider(fixture.ledger, new TargetSolutionService(
                fixture.ledger, fixture.discovered, fixture.registry,
                TargetSolutionTuning.DEFAULT));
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
}
