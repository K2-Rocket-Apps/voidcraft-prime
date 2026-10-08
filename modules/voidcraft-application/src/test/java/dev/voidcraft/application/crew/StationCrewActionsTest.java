package dev.voidcraft.application.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0112 D5: a crew actor's station order goes through the same pipeline as a player's console key, and gets
 * the same answer.
 */
class StationCrewActionsTest {

    private static final ActorKey CAPTAIN = new ActorKey(77L);
    private static final ActorKey CREW = new ActorKey(4_700_000_000_000_000_001L);

    private record Case(String name, StationDescriptor station, CrewAction.IssueCommand action) {
    }

    @Test
    @DisplayName("a crew actor and a player issuing the same valid and invalid commands get the same answers")
    void sameAnswersAsAPlayer() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(3, 9, 2));
        List<Case> cases = List.of(
                new Case("valid throttle", rig.helm, (CrewAction.IssueCommand) CrewStationRig.throttle(rig.helm, 300)),
                new Case("refused by the ship system", rig.helm,
                        (CrewAction.IssueCommand) CrewStationRig.throttle(rig.helm, CrewStationRig.REFUSED_THROTTLE)),
                new Case("a reactor scram from the Helm", rig.helm, new CrewAction.IssueCommand(rig.helm.id(),
                        StationCommandKinds.REACTOR_SCRAM, new CommandTarget.OnComponent(new ComponentKey(1L)),
                        new CommandPayload.ReactorScramPayload())),
                new Case("a throttle from Tactical", rig.tactical,
                        (CrewAction.IssueCommand) CrewStationRig.throttle(rig.tactical, 250)));
        long session = 500L;
        List<String> answers = new ArrayList<>();
        for (Case scenario : cases) {
            String human = humanAnswer(rig, new SessionKey(session++, 1L), scenario);
            String crew = crewAnswer(rig, scenario);
            assertEquals(human, crew, scenario.name() + ": the crew is answered exactly as the player is");
            answers.add(human);
        }
        assertEquals("APPLIED", answers.get(0));
        assertEquals("REJECTED:TARGET_UNAVAILABLE", answers.get(1));
        assertTrue(answers.subList(2, 4).stream().allMatch(answer -> answer.startsWith("REJECTED:")),
                "a command the console's role may not give is refused for both: " + answers);
        List<ActorKey> appliedBy = rig.applied.stream().map(command -> command.session().actor()).toList();
        assertEquals(List.of(CAPTAIN, CREW), appliedBy,
                "only the valid throttle applied, once for each, each under its own identity and lease");
        assertEquals(CREW, rig.applied.get(1).lease().actor());
    }

    private static String humanAnswer(CrewStationRig rig, SessionKey seat, Case scenario) {
        rig.gateway.openSession(seat, CAPTAIN, rig.handle, scenario.station().id(), StationAccessMode.PHYSICAL,
                rig.now()).orElseThrow();
        rig.gateway.acquire(seat, rig.now()).orElseThrow();
        CommandAcknowledgement ack = rig.gateway.submit(new CommandEnvelope(seat, 1L, scenario.action().kind(),
                rig.handle, scenario.station().id(), scenario.action().target(), scenario.action().payload()),
                rig.now());
        if (ack.status() == CommandStatus.ACCEPTED) {
            ack = rig.drainAndAdvance().stream().filter(drained -> drained.session().equals(seat)).findFirst()
                    .orElseThrow();
        }
        rig.gateway.release(seat, rig.now());
        rig.gateway.closeSession(seat, rig.now());
        return ack.status() == CommandStatus.APPLIED ? "APPLIED"
                : ack.status() + ":" + ack.reason().map(Enum::name).orElse("");
    }

    private static String crewAnswer(CrewStationRig rig, Case scenario) {
        CrewAttempt attempt = rig.attempt(CREW, scenario.action());
        CrewOutcome outcome = rig.actions.dispatch(attempt, rig.now());
        if (outcome.pending()) {
            List<StationCrewActions.Answer> answers = rig.actions.collect(rig.drainAndAdvance(), rig.now());
            outcome = answers.stream().filter(answer -> answer.sequence() == attempt.sequence()).findFirst()
                    .orElseThrow().outcome();
        }
        rig.actions.standDown(CREW, rig.now());
        return outcome.applied() ? "APPLIED" : "REJECTED:" + outcome.fault();
    }

    @Test
    @DisplayName("a crew actor never takes a console a player holds: it is told NO_CONTROL_LEASE and may retry")
    void crewDoesNotTakeAHeldConsole() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(3, 9, 2));
        SessionKey player = new SessionKey(500L, 1L);
        rig.gateway.openSession(player, CAPTAIN, rig.handle, rig.helm.id(), StationAccessMode.PHYSICAL, rig.now())
                .orElseThrow();
        rig.gateway.acquire(player, rig.now()).orElseThrow();

        CrewAttempt attempt = rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400));
        CrewOutcome outcome = rig.actions.dispatch(attempt, rig.now());
        if (outcome.pending()) {
            outcome = rig.actions.collect(rig.drainAndAdvance(), rig.now()).get(0).outcome();
        }
        assertEquals(CrewReason.REFUSED, outcome.reason());
        assertEquals("NO_CONTROL_LEASE", outcome.fault());
        assertTrue(outcome.retryable(), "a console somebody holds may come free");
        assertTrue(rig.gateway.leaseOf(player).isPresent(), "the player still holds the Helm");
        assertTrue(rig.applied.isEmpty());
    }

    @Test
    @DisplayName("a player who sits down at a console a crew seat holds takes it, and the crew's order is dropped")
    void playerTakesTheConsole() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(3, 9, 2));
        rig.gateway.useLeaseYield(rig.actions.over((station, claimant, claim, tick) -> false));
        CrewAttempt attempt = rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400));
        assertTrue(rig.actions.dispatch(attempt, rig.now()).pending());
        assertEquals(1, rig.actions.seats());

        SessionKey player = new SessionKey(500L, 1L);
        rig.gateway.openSession(player, CAPTAIN, rig.handle, rig.helm.id(), StationAccessMode.PHYSICAL, rig.now())
                .orElseThrow();
        assertTrue(rig.gateway.acquire(player, rig.now()).isAvailable(), "the player takes the Helm");

        List<StationCrewActions.Answer> answers = rig.actions.collect(rig.drainAndAdvance(), rig.now());
        assertEquals(1, answers.size());
        assertEquals(attempt.sequence(), answers.get(0).sequence());
        assertEquals(CrewReason.INTERRUPTED, answers.get(0).outcome().reason());
        assertEquals("STATION_YIELDED", answers.get(0).outcome().fault());
        assertEquals(0, rig.actions.seats());
        assertTrue(rig.gateway.sessionsOf(CREW).isEmpty(), "the crew seat is closed");
        assertTrue(rig.applied.stream().noneMatch(command -> command.session().actor().equals(CREW)),
                "the order queued before the player sat down never applied");
    }

    @Test
    @DisplayName("a player who sits down at a ship's other Helm takes the role: the crew seat at the first yields,"
            + " and takes neither back while the player holds one")
    void playerAtTheOtherConsoleOfTheRole() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(2, 9, 3));
        rig.gateway.useLeaseYield(rig.actions.over((station, claimant, claim, tick) -> false));
        CrewAttempt attempt = rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400));
        assertTrue(rig.actions.dispatch(attempt, rig.now()).pending());

        SessionKey player = new SessionKey(500L, 1L);
        rig.gateway.openSession(player, CAPTAIN, rig.handle, rig.helm2.id(), StationAccessMode.PHYSICAL, rig.now())
                .orElseThrow();
        assertTrue(rig.gateway.acquire(player, rig.now()).isAvailable(), "the player takes the second Helm");
        List<StationCrewActions.Answer> answers = rig.actions.collect(rig.drainAndAdvance(), rig.now());
        assertEquals(1, answers.size());
        assertEquals("STATION_YIELDED", answers.get(0).outcome().fault());
        assertEquals(0, rig.actions.seats(), "the crew seat at the first Helm was closed");

        CrewOutcome again = rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 450)),
                rig.now());
        if (again.pending()) {
            again = rig.actions.collect(rig.drainAndAdvance(), rig.now()).get(0).outcome();
        }
        assertEquals("NO_CONTROL_LEASE", again.fault(), "a crew seat does not fly beside a player at the Helm");
        assertTrue(again.retryable());
        assertTrue(rig.gateway.leasesAt(rig.helm.id()).isEmpty());
        assertTrue(rig.applied.stream().noneMatch(command -> command.session().actor().equals(CREW)));
    }

    @Test
    @DisplayName("a shared console is no different: the crew takes no lease beside a player, and yields one")
    void sharedConsole() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(4, 9, 3));
        rig.gateway.useLeaseYield(rig.actions.over((station, claimant, claim, tick) -> false));
        CrewAction.IssueCommand priority = new CrewAction.IssueCommand(rig.engineering.id(),
                StationCommandKinds.POWER_SET_PRIORITY, new CommandTarget.OnComponent(new ComponentKey(1L)),
                new CommandPayload.PowerPriorityPayload(PowerPriority.HIGH));
        rig.actions.dispatch(rig.attempt(CREW, priority), rig.now());
        assertEquals(1, rig.gateway.leasesAt(rig.engineering.id()).size(), "alone, the crew seat holds it");

        SessionKey player = new SessionKey(500L, 1L);
        rig.gateway.openSession(player, CAPTAIN, rig.handle, rig.engineering.id(), StationAccessMode.PHYSICAL,
                rig.now()).orElseThrow();
        assertTrue(rig.gateway.acquire(player, rig.now()).isAvailable());
        rig.actions.collect(rig.drainAndAdvance(), rig.now());
        assertEquals(0, rig.actions.seats(), "the crew seat yielded the shared console");

        CrewOutcome again = rig.actions.dispatch(rig.attempt(CREW, priority), rig.now());
        if (again.pending()) {
            again = rig.actions.collect(rig.drainAndAdvance(), rig.now()).get(0).outcome();
        }
        assertEquals("NO_CONTROL_LEASE", again.fault());
        assertEquals(1, rig.gateway.leasesAt(rig.engineering.id()).size(), "only the player's lease");
        assertTrue(rig.gateway.leaseOf(player).isPresent());
    }

    @Test
    @DisplayName("a crew seat's claim stands no automation down; a player's claim is put to the automation")
    void crewClaimsStandNoAutomationDown() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.placeActor(rig.ship, CAPTAIN, new BlockCell(3, 9, 2));
        List<SessionKey> asked = new ArrayList<>();
        LeaseYield automation = (station, claimant, claim, tick) -> {
            asked.add(claimant);
            return true;
        };

        rig.gateway.useLeaseYield(LeaseYield.first(automation, rig.actions));
        rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400)), rig.now());
        assertEquals(1, asked.size(), "in a plain chain the automation would be stood down by a crew claim");
        rig.actions.standDown(CREW, rig.now());
        asked.clear();

        rig.gateway.useLeaseYield(rig.actions.over(automation));
        rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400)), rig.now());
        assertTrue(asked.isEmpty(), "crew outrank no automation");

        SessionKey player = new SessionKey(500L, 1L);
        rig.gateway.openSession(player, CAPTAIN, rig.handle, rig.tactical.id(), StationAccessMode.PHYSICAL,
                rig.now()).orElseThrow();
        rig.gateway.acquire(player, rig.now());
        assertEquals(List.of(player), asked, "a player's claim still reaches the automation");
    }

    @Test
    @DisplayName("an action on a ship that is not loaded is interrupted, retryably, and opens nothing")
    void unloadedShip() {
        CrewStationRig rig = new CrewStationRig();
        rig.world.suspend(rig.ship);
        CrewOutcome outcome = rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400)),
                rig.now());
        assertEquals(CrewReason.INTERRUPTED, outcome.reason());
        assertEquals("SHIP_NOT_LOADED", outcome.fault());
        assertTrue(outcome.retryable());
        assertEquals(0, rig.actions.seats());
    }

    @Test
    @DisplayName("a repair with no repair task at its cell is refused finally, through the repair gate")
    void repairWithoutTask() {
        CrewStationRig rig = new CrewStationRig();
        CrewOutcome outcome = rig.actions.dispatch(rig.attempt(CREW, new CrewAction.StartRepair(
                new BlockCell(1, 8, 1), new RepairToolId("voidcraft", "conduit_splicer"))), rig.now());
        assertEquals(CrewReason.REFUSED, outcome.reason());
        assertEquals("NO_REPAIR_TASK", outcome.fault());
        assertFalse(outcome.retryable());
    }

    @Test
    @DisplayName("an order for a console the ship does not have is refused before anything is opened")
    void unknownStation() {
        CrewStationRig rig = new CrewStationRig();
        CrewOutcome outcome = rig.actions.dispatch(rig.attempt(CREW, new CrewAction.IssueCommand(
                new StationId(9_999L), StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(100, false))), rig.now());
        assertEquals("NO_SUCH_STATION", outcome.fault());
        assertEquals(0, rig.actions.seats());
        assertEquals(Optional.empty(), rig.actions.seatOf(CREW));
    }

    @Test
    @DisplayName("standing down closes the crew seat and releases its lease")
    void standDown() {
        CrewStationRig rig = new CrewStationRig();
        rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 400)), rig.now());
        assertEquals(Optional.of(rig.helm.id()), rig.actions.seatOf(CREW));
        assertEquals(1, rig.gateway.leasesAt(rig.helm.id()).size());
        rig.actions.standDown(CREW, rig.now());
        assertEquals(0, rig.actions.seats());
        assertTrue(rig.gateway.leasesAt(rig.helm.id()).isEmpty());
        assertTrue(rig.gateway.sessionsOf(CREW).isEmpty());
        assertTrue(rig.actions.collect(rig.drainAndAdvance(), rig.now()).isEmpty(),
                "a stood-down action is not answered later");
    }
}
