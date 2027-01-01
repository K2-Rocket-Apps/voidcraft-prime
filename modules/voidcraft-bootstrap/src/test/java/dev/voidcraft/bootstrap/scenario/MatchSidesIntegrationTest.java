package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ALICE;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.BOB;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.COUNTDOWN;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.told;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.DamageProtectionPolicies;
import dev.voidcraft.bootstrap.match.MatchBlockRule;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchRuntime;
import dev.voidcraft.bootstrap.match.MatchSide;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Issue #314 in process, on the production match runtime and production systems: the match puts each ship on her
 * side and each participant aboard one ship, and from that one assignment IFF reads allies FRIENDLY, two humans of
 * side A both damage side B while their friendly fire is refused, side B's player is refused side A's consoles by
 * name, and the reset leaves nothing of it behind.
 */
class MatchSidesIntegrationTest {

    static final UUID CAROL = UUID.fromString("00000000-0000-0000-0000-0000000314c0");

    @Test
    void sidesCrewClaimsAndConsolesAllComeFromTheMatch() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.people.join(CAROL, "survival");
        MatchSideRegistry sides = rig.harness.sides;
        assertEquals(0, sides.ships(), "no match, no sides");

        rig.runtime.start(List.of(ALICE, BOB, CAROL), OptionalInt.of(1), OptionalInt.empty(), "the console");
        assertEquals(MatchSide.A, rig.runtime.crewSlotOf(ALICE).orElseThrow().side());
        assertEquals(MatchSide.B, rig.runtime.crewSlotOf(BOB).orElseThrow().side());
        assertEquals(MatchSide.A, rig.runtime.crewSlotOf(CAROL).orElseThrow().side(), "dealt A, B, A");
        rig.until(MatchState.COUNTDOWN, 6_000);
        ShipKey a1 = rig.ship("Endeavour A1");
        ShipKey b1 = rig.ship("Endeavour B1");
        assertEquals(Optional.of(MatchRuntime.sideId(MatchSide.A)), sides.sideOf(a1));
        assertEquals(Optional.of(MatchRuntime.sideId(MatchSide.B)), sides.sideOf(b1));
        assertEquals(Optional.of(a1), sides.crewShipOf(actor(ALICE)));
        assertEquals(Optional.of(a1), sides.crewShipOf(actor(CAROL)));
        assertEquals(Optional.of(b1), sides.crewShipOf(actor(BOB)));
        assertTrue(told(rig, ALICE, "You crew Endeavour A1 (Side A)"), String.join("\n", rig.people.told(ALICE)));
        assertTrue(told(rig, BOB, "You crew Endeavour B1 (Side B)"));
        rig.until(MatchState.LIVE, COUNTDOWN + 5);

        // IFF: the other side is HOSTILE from the start, before anybody has fired.
        assertEquals(IffRelation.HOSTILE, rig.harness.iff.assess(b1, a1));
        assertEquals(IffRelation.HOSTILE, rig.harness.iff.assess(a1, b1));

        // A Fleet Battle allows neither camouflage nor the cloak (the owner's ruling), on either side.
        for (var mode : List.of(dev.voidcraft.model.hullfield.StealthMode.CAMOUFLAGE,
                dev.voidcraft.model.hullfield.StealthMode.CLOAK)) {
            for (ShipKey ship : List.of(a1, b1)) {
                var refused = rig.harness.hullFields.setStealth(rig.harness.world.handleOf(ship), mode,
                        rig.harness.tick());
                assertEquals(java.util.Optional.of(dev.voidcraft.model.hullfield.HullFieldFaultCode.MATCH_FORBIDS),
                        refused.fault(), mode + " on " + ship);
            }
        }

        // Damage: both of side A's humans hit side B; side A's own hull is friendly fire, refused and named.
        assertTrue(rig.harness.protection.policy().evaluate(probe(b1, ALICE, a1)).allowed());
        assertTrue(rig.harness.protection.policy().evaluate(probe(b1, CAROL, a1)).allowed());
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON,
                rig.harness.protection.policy().evaluate(probe(a1, ALICE, a1)).reason());
        int enemyBlocks = hull(rig, b1);
        blast(rig, b1, ALICE, a1, 0);
        int afterAlice = hull(rig, b1);
        assertTrue(afterAlice < enemyBlocks,
                "Alice's blast took blocks off side B: " + enemyBlocks + " -> " + afterAlice);
        blast(rig, b1, CAROL, a1, 1);
        assertTrue(hull(rig, b1) < afterAlice, "and so did Carol's");
        int ownBlocks = hull(rig, a1);
        blast(rig, a1, ALICE, a1, 0);
        assertEquals(ownBlocks, hull(rig, a1), "friendly fire took nothing");

        // Consoles: Bob, of side B, is refused side A's Helm by name; Alice, her crew, is seated at it.
        StationDescriptor helm = rig.harness.stations.stationsOf(a1, StationRoles.HELM).get(0);
        rig.harness.world.placeActor(a1, actor(BOB), helm.cell());
        rig.harness.world.placeActor(a1, actor(ALICE), helm.cell());
        assertEquals(StationFaultCode.NOT_CREW, open(rig, a1, helm, BOB, 31_401L).fault().orElseThrow().code());
        assertTrue(open(rig, a1, helm, ALICE, 31_402L).isAvailable());
        StationDescriptor chair = rig.harness.stations.stationsOf(a1, StationRoles.CAPTAIN).get(0);
        assertEquals(StationFaultCode.NOT_CREW, open(rig, a1, chair, BOB, 31_403L).fault().orElseThrow().code(),
                "nor the Captain's chair a takeover would start from");
        rig.harness.stationGateway.closeSession(new SessionKey(31_402L, 1), rig.harness.tick());

        // Blocks: every block of both ships and the arena is guarded from every player's hands; the world beyond is
        // not.
        MatchBlockRule rule = new MatchBlockRule(() -> rig.runtime, sides, rig.harness.world.locator());
        BlockCell ours = rig.harness.world.placedBlocks(a1).keySet().iterator().next();
        BlockCell theirs = rig.harness.world.placedBlocks(b1).keySet().iterator().next();
        ArenaSite site = rig.runtime.run().orElseThrow().context().site().orElseThrow();
        BlockCell pad = site.cell(0, 0, 0);
        BlockCell faraway = new BlockCell(-900_000, 70, -900_000);
        assertTrue(rule.guards(PlacedBlock.host(FakeShipWorld.OVERWORLD, ours)),
                "her own crew may not break her either");
        assertTrue(rule.guards(PlacedBlock.host(FakeShipWorld.OVERWORLD, theirs)));
        assertTrue(rule.guards(PlacedBlock.host(site.dimension(), pad)), "the arena");
        assertFalse(rule.guards(PlacedBlock.host(site.dimension(), faraway)));

        // The reset forgets every side and crew assignment before it deletes a ship, and lets go of every block.
        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertEquals(0, sides.ships());
        assertEquals(0, sides.crew());
        assertFalse(rule.guards(PlacedBlock.host(site.dimension(), pad)));
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
    }

    private static ActorKey actor(UUID person) {
        return ActorKeys.fromUuid(person);
    }

    private static dev.voidcraft.model.station.StationResult<?> open(MatchRuntimeIntegrationTest.Rig rig, ShipKey ship,
            StationDescriptor station, UUID person, long session) {
        return rig.harness.stationGateway.openSession(new SessionKey(session, 1), actor(person),
                rig.harness.world.handleOf(ship), station.id(), StationAccessMode.PHYSICAL, rig.harness.tick());
    }

    private static dev.voidcraft.model.damage.DamageHit probe(ShipKey target, UUID person, ShipKey from) {
        return new dev.voidcraft.model.damage.DamageHit(new ShipHandle(target,
                dev.voidcraft.model.ship.ShipEpoch.INITIAL), 1L, WorldPoint.ORIGIN, Optional.empty(), 1, 0, 1000,
                DamageKind.RAY, 0, 1, "test:match-sides", 1L, Optional.of(DamageProvenance.station(actor(person),
                        from, new SessionKey(9L, 1L))));
    }

    /** One internal blast inside a ship's keel plating, fired by a crew member of a ship, through the damage engine. */
    static void blast(MatchRuntimeIntegrationTest.Rig rig, ShipKey target, UUID person, ShipKey from,
            int offset) {
        ScenarioHarness harness = rig.harness;
        ScenarioShip ship = rig.runtime.run().orElseThrow().context().ships().stream()
                .filter(each -> each.key().equals(target)).findFirst().orElseThrow();
        ShipHandle handle = harness.world.handleOf(target);
        BlockCell local = keel(harness, ship, handle, offset);
        WorldPoint impact = new ScenarioReadouts(harness.systems).world(ship, local).orElseThrow();
        long frame = harness.damageDriver.boundFrameVersion(handle).orElseThrow();
        DamageRequest request = new DamageRequest(handle, frame, impact, impact, Optional.empty(), 6_000, 500,
                DamageKind.SECONDARY_BLAST, DamageIngress.PRIMARY, 1, 0, "test:issue-314",
                harness.damageDriver.state().mintRequestSequence(target),
                Optional.of(DamageProvenance.station(actor(person), from, new SessionKey(9L, 1L))));
        assertTrue(harness.damageDriver.submit(DamageOrigin.SERVER, request).isAvailable());
        harness.step(null);
        harness.step(null);
    }

    /** A placed block of the hull, a different one for each offset: where an internal blast is set off. */
    private static BlockCell keel(ScenarioHarness harness, ScenarioShip ship, ShipHandle handle, int offset) {
        List<BlockCell> cells = harness.world.placedBlocks(handle.ship()).keySet().stream()
                .sorted(java.util.Comparator.comparingInt(BlockCell::y).thenComparingInt(BlockCell::z)
                        .thenComparingInt(BlockCell::x))
                .toList();
        assertFalse(cells.isEmpty(), ship + " has blocks");
        return cells.get(Math.min(cells.size() - 1, cells.size() / 3 + offset * 50));
    }

    /**
     * A ship's hull blocks, not counting breach fields (ADR-0148): an emitter seals a blast's hole with field blocks
     * at once, so the placed-block count alone would not show what the blast took.
     */
    private static int hull(MatchRuntimeIntegrationTest.Rig rig, ShipKey ship) {
        return (int) rig.harness.world.placedBlocks(ship).values().stream()
                .filter(type -> !dev.voidcraft.domain.hullfield.HullFieldTypes.BREACH_FIELD_BLOCK.equals(type))
                .count();
    }
}
