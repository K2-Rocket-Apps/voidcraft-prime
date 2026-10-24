package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ScenarioRoleOption;
import dev.voidcraft.application.devcommand.ScenarioShipOption;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * ADR-0138's cast picker authority: a press is a role and an index into what the server offered for it, the server's
 * own record of each role is what Launch starts, it is refused once permission is gone or the request has lapsed,
 * and cancel starts nothing.
 */
class ScenarioCastSessionTest {

    private static final ScenarioShipOption TUG = new ScenarioShipOption("tug", "Tug", "tow's tug");
    private static final ScenarioShipOption ENDEAVOUR = new ScenarioShipOption("endeavour", "Endeavour", "cruiser");
    private static final ScenarioShipOption BASTION = new ScenarioShipOption("bastion", "Bastion", "target");
    private static final ScenarioShipOption HALCYON = new ScenarioShipOption("halcyon", "Halcyon", "runabout");

    private static ScenarioCastSession session(long opened) {
        return new ScenarioCastSession("tow", "TOW", new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 2, 3), 90f, OptionalInt.empty(),
                List.of(new ScenarioRoleOption("tower", "Tower", List.of(TUG, ENDEAVOUR)),
                        new ScenarioRoleOption("shielded", "Shielded target", List.of(BASTION, HALCYON))),
                opened);
    }

    @Test
    void aChoiceIsARoleAndAnIndexIntoItsShips() {
        ScenarioCastSession session = session(100);

        assertEquals(new ScenarioCastSession.Decision.Select(0, 1),
                session.decide(ScenarioCastSession.selectButton(0, 1), 150, true, role -> 0));
        assertEquals(new ScenarioCastSession.Decision.Select(1, 0),
                session.decide(ScenarioCastSession.selectButton(1, 0), 150, true, role -> 0));
        assertEquals(17, ScenarioCastSession.selectButton(1, 1));
    }

    @Test
    void launchStartsTheCastTheServerHolds() {
        ScenarioCastSession.Decision decision = session(100).decide(ScenarioCastSession.LAUNCH_BUTTON, 150, true,
                role -> role == 0 ? 1 : 0);

        assertEquals(new ScenarioCastSession.Decision.Start(Map.of("tower", "endeavour", "shielded", "bastion")),
                decision);
    }

    @Test
    void aShipOrRoleTheServerDidNotOfferIsRefused() {
        ScenarioCastSession session = session(100);

        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class,
                session.decide(ScenarioCastSession.selectButton(0, 2), 150, true, role -> 0));
        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class,
                session.decide(ScenarioCastSession.selectButton(2, 0), 150, true, role -> 0));
        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class, session.decide(-1, 150, true, role -> 0));
        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class,
                session.decide(ScenarioCastSession.LAUNCH_BUTTON, 150, true, role -> 5));
    }

    @Test
    void permissionAndExpiryAreCheckedAtEveryPress() {
        ScenarioCastSession session = session(100);
        ScenarioCastSession.Decision refused = session.decide(ScenarioCastSession.LAUNCH_BUTTON, 150, false,
                role -> 0);

        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class, refused);
        assertTrue(((ScenarioCastSession.Decision.Refuse) refused).reason().contains("no longer"));
        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class,
                session.decide(ScenarioCastSession.selectButton(0, 1), 150, false, role -> 0));
        assertTrue(session.live(100 + ScenarioCastSession.EXPIRY_TICKS - 1));
        assertInstanceOf(ScenarioCastSession.Decision.Refuse.class,
                session.decide(ScenarioCastSession.LAUNCH_BUTTON, 100 + ScenarioCastSession.EXPIRY_TICKS, true,
                        role -> 0));
    }

    @Test
    void cancelAlwaysCloses() {
        assertInstanceOf(ScenarioCastSession.Decision.Cancel.class,
                session(100).decide(ScenarioCastSession.CANCEL_BUTTON, 99_999, false, role -> 0));
    }

    @Test
    void everyChoiceIdFitsUnderCancelInTheButtonsSignedByte() {
        int highest = ScenarioCastSession.selectButton(ScenarioCastSession.MAX_ROLES - 1,
                ScenarioCastSession.MAX_OPTIONS - 1);
        assertTrue(highest < ScenarioCastSession.CANCEL_BUTTON, "the highest choice id is " + highest);
        assertTrue(ScenarioCastSession.LAUNCH_BUTTON <= Byte.MAX_VALUE);
    }

    @Test
    void aPickerCastsOneToSixRolesOfOneToSixteenShips() {
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCastSession("tow", "TOW",
                new DimensionKey("minecraft", "overworld"), new WorldPoint(0, 0, 0), 0f, OptionalInt.empty(),
                List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCastSession("tow", "TOW",
                new DimensionKey("minecraft", "overworld"), new WorldPoint(0, 0, 0), 0f, OptionalInt.empty(),
                Collections.nCopies(7, new ScenarioRoleOption("tower", "Tower", List.of(TUG))), 0));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioCastSession("tow", "TOW",
                new DimensionKey("minecraft", "overworld"), new WorldPoint(0, 0, 0), 0f, OptionalInt.empty(),
                List.of(new ScenarioRoleOption("tower", "Tower", List.of())), 0));
    }
}
