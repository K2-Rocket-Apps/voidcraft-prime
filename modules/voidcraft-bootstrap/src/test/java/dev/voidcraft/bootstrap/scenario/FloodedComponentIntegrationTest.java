package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.condition.ComponentConditionLedger.FamilyCondition;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * What damage destroyed stays destroyed until it is rebuilt, whatever gets into its hole: water and lava that run in,
 * a fire that spreads into it, and their going away again. The ship, her condition and her Damage Control list read the
 * destroyed record, so a hole that floods must not make her look repaired (ADR-0038).
 */
class FloodedComponentIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000548");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    private final ScenarioHarness h = new ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips.OPEN);
    private ShipKey ship;

    @ParameterizedTest
    @CsvSource({"halcyon, water", "halcyon, lava", "halcyon, fire", "halcyon, chest", "drone, water"})
    void aDestroyedConduitIsStillDestroyedWhateverGetsIntoItsHole(String kind, String filling) {
        spawn(kind);
        ComponentRecord conduit = shootAwayAConduit();
        BlockCell cell = conduit.placement().cell();
        assertEquals(Optional.of(ComponentOperatingState.DESTROYED), stateOf(conduit.key()));
        assertTrue(h.repairs.destroyedBlockCells(ship).contains(cell), "and its rebuild is owed");

        put(cell, new BlockTypeId("minecraft", filling));
        steps(40);
        assertEquals(Optional.of(ComponentOperatingState.DESTROYED), stateOf(conduit.key()),
                filling + " in the hole is not a rebuild");
        assertTrue(h.repairs.destroyedBlockCells(ship).contains(cell), "and it is still owed");

        put(cell, BlockTypeId.AIR);
        steps(40);
        assertEquals(Optional.of(ComponentOperatingState.DESTROYED), stateOf(conduit.key()),
                "and with the " + filling + " gone the hole is as it was");

        put(cell, new BlockTypeId("voidcraft", "power_conduit"));
        steps(40);
        assertEquals(List.of(ComponentOperatingState.OPERATIONAL), h.registry.recordsOf(ship).stream()
                .filter(record -> record.placement().cell().equals(cell)).map(ComponentRecord::operatingState)
                .toList(), "a conduit put back is one that works, and the only one there");
        assertFalse(h.repairs.destroyedBlockCells(ship).contains(cell), "and nothing is owed");
    }

    /** The one a player puts back by hand is a new one, not the wreck of the one that was lost. */
    @Test
    void aConduitPutBackByHandWorks() {
        spawn("halcyon");
        BlockCell cell = shootAwayAConduit().placement().cell();
        put(cell, new BlockTypeId("voidcraft", "power_conduit"));
        steps(40);
        assertEquals(List.of(ComponentOperatingState.OPERATIONAL), h.registry.recordsOf(ship).stream()
                .filter(record -> record.placement().cell().equals(cell)).map(ComponentRecord::operatingState)
                .toList(), "it works, and it is the only one there");
        assertFalse(h.repairs.destroyedBlockCells(ship).contains(cell), "and nothing is owed");
    }

    /** A family shot away whole is a capability lost: water in the holes must not lower the alarm. */
    @Test
    void theBridgeStillReadsTheLossOnceTheHolesFlood() {
        spawn("drone");
        List<ComponentRecord> emitters = h.registry.recordsOf(ship).stream()
                .filter(record -> record.typeId().path().startsWith("shield")).toList();
        for (ComponentRecord emitter : emitters) {
            for (int i = 0; i < 6 && stands(emitter.placement().cell()); i++) {
                blast(emitter.placement().cell(), 20_000);
            }
            assertFalse(stands(emitter.placement().cell()), "her emitter is shot away");
        }
        steps(100);
        assertTrue(capabilityLost(), "she has no shield emitter left");
        String dry = condition();

        emitters.forEach(emitter -> put(emitter.placement().cell(), new BlockTypeId("minecraft", "water")));
        steps(100);
        assertTrue(capabilityLost(), "she has none under water either");
        assertEquals(dry, condition(), "what the bridge reads, dry against flooded");
    }

    /** Broken in place and then taken out by a crew is not a loss anybody is owed: its record goes with its block. */
    @Test
    void aBrokenComponentACrewTakesOutIsForgotten() {
        spawn("halcyon");
        ComponentRecord conduit = conduits().get(0);
        assertTrue(h.registry.update(conduit.key(), ship, conduit.revision(),
                new ComponentHealth(0, conduit.health().maximum()), ComponentOperatingState.DESTROYED,
                conduit.extension(), ComponentCause.DAMAGE, h.tick()).isAvailable());
        steps(5);
        put(conduit.placement().cell(), BlockTypeId.AIR);
        steps(40);
        assertEquals(Optional.empty(), stateOf(conduit.key()));
    }

    @Test
    void takingOutABrokenConduitUnderWaterDoesNotInventARebuild() {
        spawn("halcyon");
        ComponentRecord conduit = conduits().get(0);
        assertTrue(h.registry.update(conduit.key(), ship, conduit.revision(),
                new ComponentHealth(0, conduit.health().maximum()), ComponentOperatingState.DESTROYED,
                conduit.extension(), ComponentCause.DAMAGE, h.tick()).isAvailable());
        steps(5);
        put(conduit.placement().cell(), new BlockTypeId("minecraft", "water"));
        steps(40);
        assertFalse(h.repairs.owesRebuild(ship, conduit.placement().cell()));
        assertEquals(Optional.empty(), stateOf(conduit.key()));
    }

    @Test
    void aSecondHitThatTakesTheBlockRetiresItsEarlierComponentRepair() {
        spawn("halcyon");
        ComponentRecord conduit = conduits().get(0);
        BlockCell cell = conduit.placement().cell();
        int full = conduit.health().maximum();
        assertTrue(h.registry.update(conduit.key(), ship, conduit.revision(), new ComponentHealth(full - 1, full),
                ComponentOperatingState.OPERATIONAL, conduit.extension(), ComponentCause.DAMAGE, h.tick())
                .isAvailable());
        steps(10);
        var handle = h.world.handleOf(ship);
        var task = h.repairs.tasks(handle).stream().filter(t -> t.kind() == RepairKind.COMPONENT
                && t.target() instanceof RepairTarget.Component c && c.key().equals(conduit.key()))
                .findFirst().orElseThrow();
        blast(cell, 2_000);
        steps(60);
        assertTrue(h.repairs.owesRebuild(ship, cell));
        put(cell, new BlockTypeId("minecraft", "water"));
        steps(40);
        assertFalse(h.repairs.retained(handle, task.id(), task.target()));
        assertEquals(Optional.of(ComponentOperatingState.DESTROYED), stateOf(conduit.key()));
        assertTrue(h.repairs.owesRebuild(ship, cell));
    }

    private void spawn(String kind) {
        ShipSpawnService spawns = new ShipSpawnService(h.systems, new FakeScenarioStage(h.world));
        h.spawns = spawns;
        h.step(null);
        List<String> told = spawns.spawn(kind, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        for (int i = 0; i < 8_000 && !spawns.built(number); i++) {
            h.step(null);
        }
        assertTrue(spawns.built(number), kind + " was built");
        ship = spawns.ship(number).orElseThrow().key();
        h.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, h.world.handleOf(ship), false);
        steps(20);
    }

    /** Shoots at her conduits until one is gone and has left an open hole behind it. */
    private ComponentRecord shootAwayAConduit() {
        for (ComponentRecord conduit : new ArrayList<>(conduits())) {
            blast(conduit.placement().cell(), 2_000);
            steps(60);
            if (stateOf(conduit.key()).equals(Optional.of(ComponentOperatingState.DESTROYED))
                    && !stands(conduit.placement().cell())) {
                return conduit;
            }
        }
        throw new AssertionError("no conduit of hers left an open hole");
    }

    private List<ComponentRecord> conduits() {
        return h.registry.recordsOf(ship).stream()
                .filter(record -> record.typeId().path().equals("power/conduit"))
                .filter(record -> record.operatingState() == ComponentOperatingState.OPERATIONAL).toList();
    }

    private void blast(BlockCell cell, int energy) {
        ShipHandle handle = h.world.handleOf(ship);
        WorldPoint at = h.world.frameOf(ship).toWorld(cell.centreInModel());
        DamageRequest request = new DamageRequest(handle, h.damageDriver.boundFrameVersion(handle).orElseThrow(), at,
                at, Optional.empty(), energy, 500, DamageKind.SECONDARY_BLAST, DamageIngress.PRIMARY, 1, 0,
                "test:flooded", h.damageDriver.state().mintRequestSequence(ship),
                Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(PLAYER), ship)), Optional.empty());
        assertTrue(h.damageDriver.submit(DamageOrigin.SERVER, request).isAvailable());
        steps(8);
    }

    private void put(BlockCell cell, BlockTypeId type) {
        h.world.authorBlockChange(ship, new BlockMutation.SetBlock(cell, type));
    }

    private boolean stands(BlockCell cell) {
        return h.world.placedBlocks(ship).containsKey(cell);
    }

    private Optional<ComponentOperatingState> stateOf(ComponentKey key) {
        return h.registry.recordsOf(ship).stream().filter(record -> record.key().equals(key))
                .map(ComponentRecord::operatingState).findFirst();
    }

    private boolean capabilityLost() {
        return h.conditionLedger.families(ship).values().stream().anyMatch(FamilyCondition::capabilityLost);
    }

    private String condition() {
        return h.shipConditions.level(ship) + " " + h.shipConditions.derive(ship).causes().stream()
                .map(cause -> cause.kind().toString()).sorted().distinct().toList();
    }

    private void steps(int ticks) {
        for (int i = 0; i < ticks; i++) {
            h.step(null);
        }
    }
}
