package dev.voidcraft.bootstrap.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0079 Amendment 8: somebody who logs out aboard is saved on her deck. Their connection closes on a network thread
 * at any point of a server tick, and the server saves them and takes them off its list where it next looks at its
 * connections, which can be a tick later.
 */
class LeavingCrewTest {

    private static final Optional<CrewFooting> ON_DECK =
            Optional.of(new CrewFooting(6, Optional.of(new ModelPoint(-28_669_956.5, 129, 12_290_047.5))));

    private final LeavingCrew<String> crew = new LeavingCrew<>();

    @Test
    void whatHeldThemIsKnownUntilTheyAreSaved() {
        crew.left("theirs", ON_DECK);
        crew.here(List.of("theirs", "another"));
        assertEquals(ON_DECK, crew.of("theirs"), "a tick after their connection closed, not saved yet");
        crew.here(List.of("another"));
        assertEquals(Optional.empty(), crew.of("theirs"), "saved, and off the server's list");
    }

    @Test
    void aLateDisconnectCannotReplaceTheClosedVisitsFooting() throws InterruptedException {
        Object oldVisit = new Object();
        Object newVisit = new Object();
        LeavingCrew<Object> visits = new LeavingCrew<>();
        visits.left(oldVisit, ON_DECK);
        Thread duplicate = new Thread(() -> visits.left(oldVisit, Optional.empty()));
        duplicate.start();
        duplicate.join();
        assertEquals(ON_DECK, visits.of(oldVisit));
        assertEquals(Optional.empty(), visits.of(newVisit));
        assertEquals(List.of(newVisit), visits.here(List.of(oldVisit, newVisit)));
        visits.here(List.of(newVisit));
        assertEquals(Optional.empty(), visits.of(oldVisit));
    }

    @Test
    void aCloseDuringEvaluationKeepsTheLatestPublishedFeet() throws InterruptedException {
        crew.remember("first", ON_DECK);
        assertEquals(Optional.empty(), crew.of("first"), "the visit is still live");
        Thread network = new Thread(() -> crew.closed("first"));
        network.start();
        network.join();
        crew.remember("first", Optional.empty());
        crew.remember("second", Optional.empty());
        assertEquals(ON_DECK, crew.of("first"));
        assertEquals(List.of("second"), crew.here(List.of("first", "second")));
        assertEquals(Optional.empty(), crew.of("second"));
    }

    @Test
    void nobodyWhoHasLeftIsJudged() {
        crew.left("held", ON_DECK);
        crew.left("loose", Optional.empty());
        assertEquals(List.of("another"), crew.here(List.of("held", "another", "loose")));
        assertEquals(List.of("another"), crew.here(List.of("held", "another", "loose")), "nor a tick later");
    }
}
