package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ALICE;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.BOB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.ServerAdminControl.Destination;
import dev.voidcraft.bootstrap.match.MatchAdminService;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.model.actor.ActorKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchAdminServiceTest {

    private final MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
    private final List<UUID> lobbyMoves = new ArrayList<>();
    private final MatchAdminService admin = new MatchAdminService(rig.runtime, rig.people, 2, 2, 1,
            lobbyMoves::add, (ship, view) -> List.of());

    @Test
    void aFullQueueRefusesAnotherPlayerAndIsConsumedOnlyByASuccessfulStart() {
        UUID third = UUID.fromString("00000000-0000-0000-0000-0000000324c0");
        rig.people.join(third, "survival");
        admin.move(ALICE, Destination.QUEUE, "Operator");
        assertThrows(MatchRefusedException.class, () -> admin.start(OptionalInt.empty(), OptionalInt.empty(),
                "Operator"));
        assertEquals(1, admin.queuedPlayers().size());
        admin.move(BOB, Destination.QUEUE, "Operator");
        assertThrows(MatchRefusedException.class, () -> admin.move(third, Destination.QUEUE, "Operator"));
        assertEquals(List.of(ALICE, BOB), lobbyMoves);

        admin.start(OptionalInt.empty(), OptionalInt.empty(), "Operator");
        assertEquals(MatchState.STAGING, rig.runtime.state());
        assertTrue(admin.queuedPlayers().isEmpty());
        assertTrue(rig.runtime.crewPostOf(ALICE).isPresent());
        assertTrue(rig.runtime.crewPostOf(BOB).isPresent());
        assertTrue(rig.runtime.crewPostOf(third).isEmpty());
    }

    @Test
    void anEmptyQueueAllowsAHeadlessMatch() {
        admin.start(OptionalInt.empty(), OptionalInt.empty(), "Operator");
        assertEquals(MatchState.STAGING, rig.runtime.state());
        assertTrue(rig.runtime.crewPostOf(ALICE).isEmpty());
        assertTrue(rig.runtime.crewPostOf(BOB).isEmpty());
    }

    @Test
    void leavingTheLobbyQueueOrDisconnectingFreesAPlace() {
        admin.move(ALICE, Destination.QUEUE, "Operator");
        admin.move(BOB, Destination.QUEUE, "Operator");
        admin.move(ALICE, Destination.LOBBY, "Operator");
        assertEquals(List.of(BOB), admin.queuedPlayers());
        rig.people.leave(BOB);
        assertTrue(admin.queuedPlayers().isEmpty());
        admin.move(ALICE, Destination.QUEUE, "Operator");
        admin.clearQueue("Operator");
        assertTrue(admin.queuedPlayers().isEmpty());
    }

    @Test
    void kickingAnActivePlayerRestoresTheirOwnItemsAndRemovesCrewAuthority() {
        rig.people.carry(ALICE, "minecraft:diamond");
        rig.start(OptionalInt.empty());
        rig.until(MatchState.LIVE, 6_100);
        assertEquals("adventure", rig.people.modeOf(ALICE));
        assertFalse(rig.people.kit(ALICE).isEmpty());
        assertTrue(rig.harness.systems.sides().crewShipOf(ActorKeys.fromUuid(ALICE)).isPresent());

        admin.kick(ALICE, "Operator");
        rig.harness.step(null);
        assertEquals("survival", rig.people.modeOf(ALICE));
        assertEquals(List.of("minecraft:diamond"), rig.people.inventory(ALICE));
        assertEquals(List.of(ALICE), lobbyMoves);
        assertTrue(rig.runtime.crewPostOf(ALICE).isEmpty());
        assertTrue(rig.harness.systems.sides().crewShipOf(ActorKeys.fromUuid(ALICE)).isEmpty());
        assertTrue(rig.runtime.crewPostOf(BOB).isPresent());
    }

    @Test
    void extensionMovesTheRealDeadlineAndCannotRunOutsideLive() {
        assertThrows(MatchRefusedException.class, () -> admin.extend(10, "Operator"));
        rig.start(OptionalInt.of(10));
        rig.until(MatchState.LIVE, 6_100);
        assertThrows(MatchRefusedException.class, () -> admin.extend(3_600, "Operator"));
        admin.extend(10, "Operator");
        for (int i = 0; i < 201; i++) {
            rig.harness.step(null);
        }
        assertEquals(MatchState.LIVE, rig.runtime.state());
        rig.until(MatchState.ENDED, 201);
        assertTrue(rig.runtime.result().orElseThrow().cause().contains("20 s time limit"));
    }
}
