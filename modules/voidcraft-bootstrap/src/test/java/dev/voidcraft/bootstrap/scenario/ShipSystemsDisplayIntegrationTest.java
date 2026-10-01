package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.systems.ShipSystemsPacket;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.bridge.ShipSystemsWiring;
import dev.voidcraft.contract.systems.ShipSystemsCodec;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.systems.ShipSystemsCoordinator;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0061 end to end in-process: the crewless Endeavour from {@code scenario sandbox}, a Captain
 * seated at her own Captain's console through the production station protocol, and the whole-ship
 * systems display following her authoritative state as it changes — a hit component's health, a
 * drained shield face, the field's colour set green, a scrammed reactor, and a hit hull block —
 * through the production entitlement rule, coordinator and codec.
 */
class ShipSystemsDisplayIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a061");
    private static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");

    private final List<ShipSystemsProjection> sent = new ArrayList<>();
    private final List<Long> cleared = new ArrayList<>();
    private long tick = 1_000L;

    @Test
    void theCaptainsDisplayFollowsTheEndeavoursAuthoritativeState() {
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

        ShipSystemsSources sources = ShipSystemsWiring.sources(
                harness.registry, harness.shields, harness.power, harness.allocation, harness.reactors,
                harness.gas, harness.atmosphere, harness.world.directory(), harness.world.blocks(),
                harness.damageState);
        ShipSystemsCoordinator coordinator = new ShipSystemsCoordinator();

        // Nobody is aboard: the frame is empty and nothing is projected, let alone sent.
        assertEquals(0, publish(coordinator, sources, harness, ship));

        // A Helm seat is crew, but it does not hold COMMAND.
        // Players, standing at their consoles: a scripted crew's server seat is shown nothing (ADR-0096 D3).
        PlayerSeats.sit(harness, ship, StationRoles.HELM, new dev.voidcraft.model.actor.ActorKey(9_201L), 9_201L);
        assertEquals(0, publish(coordinator, sources, harness, ship));

        // The Captain sits down at her own Captain's console.
        dev.voidcraft.model.station.SessionKey captain = PlayerSeats.sit(harness, ship, StationRoles.CAPTAIN,
                new dev.voidcraft.model.actor.ActorKey(9_202L), 9_202L);
        List<BridgeReadoutCoordinator.Observer> crew =
                BridgeReadoutEntitlements.observersOf(harness.stationProtocol, ship, id -> true);
        assertEquals(1, crew.stream().filter(BridgeReadoutCoordinator.Observer::commandPermitted).count(),
                "exactly the Captain's seat holds COMMAND: " + crew);
        assertEquals(1, publish(coordinator, sources, harness, ship));
        ShipSystemsProjection first = sent.get(sent.size() - 1);

        // What she sees is her own hull, fitted: weapons, both warp cores running, every face holding,
        // a live power budget, and rooms with air in them and the boxes they fill.
        assertTrue(first.types().contains(WeaponTypes.BEAM_MOUNT.toString()), first.types().toString());
        assertEquals(read.reactors(ship).size(), first.reactors().size());
        assertTrue(first.reactors().stream().allMatch(row -> row.mode() == ReactorMode.RUNNING),
                first.reactors().toString());
        assertEquals(ShieldRegion.values().length, first.shields().size());
        assertTrue(first.shields().stream().allMatch(face -> face.holding() && face.chargePermille() >= 980),
                first.shields().toString());
        assertTrue(first.power().available());
        assertTrue(first.power().generationWatts() > 0 && first.power().servedWatts() > 0, first.power().toString());
        assertFalse(first.compartments().isEmpty(), "the Endeavour has sealed rooms");
        assertTrue(first.compartments().stream().allMatch(room -> room.bounds().isPresent()),
                "every room she reports has a measured box: " + first.compartments());
        assertTrue(first.compartments().stream().anyMatch(room -> room.pressurePascals() > 50_000),
                "her rooms hold air: " + first.compartments());
        byte[] encoded = new ShipSystemsCodec().encode(first);
        System.out.println("Endeavour ship systems: " + first.components().size() + " components ("
                + first.omittedComponents() + " omitted), " + first.types().size() + " types, "
                + first.compartments().size() + " compartments, " + encoded.length + " bytes");
        assertTrue(encoded.length < ShipSystemsPacket.MAX_ENCODED_BYTES, "encoded " + encoded.length);
        assertEquals(first, new ShipSystemsCodec().decode(encoded));

        // Nothing changed: the next eligible tick sends nothing.
        assertEquals(0, publish(coordinator, sources, harness, ship));

        // A beam mount takes a hit.
        ComponentRecord beam = read.components(ship, WeaponTypes.BEAM_MOUNT).get(0);
        harness.registry.update(beam.key(), ship, beam.revision(), new ComponentHealth(
                beam.health().maximum() * 3 / 10, beam.health().maximum()), ComponentOperatingState.DEGRADED,
                beam.extension(), ComponentCause.DAMAGE, ctx.now()).orElseThrow();
        assertEquals(1, publish(coordinator, sources, harness, ship));
        SystemsComponentRow hurt = rowAt(last(), beam.placement().cell());
        assertEquals(300, hurt.healthPermille());
        assertEquals(ComponentOperatingState.DEGRADED, hurt.state());

        // Her forward face is drained to a third.
        ShieldBankSnapshot bank = harness.shields.snapshot(ship).orElseThrow();
        ShieldRegionState fore = bank.region(ShieldRegion.values()[0]);
        harness.shields.replaceRegion(ship, bank.revision(), new ShieldRegionState(fore.region(), fore.capacity(),
                fore.capacity() / 3.0, fore.enabled(), false, fore.frequency(), fore.emitters())).orElseThrow();
        assertEquals(1, publish(coordinator, sources, harness, ship));
        assertEquals(340, last().shields().get(0).chargePermille(), last().shields().get(0).toString());

        // Her field is blue until Tactical sets it green; the display's bubble follows.
        assertEquals(ShieldColour.BLUE, last().shieldColour());
        harness.shieldPower.setColour(ShieldCommandOrigin.SERVER, handle, ShieldColour.GREEN).orElseThrow();
        assertEquals(1, publish(coordinator, sources, harness, ship));
        assertEquals(ShieldColour.GREEN, last().shieldColour());

        // A hull block takes a hit and stands: the entry names the block really standing there, as the
        // damage path's own would.
        BlockSample struck = solidHullBlock(harness, handle, endeavour);
        harness.damageState.applyIntegrity(ship,
                List.of(new BlockIntegrityChange(struck.cell(), struck.type(), 100, 100, 45)));
        assertEquals(1, publish(coordinator, sources, harness, ship));
        assertEquals(List.of(new SystemsHullDamage(struck.cell(), 460)), last().damage());
        assertEquals(1, last().damagedBlocks());
        // An entry for a cell whose block is not the one it names — mined out, or replaced — is not shown.
        BlockCell open = endeavour.local(new BlockCell(0, 40, 0));
        harness.damageState.applyIntegrity(ship, List.of(new BlockIntegrityChange(open, PLATING, 100, 100, 45)));
        assertEquals(0, publish(coordinator, sources, harness, ship), "a stale entry changes nothing shown");

        // Engineering scrams a warp core; once the thermal step has run, she sees it.
        PowerNodeId core = read.reactors(ship).keySet().iterator().next();
        harness.reactors.scram(handle, new ComponentKey(core.value())).orElseThrow();
        harness.runUntil(manager, 40, () -> read.reactors(ship).get(core).state().mode() == ReactorMode.SCRAMMED);
        assertEquals(1, publish(coordinator, sources, harness, ship));
        BlockCell coreCell =
                harness.registry.get(new ComponentKey(core.value()), ship).orElseThrow().placement().cell();
        SystemsReactorRow scrammed = last().reactors().stream()
                .filter(row -> row.cell().equals(coreCell)).findFirst().orElseThrow();
        assertEquals(ReactorMode.SCRAMMED, scrammed.mode());

        // She stands up: her copy is cleared, and the Helm seat still receives nothing.
        harness.stationGateway.closeSession(captain, harness.tick());
        publish(coordinator, sources, harness, ship);
        assertEquals(1, cleared.size(), "standing up clears the Captain's display");
        assertEquals(0, coordinator.retainedPairs());
        assertEquals(0, coordinator.measuredHulls(), "no hull is measured once nobody commands it");
        manager.stop();
    }

    /** One eligible publish of the current entitlement frame; answers how many projections went out. */
    private int publish(ShipSystemsCoordinator coordinator, ShipSystemsSources sources, ScenarioHarness harness,
            ShipKey ship) {
        tick += ShipSystemsCoordinator.INTERVAL_TICKS;
        Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame =
                Map.of(ship, BridgeReadoutEntitlements.observersOf(harness.stationProtocol, ship, id -> true));
        return coordinator.publish(sources, frame, new TickStamp(tick), new ShipSystemsCoordinator.Sink() {
            @Override
            public boolean send(long observerId, ShipKey hull, ShipSystemsProjection projection) {
                sent.add(projection);
                return true;
            }

            @Override
            public boolean clear(long observerId, ShipKey hull) {
                cleared.add(observerId);
                return true;
            }
        });
    }

    /** The first solid block along her keel line, read from the world as the damage path reads it. */
    private static BlockSample solidHullBlock(ScenarioHarness harness, ShipHandle handle, ScenarioShip ship) {
        for (int z = 0; z < 40; z++) {
            for (int y = 0; y < 6; y++) {
                BlockSample sample =
                        harness.world.blocks().sample(handle, ship.local(new BlockCell(0, y, z))).orElseThrow();
                if (sample.solid() && !sample.type().equals(BlockTypeId.AIR)) {
                    return sample;
                }
            }
        }
        throw new AssertionError("no solid block along the Endeavour's keel");
    }

    private ShipSystemsProjection last() {
        return sent.get(sent.size() - 1);
    }

    private static SystemsComponentRow rowAt(ShipSystemsProjection projection, BlockCell cell) {
        return projection.components().stream().filter(row -> row.cell().equals(cell)).findFirst().orElseThrow();
    }
}
