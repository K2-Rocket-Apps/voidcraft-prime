package dev.voidcraft.domain.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36's scale claim: per-tick lock work is bounded by seats, not by ships or contacts.
 *
 * <p>These are assertions about <em>work counts</em> and stored sizes, never about timings. A
 * timing threshold that depends on the runner is a flake waiting to happen, and ADR-0003's
 * {@code ref-server} remains unregistered, so no absolute production budget is asserted here and no
 * performance improvement is claimed.
 */
class LockScaleTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private record Fleet(
            SweepFixtures.World fixture,
            List<ObserverContext> crew,
            TargetDesignationRegistry designations,
            LockRegistry locks,
            LockSystem system) {
    }

    private static Fleet fleet(int seats, int contacts) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        SweepFixtures.searchArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        for (int index = 0; index < contacts; index++) {
            dev.voidcraft.model.ship.ShipKey target =
                    new dev.voidcraft.model.ship.ShipKey(5_000L + index);
            SweepFixtures.equipTarget(fixture.registry, target);
            fixture.shields.put(target, SweepFixtures.shields(target));
            fixture.world.present(SweepFixtures.candidate(
                    target, new WorldPoint(0, 64, -200 - index), EmissionProfile.SILENT));
        }
        List<ObserverContext> crew = new ArrayList<>();
        for (int seat = 0; seat < seats; seat++) {
            ObserverContext observer = SweepFixtures.observer(
                    100L + seat, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
            fixture.ledger.register(observer);
            crew.add(observer);
        }
        fixture.run(10L, 400);
        TargetDesignationRegistry designations = new TargetDesignationRegistry();
        LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        LockSystem system = new LockSystem(
                fixture.ledger,
                designations,
                new TargetSolutionService(
                        fixture.ledger, fixture.discovered, TargetSolutionTuning.DEFAULT),
                locks,
                LockTuning.DEFAULT);
        return new Fleet(fixture, crew, designations, locks, system);
    }

    private static void designateEach(Fleet fleet, TickStamp now) {
        for (ObserverContext observer : fleet.crew()) {
            Optional<ContactRecord> held = fleet.fixture().ledger.knowledgeOf(observer.id())
                    .orElseThrow().contacts().stream().findFirst();
            held.ifPresent(contact -> fleet.designations()
                    .designate(observer.id(), TargetDesignation.ofHull(contact.token(), now)));
        }
    }

    @Test
    @DisplayName("a crew with no designations does no lock work, however many contacts they hold")
    void undesignatedCrewCostsNothing() {
        Fleet fleet = fleet(8, 12);
        assertTrue(fleet.fixture().ledger.all().stream()
                .anyMatch(knowledge -> !knowledge.contacts().isEmpty()),
                "the fixture must actually hold contacts for this to mean anything");
        assertEquals(0, fleet.system().tick(new TickStamp(500L)));
        assertEquals(0, fleet.locks().size());
    }

    @Test
    @DisplayName("per-tick work tracks seats rather than contacts")
    void workTracksSeatsNotContacts() {
        Fleet few = fleet(4, 4);
        Fleet many = fleet(4, 16);
        designateEach(few, new TickStamp(500L));
        designateEach(many, new TickStamp(500L));
        few.system().tick(new TickStamp(501L));
        many.system().tick(new TickStamp(501L));

        assertEquals(few.system().tick(new TickStamp(502L)), many.system().tick(new TickStamp(502L)),
                "four times the contacts must not cost four times the lock work");
    }

    @Test
    @DisplayName("one seat's locks stay inside the tuned cap however often it re-designates")
    void oneSeatCannotGrowTheRegistry() {
        Fleet fleet = fleet(1, 16);
        ObserverContext observer = fleet.crew().get(0);
        List<ContactRecord> contacts =
                new ArrayList<>(fleet.fixture().ledger.knowledgeOf(observer.id())
                        .orElseThrow().contacts());
        long tick = 500L;
        for (ContactRecord contact : contacts) {
            fleet.designations().designate(observer.id(),
                    TargetDesignation.ofHull(contact.token(), new TickStamp(tick)));
            fleet.system().tick(new TickStamp(++tick));
            fleet.system().tick(new TickStamp(++tick));
        }
        assertTrue(fleet.locks().allOf(observer.id()).size()
                        <= LockTuning.DEFAULT.maxLocksPerObserver(),
                "a seat cycling through contacts must not accumulate a lock per contact");
        assertEquals(1, fleet.locks().observers());
    }

    @Test
    @DisplayName("retiring every seat leaves nothing behind")
    void retirementEmptiesTheRegistry() {
        Fleet fleet = fleet(6, 6);
        designateEach(fleet, new TickStamp(500L));
        fleet.system().tick(new TickStamp(501L));
        fleet.system().tick(new TickStamp(502L));
        assertTrue(fleet.locks().size() > 0, "the fixture must hold locks for this to mean anything");
        for (ObserverContext observer : fleet.crew()) {
            fleet.system().retire(observer.id(), new TickStamp(600L));
        }
        assertEquals(0, fleet.locks().size());
        assertEquals(0, fleet.locks().observers());
    }
}
