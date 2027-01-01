package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.automation.EngagementEnd;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.combat.StrikeProvenance;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDomain;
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
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
    private static final ActorKey GUNNER =
            ActorKeys.fromUuid(UUID.fromString("00000000-0000-0000-0000-0000000e0a12"));
    private static final ActorKey OBSERVER =
            ActorKeys.fromUuid(UUID.fromString("00000000-0000-0000-0000-0000000e0a13"));
    private static final BlockTypeId STONE = FakeShipWorld.STONE;
    private static final double DECK = FakeScenarioStage.SURFACE_Y + 40.5;
    private static final java.util.regex.Pattern SALVOS =
            java.util.regex.Pattern.compile("and [1-9][0-9]* torpedo salvo presses");

    private int plates;
    private long sequence;
    private final Map<ShipKey, BlockCell> centres = new LinkedHashMap<>();
    private final List<ShipKey> retired = new ArrayList<>();
    private final List<SessionKey> seated = new ArrayList<>();
    private final List<Console> consoles = new ArrayList<>();

    /**
     * Issue #314: two ships of one match side never fight each other under WEAPONS_FREE, with no player seated aboard
     * either. The order comes from no seat; the ally is nearer than the enemy and even "fires" on her (friendly fire,
     * which the match refuses and IFF never reads as hostility), and still only the enemy is chosen.
     */
    @Test
    void alliesOfOneMatchSideNeverEngageEachOtherUnderWeaponsFree() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        ShipKey ally = block(harness, new WorldPoint(-6.5, DECK + 1, 20.5), 1);
        ShipKey enemy = block(harness, new WorldPoint(8.5, DECK + 1, 30.5), 2);
        harness.sides.assignShip(hunter, new dev.voidcraft.domain.match.SideId("A"));
        harness.sides.assignShip(ally, new dev.voidcraft.domain.match.SideId("A"));
        harness.sides.assignShip(enemy, new dev.voidcraft.domain.match.SideId("B"));
        List<ShipKey> firing = List.of(ally, enemy);
        run(harness, firing, 200, () -> false);
        assertTrue(seated.isEmpty() && consoles.isEmpty(), "no player is seated aboard either ship");
        assertEquals(dev.voidcraft.model.sensor.IffRelation.FRIENDLY, harness.iff.assess(ally, hunter));
        assertEquals(dev.voidcraft.model.sensor.IffRelation.FRIENDLY, harness.iff.assess(hunter, ally));
        assertEquals(dev.voidcraft.model.sensor.IffRelation.HOSTILE, harness.iff.assess(enemy, hunter));

        assertTrue(harness.engageAll.order(harness.world.handleOf(hunter), true, EngagementRules.WEAPONS_FREE,
                new ActorKey(31_400L), harness.tick()));
        int allyBlocks = harness.world.placedBlocks(ally).size();
        boolean[] aimedAtAlly = {false};
        run(harness, firing, 1_200, () -> {
            aimedAtAlly[0] |= targets(harness, hunter, ally);
            return false;
        });
        assertFalse(aimedAtAlly[0], "never the ally: " + inspect(harness, hunter));
        assertTrue(targets(harness, hunter, enemy), "the enemy, under WEAPONS_FREE: " + inspect(harness, hunter));
        assertEquals(allyBlocks, harness.world.placedBlocks(ally).size(), "not one block of the ally was cut");
        assertTrue(harness.iff.attacksSince(0L).stream().noneMatch(attack -> attack.attacker().equals(ally)),
                "the ally's rounds were never remembered as an attack");
    }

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
        // ADR-0106: a salvo may go at the far hostile she also tracks and locks, but never a round at the near
        // one, inside a torpedo's arming run.
        assertTrue(harness.projectileRegistry.ownedByShip(hunter).stream()
                .noneMatch(round -> round.target().filter(held -> held.ship().equals(near)).isPresent()),
                "no torpedo inside the arming run: " + inspect(harness, hunter));

        // Its hull is deleted, as Valkyrien Skies deletes a wreck: her sensors lose it. The far hostile she has
        // tracked and locked all along (ADR-0106) is past the arming run, so her torpedoes have been going at it
        // since the lock came good; it is either destroyed already or the next target, and torpedoes reach it.
        delete(harness, near);
        run(harness, hostiles, 1_200, () -> retired.contains(far) || targets(harness, hunter, far));
        boolean farFought = targets(harness, hunter, far);
        assertTrue(retired.contains(far) || farFought, "on to the next: " + inspect(harness, hunter));
        assertTrue(SALVOS.matcher(inspect(harness, hunter)).find(),
                "torpedoes past the arming run, on a good lock: " + inspect(harness, hunter));

        // Gone too: nothing her rules allow is left, so she holds station and says so.
        if (!retired.contains(far)) {
            delete(harness, far);
        }
        run(harness, hostiles, 600, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.COMPLETE);
        EngageAllAutomation.View done = harness.engageAll.view(hunter);
        assertEquals(EngagementPhase.COMPLETE, done.phase(), inspect(harness, hunter));
        assertEquals(farFought ? 2 : 1, done.targetsEngaged(), "each one she chose, fought until her sensors"
                + " lost it: " + inspect(harness, hunter));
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
        console.bind(harness.stationGateway, PlacedBlock.host(FakeShipWorld.OVERWORLD, cell), harness.tick());
        var watching = console.seat(harness.stationGateway, CREW,
                PlacedBlock.host(FakeShipWorld.OVERWORLD, cell), harness.tick());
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

    // ------------------------------------------------------------------------------ two bridges (ADR-0100)

    /**
     * The owner's report, on a ship with two bridges as the USS Cosco has: "i press engage all work on uss cosco you
     * just cant turn it off". The key reads DISENGAGE on every Tactical console, because the label follows the ship's
     * state; what it sends followed the pressing seat's lease instead.
     */
    @Test
    void tacticalCanToggleNullstarWhileWatchingAnEngagement() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console tactical = console(harness, hunter, StationRoles.TACTICAL, 0);
        run(harness, hostiles, 200, () -> false);
        SessionKey seat = tactical.sit(CREW).session().orElseThrow();
        assertFalse(harness.bridgeStatus.engageNullstarEnabled(hunter));
        tactical.pressEngageAll(seat);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active());
        CommandAcknowledgement enabled = harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter), tactical.station.id(),
                new CommandTarget.OnShip(hunter), new CommandPayload.EngageAllNullstarTogglePayload()), harness.tick());
        run(harness, hostiles, 5, () -> false);
        assertEquals(CommandStatus.APPLIED, drained(harness, enabled).status());
        assertTrue(harness.bridgeStatus.engageNullstarEnabled(hunter));
        assertTrue(harness.engageAll.view(hunter).phase().active());
        CommandAcknowledgement disabled = harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(hunter), tactical.station.id(),
                new CommandTarget.OnShip(hunter), new CommandPayload.EngageAllNullstarTogglePayload()), harness.tick());
        run(harness, hostiles, 5, () -> false);
        assertEquals(CommandStatus.APPLIED, drained(harness, disabled).status());
        assertFalse(harness.bridgeStatus.engageNullstarEnabled(hunter));
        assertTrue(harness.engageAll.view(hunter).phase().active());
    }

    @Test
    void theEngageKeyAtAnotherTacticalConsoleTurnsItOff() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console second = console(harness, hunter, StationRoles.TACTICAL, 1);
        run(harness, hostiles, 200, () -> false);

        SessionKey seat = first.sit(CREW).session().orElseThrow();
        assertEquals(CommandStatus.ACCEPTED, first.pressEngageAll(seat).status());
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.bridgeStatus.engageStatus(hunter).active(), inspect(harness, hunter));

        // She walks to the other bridge. Its key reads DISENGAGE (the label is the ship's state), and she presses it.
        first.close(CREW);
        StationSeat there = second.sit(CREW);
        assertTrue(there.isSeated(), there.toString());
        assertTrue(harness.engageAll.view(hunter).phase().active(), "sitting down does not stop it");
        SessionKey seatThere = there.session().orElseThrow();
        assertEquals(CommandStatus.ACCEPTED, second.pressEngageAll(seatThere).status());
        run(harness, hostiles, 5, () -> false);
        assertFalse(harness.bridgeStatus.engageStatus(hunter).active(),
                "DISENGAGE at the other bridge turned it off: " + inspect(harness, hunter));
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(seatThere).isPresent(), "and the console she pressed it at is hers");
        assertTrue(harness.helm.tokenOf(hunter).isEmpty(), "the automation let go of the Helm too");
    }

    @Test
    void aCrewMemberHoldingTheOtherTacticalConsoleCanDisengageToo() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console second = console(harness, hunter, StationRoles.TACTICAL, 1);
        run(harness, hostiles, 200, () -> false);

        // A gunner is already at the second bridge's Tactical console, holding its lease, when the ship's own
        // captain orders ENGAGE ALL from the first.
        SessionKey gunner = second.sit(GUNNER).session().orElseThrow();
        assertTrue(harness.stationGateway.leaseOf(gunner).isPresent());
        SessionKey captain = first.sit(CREW).session().orElseThrow();
        first.pressEngageAll(captain);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));

        second.pressEngageAll(gunner);
        run(harness, hostiles, 5, () -> false);
        assertFalse(harness.engageAll.view(hunter).phase().active(), "the key reads DISENGAGE for her: "
                + inspect(harness, hunter));
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd());
    }

    @Test
    void aSeatThatCannotHaveTheConsoleDoesNotStandItDown() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console second = console(harness, hunter, StationRoles.TACTICAL, 1);
        run(harness, hostiles, 200, () -> false);
        SessionKey gunner = second.sit(GUNNER).session().orElseThrow();
        first.pressEngageAll(first.sit(CREW).session().orElseThrow());
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));

        // A third crew member tries the console the gunner holds: refused as it always was, not left to watch it.
        StationSeat refused = second.sit(OBSERVER);
        assertFalse(refused.isSeated(), refused.toString());
        assertEquals(Optional.of(StationFaultCode.NO_CONTROL_LEASE), refused.refusal(), refused.toString());
        // And a seat that is somehow open there claims nothing from the automation: it could not have the console.
        SessionKey stray = new SessionKey(7_501L, 1);
        harness.stationGateway.openSession(stray, OBSERVER, harness.world.handleOf(hunter), second.station.id(),
                StationAccessMode.SERVER, harness.tick()).orElseThrow();
        var claim = harness.stationGateway.reclaim(stray, harness.tick(), LeaseYield.Claim.TOOK_CONTROLS);
        assertFalse(claim.isAvailable());
        assertEquals(StationFaultCode.NO_CONTROL_LEASE, claim.fault().orElseThrow().code());
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "nothing stood down: " + inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(gunner).isPresent(), "and the gunner still has her console");
    }

    /**
     * Stage 7 of the protocol (is the operator still where the console needs them) used to run before a claim could
     * ask the automation to yield, because the claim was an {@code acquire} first. A seat whose menu is still open
     * after its player has gone out of reach must not be able to stand ENGAGE ALL down with a key press it will be
     * refused for; it is refused, and the automation fights on.
     */
    @Test
    void aSeatOutOfReachOfItsConsoleDoesNotStandItDown() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console second = console(harness, hunter, StationRoles.TACTICAL, 1);
        run(harness, hostiles, 200, () -> false);
        first.pressEngageAll(first.sit(CREW).session().orElseThrow());
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));

        // A crew member sits at the other bridge, which watches while ENGAGE ALL holds the role, and then walks away
        // with the menu still open.
        SessionKey walker = second.sit(GUNNER).session().orElseThrow();
        assertTrue(harness.stationGateway.leaseOf(walker).isEmpty(), "she watches: " + inspect(harness, hunter));
        harness.world.removeActor(hunter, GUNNER);

        CommandAcknowledgement pressed = second.pressRelease(walker);
        run(harness, hostiles, 5, () -> false);
        assertTrue(drained(harness, pressed).reason().isPresent(), "the key was refused: " + pressed);
        assertTrue(harness.engageAll.view(hunter).phase().active(),
                "a key from out of reach stood nothing down: " + inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(walker).isEmpty(), "and took no lease");
    }

    @Test
    void theEngageKeyAtItsOwnConsoleStillTurnsItOff() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        run(harness, hostiles, 200, () -> false);

        SessionKey seat = first.sit(CREW).session().orElseThrow();
        first.pressEngageAll(seat);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        first.pressEngageAll(seat);
        run(harness, hostiles, 5, () -> false);
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd(),
                "pressed again at the console that ordered it: " + inspect(harness, hunter));

        // And again, clicking out and sitting back down first (ADR-0096 D5).
        first.pressEngageAll(seat);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        first.close(CREW);
        SessionKey back = first.sit(CREW).session().orElseThrow();
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "sitting back down only watches");
        first.pressEngageAll(back);
        run(harness, hostiles, 5, () -> false);
        assertEquals(Optional.of(EngagementEnd.DISENGAGED), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
    }

    @Test
    void anyControlPressedAtTheOtherTacticalConsoleTakesTheTacticalBack() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console first = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console second = console(harness, hunter, StationRoles.TACTICAL, 1);
        run(harness, hostiles, 200, () -> false);
        first.pressEngageAll(first.sit(CREW).session().orElseThrow());
        run(harness, hostiles, 5, () -> false);
        first.close(CREW);

        SessionKey seat = second.sit(CREW).session().orElseThrow();
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "sitting down at it does not stop it");
        CommandAcknowledgement release = second.pressRelease(seat);
        run(harness, hostiles, 3, () -> false);
        assertEquals(CommandStatus.APPLIED, drained(harness, release).status(), release.toString());
        assertFalse(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        assertEquals(Optional.of(EngagementEnd.CREW_TOOK_TACTICAL), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        assertTrue(harness.stationGateway.leaseOf(seat).isPresent(), "the console is hers");
    }

    /**
     * "cosco cant fly rn": a pilot who sits at the other Helm console while ENGAGE ALL flies her gets a key the Helm
     * refuses, because the one flight token belongs to the automation's seat at the first.
     */
    @Test
    void aPilotAtTheOtherHelmConsoleTakesTheShipFromEngageAll() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        ShipKey target = block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2);
        List<ShipKey> hostiles = List.of(target);
        Console tactical = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console helm0 = console(harness, hunter, StationRoles.HELM, 0);
        Console helm1 = console(harness, hunter, StationRoles.HELM, 1);
        run(harness, hostiles, 200, () -> false);
        tactical.pressEngageAll(tactical.sit(CREW).session().orElseThrow());
        run(harness, hostiles, 1_200, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.ORBIT);
        assertEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), inspect(harness, hunter));
        tactical.close(CREW);
        assertFalse(harness.stationGateway.leasesAt(helm0.station.id()).isEmpty(),
                "the automation flies her from the first Helm console");

        // The pilot sits down at the other one and presses Forward.
        SessionKey pilot = helm1.sit(CREW).session().orElseThrow();
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "sitting down only watches");
        CommandAcknowledgement forward = helm1.pressHelm(pilot, HelmManeuvers.FORWARD);
        run(harness, hostiles, 3, () -> false);
        assertEquals(CommandStatus.APPLIED, drained(harness, forward).status(),
                "her Forward key is the Helm's to answer: " + drained(harness, forward) + inspect(harness, hunter));
        assertFalse(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        assertEquals(Optional.of(EngagementEnd.CREW_TOOK_HELM), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        var token = harness.helm.tokenOf(hunter).orElseThrow();
        assertEquals(harness.stationGateway.leaseOf(pilot).orElseThrow().id(), token.id(),
                "the flight token is the pilot's lease");
        assertNotEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), "and her key took the stick");
    }

    @Test
    void aPilotAtTheOtherHelmConsoleTakesTheShipFromAKeptCourse() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        Console helm0 = console(harness, hunter, StationRoles.HELM, 0);
        Console helm1 = console(harness, hunter, StationRoles.HELM, 1);
        run(harness, List.of(), 200, () -> false);

        // A pilot sets CRUISE at the first Helm console and stands up: the keeper holds the course there.
        SessionKey first = helm0.sit(CREW).session().orElseThrow();
        helm0.pressAutopilot(first, AutopilotOrder.CRUISE);
        run(harness, List.of(), 5, () -> false);
        assertEquals(AutopilotMode.CRUISE, harness.helm.autopilotOf(hunter).mode());
        helm0.close(CREW);
        assertTrue(harness.courseKeeper.keeping(hunter), "the course is kept");

        // A relief pilot sits at the other one and presses a key.
        SessionKey relief = helm1.sit(GUNNER).session().orElseThrow();
        CommandAcknowledgement forward = helm1.pressHelm(relief, HelmManeuvers.FORWARD);
        run(harness, List.of(), 3, () -> false);
        assertEquals(CommandStatus.APPLIED, drained(harness, forward).status(),
                "her Forward key is the Helm's to answer: " + drained(harness, forward));
        assertFalse(harness.courseKeeper.keeping(hunter), harness.courseKeeper.describe(hunter).orElse("?"));
        assertEquals(harness.stationGateway.leaseOf(relief).orElseThrow().id(),
                harness.helm.tokenOf(hunter).orElseThrow().id(), "the flight token is the relief's lease");
    }

    @Test
    void engageAllWillNotStartWhileAPilotCrewsEitherHelmConsole() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console tactical = console(harness, hunter, StationRoles.TACTICAL, 0);
        Console helm0 = console(harness, hunter, StationRoles.HELM, 0);
        Console helm1 = console(harness, hunter, StationRoles.HELM, 1);
        run(harness, hostiles, 200, () -> false);
        SessionKey captain = tactical.sit(CREW).session().orElseThrow();

        for (Console helm : List.of(helm1, helm0)) {
            SessionKey pilot = helm.sit(GUNNER).session().orElseThrow();
            long flying = harness.helm.tokenOf(hunter).orElseThrow().id();
            tactical.pressEngageAll(captain);
            run(harness, hostiles, 5, () -> false);
            assertFalse(harness.engageAll.view(hunter).phase().active(), "the pilot flies her: "
                    + inspect(harness, hunter));
            assertEquals(Optional.of(EngagementEnd.STATION_CREWED), harness.engageAll.view(hunter).lastEnd(),
                    inspect(harness, hunter));
            assertEquals(flying, harness.helm.tokenOf(hunter).orElseThrow().id(), "and keeps the stick");
            helm.close(GUNNER);
            run(harness, hostiles, 3, () -> false);
        }
        tactical.pressEngageAll(captain);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "no pilot: it starts: " + inspect(harness, hunter));
        assertEquals(harness.stationGateway.leasesAt(helm0.station.id()).get(0).id(),
                harness.helm.tokenOf(hunter).orElseThrow().id(), "and the automation holds the stick");
    }

    @Test
    void theEngageKeyEngagesOnTheFirstPressOnceItHasEnded() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = twinBridgeHunter(harness);
        List<ShipKey> hostiles = List.of(block(harness, new WorldPoint(-6.5, DECK + 1, 36.5), 2));
        Console tactical = console(harness, hunter, StationRoles.TACTICAL, 0);
        run(harness, hostiles, 200, () -> false);
        SessionKey seat = tactical.sit(CREW).session().orElseThrow();
        tactical.pressEngageAll(seat);
        run(harness, hostiles, 1_200, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.ORBIT);
        assertEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), inspect(harness, hunter));

        // Somebody's All Stop (here a server grant) ends it while she sits at the console watching; the key's label
        // goes back to ENGAGE ALL, and the first press must engage rather than only take the console.
        var token = harness.helm.tokenOf(hunter).orElseThrow();
        harness.helmCommands.submitIntent(dev.voidcraft.domain.helm.HelmCommandOrigin.SERVER,
                harness.world.handleOf(hunter), token.holder(), token.id(), Long.MAX_VALUE / 2,
                dev.voidcraft.model.helm.HelmIntent.HOLD, harness.tick()).orElseThrow();
        run(harness, hostiles, 4, () -> !harness.engageAll.view(hunter).phase().active());
        assertEquals(Optional.of(EngagementEnd.ALL_STOP), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        assertFalse(harness.bridgeStatus.engageStatus(hunter).active());

        tactical.pressEngageAll(seat);
        run(harness, hostiles, 5, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "one press, on: " + inspect(harness, hunter));
    }

    // ------------------------------------------------------------------------------ the consoles

    /**
     * One console block, driven as {@code BridgeStationBlockEntity} drives it: a right-click binds and seats, a
     * menu close leaves, a key press is {@link #pressEngageAll} and the rest.
     */
    private final class Console {
        final ScenarioHarness harness;
        final ShipKey ship;
        final StationDescriptor station;
        final PhysicalStationHost host;

        Console(ScenarioHarness harness, ShipKey ship, StationDescriptor station) {
            this.harness = harness;
            this.ship = ship;
            this.station = station;
            this.host = new PhysicalStationHost(station.role(), station.sharing());
            host.bind(harness.stationGateway,
                    PlacedBlock.host(FakeShipWorld.OVERWORLD, station.cell()), harness.tick());
            consoles.add(this);
        }

        /** A player right-clicks the console: {@code onUse}. */
        StationSeat sit(ActorKey actor) {
            harness.world.placeActor(ship, actor, station.cell());
            host.bind(harness.stationGateway,
                    PlacedBlock.host(FakeShipWorld.OVERWORLD, station.cell()), harness.tick());
            return host.seat(harness.stationGateway, actor,
                    PlacedBlock.host(FakeShipWorld.OVERWORLD, station.cell()), harness.tick());
        }

        /** The player's menu closes: {@code onMenuClosed}. */
        void close(ActorKey actor) {
            if (station.role().equals(StationRoles.HELM)) {
                host.sessionOf(actor).ifPresent(pilot -> harness.courseKeeper.keep(pilot, harness.tick()));
            }
            host.leave(harness.stationGateway, actor, harness.tick());
        }

        /**
         * The ENGAGE ALL key, as {@code handleButton} presses it: the ship's state is read from the console's status
         * source before the press, and the rest is {@link PhysicalStationHost#pressEngageAll}.
         */
        CommandAcknowledgement pressEngageAll(SessionKey session) {
            boolean running = harness.bridgeStatus.engageStatus(ship).active();
            return host.pressEngageAll(harness.stationGateway, session, harness.world.handleOf(ship), running,
                    EngagementRules.WEAPONS_FREE, ++sequence, harness.tick());
        }

        /** The Tactical console's Release Target key. */
        CommandAcknowledgement pressRelease(SessionKey session) {
            takeControls(session);
            return harness.stationGateway.submit(new CommandEnvelope(session, ++sequence,
                    StationCommandKinds.TARGETING_RELEASE, harness.world.handleOf(ship), station.id(),
                    CommandTarget.NONE, new CommandPayload.TargetReleasePayload()), harness.tick());
        }

        /** One of the Helm console's maneuver keys. */
        CommandAcknowledgement pressHelm(SessionKey session, HelmManeuvers.Key key) {
            takeControls(session);
            return harness.stationGateway.submit(new CommandEnvelope(session, ++sequence,
                    StationCommandKinds.HELM_SET_INTENT, harness.world.handleOf(ship), station.id(),
                    CommandTarget.NONE, new CommandPayload.HelmIntentPayload(
                            HelmManeuvers.forButton(key.buttonId()).orElseThrow())), harness.tick());
        }

        /** One of the Helm console's autopilot keys. */
        CommandAcknowledgement pressAutopilot(SessionKey session, AutopilotOrder order) {
            takeControls(session);
            return harness.stationGateway.submit(new CommandEnvelope(session, ++sequence,
                    StationCommandKinds.NAV_SET_AUTOPILOT, harness.world.handleOf(ship), station.id(),
                    CommandTarget.NONE, new CommandPayload.AutopilotPayload(order)), harness.tick());
        }

        /** What {@code handleButton} does before every other key of a Helm or Tactical console. */
        private void takeControls(SessionKey session) {
            host.takeControls(harness.stationGateway, session, false, harness.tick());
        }
    }

    /** The console of a role with the {@code index}th lowest station id: the ship's {@code firstStation} is 0. */
    private Console console(ScenarioHarness harness, ShipKey ship, StationRole role, int index) {
        harness.runUntil(null, 40, () -> harness.stations.stationsOf(ship, role).size() > index);
        StationDescriptor station = harness.stations.stationsOf(ship, role).stream()
                .sorted(java.util.Comparator.comparingLong(candidate -> candidate.id().value()))
                .skip(index).findFirst().orElseThrow();
        return new Console(harness, ship, station);
    }

    /** The hunter with a second bridge: another Tactical console and another Helm console, as the Cosco has. */
    private ShipKey twinBridgeHunter(ScenarioHarness harness) {
        ShipKey ship = hunter(harness);
        BlockCell centre = centres.get(ship);
        place(harness, ship, centre, new BlockCell(-2, 1, -3), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        place(harness, ship, centre, new BlockCell(2, 1, -3), ScenarioHulls.HELM_CONSOLE, BlockFacing.SOUTH);
        harness.runUntil(null, 40, () -> harness.stations.stationsOf(ship, StationRoles.TACTICAL).size() == 2
                && harness.stations.stationsOf(ship, StationRoles.HELM).size() == 2);
        assertEquals(2, harness.stations.stationsOf(ship, StationRoles.TACTICAL).size());
        assertEquals(2, harness.stations.stationsOf(ship, StationRoles.HELM).size());
        return ship;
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
            for (Console console : consoles) {
                console.host.holdSeats(harness.stationGateway, harness.tick());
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


    /**
     * Issue #716: a flak cannon is in no bank, so no family press named it and ENGAGE ALL never fired it. The
     * automation now presses each cannon by its own slot. The cannon here is a light one facing up on her spine;
     * the hostile is overhead, inside its arc, where her bow phaser and tube cannot bear.
     */
    @Test
    void firesAFlakCannonWhoseArcHoldsItsTarget() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        place(harness, hunter, centres.get(hunter), new BlockCell(0, 2, 0),
                dev.voidcraft.domain.component.GradedBlocks.variant(
                        WeaponTypes.FLAK_CANNON_BLOCK, dev.voidcraft.model.component.ComponentGrade.LIGHT),
                BlockFacing.UP);
        ShipKey overhead = block(harness, new WorldPoint(0.5, DECK + 45, 0.5), 2);
        List<ShipKey> hostiles = List.of(overhead);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        assertFalse(flakFired(harness, hunter), "nothing has pressed it yet: " + inspect(harness, hunter));

        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());
        run(harness, hostiles, 1_200, () -> flakFired(harness, hunter));

        assertTrue(flakFired(harness, hunter), "ENGAGE ALL fired her flak cannon: " + inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("FLAK "),
                "and says what it answered: " + inspect(harness, hunter));
    }

    /** Whether the hunter's flak cannon has spent a shot: a charge below its capacity, heat, or a cooldown running. */
    private static boolean flakFired(ScenarioHarness harness, ShipKey ship) {
        for (var record : harness.registry.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.typeId().equals(WeaponTypes.FLAK_MOUNT)
                    && record.extension().orElse(null) instanceof dev.voidcraft.model.weapon.WeaponExtension weapon) {
                var tuning = dev.voidcraft.model.weapon.WeaponTuning.forKind(weapon.kind(), record.grade());
                return weapon.state().capacitorCharge() < tuning.capacitorCapacity()
                        || weapon.state().heat() > 0 || weapon.state().cooldownRemainingTicks() > 0;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------ Issue #312

    /**
     * Issue #312's duel case, reproduced and fixed: her fire takes out a hostile's only gun, the server
     * calls the hostile MISSION_KILLED and names the destroyed gun and who destroyed it, and she stops
     * firing at the wreck within one decision cycle although her sensors still hold it.
     */
    @Test
    void ceasesFireOnAWreckHerSensorsStillHoldOnceItIsOutOfTheFight() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = hunter(harness);
        // Off her axis: its gun fires straight ahead, down its own bore, and so spends its charge past her.
        ShipKey gunship = armedGunship(harness, new WorldPoint(6.5, DECK + 1, 26.5));
        List<ShipKey> hostiles = List.of(gunship);
        List<ShipCombatStatusChange> changes = new ArrayList<>();
        harness.combatStatus.addListener(change -> {
            if (change.after().ship().equals(gunship)) {
                changes.add(change);
            }
        });
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        assertTrue(harness.combatStatus.record(gunship).orElseThrow().fielded().contains(CombatCapability.WEAPONS),
                "her gun is powered, so the gunship has fielded a weapon");
        assertEquals(ShipCombatStatus.OPERATIONAL, harness.combatStatus.status(gunship));

        // The gunship's gunner fires down its bore every second and a half, as the duel's ships did.
        SessionKey gunner = seatAt(harness, gunship, StationRoles.TACTICAL, 9_001L);
        ComponentKey gun = harness.registry.byCapability(gunship, WeaponTypes.WEAPON_MOUNT).get(0).key();
        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());
        for (int i = 0; i < 2_400 && harness.combatStatus.status(gunship).inTheFight(); i++) {
            if (i % 30 == 0) {
                harness.stationGateway.submit(new CommandEnvelope(gunner, ++sequence,
                        StationCommandKinds.WEAPON_REQUEST_FIRE, harness.world.handleOf(gunship),
                        station(harness, gunship, StationRoles.TACTICAL).id(), new CommandTarget.OnComponent(gun),
                        new CommandPayload.WeaponFireRequestPayload(new ModelVector(0, 0, -1))), harness.tick());
            }
            run(harness, hostiles, 1, () -> false);
        }
        assertFalse(changes.isEmpty(), "her fire took the gunship out of the fight: " + inspect(harness, hunter)
                + " " + harness.combatStatus.record(gunship));
        ShipCombatStatusChange out = changes.get(0);
        assertEquals(ShipCombatStatus.MISSION_KILLED, out.after().status(),
                "its plant stands clear of her fire, so it is mission-killed, not destroyed: " + out);
        assertEquals(Set.of(CombatCapability.WEAPONS), out.after().cause().lost(), out.toString());
        List<LostEquipment> named = out.after().cause().equipment();
        assertTrue(named.stream().anyMatch(each -> each.component().equals(gun)),
                "the cause names its gun: " + named);
        // Whether her fire destroyed the gun or cut it off from its plant, the cause names what her fire
        // destroyed, and that it was her fire.
        LostEquipment destroyed = named.stream()
                .filter(each -> each.loss() == EquipmentLoss.DESTROYED || each.loss() == EquipmentLoss.REMOVED)
                .findFirst().orElseThrow(() -> new AssertionError("nothing destroyed is named: " + named));
        assertEquals(Optional.of(hunter), destroyed.struck().flatMap(StrikeProvenance::sourceShip),
                "and the ship whose fire did it: " + destroyed);
        long outAt = out.tick();

        // Within one decision cycle she has stopped: not designated, not tracked, not fired at.
        run(harness, hostiles, EngageAllAutomation.EVALUATE_EVERY_TICKS, () -> false);
        assertFalse(targets(harness, hunter, gunship), "ceased fire within " + EngageAllAutomation.EVALUATE_EVERY_TICKS
                + " ticks of tick " + outAt + ": " + inspect(harness, hunter));
        assertTrue(harness.world.placedBlocks(gunship).size() > 0, "the wreck is still there");
        ObserverKnowledge tactical = harness.knowledge.all().stream()
                .filter(held -> held.context().ship().equals(hunter)).findFirst().orElseThrow();
        ContactRecord wreck = tactical.of(gunship).orElseThrow();
        assertTrue(wreck.state() != ContactState.LOST && wreck.state() != ContactState.STALE,
                "her sensors still hold it, which is why the duel never ended: " + wreck.state());
        run(harness, hostiles, 200, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.COMPLETE);
        assertEquals(EngagementPhase.COMPLETE, harness.engageAll.view(hunter).phase(), inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("1 out of it"), inspect(harness, hunter));
        int firesAtComplete = firePresses(harness, hunter);
        int wreckBlocks = harness.world.placedBlocks(gunship).size();
        run(harness, hostiles, 400, () -> false);
        assertEquals(firesAtComplete, firePresses(harness, hunter), "and never fires at it again");
        assertEquals(wreckBlocks, harness.world.placedBlocks(gunship).size(), "nothing more of it is shot away");

        // Disclosure: her crew is told the one bit, never why; the gunship's own crew is told why.
        ContactProjection seen = new dev.voidcraft.replication.sensor.ContactProjector(DecayPolicy.DEFAULT)
                .project(tactical, harness.tick()).contacts().stream()
                .filter(contact -> contact.token().equals(wreck.token())).findFirst().orElseThrow();
        List<DisclosedField> status = seen.fields().stream()
                .filter(field -> field.field() == KnowledgeField.COMBAT_STATUS).toList();
        assertEquals(1, status.size(), seen.toString());
        assertTrue(ShipCombatStatus.disclosesOut(status.get(0).value()), status.toString());
        KnowledgeProjection onTheWire = new KnowledgeProjection(1L, List.of(seen));
        ContactPayloadCodec codec = new ContactPayloadCodec();
        assertEquals(onTheWire, codec.decode(codec.encode(onTheWire)), "the bit survives the wire as it is");
        Set<KnowledgeField> allowed = DisclosureMatrix.INSTANCE.disclosedAt(seen.tier(), seen.grants());
        assertTrue(seen.fields().stream().allMatch(field -> allowed.contains(field.field())),
                "nothing beyond what her tier earns, so nothing of the cause: " + seen.fields());
        assertTrue(seen.fields().stream().noneMatch(field -> field.field() == KnowledgeField.SUBSYSTEM_HEALTH
                        || field.field() == KnowledgeField.SUBSYSTEM_INVENTORY),
                "which equipment is lost is never told at this tier: " + seen.fields());
        ShipAlertProjector alerts = new ShipAlertProjector();
        ShipAlertProjection hers = alerts.project(harness.shipAlerts.view(gunship, harness.tick()),
                new ShipAlertProjector.Observer(1L, true, Set.of(CommandDomain.DAMAGE_CONTROL)), harness.tick().tick());
        assertTrue(hers.entries().stream().anyMatch(entry -> entry.kind() == ShipAlertKind.MISSION_KILLED
                        && entry.subject().filter(subject -> subject.toString().contains(
                                String.valueOf(gun.value()))).isPresent()),
                "her own Damage Control is told she is out of the fight, and which gun: " + hers);
        ShipAlertProjection hunters = alerts.project(harness.shipAlerts.view(hunter, harness.tick()),
                new ShipAlertProjector.Observer(2L, true, Set.of(CommandDomain.values())), harness.tick().tick());
        assertTrue(hunters.entries().stream().noneMatch(entry -> entry.kind() == ShipAlertKind.MISSION_KILLED),
                "the hunter's own alerts carry nothing of the gunship's: " + hunters);
    }

    /**
     * A hostile gunship: a phaser array facing her, fed through two conduits from a light core off to its
     * side, on a stone keel, with a Tactical console behind and below the gun. Her fire lands about the
     * array and the run to its plant, and passes clear of the plant itself.
     */
    private ShipKey armedGunship(ScenarioHarness harness, WorldPoint at) {
        BlockCell centre = nextCentre();
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = 0; dx <= 3; dx++) {
            blocks.put(centre.offset(dx, -1, 0), STONE);
        }
        ShipKey ship = add(harness, at, centre, blocks, blocks.size());
        place(harness, ship, centre, new BlockCell(0, 0, 0), WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(1, 0, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(2, 0, 0), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(3, 0, 0), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        place(harness, ship, centre, new BlockCell(-1, -1, 1), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        return ship;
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


    // ------------------------------------------------------------------------------ ADR-0106

    @Test
    void firesAtEveryHostileInReachAtOnceNotOneAtATime() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        // Three hostiles off her bow, all inside every array's arc and reach, too big to wear away in this test.
        ShipKey port = block(harness, new WorldPoint(-10.5, DECK + 1, 30.5), 2);
        ShipKey ahead = block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2);
        ShipKey starboard = block(harness, new WorldPoint(12.5, DECK + 1, 32.5), 2);
        List<ShipKey> hostiles = List.of(port, ahead, starboard);
        Map<ShipKey, Integer> whole = new LinkedHashMap<>();
        for (ShipKey ship : hostiles) {
            whole.put(ship, harness.world.placedBlocks(ship).size());
        }
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());
        run(harness, hostiles, 600, () -> harness.engageAll.view(hunter).phase() == EngagementPhase.ENGAGING);

        // Every hostile is tracked and locked, not only the designation.
        run(harness, hostiles, 400, () -> inspect(harness, hunter).contains("tracks: 3"));
        assertTrue(inspect(harness, hunter).contains("tracks: 3"), "all three tracked: " + inspect(harness, hunter));
        // A torpedo landing on a target can break its lock for a moment while it is re-acquired, so the
        // three locks are waited for (within the bound) rather than sampled at one tick.
        run(harness, hostiles, 400,
                () -> harness.lockRegistry.all().stream().filter(lock -> lock.guiding()).count() >= 3);
        assertTrue(harness.lockRegistry.all().stream().filter(lock -> lock.guiding()).count() >= 3,
                "and locked: " + harness.lockRegistry.all());

        // Her three arrays spread over all three, so every hull is being taken apart at once.
        run(harness, hostiles, 1_600, () -> hostiles.stream()
                .allMatch(ship -> harness.world.placedBlocks(ship).size() < whole.get(ship)));
        for (ShipKey ship : hostiles) {
            assertTrue(harness.world.placedBlocks(ship).size() < whole.get(ship),
                    "ship#" + ship.value() + " is under fire too: " + inspect(harness, hunter));
        }
    }

    @Test
    void launchesTorpedoesAtMoreThanOneLockedHostile() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        // Two hostiles past a torpedo's arming run, either side of her bow, inside both tubes' bearing.
        ShipKey left = block(harness, new WorldPoint(-12.5, DECK + 1, 42.5), 2);
        ShipKey right = block(harness, new WorldPoint(12.5, DECK + 1, 43.5), 2);
        List<ShipKey> hostiles = List.of(left, right);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);
        assertEquals(CommandStatus.ACCEPTED, engage(harness, hunter, seat, true).status());
        java.util.Set<ShipKey> launchedAt = new java.util.HashSet<>();
        for (int window = 0; window < 40 && launchedAt.size() < 2; window++) {
            run(harness, hostiles, 60, () -> false);
            harness.projectileRegistry.ownedByShip(hunter)
                    .forEach(round -> round.target().ifPresent(target -> launchedAt.add(target.ship())));
        }
        assertEquals(java.util.Set.of(left, right), launchedAt,
                "a round in flight at each locked hostile: " + inspect(harness, hunter));
    }

    @Test
    void pursuesTheDesignatedShipFiringOnlyAtItThenHoldsWhenItIsDestroyed() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey port = block(harness, new WorldPoint(-10.5, DECK + 1, 30.5), 2);
        ShipKey chosen = block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2);
        ShipKey starboard = block(harness, new WorldPoint(12.5, DECK + 1, 32.5), 2);
        List<ShipKey> hostiles = List.of(port, chosen, starboard);
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        run(harness, hostiles, 200, () -> false);

        // Nothing designated: PURSUE is refused, and says why.
        assertEquals(CommandStatus.ACCEPTED, pursue(harness, hunter, seat).status());
        run(harness, hostiles, 3, () -> false);
        assertEquals(Optional.of(EngagementEnd.NO_TARGET), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));

        // The player designates the middle one and presses PURSUE.
        run(harness, hostiles, 200, () -> designatable(harness, seat, chosen));
        long token = harness.knowledge.knowledgeOf(new dev.voidcraft.model.sensor.ObserverId(seat.session()))
                .orElseThrow().of(chosen).orElseThrow().token().value();
        harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence, StationCommandKinds.TARGETING_SELECT,
                harness.world.handleOf(hunter), station(harness, hunter, StationRoles.TACTICAL).id(),
                CommandTarget.NONE, new CommandPayload.TargetSelectionPayload(token, java.util.OptionalInt.empty())),
                harness.tick());
        run(harness, hostiles, 3, () -> false);
        Map<ShipKey, Integer> whole = new LinkedHashMap<>();
        for (ShipKey ship : hostiles) {
            whole.put(ship, harness.world.placedBlocks(ship).size());
        }
        assertEquals(CommandStatus.ACCEPTED, pursue(harness, hunter, seat).status());
        run(harness, hostiles, 600, () -> targets(harness, hunter, chosen));
        assertTrue(targets(harness, hunter, chosen), "chasing the one designated: " + inspect(harness, hunter));
        assertEquals(EngagementRules.PURSUIT, harness.engageAll.view(hunter).rules());
        run(harness, hostiles, 1_600, () -> harness.world.placedBlocks(chosen).size() < whole.get(chosen));
        assertTrue(harness.world.placedBlocks(chosen).size() < whole.get(chosen), "firing on it: "
                + inspect(harness, hunter));
        assertEquals(whole.get(port), harness.world.placedBlocks(port).size(), "not on the others");
        assertEquals(whole.get(starboard), harness.world.placedBlocks(starboard).size(), "not on the others");
        assertTrue(inspect(harness, hunter).contains("tracks: 0"), "it tracks no other: " + inspect(harness, hunter));

        // Its hull is gone: TARGET DESTROYED, and she holds station rather than going on to the others.
        delete(harness, chosen);
        run(harness, hostiles, 400, () -> !harness.engageAll.view(hunter).phase().active());
        EngageAllAutomation.View done = harness.engageAll.view(hunter);
        assertEquals(Optional.of(EngagementEnd.TARGET_DESTROYED), done.lastEnd(), inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("TARGET DESTROYED"), inspect(harness, hunter));
        run(harness, hostiles, 60, () -> false);
        assertNotEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), "no longer flying at it");
        assertTrue(harness.stationGateway.leaseOf(seat).isEmpty() || harness.stationGateway.sessionInContext(seat),
                "the player's seat is still open");
    }

    @Test
    void returnsFireOnAShipThatShootsHerUntilItStopsThenStandsDown() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5), 2);
        ShipKey bystander = block(harness, new WorldPoint(10.5, DECK + 1, 34.5), 2);
        int attackerWhole = harness.world.placedBlocks(attacker).size();
        int bystanderWhole = harness.world.placedBlocks(bystander).size();
        // Nobody aboard her, and no ENGAGE ALL. Only the attacker shoots at her.
        List<ShipKey> shooting = List.of(attacker);
        run(harness, shooting, 600, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), "she answers on her own: "
                + harness.returnFire.describe(hunter));
        assertFalse(harness.engageAll.view(hunter).phase().active(), "without ENGAGE ALL");
        run(harness, shooting, 1_600, () -> harness.world.placedBlocks(attacker).size() < attackerWhole);
        assertTrue(harness.world.placedBlocks(attacker).size() < attackerWhole, "her fire is hitting the attacker: "
                + harness.returnFire.describe(hunter));
        assertEquals(bystanderWhole, harness.world.placedBlocks(bystander).size(), "the ship that never fired is"
                + " left alone");
        assertEquals(AutopilotMode.OFF, harness.helm.autopilotOf(hunter).mode(), "and she does not fly");

        // It stops shooting: once it has been quiet for CEASE_TICKS she stands down.
        run(harness, List.of(), dev.voidcraft.application.automation.ReturnFireAutomation.CEASE_TICKS + 400,
                () -> !harness.returnFire.answering(hunter));
        assertFalse(harness.returnFire.answering(hunter), "stood down: " + harness.returnFire.describe(hunter));
        assertTrue(harness.returnFire.describe(hunter).orElseThrow().contains("stopped or is destroyed")
                || harness.returnFire.describe(hunter).orElseThrow().contains("stood down"),
                harness.returnFire.describe(hunter).toString());
    }

    @Test
    void aCrewMemberSittingAtTacticalTakesTheConsoleFromReturnFire() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5), 2);
        List<ShipKey> shooting = List.of(attacker);
        run(harness, shooting, 600, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), String.valueOf(harness.returnFire.describe(hunter)));

        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_331L);
        assertTrue(harness.stationGateway.leaseOf(seat).isPresent(), "the crew member holds the console");
        assertFalse(harness.returnFire.answering(hunter), "and return fire gave it up");
        run(harness, shooting, 400, () -> false);
        assertFalse(harness.returnFire.answering(hunter), "nor takes it back while they hold it");
    }

    @Test
    void aCrewMemberWhoTakesTacticalFromReturnFireHoldsTheShipItWasAnswering() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5), 2);
        List<ShipKey> shooting = List.of(attacker);
        run(harness, shooting, 600, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), String.valueOf(harness.returnFire.describe(hunter)));
        SessionKey seat = seatAt(harness, hunter, StationRoles.TACTICAL, 7_332L);
        dev.voidcraft.model.sensor.ObserverId observer = new dev.voidcraft.model.sensor.ObserverId(seat.session());
        java.util.function.BooleanSupplier holds = () -> harness.knowledge.knowledgeOf(observer)
                .flatMap(known -> known.of(attacker)).filter(record -> record.state().plotted()).isPresent();
        run(harness, shooting, 200, holds);
        assertTrue(holds.getAsBoolean(), "the crew member's own Tactical picture holds what return fire answered");
    }

    @Test
    void aCrewSeatAtTacticalDoesNotKeepReturnFireFromAnswering() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5), 2);
        harness.runUntil(null, 40, () -> !harness.stations.stationsOf(hunter, StationRoles.TACTICAL).isEmpty());
        // A crew actor (ADR-0112) sits at her Tactical console and holds it after its order is answered.
        dev.voidcraft.application.crew.StationCrewActions crew = harness.crewDriver.actions();
        dev.voidcraft.model.actor.ActorKey actor = new dev.voidcraft.model.actor.ActorKey(
                dev.voidcraft.domain.crew.CrewSystem.ACTOR_BASE + 99L);
        crew.dispatch(new dev.voidcraft.model.crew.CrewAttempt(1L, actor, hunter,
                new dev.voidcraft.model.crew.CrewTaskId(1L), 0L, new dev.voidcraft.model.crew.CrewAction.IssueCommand(
                        station(harness, hunter, StationRoles.TACTICAL).id(), StationCommandKinds.TARGETING_RELEASE,
                        CommandTarget.NONE, new CommandPayload.TargetReleasePayload()), harness.tick().tick()),
                harness.tick());
        assertTrue(crew.seatOf(actor).isPresent(), "the crew seat holds the console");

        run(harness, List.of(attacker), 600, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), "a crew seat yields to return fire, as it yields to"
                + " everything: " + harness.returnFire.describe(hunter));
        assertTrue(crew.seatOf(actor).isEmpty(), "and its seat was closed");
    }

    @Test
    void aPursuedShipThatFliesOutOfHerSensorsIsLostNotDestroyed() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2);
        List<ShipKey> hostiles = List.of(quarry);
        run(harness, hostiles, 200, () -> false);
        assertTrue(harness.engageAll.order(harness.world.handleOf(hunter), true, EngagementRules.PURSUIT, CREW,
                harness.tick(), Optional.of(quarry)));
        run(harness, hostiles, 600, () -> targets(harness, hunter, quarry));
        assertTrue(targets(harness, hunter, quarry), inspect(harness, hunter));

        // It runs far beyond her sensors, still whole: she gives up the chase, and does not call it a kill.
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 5_000.5), Rotation.IDENTITY);
        run(harness, hostiles, 1_200, () -> !harness.engageAll.view(hunter).phase().active());
        assertEquals(Optional.of(EngagementEnd.TARGET_LOST), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));

        // Her own hull is never a pursuit's target.
        assertTrue(harness.engageAll.order(harness.world.handleOf(hunter), true, EngagementRules.PURSUIT, CREW,
                harness.tick(), Optional.of(hunter)));
        run(harness, hostiles, 3, () -> false);
        assertEquals(Optional.of(EngagementEnd.NO_TARGET), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
    }

    @Test
    void returnFireDoesNotSitDownAgainOnceItsAttackerIsDestroyed() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey attacker = block(harness, new WorldPoint(-6.5, DECK + 1, 30.5), 2);
        run(harness, List.of(attacker), 600, () -> harness.returnFire.answering(hunter));
        assertTrue(harness.returnFire.answering(hunter), String.valueOf(harness.returnFire.describe(hunter)));

        // Destroyed: its last hits are still in the attack memory, but there is nobody left to answer.
        delete(harness, attacker);
        int seated = 0;
        boolean was = true;
        for (int tick = 0; tick < dev.voidcraft.application.automation.ReturnFireAutomation.CEASE_TICKS + 100;
                tick++) {
            run(harness, List.of(), 1, () -> false);
            boolean now = harness.returnFire.answering(hunter);
            if (now && !was) {
                seated++;
            }
            was = now;
        }
        assertFalse(harness.returnFire.answering(hunter), String.valueOf(harness.returnFire.describe(hunter)));
        assertEquals(0, seated, "it never sat down again for hits it had already answered");
    }

    private boolean designatable(ScenarioHarness harness, SessionKey seat, ShipKey ship) {
        return harness.knowledge.knowledgeOf(new dev.voidcraft.model.sensor.ObserverId(seat.session()))
                .flatMap(held -> held.of(ship)).isPresent();
    }

    /** The Tactical console's PURSUE key, pressed at a seat (ADR-0106). */
    private CommandAcknowledgement pursue(ScenarioHarness harness, ShipKey ship, SessionKey seat) {
        return harness.stationGateway.submit(new CommandEnvelope(seat, ++sequence,
                StationCommandKinds.WEAPON_SET_ENGAGE_ALL, harness.world.handleOf(ship),
                station(harness, ship, StationRoles.TACTICAL).id(), new CommandTarget.OnShip(ship),
                new CommandPayload.EngageAllPayload(true, EngagementRules.PURSUIT)), harness.tick());
    }

    /**
     * The hunter with three phaser arrays across her bow, far enough apart to be three guns rather than one strip,
     * a torpedo tube at either end of the row with its magazine under it, and four cores to feed them (ADR-0106).
     */
    private ShipKey gunship(ScenarioHarness harness, WorldPoint at) {
        ShipKey ship = plate(harness, at);
        BlockCell centre = centres.get(ship);
        for (int x = -3; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                place(harness, ship, centre, new BlockCell(x, 1, z), PowerTypes.CONDUIT_BLOCK, BlockFacing.NORTH);
            }
        }
        for (int x : new int[] {-3, -1, 1, 3}) {
            place(harness, ship, centre, new BlockCell(x, 1, -1), ScenarioHulls.CORVETTE_CORE, BlockFacing.NORTH);
        }
        // The bow row: tube, array, -, array, search array, array, tube.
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
        return ship;
    }

    // ------------------------------------------------------------------------------ ADR-0187 D18: through warp

    private static final WarpPursuit.Field CATCHABLE = new WarpPursuit.Field(7, true, 3,
            Optional.of(Warp.Kind.NORMAL));

    private static ScriptedWarpDrive warp(ScenarioHarness harness) {
        ScriptedWarpDrive drive = new ScriptedWarpDrive();
        harness.warpCommands = drive;
        harness.warpFollowing = drive;
        return drive;
    }

    /** Ordered to PURSUE &amp; DESTROY the quarry, and fighting her. */
    private ShipKey pursuing(ScenarioHarness harness, ShipKey hunter, ShipKey quarry) {
        run(harness, List.of(quarry), 200, () -> false);
        assertTrue(harness.engageAll.order(harness.world.handleOf(hunter), true, EngagementRules.PURSUIT, CREW,
                harness.tick(), Optional.of(quarry)));
        run(harness, List.of(quarry), 600, () -> targets(harness, hunter, quarry));
        assertTrue(targets(harness, hunter, quarry), inspect(harness, hunter));
        return quarry;
    }

    private static boolean ordered(ScriptedWarpDrive drive, String order) {
        return drive.orders.stream().anyMatch(each -> each.startsWith(order));
    }

    /**
     * The whole follow: her field forms where she can be caught, the Helm's seat raises her factor and orders
     * SLIPSTREAM, confirms (nobody sits at Engineering) and goes only once she has gone; the warp's fenced move ends
     * every lease and incarnation, and the engagement is seated again rather than stood down; in her bubble the fight
     * goes on, and out of warp the pursuit is taken up where it left off.
     */
    @Test
    void aPursuitFollowsHerThroughWarpAndTakesTheChaseUpAgain() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = pursuing(harness, hunter, block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2));
        List<ShipKey> hostiles = List.of(quarry);
        assertTrue(drive.orders.isEmpty(), "no warp order while she is only fought: " + drive);

        drive.field = Optional.of(CATCHABLE);
        run(harness, hostiles, 200, () -> ordered(drive, "SLIPSTREAM"));
        assertEquals(List.of("FACTOR 5 HELM", "SLIPSTREAM 7 BEHIND HELM"), drive.orders, inspect(harness, hunter));
        run(harness, hostiles, 60, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.HOLD);
        assertEquals(AutopilotMode.HOLD, harness.helm.autopilotOf(hunter).mode(), "held still to go to warp");
        assertTrue(inspect(harness, hunter).contains("SLIPSTREAM ordered"), inspect(harness, hunter));

        drive.state = Warp.State.READY;
        run(harness, hostiles, 100, () -> drive.confirmed);
        assertEquals("CONFIRM HELM", drive.orders.get(2), drive.toString());
        run(harness, hostiles, 100, () -> false);
        assertFalse(ordered(drive, "ENGAGE"), "not while she is still here: " + drive);
        assertTrue(inspect(harness, hunter).contains("going when she goes"), inspect(harness, hunter));

        // She goes: her field leaves the picture, her wake is read, and her sensors lose her.
        drive.field = Optional.empty();
        drive.wake = Optional.of(new WarpPursuit.Wake(2, 3, Warp.Kind.NORMAL));
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 50_000.5), Rotation.IDENTITY);
        run(harness, hostiles, 100, () -> ordered(drive, "ENGAGE"));
        assertTrue(ordered(drive, "ENGAGE HELM"), drive.toString());

        harness.world.beginFencedMove(hunter);
        run(harness, hostiles, 10, () -> false);
        assertTrue(harness.engageAll.view(hunter).phase().active(), "fenced, still engaged: "
                + inspect(harness, hunter));
        harness.world.settleFencedMove(hunter, new WorldPoint(0.5, DECK, 200_000.5));
        drive.state = Warp.State.TRANSIT;
        drive.wake = Optional.empty();
        run(harness, hostiles, 40, () -> !inspect(harness, hunter).contains("lease NOT HELD"));
        assertFalse(inspect(harness, hunter).contains("lease NOT HELD"), "seated again: " + inspect(harness, hunter));
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("seated again"), inspect(harness, hunter));

        drive.chase = Warp.ChaseJoin.IN_BUBBLE;
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 200_038.5), Rotation.IDENTITY);
        run(harness, hostiles, 100, () -> inspect(harness, hunter).contains("in her bubble"));
        assertTrue(inspect(harness, hunter).contains("in her bubble"), inspect(harness, hunter));

        drive.state = Warp.State.COOLDOWN;
        drive.chase = Warp.ChaseJoin.NONE;
        run(harness, hostiles, 1_200, () -> harness.helm.autopilotOf(hunter).mode() == AutopilotMode.ORBIT);
        assertEquals(AutopilotMode.ORBIT, harness.helm.autopilotOf(hunter).mode(), inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("WARP FOLLOW over"), inspect(harness, hunter));
        assertEquals(EngagementRules.PURSUIT, harness.engageAll.view(hunter).rules());
        assertTrue(drive.orders.stream().allMatch(order -> order.endsWith("HELM")), "all from the Helm: " + drive);
        assertTrue(drive.told.stream().anyMatch(words -> words.contains("in her bubble")), drive.toString());
    }

    /** Her warp is as fast as hers: INTERCEPT, and Engineering's sign-off waited for where somebody sits there. */
    @Test
    void aPursuitThatCannotCatchHerInterceptsTheEndOfHerLane() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        drive.confirmAnswer = Warp.Refusal.NOT_AUTHORISED;
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = pursuing(harness, hunter, block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2));
        List<ShipKey> hostiles = List.of(quarry);

        drive.field = Optional.of(new WarpPursuit.Field(4, true, 6, Optional.of(Warp.Kind.NORMAL)));
        run(harness, hostiles, 200, () -> ordered(drive, "INTERCEPT"));
        assertEquals(List.of("INTERCEPT 4 HELM"), drive.orders, inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains("cannot be caught: INTERCEPT ordered"), inspect(harness, hunter));

        drive.state = Warp.State.READY;
        run(harness, hostiles, 100, () -> inspect(harness, hunter).contains("waiting for Engineering"));
        assertTrue(inspect(harness, hunter).contains("waiting for Engineering to confirm"), inspect(harness, hunter));
        assertFalse(drive.confirmed);
        drive.confirmed = true;
        drive.field = Optional.empty();
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 50_000.5), Rotation.IDENTITY);
        // No wake is read: she has gone once her sensors no longer hold her.
        run(harness, hostiles, 600, () -> ordered(drive, "ENGAGE"));
        assertTrue(ordered(drive, "ENGAGE HELM"), drive.toString());
        drive.state = Warp.State.TRANSIT;
        run(harness, hostiles, 40, () -> inspect(harness, hunter).contains("in warp to the end of her lane"));
        assertTrue(inspect(harness, hunter).contains("in warp to the end of her lane"), inspect(harness, hunter));
        assertTrue(harness.engageAll.view(hunter).phase().active(), inspect(harness, hunter));
    }

    /** ENGAGE ALL follows through warp only when switched on, which it is not by default: it says so and goes on. */
    @Test
    void engageAllWithFollowingSwitchedOffSaysSoAndTakesTheNext() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey left = block(harness, new WorldPoint(-8.5, DECK + 1, 32.5), 2);
        ShipKey right = block(harness, new WorldPoint(9.5, DECK + 1, 36.5), 2);
        List<ShipKey> hostiles = List.of(left, right);
        run(harness, hostiles, 200, () -> false);
        assertTrue(harness.engageAll.order(harness.world.handleOf(hunter), true, EngagementRules.HOSTILE, CREW,
                harness.tick()));
        run(harness, hostiles, 800, () -> targets(harness, hunter, left) || targets(harness, hunter, right));
        ShipKey first = targets(harness, hunter, left) ? left : right;
        ShipKey next = first.equals(left) ? right : left;
        assertTrue(targets(harness, hunter, first), inspect(harness, hunter));

        drive.field = Optional.of(CATCHABLE);
        run(harness, hostiles, 40, () -> false);
        assertTrue(inspect(harness, hunter).contains("NOT FOLLOWING her through warp: "
                + dev.voidcraft.model.automation.WarpFollowWhy.SWITCHED_OFF.text()), inspect(harness, hunter));
        drive.field = Optional.empty();
        harness.world.reposition(first, new WorldPoint(0.5, DECK + 1, 50_000.5), Rotation.IDENTITY);
        run(harness, hostiles, 800, () -> targets(harness, hunter, next));
        assertTrue(targets(harness, hunter, next), "the next: " + inspect(harness, hunter));
        assertTrue(drive.orders.isEmpty(), "never a warp order: " + drive);
    }

    /** No warp scanner aboard: she is lost as before, and the console says why she was not followed. */
    @Test
    void aPursuitWithNoWarpScannerSaysWhyItCouldNotFollow() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        drive.scanner = WarpPursuit.Scanner.NONE;
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = pursuing(harness, hunter, block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2));
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 50_000.5), Rotation.IDENTITY);
        run(harness, List.of(quarry), 1_200, () -> !harness.engageAll.view(hunter).phase().active());
        assertEquals(Optional.of(EngagementEnd.TARGET_LOST), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        assertTrue(inspect(harness, hunter).contains(dev.voidcraft.model.automation.WarpFollowWhy.NO_SCANNER.text()),
                inspect(harness, hunter));
        assertEquals(dev.voidcraft.model.automation.WarpFollowReport.notFollowed(
                dev.voidcraft.model.automation.WarpFollowWhy.NO_SCANNER), harness.engageAll.followReport(hunter),
                "her Tactical consoles keep why after she stood down");
        assertTrue(drive.orders.isEmpty(), drive.toString());
    }

    /** A Fleet Battle holds her: no ship of a match goes to warp, and the console says so. */
    @Test
    void aFleetBattleHoldsAFollowThroughWarp() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2);
        harness.sides.assignShip(hunter, new dev.voidcraft.domain.match.SideId("A"));
        harness.sides.assignShip(quarry, new dev.voidcraft.domain.match.SideId("B"));
        pursuing(harness, hunter, quarry);
        drive.field = Optional.of(CATCHABLE);
        run(harness, List.of(quarry), 40, () -> false);
        assertTrue(inspect(harness, hunter).contains(dev.voidcraft.model.automation.WarpFollowWhy.FLEET_BATTLE
                .text()), inspect(harness, hunter));
        assertEquals(dev.voidcraft.model.automation.WarpFollowWhy.FLEET_BATTLE,
                harness.engageAll.followReport(hunter).why(), "and her Tactical consoles say so");
        assertTrue(drive.orders.isEmpty(), drive.toString());
    }

    /** Whoever holds the Helm's lease decides: a pilot sitting down mid-follow ends it, and no warp order follows. */
    @Test
    void aHandOnTheHelmEndsAFollowThroughWarp() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        ScriptedWarpDrive drive = warp(harness);
        ShipKey hunter = gunship(harness, new WorldPoint(0.5, DECK, 0.5));
        ShipKey quarry = pursuing(harness, hunter, block(harness, new WorldPoint(0.5, DECK + 1, 38.5), 2));
        drive.field = Optional.of(CATCHABLE);
        run(harness, List.of(quarry), 200, () -> ordered(drive, "SLIPSTREAM"));
        assertTrue(ordered(drive, "SLIPSTREAM"), drive.toString());
        SessionKey pilot = seatAt(harness, hunter, StationRoles.HELM, 7_332L);
        assertTrue(harness.stationGateway.leaseOf(pilot).isPresent(), "the pilot holds the Helm");
        assertEquals(Optional.of(EngagementEnd.CREW_TOOK_HELM), harness.engageAll.view(hunter).lastEnd(),
                inspect(harness, hunter));
        int orders = drive.orders.size();
        drive.state = Warp.State.READY;
        drive.field = Optional.empty();
        harness.world.reposition(quarry, new WorldPoint(0.5, DECK + 1, 50_000.5), Rotation.IDENTITY);
        run(harness, List.of(quarry), 200, () -> false);
        assertEquals(orders, drive.orders.size(), "no warp order after the pilot sat down: " + drive);
    }
}
