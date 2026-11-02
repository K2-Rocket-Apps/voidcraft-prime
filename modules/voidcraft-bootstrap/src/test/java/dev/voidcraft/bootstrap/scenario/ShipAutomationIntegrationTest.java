package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.automation.ShipAutomationRules;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTrigger;
import dev.voidcraft.model.automation.AutomationTriggerKind;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/**
 * ADR-0146 in process, on production systems: the per-ship Return Fire switch, return fire kept out of a Fleet Battle,
 * and the crew's own rules pressing real station commands from the ship's own consoles, waiting for a crew member
 * who holds one, and stopping when they run away.
 */
class ShipAutomationIntegrationTest {

    private static final ActorKey CREW =
            ActorKeys.fromUuid(UUID.fromString("00000000-0000-0000-0000-0000000a0701"));
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double DECK = FakeScenarioStage.SURFACE_Y + 40.5;

    private int plates;
    private long sequence;
    private ShipKey victim;
    private final List<SessionKey> seated = new ArrayList<>();
    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();

    @Test
    void returnFireSwitchedOffAtTheConsoleDoesNotAnswerAndComesBackWhenSwitchedOn() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5));
        edit(harness, hunter, new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, false));
        run(harness, List.of(attacker), 800, () -> harness.returnFire.answering(hunter));
        assertFalse(harness.returnFire.answering(hunter), "switched off, she does not answer");
        assertTrue(harness.returnFire.describe(hunter).orElseThrow().contains("switched return fire off"),
                harness.returnFire.describe(hunter).toString());

        edit(harness, hunter, new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, true));
        run(harness, List.of(attacker), 800, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), "switched back on, the next hit is answered: "
                + harness.returnFire.describe(hunter));
    }

    @Test
    void aFleetBattleShipNeverReturnsFireButHerCrewCanStillPressEngageAll() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5));
        harness.sides.assignShip(hunter, new dev.voidcraft.domain.match.SideId("A"));
        harness.sides.assignShip(attacker, new dev.voidcraft.domain.match.SideId("B"));
        assertTrue(harness.automationBook.on(hunter, AutomationSwitch.RETURN_FIRE), "her switch is on");
        run(harness, List.of(attacker), 800, () -> harness.returnFire.answering(hunter));
        assertFalse(harness.returnFire.answering(hunter), "a match ship does not answer on her own");
        assertTrue(harness.returnFire.describe(hunter).orElseThrow().contains("Fleet Battle"),
                harness.returnFire.describe(hunter).toString());

        SessionKey gunner = seatAt(harness, hunter, StationRoles.TACTICAL, 8_801L);
        harness.stationGateway.submit(new CommandEnvelope(gunner, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter),
                station(harness, hunter, StationRoles.TACTICAL).id(), new CommandTarget.OnShip(hunter),
                new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE)), harness.tick());
        run(harness, List.of(attacker), 40, () -> harness.engageAll.view(hunter).phase().active());
        assertTrue(harness.engageAll.view(hunter).phase().active(), "ENGAGE ALL, which her crew pressed, runs: "
                + harness.engageAll.view(hunter));
    }

    @Test
    void aRuleFiresOnAHitAndPressesTheHelmThroughThePipeline() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5));
        edit(harness, hunter, new AutomationEdit.SetSwitch(AutomationSwitch.RETURN_FIRE, false));
        edit(harness, hunter, new AutomationEdit.SaveRule(harness.automationBook.of(hunter).revision(),
                new AutomationRule(0, "Hit: hold", "", true, new AutomationTrigger(AutomationTriggerKind.SHIP_HIT, 0),
                        true, List.of(), List.of(AutomationAction.of(AutomationActionKind.THROTTLE, 40, 0),
                                AutomationAction.of(AutomationActionKind.AUTOPILOT, 1, 0)), 5)));
        run(harness, List.of(), 60, () -> false);
        assertEquals(1000, harness.helm.throttleOf(hunter).permille(), "nothing fires before she is hit: the lever"
                + " is where a fresh Helm leaves it");

        run(harness, List.of(attacker), 400, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.HOLD);
        assertEquals(400, harness.helm.throttleOf(hunter).permille(), journal(harness, hunter));
        assertEquals(AutopilotMode.HOLD, harness.helm.autopilotOf(hunter).mode(), journal(harness, hunter));
        ShipAutomationRules.RuleStatus status = harness.automationRules.status(hunter).get(0);
        assertEquals(1, status.firings());
        assertTrue(journal(harness, hunter).contains("set throttle to 40%: done"), journal(harness, hunter));
        run(harness, List.of(), 30, () -> false);
        assertTrue(harness.stationGateway.leasesAt(station(harness, hunter, StationRoles.HELM).id()).stream()
                .noneMatch(lease -> harness.automationRules.ownsSession(lease.holder())),
                "its seat is closed once its commands are answered");
        assertTrue(harness.courseKeeper.keeping(hunter), "and the course it set is kept, as a pilot's is when they"
                + " stand up");
        assertEquals(AutopilotMode.HOLD, harness.helm.autopilotOf(hunter).mode());
    }

    @Test
    void aRuleWaitsForACrewMemberWhoHoldsTheConsoleItNeedsAndNeverTakesIt() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        edit(harness, hunter, new AutomationEdit.SaveRule(0L, manual(AutomationActionKind.THROTTLE, 70)));
        SessionKey pilot = seatAt(harness, hunter, StationRoles.HELM, 8_802L);
        edit(harness, hunter, new AutomationEdit.RunRule(1));
        run(harness, List.of(), 40, () -> false);
        ShipAutomationRules.RuleStatus waiting = harness.automationRules.status(hunter).get(0);
        assertEquals(AutomationRuleState.WAITING, waiting.state(), waiting.reason());
        assertTrue(waiting.reason().contains("crew member holds the helm"), waiting.reason());
        assertTrue(harness.stationGateway.leaseOf(pilot).isPresent(), "the pilot keeps the Helm");
        assertEquals(1000, harness.helm.throttleOf(hunter).permille(), "nothing was pressed past the pilot");

        harness.stationGateway.release(pilot, harness.tick());
        harness.stationGateway.closeSession(pilot, harness.tick());
        seated.remove(pilot);
        run(harness, List.of(), 60, () -> harness.helm.throttleOf(hunter).permille() == 700);
        assertEquals(700, harness.helm.throttleOf(hunter).permille(), "once the Helm is free, the order is pressed: "
                + journal(harness, hunter));
    }

    @Test
    void aRuleOnAShipWithoutTheConsoleItNeedsIsBlockedByName() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        edit(harness, hunter, new AutomationEdit.SaveRule(0L, manual(AutomationActionKind.SENSOR_MODE, 1)));
        edit(harness, hunter, new AutomationEdit.RunRule(1));
        run(harness, List.of(), 40, () -> false);
        ShipAutomationRules.RuleStatus blocked = harness.automationRules.status(hunter).get(0);
        assertEquals(AutomationRuleState.BLOCKED, blocked.state(), blocked.reason());
        assertTrue(blocked.reason().contains("no science console"), blocked.reason());
    }

    @Test
    void aRuleRunTooOftenIsStoppedAsARunawayAndSuspendedInAFleetBattle() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        edit(harness, hunter, new AutomationEdit.SaveRule(0L, manual(AutomationActionKind.THROTTLE, 10)));
        for (int press = 0; press < 8; press++) {
            edit(harness, hunter, new AutomationEdit.RunRule(1));
            run(harness, List.of(), 25, () -> false);
        }
        ShipAutomationRules.RuleStatus stopped = harness.automationRules.status(hunter).get(0);
        assertEquals(AutomationRuleState.BLOCKED, stopped.state(), stopped.reason());
        assertTrue(stopped.reason().contains("stopped"), stopped.reason());

        harness.sides.assignShip(hunter, new dev.voidcraft.domain.match.SideId("A"));
        assertEquals(AutomationRuleState.SUSPENDED, harness.automationRules.status(hunter).get(0).state());
    }

    @Test
    void anEditAgainstAStaleRevisionIsRefused() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        edit(harness, hunter, new AutomationEdit.SaveRule(0L, manual(AutomationActionKind.THROTTLE, 10)));
        assertEquals(Optional.of(dev.voidcraft.model.station.StationFaultCode.SUPERSEDED),
                harness.automationBook.apply(hunter, new AutomationEdit.SaveRule(0L,
                        manual(AutomationActionKind.THROTTLE, 20)), CREW, 1L));
        assertEquals(1, harness.automationBook.of(hunter).rules().size());
    }

    // ------------------------------------------------------------------------------ helpers

    private static AutomationRule manual(AutomationActionKind kind, int argument) {
        return new AutomationRule(0, "Manual", "", true, new AutomationTrigger(AutomationTriggerKind.MANUAL, 0),
                true, List.of(), List.of(AutomationAction.of(kind, argument, 0)), 1);
    }

    private static void edit(ScenarioHarness harness, ShipKey ship, AutomationEdit edit) {
        assertEquals(Optional.empty(), harness.automationBook.apply(ship, edit, CREW, harness.tick().tick()));
    }

    private static String journal(ScenarioHarness harness, ShipKey ship) {
        return String.join(" | ", harness.automationRules.journal(ship)) + " :: "
                + harness.automationRules.status(ship);
    }

    private void run(ScenarioHarness harness, List<ShipKey> hostiles, int ticks, BooleanSupplier done) {
        for (int i = 0; i < ticks && !done.getAsBoolean(); i++) {
            if (harness.tick().tick() % 200 == 0) {
                for (ShipKey drone : hostiles) {
                    hostile(harness, drone);
                }
            }
            for (SessionKey seat : seated) {
                harness.stationGateway.touch(seat, harness.tick());
            }
            harness.step(null);
        }
    }

    private void hostile(ScenarioHarness harness, ShipKey drone) {
        harness.iff.onDamageSubmitted(new DamageRequest(harness.world.handleOf(victim), 1L,
                harness.world.frameOf(victim).worldAnchor(), harness.world.frameOf(drone).worldAnchor(),
                Optional.empty(), 1, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.RAY,
                DamageIngress.PRIMARY, 0, 1, "test:drone-fire", 1L,
                Optional.of(DamageProvenance.automation(new ActorKey(99L), drone))), harness.tick());
    }

    private SessionKey seatAt(ScenarioHarness harness, ShipKey ship, StationRole role, long id) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, role).isEmpty());
        SessionKey session = new SessionKey(id, 1);
        harness.stationGateway.openSession(session, CREW, harness.world.handleOf(ship),
                station(harness, ship, role).id(), StationAccessMode.SERVER, harness.tick()).orElseThrow();
        harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        seated.add(session);
        return session;
    }

    private static StationDescriptor station(ScenarioHarness harness, ShipKey ship, StationRole role) {
        return harness.stations.stationsOf(ship, role).get(0);
    }

    /** EngageAllIntegrationTest's gunship: phaser arrays, two tubes, a search array, Helm and Tactical consoles. */
    private ShipKey gunship(ScenarioHarness harness, WorldPoint at) {
        ShipKey ship = plate(harness, at);
        victim = ship;
        BlockCell centre = centres.get(ship);
        for (int x = -3; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                place(harness, ship, centre, new BlockCell(x, 1, z), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            }
        }
        for (int x : new int[] {-3, -1, 1, 3}) {
            place(harness, ship, centre, new BlockCell(x, 1, -1), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        }
        for (int x : new int[] {-2, 0, 2}) {
            place(harness, ship, centre, new BlockCell(x, 1, 3), WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.SOUTH);
        }
        for (int x : new int[] {-3, 3}) {
            place(harness, ship, centre, new BlockCell(x, 1, 3), LauncherTypes.LAUNCHER_MOUNT_BLOCK,
                    BlockFacing.SOUTH);
            place(harness, ship, centre, new BlockCell(x, 0, 3), LauncherTypes.MAGAZINE_BLOCK, BlockFacing.NORTH);
        }
        place(harness, ship, centre, new BlockCell(1, 1, 3), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(-1, 1, -3), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(1, 1, -3), ScenarioHulls.HELM_CONSOLE, BlockFacing.SOUTH);
        harness.runUntil(null, 60, () -> !harness.stations.stationsOf(ship, StationRoles.HELM).isEmpty()
                && !harness.stations.stationsOf(ship, StationRoles.TACTICAL).isEmpty());
        return ship;
    }

    private ShipKey block(ScenarioHarness harness, WorldPoint at) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        BlockCell centre = nextCentre();
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    blocks.put(centre.offset(x, y, z), STONE);
                }
            }
        }
        return add(harness, at, centre, blocks, blocks.size());
    }

    private ShipKey plate(ScenarioHarness harness, WorldPoint at) {
        BlockCell centre = nextCentre();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        ShipKey ship = add(harness, at, centre, blocks, 49);
        centres.put(ship, centre);
        return ship;
    }

    private BlockCell nextCentre() {
        plates++;
        return new BlockCell(4_096 * plates, 128, 4_096 * plates);
    }

    private static ShipKey add(ScenarioHarness harness, WorldPoint at, BlockCell centre,
            Map<BlockCell, BlockTypeId> blocks, int count) {
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(), at, Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-64, -128, -64), centre.offset(63, 191, 63));
        ShipKey ship = harness.world.addShip(frame, new MassProperties(count * 500.0,
                new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), blocks, claim);
        harness.world.suspend(ship);
        harness.world.reload(ship);
        harness.step(null);
        return ship;
    }

    private static void place(ScenarioHarness harness, ShipKey ship, BlockCell centre, BlockCell local,
            BlockTypeId type, BlockFacing facing) {
        harness.world.placeOriented(ship, centre.offset(local.x(), local.y(), local.z()), type, facing);
    }
}
