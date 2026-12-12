package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.bridge.ShipSystemsWiring;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.condition.UnpoweredSystem;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutProjector;
import dev.voidcraft.replication.bridge.BridgeReadoutSources;
import dev.voidcraft.replication.systems.ShipSystemsProjector;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068 end to end in-process: the sandbox Endeavour, hit through the production damage engine
 * until she is visibly hurt, and every surface that says "ship condition" — the bridge readout a
 * Captain and a Damage Control seat receive, the ship-alert channel for a seat and for a passenger,
 * the Captain's systems display and its Overview card — asked what it says. They must all agree,
 * none may say she is fine, Damage Control must list the real work (and only real work), and once
 * her crew repairs everything through the repair system she must read nominal again.
 */
class ShipConditionIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a064");

    @Test
    void aCrippledEndeavourIsNeverNominalAnywhereAndReturnsToNominalOnceRepaired() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure().toString());
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        ShipKey ship = endeavour.key();
        ShipHandle handle = endeavour.handle(ctx.systems().directory()).orElseThrow();
        harness.runUntil(manager, 1_200, () -> read.shields(ship).map(bank -> bank.regions().values().stream()
                .allMatch(state -> state.charge() >= 0.99 * state.capacity())).orElse(false));
        harness.runUntil(manager, 40, () -> false);

        // Players, standing at their consoles: a scripted crew's server seat is shown nothing (ADR-0096 D3).
        PlayerSeats.sit(harness, ship, StationRoles.CAPTAIN, new dev.voidcraft.model.actor.ActorKey(9_101L), 9_101L);
        PlayerSeats.sit(harness, ship, StationRoles.DAMAGE_CONTROL, new dev.voidcraft.model.actor.ActorKey(9_102L),
                9_102L);
        Surfaces surfaces = new Surfaces(harness, ship);

        // A fitted, fed Endeavour is nominal, and every surface says so.
        ShipCondition healthy = harness.shipConditions.current(ship);
        assertEquals(AlertLevel.NOMINAL, healthy.level(), "a healthy Endeavour: " + healthy.causes());
        surfaces.assertAgree(AlertLevel.NOMINAL);

        // She is hit: her beam mount, her search array, a conduit feeding her dorsal fittings, and a
        // hull plate in her keel — each through the damage engine, as a weapon hit arrives.
        ComponentKey beam = component(read, endeavour, WeaponTypes.BEAM_MOUNT, EndeavourHull.BEAM);
        ComponentKey search = component(read, endeavour, SensorTypes.SEARCH_ARRAY, EndeavourHull.SEARCH_ARRAY);
        blast(harness, read, endeavour, handle, EndeavourHull.BEAM);
        blast(harness, read, endeavour, handle, EndeavourHull.SEARCH_ARRAY);
        blast(harness, read, endeavour, handle, new BlockCell(0, 5, 6));
        BlockCell keel = keelPlate(harness, endeavour, handle);
        blast(harness, read, endeavour, handle, keel);
        harness.runUntil(manager, 20, () -> false);

        ShipCondition hurt = harness.shipConditions.current(ship);
        System.out.println("ADR-0068 crippled Endeavour: " + hurt.level() + " " + hurt.causes().size() + " causes, "
                + hurt.unpowered().size() + " unpowered");
        assertTrue(hurt.level().compareTo(AlertLevel.WARNING) >= 0, "a hit Endeavour: " + hurt.causes());
        assertTrue(hurt.has(ShipAlertKind.WEAPONS_DAMAGED), hurt.causes().toString());
        assertTrue(hurt.has(ShipAlertKind.SENSORS_DAMAGED), hurt.causes().toString());
        assertTrue(hurt.has(ShipAlertKind.HULL_DAMAGED), "destroyed blocks are owed a rebuild: " + hurt.causes());
        assertFalse(read.alive(ship, beam) && read.component(ship, beam).orElseThrow().operatingState()
                == ComponentOperatingState.OPERATIONAL, "the beam mount was hit");
        assertFalse(read.alive(ship, search) && read.component(ship, search).orElseThrow().operatingState()
                == ComponentOperatingState.OPERATIONAL, "the search array was hit");
        AlertLevel shown = surfaces.assertAgree(hurt.level());
        assertTrue(shown.compareTo(AlertLevel.WARNING) >= 0);

        // The Overview card names what is wrong rather than "all systems nominal".
        ShipSystemsProjection systems = surfaces.systems();
        assertTrue(systems.destroyedBlocks() > 0, "the display counts the hull she has lost");
        List<SystemsDisplayPresentation.Row> overview = SystemsDisplayPresentation.modeSections(
                SystemsDisplayMode.OVERVIEW, systems, new int[0], Optional.of(0), surfaces.status()).get(0).rows();
        assertFalse(overview.isEmpty());
        for (SystemsDisplayPresentation.Row row : overview) {
            assertFalse(row instanceof SystemsDisplayPresentation.TextRow text
                    && text.text().key().equals("voidcraft.systems.priority.clear"), overview.toString());
        }
        assertTrue(overview.stream().anyMatch(row -> row instanceof SystemsDisplayPresentation.TextRow text
                && text.state() != ConsoleState.NORMAL), overview.toString());

        // Damage Control lists the real work: a rebuild for each destroyed block, and never a repair
        // order for intact equipment that is merely dark because its conduit went.
        DamageControlStationProjection dc = surfaces.damageControl();
        List<RepairTask> tasks = harness.repairs.tasks(handle);
        assertFalse(tasks.isEmpty());
        assertTrue(tasks.stream().anyMatch(task -> task.kind() == RepairKind.HULL_SEAL), tasks.toString());
        assertFalse(dc.tasks().isEmpty(), "Damage Control shows the open work");
        assertTrue(dc.tasks().stream().anyMatch(row -> row.kind().startsWith("REPAIR_")), dc.tasks().toString());
        assertEquals(harness.atmosphere.breachCount(ship), dc.breachTotal(), "every durable breach is counted");
        assertFalse(hurt.unpowered().isEmpty(), "the dorsal fittings are cut off from generation");
        assertEquals(Math.min(DamageControlStationProjection.MAX_UNPOWERED, hurt.unpowered().size()),
                dc.unpowered().size());
        for (UnpoweredSystem dark : hurt.unpowered()) {
            ComponentRecord record = read.component(ship, dark.component()).orElseThrow();
            if (record.health().current() == record.health().maximum()) {
                assertTrue(tasks.stream().noneMatch(task -> task.target() instanceof RepairTarget.Component target
                        && target.key().equals(dark.component())),
                        "intact equipment dark only for want of power is owed no repair: " + dark);
            }
        }

        // Her crew repairs everything the repair system asks for, through the repair system.
        ActorKey crew = ActorKeys.fromUuid(UUID.fromString("00000000-0000-0000-0000-0000000c0064"));
        harness.roster.enlist(crew, ship);
        long sequence = 1L;
        int rounds = 0;
        while (rounds++ < 400) {
            List<RepairTask> open = harness.repairs.tasks(handle);
            boolean fires = harness.hazards.last(ship).map(view -> !view.hazards().isEmpty()).orElse(false);
            if (open.isEmpty() && !fires) {
                break;
            }
            for (RepairTask task : open) {
                task.recipe().materials().forEach(material ->
                        harness.roster.stock(crew, material.type(), material.count()));
                RepairActionKey action = new RepairActionKey(crew, sequence++);
                harness.repairs.start(new RepairRequest(action, task.id(), task.target()), harness.tick());
            }
            harness.runUntil(manager, 10, () -> false);
        }
        assertTrue(harness.repairs.tasks(handle).isEmpty(),
                "every work order completed: " + harness.repairs.tasks(handle));
        // Rediscovery, the power solve, the gas and the shields settle on the rebuilt hull.
        harness.runUntil(manager, 2_400, () -> harness.shipConditions.current(ship).level() == AlertLevel.NOMINAL);
        ShipCondition repaired = harness.shipConditions.current(ship);
        assertEquals(AlertLevel.NOMINAL, repaired.level(), "a repaired Endeavour: " + repaired.causes());
        surfaces.assertAgree(AlertLevel.NOMINAL);
        assertTrue(surfaces.damageControl().tasks().isEmpty());
        assertEquals(0, surfaces.systems().destroyedBlocks());
        manager.stop();
    }

    private static ComponentKey component(ScenarioReadouts read, ScenarioShip ship,
            dev.voidcraft.model.component.ComponentTypeId type, BlockCell blueprint) {
        return read.componentAt(ship.key(), type, ship.local(blueprint)).orElseThrow().key();
    }

    /** One internal blast at a blueprint cell, submitted to the damage engine as the dev command does. */
    private static void blast(ScenarioHarness harness, ScenarioReadouts read, ScenarioShip ship, ShipHandle handle,
            BlockCell blueprint) {
        BlockCell local = ship.local(blueprint);
        blastLocal(harness, read, ship, handle, local);
    }

    private static void blastLocal(ScenarioHarness harness, ScenarioReadouts read, ScenarioShip ship,
            ShipHandle handle, BlockCell local) {
        WorldPoint impact = read.world(ship, local).orElseThrow();
        long frame = harness.damageDriver.boundFrameVersion(handle).orElseThrow();
        DamageRequest request = new DamageRequest(handle, frame, impact, impact, Optional.empty(), 6_000, 500,
                DamageKind.SECONDARY_BLAST, DamageIngress.PRIMARY, 1, 0, "test:adr-0064",
                harness.damageDriver.state().mintRequestSequence(handle.ship()),
                Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(PLAYER), handle.ship())));
        var queued = harness.damageDriver.submit(DamageOrigin.SERVER, request);
        assertTrue(queued.isAvailable(), "blast at " + local + " refused: " + queued.fault());
        harness.step(null);
    }

    private static BlockCell keelPlate(ScenarioHarness harness, ScenarioShip ship, ShipHandle handle) {
        for (int z = -4; z < 10; z++) {
            BlockCell cell = ship.local(new BlockCell(3, 0, z));
            var sample = harness.world.blocks().sample(handle, cell).orElseThrow();
            if (sample.solid()) {
                return new BlockCell(3, 0, z);
            }
        }
        throw new AssertionError("no plate in the Endeavour's keel");
    }

    /** Every surface that shows a ship condition, projected through its production projector. */
    private static final class Surfaces {

        private final ScenarioHarness harness;
        private final ShipKey ship;
        private final BridgeReadoutSources bridgeSources;
        private final ShipSystemsSources systemsSources;
        private final BridgeReadoutProjector readouts = new BridgeReadoutProjector();
        private final ShipSystemsProjector systemsProjector = new ShipSystemsProjector();
        private final ShipAlertProjector alerts = new ShipAlertProjector();

        Surfaces(ScenarioHarness harness, ShipKey ship) {
            this.harness = harness;
            this.ship = ship;
            this.bridgeSources = new BridgeReadoutSources(
                    harness.bridgeAlerts, harness.helm, harness.registry, harness.reactors,
                    harness.stationProtocol, harness.stations, actor -> Optional.of("crew-" + actor.value()),
                    harness.shields, harness.hazards, harness.repairs, harness.shieldPower::last,
                    Optional.of(harness.decompression), harness.breachCells, Optional.of(harness.shipConditions));
            this.systemsSources = ShipSystemsWiring.sources(
                    harness.registry, harness.shields, harness.power, harness.allocation, harness.reactors,
                    harness.gas, harness.atmosphere, harness.world.directory(), harness.world.blocks(),
                    harness.damageState, key -> harness.repairs.destroyedBlockCells(key).size());
        }

        private List<BridgeReadoutCoordinator.Observer> seats() {
            return BridgeReadoutEntitlements.observersOf(harness.stationProtocol, ship, id -> true);
        }

        private BridgeReadoutProjection readout(BridgeReadoutCoordinator.Observer seat) {
            return readouts.project(bridgeSources, ship, seat, harness.tick());
        }

        DamageControlStationProjection damageControl() {
            for (BridgeReadoutCoordinator.Observer seat : seats()) {
                if (seat.damageControlPermitted()) {
                    return readout(seat).damageControl();
                }
            }
            throw new AssertionError("no Damage Control seat");
        }

        ShipSystemsProjection systems() {
            return systemsProjector.project(systemsSources, ship, harness.tick().tick());
        }

        SystemsDisplayPresentation.ShipStatus status() {
            ShipAlertProjection overview = alertProjection(true, Set.of(CommandDomain.COMMAND));
            List<ShipAlertKind> kinds = new ArrayList<>();
            for (ShipAlertEntry entry : overview.entries()) {
                kinds.add(entry.kind());
            }
            return new SystemsDisplayPresentation.ShipStatus(harness.bridgeAlerts.view(ship).shipLevel(), kinds);
        }

        private ShipAlertProjection alertProjection(boolean seated, Set<CommandDomain> granted) {
            TickStamp now = harness.tick();
            return alerts.project(harness.shipAlerts.view(ship, now),
                    new ShipAlertProjector.Observer(seated ? 7L : 8L, seated, granted), now.tick());
        }

        /** Asserts that every surface shows the one ship condition, and answers it. */
        AlertLevel assertAgree(AlertLevel expected) {
            AlertLevel condition = harness.shipConditions.current(ship).level();
            assertEquals(expected, condition);
            assertEquals(condition, harness.bridgeAlerts.view(ship).shipLevel(), "console lights and arrays");
            for (BridgeReadoutCoordinator.Observer seat : seats()) {
                assertEquals(condition, readout(seat).alerts().shipLevel(), "bridge readout for seat " + seat);
            }
            assertEquals(condition, alertProjection(true, Set.of(CommandDomain.COMMAND)).shipLevel(),
                    "the Captain's alert strip");
            assertEquals(condition, alertProjection(true, Set.of(CommandDomain.DAMAGE_CONTROL)).shipLevel(),
                    "Damage Control's alert strip");
            assertEquals(condition, alertProjection(false, Set.of()).shipLevel(), "a passenger's HUD");
            if (condition != AlertLevel.NOMINAL) {
                assertFalse(alertProjection(true, Set.of(CommandDomain.COMMAND)).entries().isEmpty(),
                        "a condition is never shown without the alerts behind it");
            }
            return condition;
        }
    }
}
