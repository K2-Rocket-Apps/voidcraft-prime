package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.automation.EngagementEnd;
import dev.voidcraft.model.automation.EngagementPhase;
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
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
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
 * ENGAGE ALL (ADR-0087) in process, on production systems: a hand-built hunter with a phaser array, a
 * search array and Helm and Tactical consoles, against small drones built block by block.
 *
 * <p>Nothing here fires, designates or steers for the hunter. A player's seat presses the Tactical
 * console's ENGAGE ALL key through the station pipeline; from then on the automation seats itself at
 * her Helm and Tactical consoles and does everything through the same commands a crew presses, and the
 * production sensor sweep, lock registry, bank-fire planner, own-hull interlock, weapon system and damage
 * engine decide what happens.
 *
 * <p>Two things stand in for the world. The drones' own fire at her is heard by the IFF assessor as a
 * damage request naming them as its source, which is exactly what it hears when a real shot of theirs
 * lands ({@link #hostile}); that is what makes her sensors classify them hostile. And a drone whose last
 * block is destroyed is deleted, as Valkyrien Skies deletes a ship with no blocks left
 * ({@link #deleteEmptyHulls}); that is what makes her sensors lose it.
 */
class EngageAllIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000e0a11");
    private static final ActorKey CREW = ActorKeys.fromUuid(PLAYER);
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double DECK = FakeScenarioStage.SURFACE_Y + 40.5;
    private static final java.util.regex.Pattern SALVOS =
            java.util.regex.Pattern.compile("and [1-9][0-9]* torpedo salvo presses");

    private int plates;
    private long sequence;
    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();
    private final List<ShipKey> retired = new ArrayList<>();
    private final List<SessionKey> seated = new ArrayList<>();

    @Test
    void fightsEachHostileUntilItsSensorsLoseItThenTheNextThenHoldsStation() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        // One hostile inside her array's reach and inside a torpedo's arming run (34 m since ADR-0090, a
        // hull big enough to last a minute of phaser fire), one beyond it and past the arming run, and a
        // neutral between them that has never fired on her.
        ShipKey near = block(harness, new WorldPoint(-6.5, DECK + 1, 27.5), 2);
        ShipKey far = block(harness, new WorldPoint(14.5, DECK + 1, 185.5), 1);
        ShipKey neutral = block(harness, new WorldPoint(0.5, DECK + 1, 70.5), 1);
        List<ShipKey> hostiles = List.of(near, far);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);

        // The player presses ENGAGE ALL. Her seat keeps the console open, but the automation now holds it.
        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());
        run(harness, hostiles, 3, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "engaged: " + inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(seat).isEmpty(), "the player's seat handed the console over");
        assertTrue(harness.stationGateway.sessionInContext(seat), "and is still open, watching");

        // It chooses the nearer hostile, designates it and fires, and keeps on it for as long as her
        // sensors hold it, however many shots that takes.
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, near));
        assertTrue(targets(harness, hunter, near), "the nearer hostile first: " + inspect(harness, hunter));
        int nearBlocks = harness.world.placedBlocks(near).size();
        int neutralBlocks = harness.world.placedBlocks(neutral).size();
        run(harness, hostiles, 1_200, () -> false);
        assertTrue(targets(harness, hunter, near), "still on it a minute later: " + inspect(harness, hunter));
        assertTrue(harness.world.placedBlocks(near).size() < nearBlocks, "its phaser array is taking the hull"
                + " apart: " + inspect(harness, hunter));
        assertEquals(0, harness.engageAll.view(hunter).targetsEngaged());
        assertTrue(inspect(harness, hunter).contains("and 0 torpedo salvo presses"),
                "no torpedo inside the arming run: " + inspect(harness, hunter));

        // Its hull is deleted, as Valkyrien Skies deletes a wreck: her sensors lose it, and she takes the
        // other hostile, far off, with her torpedoes, because a lock that good is worth a salvo out there.
        delete(harness, near);
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, far));
        assertTrue(targets(harness, hunter, far), "on to the next: " + inspect(harness, hunter));
        assertEquals(1, harness.engageAll.view(hunter).targetsEngaged(), inspect(harness, hunter));
        run(harness, hostiles, 1_200, () -> SALVOS.matcher(inspect(harness, hunter)).find());
        assertTrue(SALVOS.matcher(inspect(harness, hunter)).find(),
                "torpedoes past the arming run, on a good lock: " + inspect(harness, hunter));

        // Gone too: nothing her rules allow is left, so she holds station and says so.
        delete(harness, far);
        run(harness, hostiles, 600, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.COMPLETE);
        EngageAllAutomation.View done = harness.engageAll.view(hunter);
        assertEquals(EngagementPhase.COMPLETE, done.phase(), inspect(harness, hunter));
        assertEquals(2, done.targetsEngaged(), inspect(harness, hunter));
        assertEquals(0, done.hostilesHeld(), "no hostile is held");
        run(harness, hostiles, 60, () -> false);
        assertEquals(AutopilotMode.HOLD, harness.helm.autopilotOf(hunter).mode(), "she holds station");
        assertTrue(inspect(harness, hunter).contains("ENGAGEMENT COMPLETE"), inspect(harness, hunter));
        int firesAtComplete = firePresses(harness, hunter);
        run(harness, hostiles, 200, () -> false);
        assertEquals(firesAtComplete, firePresses(harness, hunter), "and stops firing");

        // The neutral was never a target: never designated and never hit, though her sensors hold it.
        assertEquals(neutralBlocks, harness.world.placedBlocks(neutral).size(), "the neutral is untouched");
        assertFalse(inspect(harness, hunter).contains("(ship#" + neutral.value() + ")"), inspect(harness, hunter));
        assertTrue(harness.knowledge.all().stream()
                .anyMatch(held -> held.context().ship().equals(hunter) && held.of(neutral).isPresent()),
                "her sensors do hold the neutral; the rules, not blindness, left it alone");
    }

    @Test
    void destroysTwoHostilesWithItsOwnFireOneAfterTheOtherThenHoldsStation() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        // Two one-block hostiles off her bow, inside her phaser array's reach and short of a torpedo's
        // arming run, and near. Fire control aims at her sensors' estimate of each (about 2 m wide here;
        // `inspect combat` prints it), so one block is hit only when that error falls across the line of
        // fire: at 25 and 31 m within seconds, at 48 m not once in two minutes.
        ShipKey first = block(harness, new WorldPoint(4.5, DECK + 1, 24.5), 0);
        ShipKey second = block(harness, new WorldPoint(-4.5, DECK + 1, 30.5), 0);
        List<ShipKey> hostiles = List.of(first, second);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());

        // Nothing is deleted by hand here: her fire destroys each hull's last block, and the harness then
        // deletes the empty hull exactly as Valkyrien Skies does (deleteEmptyHulls).
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, first));
        assertTrue(targets(harness, hunter, first), "the nearer hostile first: " + inspect(harness, hunter));
        run(harness, hostiles, 2_400, () -> retired.contains(first));
        assertTrue(retired.contains(first), "her fire destroyed it: " + inspect(harness, hunter));
        assertTrue(harness.world.placedBlocks(second).size() > 0, "one at a time: the second is still whole");

        run(harness, hostiles, 1_200, () -> targets(harness, hunter, second));
        assertTrue(targets(harness, hunter, second), "then the next: " + inspect(harness, hunter));
        run(harness, hostiles, 2_400, () -> retired.contains(second));
        assertTrue(retired.contains(second), "and destroyed that too: " + inspect(harness, hunter));

        // None left in her sensors: ENGAGEMENT COMPLETE, holding station, no more fire.
        run(harness, hostiles, 600, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.COMPLETE);
        EngageAllAutomation.View done = harness.engageAll.view(hunter);
        assertEquals(EngagementPhase.COMPLETE, done.phase(), inspect(harness, hunter));
        assertEquals(2, done.targetsEngaged(), inspect(harness, hunter));
        run(harness, hostiles, 60, () -> false);
        assertEquals(AutopilotMode.HOLD, harness.helm.autopilotOf(hunter).mode(), "she holds station");
        int firesAtComplete = firePresses(harness, hunter);
        run(harness, hostiles, 200, () -> false);
        assertEquals(firesAtComplete, firePresses(harness, hunter), "and stops firing");
        assertTrue(inspect(harness, hunter).contains("and 0 torpedo salvo presses"),
                "no torpedo inside the arming run: " + inspect(harness, hunter));
    }

    @Test
    void staysOnOneTargetUntilItLeavesSensorRangeThenTakesTheNext() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        // Two hostile blocks too big to destroy in this test's time: the automation must not switch.
        ShipKey first = block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2);
        ShipKey second = block(harness, new WorldPoint(10.5, DECK + 1, 60.5), 2);
        List<ShipKey> hostiles = List.of(first, second);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 1_200, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING);
        assertTrue(targets(harness, hunter, first), "the nearer block first: " + inspect(harness, hunter));
        int before = harness.world.placedBlocks(first).size();
        run(harness, hostiles, 1_200, () -> false);
        assertTrue(targets(harness, hunter, first), "still on it after a minute under fire: "
                + inspect(harness, hunter));
        assertTrue(harness.world.placedBlocks(first).size() < before, "and hitting it: its blocks are going");

        // It flies off, out of her sensors' reach: she lets it go and takes the other.
        harness.world.reposition(first, new WorldPoint(-6.5, DECK + 1, 5_000.5), Rotation.IDENTITY);
        run(harness, hostiles, 600, () -> targets(harness, hunter, second));
        assertTrue(targets(harness, hunter, second), "re-targeted on the one still held: " + inspect(harness, hunter));
        assertEquals(1, harness.engageAll.view(hunter).targetsEngaged(), inspect(harness, hunter));
    }

    @Test
    void setsADisarmedTargetAsideForAnArmedOneThenComesBackForIt() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        // Two hostile blocks too big to destroy in this test's time, each with a phaser array her sensors can see.
        ShipKey first = block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2);
        ShipKey second = block(harness, new WorldPoint(10.5, DECK + 1, 60.5), 2);
        BlockCell firstGun = arm(harness, first);
        arm(harness, second);
        List<ShipKey> hostiles = List.of(first, second);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, first));
        assertTrue(targets(harness, hunter, first), "the nearer one first: " + inspect(harness, hunter));

        // Its gun is shot away. Her sensors no longer show it a weapon, and ADR-0096 D2 sets it aside for the one
        // that still has one rather than circling a hull that cannot fight back.
        harness.world.authorBlockChange(first, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(firstGun));
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, second));
        assertTrue(targets(harness, hunter, second), "set aside for the armed one: " + inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("set aside for #"), inspect(harness, hunter));
        assertEquals(1, harness.engageAll.view(hunter).targetsEngaged(), inspect(harness, hunter));

        // The armed one leaves her sensors. Nothing armed is left, so she comes back for the disarmed one: she
        // keeps going until there is nothing her sensors hold.
        harness.world.reposition(second, new WorldPoint(10.5, DECK + 1, 5_000.5), Rotation.IDENTITY);
        run(harness, hostiles, 1_200, () -> targets(harness, hunter, first));
        assertTrue(targets(harness, hunter, first), "and back to the disarmed one: " + inspect(harness, hunter));
        assertEquals(2, harness.engageAll.view(hunter).targetsEngaged(), inspect(harness, hunter));
    }

    @Test
    void clickingOutLeavesItFightingAndSittingBackDownWatchesUntilDisengage() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        ShipKey target = block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2);
        List<ShipKey> hostiles = List.of(target);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 1_200, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING);
        assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(hunter).phase(), inspect(harness, hunter));

        // The player clicks out of the console: their seat closes. ENGAGE ALL holds its own seats and fights on,
        // every tick of it.
        harness.stationGateway.closeSession(seat, harness.tick());
        seated.remove(seat);
        int pressed = firePresses(harness, hunter);
        for (int tick = 0; tick < 600; tick++) {
            run(harness, hostiles, 1, () -> false);
            assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(hunter).phase(),
                    "still engaging " + tick + " ticks after clicking out: " + inspect(harness, hunter));
        }
        assertEquals(0, harness.engageAll.view(hunter).targetsEngaged(), inspect(harness, hunter));
        assertTrue(firePresses(harness, hunter) > pressed, "still firing: " + inspect(harness, hunter));
        assertEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), "still flying it");

        // They come back and right-click the Tactical console, through the console's own host. ADR-0096 D5: they
        // sit and watch; opening the console does not stand the automation down.
        dev.voidcraft.application.station.PhysicalStationHost console =
                new dev.voidcraft.application.station.PhysicalStationHost(StationRoles.TACTICAL,
                        dev.voidcraft.model.station.ControlSharing.EXCLUSIVE);
        BlockCell cell = centres.get(hunter).offset(-1, 1, -3);
        harness.world.placeActor(hunter, CREW, cell);
        console.bind(harness.stationGateway, FakeShipWorld.OVERWORLD, cell, harness.tick());
        var watching = console.seat(harness.stationGateway, CREW, FakeShipWorld.OVERWORLD, cell, harness.tick());
        assertTrue(watching.isSeated(), watching.toString());
        SessionKey back = watching.session().orElseThrow();
        assertTrue(harness.stationGateway.leaseOf(back).isEmpty(), "watching, not holding the controls");
        seated.add(back);
        run(harness, hostiles, 200, () -> false);
        assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(hunter).phase(),
                "sitting back down did not stop it: " + inspect(harness, hunter));

        // DISENGAGE, as the console's key claims it: it stands down, and the controls are theirs.
        assertTrue(harness.stationGateway.reclaim(back, harness.tick(), LeaseYield.Claim.DISENGAGE).isAvailable());
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(back).isPresent(), "and the console is theirs");
    }

    @Test
    void aCrewMemberWhoTakesTheHelmOrPressesDisengageStandsItDown() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        ShipKey target = block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2);
        List<ShipKey> hostiles = List.of(target);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 1_200, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING);
        assertEquals(EngagementPhase.ENGAGING, harness.engageAll.view(hunter).phase(), inspect(harness, hunter));

        // A pilot sits down at the Helm: the console is theirs, and the automation stands down.
        SessionKey pilot = seatAt(harness, hunter, StationRoles.HELM, 7_332L);
        assertTrue(harness.stationGateway.leaseOf(pilot).isPresent(), "the pilot holds the Helm");
        EngageAllAutomation.View off = harness.engageAll.view(hunter);
        assertEquals(EngagementPhase.OFF, off.phase());
        assertEquals(Optional.of(EngagementEnd.CREW_TOOK_HELM), off.lastEnd(), inspect(harness, hunter));
        assertEquals(0, harness.engageAll.engaged());
        harness.stationGateway.release(pilot, harness.tick());
        harness.stationGateway.closeSession(pilot, harness.tick());

        // Engaged again from the Tactical console, and this time Disengage is pressed there.
        run(harness, hostiles, 2, () -> false);
        harness.stationGateway.reclaim(seat, harness.tick(), LeaseYield.Claim.TOOK_CONTROLS);
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 200, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        assertTrue(harness.stationGateway.reclaim(seat, harness.tick(), LeaseYield.Claim.DISENGAGE).isAvailable(),
                "Disengage gives the console back to the seat that pressed it");
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd());

        // Engaged a third time, and the Helm's All Stop, from a server grant, ends it by name.
        engage(harness, hunter, seat, true);
        run(harness, hostiles, 400, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.ORBIT);
        assertEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), inspect(harness, hunter));
        var token = harness.helm.tokenOf(hunter).orElseThrow();
        harness.helmCommands.submitIntent(dev.voidcraft.domain.helm.HelmCommandOrigin.SERVER,
                harness.world.handleOf(hunter), token.holder(), token.id(), Long.MAX_VALUE / 2,
                dev.voidcraft.model.helm.HelmIntent.HOLD, harness.tick()).orElseThrow();
        run(harness, hostiles, 4, () -> !harness.engageAll.view(hunter).phase().active());
        assertEquals(Optional.of(EngagementEnd.ALL_STOP), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
    }

    @Test
    void onlyTheShipsOwnTacticalSeatWithItsLeaseCanOrderIt() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        ShipKey other = hunter(harness, new WorldPoint(60.5, DECK, 0.5));
        run(harness, List.of(), 200, () -> false);

        // A Tactical seat on another ship cannot name this one.
        SessionKey stranger = seatAt(harness, other, StationRoles.TACTICAL, 7_401L);
        StationDescriptor theirs = station(harness, other, StationRoles.TACTICAL);
        CommandAcknowledgement foreign = harness.stationGateway.submit(new CommandEnvelope(stranger, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter), theirs.id(),
                new CommandTarget.OnShip(hunter),
                new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE)), harness.tick());
        assertEquals(CommandStatus.REJECTED, foreign.status(), foreign.toString());
        // Nor may it name this ship as the target of its own envelope.
        CommandAcknowledgement smuggled = harness.stationGateway.submit(new CommandEnvelope(stranger, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(other), theirs.id(),
                new CommandTarget.OnShip(hunter),
                new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE)), harness.tick());
        assertEquals(CommandStatus.ACCEPTED, smuggled.status());
        harness.step(null);
        assertEquals(Optional.of(StationFaultCode.TARGET_UNAVAILABLE), drained(harness, smuggled).reason());

        // The Helm holds no WEAPONS domain.
        SessionKey pilot = seatAt(harness, hunter, StationRoles.HELM, 7_402L);
        CommandAcknowledgement helm = harness.stationGateway.submit(new CommandEnvelope(pilot, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter),
                station(harness, hunter, StationRoles.HELM).id(), new CommandTarget.OnShip(hunter),
                new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE)), harness.tick());
        harness.step(null);
        assertEquals(Optional.of(StationFaultCode.NO_PERMISSION), drained(harness, helm).reason(), helm.toString());

        // A Tactical seat without the console's lease is refused.
        SessionKey watcher = new SessionKey(7_403L, 1);
        harness.stationGateway.openSession(watcher, CREW, harness.world.handleOf(hunter),
                station(harness, hunter, StationRoles.TACTICAL).id(), StationAccessMode.SERVER, harness.tick())
                .orElseThrow();
        SessionKey holder = seatAt(harness, hunter, StationRoles.TACTICAL, 7_404L);
        assertNotEquals(watcher, holder);
        CommandAcknowledgement leaseless = harness.stationGateway.submit(new CommandEnvelope(watcher, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter),
                station(harness, hunter, StationRoles.TACTICAL).id(), new CommandTarget.OnShip(hunter),
                new CommandPayload.EngageAllPayload(true, EngagementRules.HOSTILE)), harness.tick());
        harness.step(null);
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), drained(harness, leaseless).reason());

        run(harness, List.of(), 5, () -> false);
        assertEquals(EngagementPhase.OFF, harness.engageAll.view(hunter).phase(), "nothing reached the automation");
        assertEquals(0, harness.engageAll.engaged());
    }

    // ------------------------------------------------------------------------------ the world

    /**
     * Steps the harness, standing in for the drones' fire at her and for Valkyrien Skies' deletion of a
     * hull with no blocks left.
     */
    private void run(ScenarioHarness harness, List<ShipKey> hostiles, int ticks, BooleanSupplier done) {
        for (int i = 0; i < ticks && !done.getAsBoolean(); i++) {
            if (harness.tick().tick() % 200 == 0) {
                for (ShipKey drone : hostiles) {
                    hostile(harness, drone);
                }
            }
            // Each console renews its seated operators every tick, as PhysicalStationHost.holdSeats does.
            for (SessionKey seat : seated) {
                harness.stationGateway.touch(seat, harness.tick());
            }
            harness.step(null);
            deleteEmptyHulls(harness, hostiles);
        }
    }

    /**
     * One of the drone's shots landing on the hunter, as the IFF assessor hears it: a damage request
     * the engine accepted, whose provenance names the drone as its source.
     */
    private void hostile(ScenarioHarness harness, ShipKey drone) {
        if (retired.contains(drone) || centres.isEmpty()) {
            return;
        }
        ShipKey hunter = centres.keySet().iterator().next();
        harness.iff.onDamageSubmitted(new DamageRequest(harness.world.handleOf(hunter), 1L,
                harness.world.frameOf(hunter).worldAnchor(), harness.world.frameOf(drone).worldAnchor(),
                Optional.empty(), 1,
                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.RAY, DamageIngress.PRIMARY, 0, 1,
                "test:drone-fire", 1L, Optional.of(DamageProvenance.automation(new ActorKey(99L), drone))),
                harness.tick());
    }

    /** Valkyrien Skies deletes a ship whose last block is gone; the fake world is told to do the same. */
    private void deleteEmptyHulls(ScenarioHarness harness, List<ShipKey> drones) {
        for (ShipKey drone : drones) {
            if (!retired.contains(drone) && harness.world.placedBlocks(drone).isEmpty()) {
                harness.world.retire(drone);
                retired.add(drone);
            }
        }
    }

    // ------------------------------------------------------------------------------ building

    private ShipKey hunter(ScenarioHarness harness) {
        return hunter(harness, new WorldPoint(0.5, DECK, 0.5));
    }

    /**
     * A stone plate with two light warp cores on a three-conduit bus, and on her bow a phaser array, a
     * torpedo tube with its magazine under it, and a search array; Helm and Tactical consoles aft. She has
     * no engines: the autopilot is ordered and flies what she has, which is nothing, so she stays where
     * she was built.
     */
    private ShipKey hunter(ScenarioHarness harness, WorldPoint at) {
        ShipKey ship = plate(harness, at);
        BlockCell centre = centres.get(ship);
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
        place(harness, ship, centre, new BlockCell(-1, 1, 3), LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(-1, 0, 3), LauncherTypes.MAGAZINE_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(1, 1, 3), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(-1, 1, -3), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(1, 1, -3), ScenarioHulls.HELM_CONSOLE, BlockFacing.SOUTH);
        return ship;
    }

    /** A hostile block of stone, {@code 2 * half + 1} blocks a side, too big to wear away in these tests' time. */
    private ShipKey block(ScenarioHarness harness, WorldPoint at, int half) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        BlockCell centre = nextCentre();
        for (int x = -half; x <= half; x++) {
            for (int y = -half; y <= half; y++) {
                for (int z = -half; z <= half; z++) {
                    blocks.put(centre.offset(x, y, z), STONE);
                }
            }
        }
        return add(harness, at, centre, blocks, blocks.size());
    }

    /**
     * A phaser array on top of a drone, facing her (north), unpowered: what her sensors see as its weapon.
     *
     * @return the array's cell
     */
    private static BlockCell arm(ScenarioHarness harness, ShipKey drone) {
        BlockCell top = null;
        for (BlockCell cell : harness.world.placedBlocks(drone).keySet()) {
            if (top == null || cell.y() > top.y()) {
                top = cell;
            }
        }
        BlockCell gun = top.offset(0, 1, 0);
        harness.world.placeOriented(drone, gun, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.NORTH);
        return gun;
    }

    /** A hull the automation has been firing into is deleted, as Valkyrien Skies deletes a wreck. */
    private void delete(ScenarioHarness harness, ShipKey ship) {
        harness.world.retire(ship);
        retired.add(ship);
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

    // ------------------------------------------------------------------------------ the crew

    /** A seat in the player's identity at one of the ship's consoles, with its lease, as a right-click takes one. */
    private SessionKey seatAt(ScenarioHarness harness, ShipKey ship, StationRole role, long id) {
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(ship, role).isEmpty());
        StationDescriptor station = station(harness, ship, role);
        SessionKey session = new SessionKey(id, 1);
        harness.stationGateway.openSession(session, CREW, harness.world.handleOf(ship), station.id(),
                StationAccessMode.SERVER, harness.tick()).orElseThrow();
        harness.stationGateway.acquire(session, harness.tick()).orElseThrow();
        seated.add(session);
        return session;
    }

    private static StationDescriptor station(ScenarioHarness harness, ShipKey ship, StationRole role) {
        return harness.stations.stationsOf(ship, role).get(0);
    }

    /** The Tactical console's ENGAGE ALL key, pressed at a seat. */
    private CommandAcknowledgement engage(ScenarioHarness harness, ShipKey ship, SessionKey seat, boolean on) {
        return harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(ship),
                station(harness, ship, StationRoles.TACTICAL).id(), new CommandTarget.OnShip(ship),
                new CommandPayload.EngageAllPayload(on, EngagementRules.HOSTILE)), harness.tick());
    }

    private static CommandAcknowledgement drained(ScenarioHarness harness, CommandAcknowledgement submitted) {
        if (submitted.status() != CommandStatus.ACCEPTED) {
            return submitted;
        }
        return harness.drained.stream()
                .filter(ack -> ack.session().equals(submitted.session()) && ack.sequence() == submitted.sequence())
                .findFirst()
                .orElseThrow(() -> new AssertionError("never drained: " + submitted));
    }

    private static boolean targets(ScenarioHarness harness, ShipKey hunter, ShipKey target) {
        return harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING
                && harness.engageAll.inspect(hunter, harness.tick()).stream()
                        .anyMatch(line -> line.contains("(ship#" + target.value() + ")"));
    }

    private static int firePresses(ScenarioHarness harness, ShipKey ship) {
        java.util.regex.Matcher presses = java.util.regex.Pattern.compile("fire: ([0-9]+) energy volleys")
                .matcher(inspect(harness, ship));
        return presses.find() ? Integer.parseInt(presses.group(1)) : -1;
    }

    private static String inspect(ScenarioHarness harness, ShipKey ship) {
        return "\n" + String.join("\n", harness.engageAll.inspect(ship, harness.tick()));
    }

}
