package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ALICE;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.BOB;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.COUNTDOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.bootstrap.match.MatchCrew;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchKit;
import dev.voidcraft.bootstrap.match.MatchRepairAccess;
import dev.voidcraft.bootstrap.match.MatchSeats;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Issue #316 in process, on the production match runtime and production systems: four participants on two ships are
 * each given a distinct seat and put within 2 m of its console on a hull that is moving, issued their seat's kit in
 * place of their own inventory, never put in Creative, and given their own mode, inventory and place back at the end;
 * a crew member repairs a conduit of their own ship with that kit and no operator level, and is refused the enemy's;
 * a role request moves a player to a free seat and is refused a held one, an unknown one and a flood.
 */
class MatchCrewIntegrationTest {

    static final UUID CAROL = UUID.fromString("00000000-0000-0000-0000-0000000316c0");
    static final UUID DAVE = UUID.fromString("00000000-0000-0000-0000-0000000316d0");
    /** The most a player's feet may stand from their console's centre and still be at it. */
    static final double AT_CONSOLE = 2.0;

    @Test
    void fourParticipantsAreSeatedKittedOnAMovingHullAndGivenEverythingBack() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        rig.people.join(CAROL, "creative");
        rig.people.join(DAVE, "survival");
        List<UUID> four = List.of(ALICE, BOB, CAROL, DAVE);
        for (UUID person : four) {
            rig.people.carry(person, "own:diamond_pickaxe", "own:bread");
        }
        // Carol asks for Engineering; Alice and Carol are dealt side A, Bob and Dave side B.
        rig.runtime.start(four, Map.of(CAROL, MatchRole.ENGINEERING), OptionalInt.of(1), OptionalInt.empty(),
                "the console");
        assertEquals(MatchRole.HELM, rig.runtime.crewPostOf(ALICE).orElseThrow().role());
        assertEquals(MatchRole.ENGINEERING, rig.runtime.crewPostOf(CAROL).orElseThrow().role(), "her preference");
        assertEquals(MatchRole.HELM, rig.runtime.crewPostOf(BOB).orElseThrow().role());
        assertEquals(MatchRole.TACTICAL, rig.runtime.crewPostOf(DAVE).orElseThrow().role());

        // Nothing is issued where they stand while the ships are built: the kit is issued aboard (ADR-0143 D4).
        rig.harness.step(null);
        for (UUID person : four) {
            assertTrue(rig.people.kit(person).isEmpty(), person + " holds no kit before boarding");
            assertTrue(rig.people.inventory(person).contains("own:diamond_pickaxe"));
        }
        assertTrue(MatchKit.of(MatchRole.ENGINEERING).size() > MatchKit.of(MatchRole.HELM).size(),
                "an engineer carries every repair tool");

        rig.until(MatchState.COUNTDOWN, 6_000);
        ShipKey a1 = rig.ship("Endeavour A1");
        ShipKey b1 = rig.ship("Endeavour B1");
        // Both hulls are under way before anybody is put aboard.
        rig.harness.world.setVelocities(a1, new WorldVector(6, 0, 0), new WorldVector(0, 0.02, 0));
        rig.harness.world.setVelocities(b1, new WorldVector(0, 0, -6), WorldVector.ZERO);
        WorldPoint a1Before = frame(rig, "Endeavour A1").worldAnchor();
        rig.harness.step(null);
        rig.harness.step(null);
        Map<UUID, WorldPoint> boarded = new HashMap<>();
        for (UUID person : four) {
            boarded.put(person, rig.stage.boardedAt(person).orElseThrow(() -> new AssertionError(person
                    + " was not boarded: " + rig.runtime.status())));
            assertAtConsole(rig, person, boarded.get(person));
        }
        assertDistinctSeats(rig, four);
        // Aboard, the kit replaces their own inventory.
        for (UUID person : four) {
            MatchRole role = rig.runtime.crewPostOf(person).orElseThrow().role();
            assertEquals(MatchKit.of(role), rig.people.kit(person), person + " holds the " + role + " kit");
            assertFalse(rig.people.inventory(person).contains("own:diamond_pickaxe"));
        }
        assertTrue(rig.people.told(ALICE).stream().anyMatch(line -> line.contains("You are at Endeavour A1's Helm")),
                String.join("\n", rig.people.told(ALICE)));

        rig.until(MatchState.LIVE, COUNTDOWN + 5);
        for (int i = 0; i < 40; i++) {
            // Kept under way: nothing aboard flies her, so she would otherwise coast to a stop.
            rig.harness.world.setVelocities(a1, new WorldVector(6, 0, 0), new WorldVector(0, 0.02, 0));
            rig.harness.step(null);
        }
        double moved = distance(a1Before, frame(rig, "Endeavour A1").worldAnchor());
        assertTrue(moved > 5, "she has moved " + moved + " m since boarding began");

        // Role swap on the moving hull: Alice takes the free Captain's seat and is moved to it, where the hull is now.
        assertTrue(rig.runtime.requestRole(ALICE, "captain").get(0).contains("Captain"));
        rig.harness.step(null);
        WorldPoint captain = rig.stage.boardedAt(ALICE).orElseThrow();
        assertNotEquals(boarded.get(ALICE), captain);
        assertAtConsole(rig, ALICE, captain);
        assertEquals(MatchKit.of(MatchRole.HELM), rig.people.kit(ALICE),
                "the Captain's kit is the Helm's: a seat change issues nothing she was already issued");
        // Refusals: a seat a crewmate holds, too soon after the last request, and a seat that does not exist.
        for (int i = 0; i < 20; i++) {
            rig.harness.step(null);
        }
        MatchRefusedException held = assertThrows(MatchRefusedException.class,
                () -> rig.runtime.requestRole(ALICE, "engineering"));
        assertTrue(held.getMessage().contains("Engineering"), held.getMessage());
        MatchRefusedException flood = assertThrows(MatchRefusedException.class,
                () -> rig.runtime.requestRole(ALICE, "science"));
        assertTrue(flood.getMessage().contains("one seat request a second"), flood.getMessage());
        for (int i = 0; i < 20; i++) {
            rig.harness.step(null);
        }
        MatchRefusedException unknown = assertThrows(MatchRefusedException.class,
                () -> rig.runtime.requestRole(ALICE, "§kviewscreen\u0000" + "x".repeat(200)));
        assertFalse(unknown.getMessage().contains("§") || unknown.getMessage().contains("\u0000"),
                "a refusal never echoes control text: " + unknown.getMessage());
        assertThrows(MatchRefusedException.class, () -> rig.runtime.requestRole(UUID.randomUUID(), "helm"),
                "a stranger is crew of nothing");
        assertDistinctSeats(rig, four);

        // Damage Control carries every tool and more material: she is issued only what she was never issued, and a
        // change back and forth refills nothing. (A refused request counts towards the rate limit too.)
        for (int i = 0; i < 20; i++) {
            rig.harness.step(null);
        }
        rig.runtime.requestRole(ALICE, "damage_control");
        rig.harness.step(null);
        Map<String, Integer> carried = totals(rig.people.kit(ALICE));
        Map<String, Integer> engineer = totals(MatchKit.of(MatchRole.DAMAGE_CONTROL));
        assertEquals(engineer, carried, "topped up to the Damage Control kit exactly");
        for (int i = 0; i < 20; i++) {
            rig.harness.step(null);
        }
        rig.runtime.requestRole(ALICE, "captain");
        rig.harness.step(null);
        for (int i = 0; i < 20; i++) {
            rig.harness.step(null);
        }
        rig.runtime.requestRole(ALICE, "damage_control");
        rig.harness.step(null);
        assertEquals(engineer, totals(rig.people.kit(ALICE)), "no refill from changing seats");

        // A death destroys the kit and respawns her wherever vanilla does: she is boarded again and issued it again.
        rig.people.dieAndRespawn(BOB);
        assertTrue(rig.people.kit(BOB).isEmpty());
        rig.harness.step(null);
        assertAtConsole(rig, BOB, rig.stage.boardedAt(BOB).orElseThrow());
        assertEquals(MatchKit.of(MatchRole.HELM), rig.people.kit(BOB), "a whole kit again, aboard");

        // A participant who leaves is boarded again at their console when they come back.
        rig.people.leave(DAVE);
        rig.harness.step(null);
        rig.people.join(DAVE, "survival");
        rig.harness.step(null);
        assertAtConsole(rig, DAVE, rig.stage.boardedAt(DAVE).orElseThrow());

        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        for (UUID person : four) {
            assertFalse(rig.people.modeHistory(person).contains("creative") && !person.equals(CAROL),
                    person + " was never put in Creative: " + rig.people.modeHistory(person));
            assertEquals(List.of("own:diamond_pickaxe", "own:bread"), rig.people.inventory(person),
                    person + " has their own inventory back and no match item");
            assertTrue(rig.people.kit(person).isEmpty());
            assertTrue(rig.stage.returnedTo(person).isPresent(), person + " was put back where they stood");
        }
        // Carol came in Creative: the match held her in Adventure, then gave her own mode back.
        List<String> carol = rig.people.modeHistory(CAROL);
        assertEquals("adventure", carol.get(1), carol.toString());
        assertEquals("creative", rig.people.modeOf(CAROL));
        assertEquals("survival", rig.people.modeOf(ALICE));
        assertTrue(rig.runtime.lastProblems().isEmpty(), rig.runtime.lastProblems().toString());
    }

    @Test
    void crewRepairTheirOwnShipWithTheirKitAndNeverTheEnemys() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        // The operator rule refuses both players, as it refuses any player below level 2 on a live server; the crew
        // rule checks the tool in hand comes from their own kit, and their kit pays the material.
        rig.harness.playerRepairAccess = MatchRepairAccess.of(rig.harness.sides,
                (action, task) -> holds(rig, action.actor(), task.recipe().tool()) ? Optional.empty()
                        : Optional.of(RepairFaultCode.TOOL_MISSING),
                (action, task) -> Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED));
        rig.harness.playerRepairInventory = new KitInventory(rig);
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_000 + COUNTDOWN);
        ShipKey a1 = rig.ship("Endeavour A1");
        ShipKey b1 = rig.ship("Endeavour B1");

        RepairTask conduit = destroyConduit(rig, a1, BOB, b1);
        ActorKey alice = ActorKeys.fromUuid(ALICE);
        ActorKey bob = ActorKeys.fromUuid(BOB);
        RepairResult enemy = rig.harness.repairs.start(new RepairRequest(new RepairActionKey(bob, 1), conduit.id(),
                conduit.target()), rig.harness.tick());
        assertEquals(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED), enemy.fault(),
                "side B may not repair side A's ship: " + enemy);

        RepairActionKey key = new RepairActionKey(alice, 1);
        RepairResult own = rig.harness.repairs.start(new RepairRequest(key, conduit.id(), conduit.target()),
                rig.harness.tick());
        assertTrue(own.fault().isEmpty(), "her own crew, no operator level: " + own);
        for (int i = 0; i < 40 && rig.harness.repairs.resultOf(key).map(RepairResult::status)
                .orElse(RepairStatus.STARTED) != RepairStatus.COMPLETED; i++) {
            rig.harness.step(null);
        }
        assertEquals(RepairStatus.COMPLETED, rig.harness.repairs.resultOf(key).orElseThrow().status());
        BlockCell cell = ((dev.voidcraft.model.repair.RepairTarget.Block) conduit.target()).cell();
        BlockTypeId restored = rig.harness.world.placedBlocks(a1).get(cell);
        assertEquals(PowerTypes.CONDUIT_BLOCK, restored, "the conduit is back in her hull");
        assertEquals(1, ((KitInventory) rig.harness.playerRepairInventory).consumed,
                "paid from her kit");

        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean holds(MatchRuntimeIntegrationTest.Rig rig, ActorKey actor, RepairToolId tool) {
        UUID person = actor.equals(ActorKeys.fromUuid(ALICE)) ? ALICE : BOB;
        String id = tool.namespace() + ":" + tool.path();
        return rig.people.kit(person).stream().anyMatch(item -> item.id().equals(id));
    }

    /** Pays a repair's material out of the kit the match issued. */
    private static final class KitInventory implements RepairInventoryPort {
        private final MatchRuntimeIntegrationTest.Rig rig;
        int consumed;

        KitInventory(MatchRuntimeIntegrationTest.Rig rig) {
            this.rig = rig;
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            UUID person = action.actor().equals(ActorKeys.fromUuid(ALICE)) ? ALICE : BOB;
            String id = material.type().namespace() + ":" + material.type().path();
            boolean carries = rig.people.kit(person).stream()
                    .anyMatch(item -> item.id().equals(id) && item.count() >= material.count());
            return carries ? Optional.of(new RepairReservation(action)) : Optional.empty();
        }

        @Override
        public void consume(RepairReservation reservation) {
            consumed++;
        }

        @Override
        public void refund(RepairReservation reservation) {
        }
    }

    /** Side B's fire destroys a conduit of side A's ship, and the server issues a work order for it. */
    private static RepairTask destroyConduit(MatchRuntimeIntegrationTest.Rig rig, ShipKey target, UUID shooter,
            ShipKey from) {
        ScenarioHarness harness = rig.harness;
        ScenarioShip ship = rig.runtime.run().orElseThrow().context().ships().stream()
                .filter(each -> each.key().equals(target)).findFirst().orElseThrow();
        ShipHandle handle = harness.world.handleOf(target);
        List<BlockCell> conduits = harness.world.placedBlocks(target).entrySet().stream()
                .filter(block -> block.getValue().equals(PowerTypes.CONDUIT_BLOCK)).map(Map.Entry::getKey)
                .sorted(java.util.Comparator.comparingInt(BlockCell::y).thenComparingInt(BlockCell::z)
                        .thenComparingInt(BlockCell::x)).toList();
        assertFalse(conduits.isEmpty());
        for (int attempt = 0; attempt < 6; attempt++) {
            BlockCell cell = conduits.get(conduits.size() * attempt / 6);
            WorldPoint impact = new ScenarioReadouts(harness.systems).world(ship, cell).orElseThrow();
            long frame = harness.damageDriver.boundFrameVersion(handle).orElseThrow();
            DamageRequest request = new DamageRequest(handle, frame, impact, impact, Optional.empty(), 6_000, 500,
                    DamageKind.SECONDARY_BLAST, DamageIngress.PRIMARY, 1, 0, "test:issue-316",
                    harness.damageDriver.state().mintRequestSequence(target),
                    Optional.of(DamageProvenance.station(ActorKeys.fromUuid(shooter), from, new SessionKey(9L, 1L))));
            assertTrue(harness.damageDriver.submit(DamageOrigin.SERVER, request).isAvailable());
            harness.step(null);
            harness.step(null);
            Optional<RepairTask> task = harness.repairs.tasks(harness.world.handleOf(target)).stream()
                    .filter(each -> each.kind() == RepairKind.CONDUIT).findFirst();
            if (task.isPresent()) {
                return task.orElseThrow();
            }
        }
        throw new AssertionError("no blast left a conduit work order on " + ship);
    }

    private static Map<String, Integer> totals(List<dev.voidcraft.application.match.KitItem> kit) {
        Map<String, Integer> totals = new java.util.TreeMap<>();
        kit.forEach(item -> totals.merge(item.id(), item.count(), Integer::sum));
        return totals;
    }

    private static ShipFrame frame(MatchRuntimeIntegrationTest.Rig rig, String name) {
        return new ScenarioReadouts(rig.harness.systems).frame(rig.runtime.run().orElseThrow().context().ship(name))
                .orElseThrow();
    }

    private static void assertAtConsole(MatchRuntimeIntegrationTest.Rig rig, UUID person, WorldPoint feet) {
        MatchCrew.Post post = rig.runtime.crewPostOf(person).orElseThrow();
        ScenarioShip ship = rig.runtime.run().orElseThrow().context().ship(post.slot().name());
        ShipFrame now = frame(rig, post.slot().name());
        WorldPoint console = MatchSeats.console(now, ship, MatchSeats.seat(post.slot().hull(), post.role()));
        double gap = distance(feet, console);
        assertTrue(gap <= AT_CONSOLE, person + " stands " + gap + " m from " + post.slot().name() + "'s "
                + post.role() + " console (feet " + feet + ", console " + console + ")");
    }

    private static void assertDistinctSeats(MatchRuntimeIntegrationTest.Rig rig, List<UUID> people) {
        Set<String> seats = new HashSet<>();
        for (UUID person : people) {
            MatchCrew.Post post = rig.runtime.crewPostOf(person).orElseThrow();
            assertTrue(seats.add(post.slot().name() + "/" + post.role()), "two people at " + post);
        }
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        return Math.sqrt(Math.pow(a.x() - b.x(), 2) + Math.pow(a.y() - b.y(), 2) + Math.pow(a.z() - b.z(), 2));
    }
}
