package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.ShotAwayHulls.Hull;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0171 Amendment 9: a ship that was fired away is not seen standing where she was. The engine takes her hull off a
 * client some time after she has gone, 3.4 s for the Bastion on the machine this was found on.
 */
class ShotAwayHullsTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long NOW = 50 * SECOND;
    private static final Hull HERS = new Hull(7, 100, 64, -200, 33.5, 20.5, 95);
    private static final Hull OTHER = new Hull(8, 250, 64, -230, 5.5, 3.5, 11.5);

    private final ShotAwayHulls hulls = new ShotAwayHulls();

    @Test
    void aShipThatWasFiredAwayIsNotSeenStandingWhereSheWas() {
        assertFalse(hulls.any());
        assertTrue(hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(OTHER, HERS)), "found");
        assertTrue(hulls.any());
        assertTrue(hulls.hides(7), "her blocks are not drawn");
        assertFalse(hulls.hides(8), "the ship beside her is");
    }

    @Test
    void sheIsKnownByHerBoxAndNotOnlyByHerPlace() {
        // Lost, and at speed: this client draws her a little behind where the server says she was.
        Hull behind = new Hull(7, 108, 64, -205, 33.5, 20.5, 95);
        Hull shuttle = new Hull(9, 101, 64, -200, 5.5, 3.5, 11.5);
        assertTrue(hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(shuttle, behind)));
        assertTrue(hulls.hides(7));
        assertFalse(hulls.hides(9), "a shuttle in her bay's place is no Bastion");
    }

    @Test
    void aShipThatDiffersInOneMeasureOnlyIsAnotherShip() {
        for (double[] more : new double[][] {{2, 0, 0}, {-2, 0, 0}, {0, 2, 0}, {0, -2, 0}, {0, 0, 2}, {0, 0, -2}}) {
            Hull sister = new Hull(9, 100, 64, -200, 33.5 + more[0], 20.5 + more[1], 95 + more[2]);
            assertFalse(hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(sister)),
                    "nobody of her size is here: " + sister);
            assertFalse(hulls.any());
        }
    }

    @Test
    void ofTwoAlikeItIsTheNearer() {
        Hull twin = new Hull(9, 100, 64, -120, 33.5, 20.5, 95);
        hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(twin, HERS));
        assertTrue(hulls.hides(7));
        assertFalse(hulls.hides(9));
    }

    @Test
    void nothingElseHidesAShip() {
        for (Warp.EventKind kind : Warp.EventKind.values()) {
            if (kind != Warp.EventKind.DEPART) {
                assertFalse(hulls.shot(shot(kind, 100, 64, -200), NOW, List.of(HERS)), kind.name());
            }
        }
        assertFalse(hulls.shot(shot(Warp.EventKind.DEPART, 900, 64, -200), NOW, List.of(HERS)), "far from any");
        assertFalse(hulls.any());
    }

    @Test
    void sheIsLetGoWhenTheEngineTakesHerWhenSheIsElsewhereAndWhenThePictureIsOver() {
        hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(HERS));
        assertFalse(hulls.tick(NOW + SECOND, id -> HERS), "she still stands there");
        assertTrue(hulls.hides(7));
        assertFalse(hulls.tick(NOW + 2 * SECOND, id -> null), "nobody has to draw her again: she is gone");
        assertFalse(hulls.any());

        hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(HERS));
        assertTrue(hulls.tick(NOW + SECOND, id -> new Hull(id, 2_000, 64, -200, 33.5, 20.5, 95)),
                "she came out near by");
        assertFalse(hulls.hides(7));

        hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(HERS));
        assertFalse(hulls.tick(NOW + WarpOutsideConductor.DEPART_NANOS - 1, id -> HERS));
        assertTrue(hulls.tick(NOW + WarpOutsideConductor.DEPART_NANOS, id -> HERS), "never longer than the picture");
        assertFalse(hulls.any());
    }

    @Test
    void aDisconnectForgetsAll() {
        hulls.shot(shot(Warp.EventKind.DEPART, 100, 64, -200), NOW, List.of(HERS));
        hulls.clear();
        assertFalse(hulls.any());
        assertFalse(hulls.hides(7));
    }

    private static Warp.Event shot(Warp.EventKind kind, double x, double y, double z) {
        return new Warp.Event(kind, 5, new Warp.Sighting(x, y, z, 33.5f, 20.5f, 95, Rotation.IDENTITY, 0, 0, 0),
                false, 0);
    }
}
