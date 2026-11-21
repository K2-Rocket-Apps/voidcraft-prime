package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SameContactTest {

    private static OverlayContact at(long token, boolean positioned, double x, double y, double z, double quantum) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, positioned, x, y, z, quantum, 0, 1,
                false, 0, 0, false, 0, 0, false, 0, 0, 0, Optional.empty(), Optional.empty(), 0, false,
                OverlayContact.Priority.UNKNOWN);
    }

    private static OverlayContacts own(OverlayContact... contacts) {
        return new OverlayContacts(List.of(contacts), OverlayContacts.EMPTY.jamming());
    }

    @Test
    void theSameHullIsFoundUnderThisSeatsOwnNumber() {
        OverlayContact mine = at(7, true, 100, 64, 200, 1.0);
        OverlayContact other = at(1, true, 101, 64, 199, 1.0);
        assertEquals(Optional.of(mine), SameContact.in(own(at(8, true, 400, 64, 200, 1.0), mine), other));
    }

    @Test
    void theNearerOfTwoIsTaken() {
        OverlayContact near = at(3, true, 100.5, 64, 200, 0.5);
        OverlayContact far = at(4, true, 104, 64, 200, 0.5);
        assertEquals(Optional.of(near), SameContact.in(own(far, near), at(1, true, 100, 64, 200, 0.5)));
    }

    @Test
    void nothingFarAwayOrUnplacedIsTakenForIt() {
        OverlayContact other = at(1, true, 100, 64, 200, 1.0);
        assertTrue(SameContact.in(own(at(2, true, 120, 64, 200, 1.0)), other).isEmpty(), "20 m off is another ship");
        assertTrue(SameContact.in(own(at(2, false, 100, 64, 200, 1.0)), other).isEmpty(), "no fix of its own");
        assertTrue(SameContact.in(own(at(2, true, 100, 64, 200, 1.0)), at(1, false, 0, 0, 0, 0)).isEmpty(),
                "the other seat's contact has no place to match");
    }

    @Test
    void aCoarseFixIsMatchedWithinItsQuantum() {
        OverlayContact mine = at(5, true, 100, 64, 200, 16.0);
        assertEquals(Optional.of(mine), SameContact.in(own(mine), at(1, true, 112, 64, 205, 1.0)));
    }

    private static OverlayContact moving(long token, double x, double vx) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, true, x, 64, 200, 0.25, 0, 1,
                false, 0, 0, false, 0, 0, true, vx, 0, 0, Optional.empty(), Optional.empty(), 0, false,
                OverlayContact.Priority.UNKNOWN);
    }

    @Test
    void aFastHullsTwoFixesTicksApartAreStillOneShip() {
        OverlayContact mine = at(5, true, 100, 64, 200, 0.25);
        assertEquals(Optional.of(mine), SameContact.in(own(mine), moving(1, 112, 100.0)),
                "12 m apart at 100 m/s is a few ticks between the pictures");
        assertTrue(SameContact.in(own(mine), moving(1, 112, 0.0)).isEmpty(), "12 m apart standing still is not");
    }

    @Test
    void anEarlierMatchIsHeldWhileItStaysNear() {
        OverlayContact mine = at(5, true, 100, 64, 200, 0.25);
        OverlayContact other = at(1, true, 106, 64, 200, 0.25);
        assertTrue(SameContact.in(own(mine), other).isEmpty(), "6 m off, fresh, is outside the reach");
        assertEquals(Optional.of(mine), SameContact.in(own(mine), other, new ContactToken(5)),
                "but the contact matched last frame is held within twice the reach");
        assertTrue(SameContact.in(own(mine), at(1, true, 140, 64, 200, 0.25), new ContactToken(5)).isEmpty(),
                "and let go once it is clearly elsewhere");
    }
}
