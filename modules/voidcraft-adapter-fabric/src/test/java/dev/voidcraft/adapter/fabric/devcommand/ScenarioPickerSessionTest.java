package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ScenarioShipOption;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * ADR-0074's picker authority: a press is only an index into what the server offered, it is refused
 * once permission is gone or the request has lapsed, and cancel starts nothing.
 */
class ScenarioPickerSessionTest {

    private static final ScenarioShipOption COSCO = new ScenarioShipOption("cosco", "USS Cosco", "flagship");
    private static final ScenarioShipOption ENDEAVOUR = new ScenarioShipOption("endeavour", "Endeavour", "cruiser");

    private static ScenarioPickerSession session(long opened) {
        return new ScenarioPickerSession("sandbox", "SANDBOX", new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 2, 3), 90f, OptionalInt.of(3), List.of(COSCO, ENDEAVOUR), opened);
    }

    @Test
    void aPressStartsTheShipAtThatIndex() {
        ScenarioPickerSession session = session(100);

        assertEquals(new ScenarioPickerSession.Decision.Start(COSCO), session.decide(0, 150, true));
        assertEquals(new ScenarioPickerSession.Decision.Start(ENDEAVOUR), session.decide(1, 150, true));
    }

    @Test
    void anIndexTheServerDidNotOfferIsRefused() {
        ScenarioPickerSession session = session(100);

        assertInstanceOf(ScenarioPickerSession.Decision.Refuse.class, session.decide(2, 150, true));
        assertInstanceOf(ScenarioPickerSession.Decision.Refuse.class, session.decide(-1, 150, true));
    }

    @Test
    void permissionIsCheckedAtThePressNotOnlyWhenThePickerOpened() {
        ScenarioPickerSession.Decision decision = session(100).decide(0, 150, false);

        assertInstanceOf(ScenarioPickerSession.Decision.Refuse.class, decision);
        assertTrue(((ScenarioPickerSession.Decision.Refuse) decision).reason().contains("no longer"));
    }

    @Test
    void theRequestLapsesAfterAMinute() {
        ScenarioPickerSession session = session(100);

        assertTrue(session.live(100 + ScenarioPickerSession.EXPIRY_TICKS - 1));
        assertInstanceOf(ScenarioPickerSession.Decision.Refuse.class,
                session.decide(0, 100 + ScenarioPickerSession.EXPIRY_TICKS, true));
        assertInstanceOf(ScenarioPickerSession.Decision.Refuse.class, session.decide(0, 50, true),
                "a tick before the picker opened is not a live one");
    }

    @Test
    void cancelStartsNothingWhateverElseHolds() {
        assertInstanceOf(ScenarioPickerSession.Decision.Cancel.class,
                session(100).decide(ScenarioPickerSession.CANCEL_BUTTON, 99_999, false));
    }

    @Test
    void aPickerOffersBetweenOneAndSixteenShips() {
        assertThrows(IllegalArgumentException.class, () -> new ScenarioPickerSession("sandbox", "SANDBOX",
                new DimensionKey("minecraft", "overworld"), new WorldPoint(0, 0, 0), 0f, OptionalInt.empty(),
                List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioPickerSession("sandbox", "SANDBOX",
                new DimensionKey("minecraft", "overworld"), new WorldPoint(0, 0, 0), 0f, OptionalInt.empty(),
                Collections.nCopies(ScenarioPickerSession.MAX_OPTIONS + 1, COSCO), 0));
    }
}
