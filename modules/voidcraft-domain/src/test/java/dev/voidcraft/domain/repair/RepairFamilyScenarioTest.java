package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 8's first required family: the scoped repair kinds driven through success,
 * refusal, interruption, resource exhaustion, protection, range, and stale-version scenarios.
 *
 * <p>Six of the eight {@code RepairKind} values are covered here — {@code HULL_SEAL},
 * {@code CONDUIT}, {@code CONSOLE}, {@code COOLANT_PATH} in both its block and component forms,
 * {@code COMPONENT}, and {@code SUPPRESS_HAZARD}. The two emergency-cable kinds are not, because
 * neither can be reached through {@code report} plus {@code start}: they are minted by
 * {@code startEmergencyCable} from a sampled cell. {@code EmergencyCableScenarioTest} covers the
 * lifetime rules and {@code RepairRestorationIntegrationTest} covers placement and maintenance
 * through the real action path.
 *
 * <p>Each case drives the authoritative loop rather than a helper: {@code report} mints the
 * server-issued work order, {@code start} escrows, {@code advance} performs the configured work
 * while re-validating access every tick, and {@code commit} is the only thing that mutates the
 * world. Nothing here reaches past {@link RepairSystem} to set a block, a component, or a graph.
 */
class RepairFamilyScenarioTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(3L));
    private static final ActorKey CREW = new ActorKey(11L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId CONDUIT = new BlockTypeId("voidcraft", "power_conduit");
    private static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    private static final BlockTypeId COOLANT = new BlockTypeId("voidcraft", "coolant_conduit");

    private final AtomicLong actions = new AtomicLong(1L);

    @Test
    void everyPhysicalBlockFamilyRestoresItsOwnBlockTypeThroughAP8MutationPlan() {
        record Family(RepairKind kind, BlockTypeId restored, BlockCell cell) {
        }
        for (Family family : new Family[] {
                new Family(RepairKind.HULL_SEAL, HULL, new BlockCell(1, 0, 0)),
                new Family(RepairKind.CONDUIT, CONDUIT, new BlockCell(2, 0, 0)),
                new Family(RepairKind.CONSOLE, CONSOLE, new BlockCell(3, 0, 0)),
                new Family(RepairKind.COOLANT_PATH, COOLANT, new BlockCell(4, 0, 0))}) {
            RepairFixtures fixtures = fixtures();
            RepairTaskId task = fixtures.repairs().report(
                    SHIP,
                    family.kind(),
                    new RepairTarget.Block(family.cell()),
                    family.restored(),
                    "damage:family",
                    new TickStamp(1L)).orElseThrow();
            RepairActionKey action = nextAction();

            RepairResult result = run(fixtures, action, task, new RepairTarget.Block(family.cell()));

            assertEquals(RepairStatus.COMPLETED, result.status(), family.kind() + " should complete");
            assertEquals(family.restored(), fixtures.blocks().typeAt(family.cell()),
                    family.kind() + " must restore its own block type");
            assertEquals(1, fixtures.blocks().committed().size(),
                    family.kind() + " must reach the world through exactly one mutation plan");
            assertEquals(
                    List.of(new BlockMutation.SetBlock(family.cell(), family.restored())),
                    fixtures.blocks().committed().get(0).mutations(),
                    family.kind() + " must set its own cell and nothing else");
            assertTrue(fixtures.inventory().consumed(action), family.kind() + " must spend its escrow");
            assertTrue(fixtures.repairs().tasks(SHIP).isEmpty(), family.kind() + " must clear its work order");
        }
    }

    @Test
    void eachFamilyEscrowsExactlyTheToolAndMaterialItsServerRecipeNames() {
        record Expected(RepairKind kind, BlockTypeId material, String tool) {
        }
        for (Expected expected : new Expected[] {
                new Expected(RepairKind.HULL_SEAL, HULL, RepairTools.HULL_SEALER.path()),
                new Expected(RepairKind.CONDUIT, CONDUIT, RepairTools.CONDUIT_SPLICER.path()),
                new Expected(RepairKind.CONSOLE, new BlockTypeId("voidcraft", "console_parts"),
                        RepairTools.CONSOLE_KIT.path()),
                new Expected(RepairKind.COOLANT_PATH, COOLANT, RepairTools.COOLANT_PATCH.path())}) {
            RepairFixtures fixtures = fixtures();
            BlockCell cell = new BlockCell(9, 0, 0);
            RepairTaskId task = fixtures.repairs().report(
                    SHIP, expected.kind(), new RepairTarget.Block(cell), "damage:recipe",
                    new TickStamp(1L)).orElseThrow();
            RepairActionKey action = nextAction();

            fixtures.repairs().start(new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));

            assertEquals(expected.material(),
                    fixtures.inventory().escrowedFor(action).orElseThrow().type(),
                    expected.kind() + " must escrow its declared material");
            assertEquals(expected.tool(),
                    fixtures.inventory().requestedTools().get(0).path(),
                    expected.kind() + " must validate its declared tool");
        }
    }

    @Test
    void componentRepairRestoresTheRegisteredComponentThroughItsRevisionFencedUpdate() {
        ComponentRegistry registry = registry();
        RepairFixtures fixtures = RepairFixtures.full(
                new RepairFixtures.TestBlocks(SHIP), null, registry);
        ComponentRecord damaged = damagedConsumer(registry, new BlockCell(5, 1, 0));
        RepairTarget target = new RepairTarget.Component(
                damaged.key(), damaged.revision(), damaged.placement().cell());
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.COMPONENT, target, "damage:component", new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();

        RepairResult result = run(fixtures, action, task, target);

        ComponentRecord restored = registry.get(damaged.key(), SHIP.ship()).orElseThrow();
        assertEquals(RepairStatus.COMPLETED, result.status());
        assertEquals(restored.health().maximum(), restored.health().current());
        assertEquals(ComponentOperatingState.OPERATIONAL, restored.operatingState());
        assertNotEquals(damaged.revision(), restored.revision(),
                "a repair must advance the component revision the registry fences on");
    }

    @Test
    void componentRepairRefusesAStaleRevisionWithoutSpendingTheCrewsMaterial() {
        ComponentRegistry registry = registry();
        RepairFixtures fixtures = RepairFixtures.full(
                new RepairFixtures.TestBlocks(SHIP), null, registry);
        ComponentRecord damaged = damagedConsumer(registry, new BlockCell(6, 1, 0));
        RepairTarget stale = new RepairTarget.Component(
                damaged.key(), damaged.revision(), damaged.placement().cell());
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.COMPONENT, stale, "damage:stale", new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();
        fixtures.repairs().start(new RepairRequest(action, task, stale), new TickStamp(2L));
        // A second authoritative writer moves the component on before this action can commit.
        ComponentRecord current = registry.get(damaged.key(), SHIP.ship()).orElseThrow();
        registry.update(
                current.key(), SHIP.ship(), current.revision(),
                new ComponentHealth(40, 100), ComponentOperatingState.DEGRADED,
                current.extension(), ComponentCause.DAMAGE, new TickStamp(3L)).orElseThrow();

        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        RepairResult result = fixtures.repairs().resultOf(action).orElseThrow();
        assertEquals(RepairStatus.INTERRUPTED, result.status());
        assertEquals(RepairFaultCode.STALE_TARGET, result.fault().orElseThrow());
        assertTrue(fixtures.inventory().refunded(action), "a stale revision must refund the escrow");
        assertEquals(40, registry.get(damaged.key(), SHIP.ship()).orElseThrow().health().current(),
                "the refused repair must not overwrite the newer authoritative state");
    }

    @Test
    void coolantPathRepairClearsTheRetainedReactorFaultRatherThanAThermalView() {
        ComponentRegistry registry = registry();
        RepairFixtures fixtures = RepairFixtures.full(
                new RepairFixtures.TestBlocks(SHIP), null, registry);
        ComponentRecord reactor = healthyConsumer(registry, new BlockCell(7, 1, 0));
        fixtures.coolant().damage(reactor.key());
        RepairTarget target = new RepairTarget.Component(
                reactor.key(), reactor.revision(), reactor.placement().cell());
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.COOLANT_PATH, target, "damage:coolant", new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();

        RepairResult result = run(fixtures, action, task, target);

        assertEquals(RepairStatus.COMPLETED, result.status());
        assertFalse(fixtures.coolant().damaged(reactor.key()), "the retained cooling fault must be cleared");
    }

    @Test
    void hazardSuppressionRemovesTheRetainedHazardAndRefusesWhenNothingIsBurning() {
        RepairFixtures fixtures = RepairFixtures.full(
                new RepairFixtures.TestBlocks(SHIP), null, registry());
        BlockCell burning = new BlockCell(8, 0, 0);
        fixtures.hazards().ignite(burning);
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.SUPPRESS_HAZARD, new RepairTarget.Block(burning), "hazard:fire",
                new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();

        assertEquals(RepairStatus.COMPLETED, run(fixtures, action, task, new RepairTarget.Block(burning)).status());
        assertFalse(fixtures.hazards().burning(burning), "suppression must clear the retained hazard cell");

        RepairTaskId second = fixtures.repairs().report(
                SHIP, RepairKind.SUPPRESS_HAZARD, new RepairTarget.Block(burning), "hazard:fire",
                new TickStamp(6L)).orElseThrow();
        RepairActionKey later = nextAction();
        RepairResult refused = fixtures.repairs().start(
                new RepairRequest(later, second, new RepairTarget.Block(burning)), new TickStamp(7L));

        assertEquals(RepairStatus.REFUSED, refused.status());
        assertEquals(RepairFaultCode.TARGET_NOT_REPAIRABLE, refused.fault().orElseThrow());
        assertFalse(fixtures.inventory().held(later), "a refused start must not hold material");
    }

    @Test
    void aNamedAccessRefusalAtStartSpendsNothingAndIsRepeatableForTheSameActionKey() {
        for (RepairFaultCode refusal : new RepairFaultCode[] {
                RepairFaultCode.PROTECTION_DENIED,
                RepairFaultCode.OUT_OF_RANGE,
                RepairFaultCode.TOOL_MISSING,
                RepairFaultCode.ACTOR_UNAUTHORIZED,
                RepairFaultCode.CONTEXT_REFUSED}) {
            RepairFixtures fixtures = fixtures();
            BlockCell cell = new BlockCell(10, 0, 0);
            RepairTaskId task = fixtures.repairs().report(
                    SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:access",
                    new TickStamp(1L)).orElseThrow();
            RepairActionKey action = nextAction();
            fixtures.access().refuse(refusal);

            RepairResult first = fixtures.repairs().start(
                    new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));
            RepairResult replay = fixtures.repairs().start(
                    new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));

            assertEquals(RepairStatus.REFUSED, first.status());
            assertEquals(refusal, first.fault().orElseThrow());
            assertEquals(first, replay, "a replayed refusal must return the same immutable result");
            assertFalse(fixtures.inventory().held(action), refusal + " must not escrow material");
            assertEquals(BlockTypeId.AIR, fixtures.blocks().typeAt(cell), refusal + " must not touch the world");
        }
    }

    @Test
    void protectionWithdrawnMidWorkRefundsTheEscrowAndLeavesTheBreachOpen() {
        RepairFixtures fixtures = fixtures();
        BlockCell cell = new BlockCell(11, 0, 0);
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:claimed",
                new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();
        fixtures.repairs().start(new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));

        fixtures.access().refuse(RepairFaultCode.PROTECTION_DENIED);
        fixtures.repairs().advance(new TickStamp(4L));

        RepairResult result = fixtures.repairs().resultOf(action).orElseThrow();
        assertEquals(RepairStatus.INTERRUPTED, result.status());
        assertEquals(RepairFaultCode.PROTECTION_DENIED, result.fault().orElseThrow());
        assertTrue(fixtures.inventory().refunded(action));
        assertEquals(BlockTypeId.AIR, fixtures.blocks().typeAt(cell));
        assertEquals(1, fixtures.repairs().tasks(SHIP).size(), "the work order must survive a refused action");
    }

    @Test
    void anEmptyInventoryRefusesTheStartAndTheSameCrewSucceedsOnceRestocked() {
        RepairFixtures fixtures = fixtures();
        BlockCell cell = new BlockCell(12, 0, 0);
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:stores",
                new TickStamp(1L)).orElseThrow();
        fixtures.inventory().exhaust();

        RepairResult refused = fixtures.repairs().start(
                new RepairRequest(nextAction(), task, new RepairTarget.Block(cell)), new TickStamp(2L));

        assertEquals(RepairStatus.REFUSED, refused.status());
        assertEquals(RepairFaultCode.MATERIAL_MISSING, refused.fault().orElseThrow());

        fixtures.inventory().restock();
        RepairActionKey second = nextAction();
        assertEquals(RepairStatus.COMPLETED, run(fixtures, second, task, new RepairTarget.Block(cell)).status());
        assertEquals(HULL, fixtures.blocks().typeAt(cell));
    }

    @Test
    void aWorldThatRefusesTheMutationPlanRefundsRatherThanConsumingTheMaterial() {
        RepairFixtures fixtures = fixtures();
        BlockCell cell = new BlockCell(13, 0, 0);
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:refused",
                new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();
        fixtures.repairs().start(new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.blocks().refuseCommits();

        fixtures.repairs().commit(new TickStamp(5L));

        RepairResult result = fixtures.repairs().resultOf(action).orElseThrow();
        assertEquals(RepairStatus.INTERRUPTED, result.status());
        assertEquals(RepairFaultCode.COMMIT_REFUSED, result.fault().orElseThrow());
        assertTrue(fixtures.inventory().refunded(action), "a refused commit must return the material");
        assertFalse(fixtures.inventory().consumed(action));
    }

    @Test
    void workIsRevalidatedEveryTickRatherThanOnlyAtStartAndCommit() {
        RepairFixtures fixtures = fixtures();
        BlockCell cell = new BlockCell(14, 0, 0);
        RepairTaskId task = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:revalidate",
                new TickStamp(1L)).orElseThrow();
        RepairActionKey action = nextAction();

        fixtures.repairs().start(new RepairRequest(action, task, new RepairTarget.Block(cell)), new TickStamp(2L));
        int afterStart = fixtures.access().validations();
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));

        assertEquals(afterStart + 2, fixtures.access().validations(),
                "every advance must ask the authoritative access gate again");
    }

    private RepairFixtures fixtures() {
        return RepairFixtures.full(new RepairFixtures.TestBlocks(SHIP), null, registry());
    }

    private static ComponentRegistry registry() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        return new ComponentRegistry(types);
    }

    private RepairActionKey nextAction() {
        return new RepairActionKey(CREW, actions.getAndIncrement());
    }

    private static ComponentRecord damagedConsumer(ComponentRegistry registry, BlockCell cell) {
        ComponentRecord fresh = healthyConsumer(registry, cell);
        return registry.update(
                fresh.key(),
                SHIP.ship(),
                fresh.revision(),
                new ComponentHealth(10, 100),
                ComponentOperatingState.INOPERATIVE,
                fresh.extension(),
                ComponentCause.DAMAGE,
                new TickStamp(1L)).orElseThrow();
    }

    private static ComponentRecord healthyConsumer(ComponentRegistry registry, BlockCell cell) {
        return registry.register(
                SHIP.ship(),
                PowerTypes.CONSUMER,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(
                        PowerTypes.CONSUMER,
                        PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND,
                        PowerDiscoveryRules.DEFAULT_LINK_CAPACITY,
                        true)),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
    }

    private static RepairResult run(
            RepairFixtures fixtures, RepairActionKey action, RepairTaskId task, RepairTarget target) {
        fixtures.repairs().start(new RepairRequest(action, task, target), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));
        return fixtures.repairs().resultOf(action).orElseThrow();
    }
}
