package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Issue #716 live report: a flak cannon never fired from the Tactical console's fire key nor under ENGAGE ALL.
 * In process, on production systems: a hand-built ship carrying a LIGHT flak cannon on her spine facing up, fed by
 * conduit, with Tactical and Helm consoles.
 */
class FlakFiringIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f1a1");
    private static final ActorKey CREW = ActorKeys.fromUuid(PLAYER);
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double DECK = FakeScenarioStage.SURFACE_Y + 40.5;

    private int plates;
    private long sequence;
    private SessionKey seat;

    @Test
    void theFireKeyLaunchesAFlakShellAndItsTurretHearsIt() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ship = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ComponentKey cannon = readied(harness, ship);
        CommandAcknowledgement ack = press(harness, ship, StationCommandKinds.WEAPON_REQUEST_FIRE,
                new CommandTarget.OnComponent(cannon),
                new CommandPayload.WeaponFireRequestPayload(new ModelVector(0, 1, 0)));
        assertFired(harness, ship, cannon, ack);
    }

    @Test
    void itsRowOnTheMountListLaunchesAFlakShell() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ship = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ComponentKey cannon = readied(harness, ship);
        int slot = ArmamentSlots.slotOf(harness.registry, ship, FireMount.WEAPON, cannon);
        assertTrue(slot > 0, "the cannon has a row on the mount list");
        CommandAcknowledgement ack = press(harness, ship, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE,
                new CommandTarget.OnShip(ship), new CommandPayload.BankFirePayload(
                        new BankSelector.Mount(FireMount.WEAPON, slot), AimMode.DESIGNATION_OR_BORESIGHT));
        assertFired(harness, ship, cannon, ack);
    }

    @Test
    void fireAllLaunchesAFlakShellButTheBeamBankKeyDoesNot() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ship = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ComponentKey cannon = readied(harness, ship);
        // The bank keys keep exactly the mounts they had: a flak cannon is in no bank.
        press(harness, ship, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, new CommandTarget.OnShip(ship),
                new CommandPayload.BankFirePayload(new BankSelector.Family(BankFamily.BEAM),
                        AimMode.DESIGNATION_OR_BORESIGHT));
        step(harness, 10);
        assertEquals(0, shells(harness, ship, cannon), "a beam bank press never fires the flak cannon");
        CommandAcknowledgement ack = press(harness, ship, StationCommandKinds.WEAPON_REQUEST_BANK_FIRE,
                new CommandTarget.OnShip(ship),
                new CommandPayload.BankFirePayload(BankSelector.ALL_BEARING, AimMode.DESIGNATION_OR_BORESIGHT));
        assertFired(harness, ship, cannon, ack);
    }

    @Test
    void engageAllFiresTheFlakCannon() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey ship = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey drone = drone(harness, new WorldPoint(0.5, DECK + 20, 25.5));
        ComponentKey cannon = readied(harness, ship);
        hostile(harness, ship, drone);
        step(harness, 100);
        CommandAcknowledgement ack = press(harness, ship, StationCommandKinds.WEAPON_SET_ENGAGE_ALL,
                new CommandTarget.OnShip(ship), new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE));
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        for (int i = 0; i < 1_200 && shells(harness, ship, cannon) == 0; i++) {
            if (i % 200 == 0) {
                hostile(harness, ship, drone);
            }
            step(harness, 1);
        }
        assertTrue(shells(harness, ship, cannon) > 0, "ENGAGE ALL fired the flak cannon:\n"
                + String.join("\n", harness.engageAll.inspect(ship, harness.tick())));
        assertTrue(harness.flakShots.stream().anyMatch(shot -> shot.mount().equals(cannon)),
                "its turret and muzzle flash hear the shot");
    }

    private ComponentKey readied(ScenarioHarness harness, ShipKey ship) {
        ComponentKey cannon = flak(harness, ship);
        seat = seatAt(harness, ship);
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        harness.runUntil(null, 600, () -> read.weaponReady(ship, cannon));
        assertTrue(read.weaponReady(ship, cannon), read.weaponState(ship, cannon));
        return cannon;
    }

    private CommandAcknowledgement press(ScenarioHarness harness, ShipKey ship,
            dev.voidcraft.model.station.StationCommandKind kind, CommandTarget target, CommandPayload payload) {
        return harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, kind,
                harness.world.handleOf(ship), tactical(harness, ship).id(), target, payload), harness.tick());
    }

    private void step(ScenarioHarness harness, int ticks) {
        for (int i = 0; i < ticks; i++) {
            harness.stationGateway.touch(seat, harness.tick());
            harness.step(null);
        }
    }

    private void assertFired(ScenarioHarness harness, ShipKey ship, ComponentKey cannon, CommandAcknowledgement ack) {
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        for (int i = 0; i < 10 && shells(harness, ship, cannon) == 0; i++) {
            step(harness, 1);
        }
        assertTrue(shells(harness, ship, cannon) > 0, "a flak shell is in flight: drained "
                + harness.drained.stream().filter(a -> a.sequence() == ack.sequence()).toList()
                + " state " + new ScenarioReadouts(harness.systems).weaponState(ship, cannon));
        assertTrue(harness.flakShots.stream().anyMatch(shot -> shot.mount().equals(cannon)),
                "the flak_shot hook (turret recoil, muzzle flash) hears the shot");
    }

    /** A hostile's shot landing on her, as the IFF assessor hears it, so her sensors classify it hostile. */
    private static void hostile(ScenarioHarness harness, ShipKey ship, ShipKey drone) {
        harness.iff.onDamageSubmitted(new DamageRequest(harness.world.handleOf(ship), 1L,
                harness.world.frameOf(ship).worldAnchor(), harness.world.frameOf(drone).worldAnchor(),
                Optional.empty(), 1, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.RAY,
                DamageIngress.PRIMARY, 0, 1, "test:drone-fire", 1L,
                Optional.of(DamageProvenance.automation(new ActorKey(99L), drone))), harness.tick());
    }

    /** A block of stone, five a side. */
    private ShipKey drone(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    blocks.put(centre.offset(x, y, z), STONE);
                }
            }
        }
        return add(harness, at, centre, blocks);
    }

    private static ShipKey add(ScenarioHarness harness, WorldPoint at, BlockCell centre,
            Map<BlockCell, BlockTypeId> blocks) {
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(blocks.size() * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        return ship;
    }

    private static long shells(ScenarioHarness harness, ShipKey ship, ComponentKey cannon) {
        return harness.projectileRegistry.ownedByShip(ship).stream()
                .filter(shell -> shell.sourceLauncher().equals(cannon)).count();
    }

    private static ComponentKey flak(ScenarioHarness harness, ShipKey ship) {
        harness.runUntil(null, 40, () -> !new ScenarioReadouts(harness.systems)
                .components(ship, WeaponTypes.FLAK_MOUNT).isEmpty());
        List<ComponentRecord> flak = new ScenarioReadouts(harness.systems).components(ship, WeaponTypes.FLAK_MOUNT);
        assertEquals(1, flak.size(), "one flak cannon discovered");
        return flak.get(0).key();
    }

    /**
     * A stone plate with two light warp cores on a conduit bus, a phaser array and a search array on her bow, a
     * LIGHT flak cannon amidships on a conduit riser facing up, Tactical and Helm consoles aft.
     */
    private ShipKey gunship(ScenarioHarness harness, WorldPoint at) {
        plates++;
        BlockCell centre = new BlockCell(4_096 * plates, 128, 4_096 * plates);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipKey ship = add(harness, at, centre, blocks);
        for (int x = -2; x <= 2; x++) {
            place(harness, ship, centre, new BlockCell(x, 1, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        }
        for (int x = -1; x <= 1; x++) {
            for (int z = 1; z <= 2; z++) {
                place(harness, ship, centre, new BlockCell(x, 1, z), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            }
        }
        place(harness, ship, centre, new BlockCell(-3, 1, 0), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(3, 1, 0), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(0, 1, 3), WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(1, 1, 3), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(0, 2, 0),
                GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, ComponentGrade.LIGHT), BlockFacing.UP);
        place(harness, ship, centre, new BlockCell(-1, 1, -3), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(1, 1, -3), ScenarioHulls.HELM_CONSOLE, BlockFacing.SOUTH);
        return ship;
    }

    private static void place(ScenarioHarness harness, ShipKey ship, BlockCell centre, BlockCell local,
            BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, centre.offset(local.x(), local.y(), local.z()), type, facing);
    }

    private SessionKey seatAt(ScenarioHarness harness, ShipKey ship) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, StationRoles.TACTICAL).isEmpty());
        SessionKey session = new SessionKey(7_716L, 1);
        harness.stationGateway.openSession(session, CREW, harness.world.handleOf(ship), tactical(harness, ship).id(),
                StationAccessMode.SERVER, harness.tick()).orElseThrow();
        harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        return session;
    }

    private static StationDescriptor tactical(ScenarioHarness harness, ShipKey ship) {
        return harness.stations.stationsOf(ship, StationRoles.TACTICAL).get(0);
    }
}
