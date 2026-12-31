package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The master plan's section 9, step 5, and B10's "Inside": once her break-in is over a guest flies inside the bubble
 * relative to her host, both can shoot, and nothing else of a ship's reaches across the field. Pure.
 */
class BubbleFlightTest {

    @Test
    void aFreeGuestHasHerHelmAndEveryShipWithAnotherBesideHerHerWeapons() {
        assertFalse(BubbleFlight.held(CommandDomain.FLIGHT, BubbleFlight.Place.FREE), "past her break-in she flies");
        assertTrue(BubbleFlight.held(CommandDomain.FLIGHT, BubbleFlight.Place.LED), "the film leads her in");
        assertTrue(BubbleFlight.held(CommandDomain.FLIGHT, BubbleFlight.Place.WITH_OTHERS),
                "the host is the bubble's middle: he flies the lane");
        assertTrue(BubbleFlight.held(CommandDomain.FLIGHT, BubbleFlight.Place.ALONE));
        for (BubbleFlight.Place place : new BubbleFlight.Place[] {BubbleFlight.Place.FREE, BubbleFlight.Place.LED,
            BubbleFlight.Place.WITH_OTHERS}) {
            assertFalse(BubbleFlight.held(CommandDomain.WEAPONS, place), "bubble mates can shoot: " + place);
        }
        assertTrue(BubbleFlight.held(CommandDomain.WEAPONS, BubbleFlight.Place.ALONE),
                "alone in warp there is nobody to shoot, and nothing beyond the field is reached");
        for (BubbleFlight.Place place : BubbleFlight.Place.values()) {
            assertTrue(BubbleFlight.held(CommandDomain.TRACTOR, place), place.toString());
            assertTrue(BubbleFlight.held(CommandDomain.TRANSPORTER, place), place.toString());
            assertFalse(BubbleFlight.held(CommandDomain.POWER, place), "power and the rest go on");
            assertFalse(BubbleFlight.held(CommandDomain.SHIELDS, place));
            assertFalse(BubbleFlight.held(CommandDomain.SENSORS, place));
        }
    }

    @Test
    void aTractorOrATransporterBetweenBubbleMatesIsRefusedInWords() {
        String tractor = BubbleFlight.words(CommandDomain.TRACTOR, BubbleFlight.Place.FREE).orElseThrow();
        assertTrue(tractor.contains("tractor") && tractor.contains("warp bubble"), tractor);
        String transporter = BubbleFlight.words(CommandDomain.TRANSPORTER, BubbleFlight.Place.WITH_OTHERS)
                .orElseThrow();
        assertTrue(transporter.contains("transport") && transporter.contains("warp bubble"), transporter);
        String led = BubbleFlight.words(CommandDomain.FLIGHT, BubbleFlight.Place.LED).orElseThrow();
        assertTrue(led.contains("Helm"), led);
        assertEquals(Optional.empty(), BubbleFlight.words(CommandDomain.FLIGHT, BubbleFlight.Place.FREE),
                "nothing is said of what is not held");
        assertEquals(Optional.empty(), BubbleFlight.words(CommandDomain.POWER, BubbleFlight.Place.ALONE));
    }

    @Test
    void theFilmLeadsHerForItsEightSecondsAndARestartCountsHerAsLedAlready() {
        assertEquals(160, ChaseBerths.LED_TICKS, "the film's drift ends about 7.3 s after her tear");
        assertEquals(BubbleFlight.Place.LED, BubbleFlight.placeOf(true, 1_000, 1_159, 2));
        assertEquals(BubbleFlight.Place.FREE, BubbleFlight.placeOf(true, 1_000, 1_160, 2));
        assertEquals(BubbleFlight.Place.WITH_OTHERS, BubbleFlight.placeOf(false, -1, 1_160, 2),
                "her host, with a guest");
        assertEquals(BubbleFlight.Place.ALONE, BubbleFlight.placeOf(false, -1, 1_160, 1));
        assertEquals(BubbleFlight.Place.FREE, BubbleFlight.placeOf(true, BubbleFlight.restarted(5_000), 5_000, 2),
                "after a restart she is not led again");
    }

    @Test
    void sheDropsOutAloneOnlyPastFifteenHundredMetresFromHisMiddle() {
        double[] his = {10, 2, -40};
        assertFalse(BubbleFlight.pastEdge(new double[] {10 + 1_499, 2, -40}, his));
        assertFalse(BubbleFlight.pastEdge(new double[] {10, 2, -40 + 1_500}, his), "on the edge she is still in");
        assertTrue(BubbleFlight.pastEdge(new double[] {10 + 900, 2 + 900, -40 - 900}, his), "1,559 m away");
        assertTrue(BubbleFlight.EDGE_METRES + 400 <= WarpRuntime.AT_TARGET_METRES,
                "recovery's guard still sees her in the slot anywhere inside the edge");
    }

    /**
     * The owner's chase of 30 Dec 2026 (and every bubble flight since): a guest drops a beat after her host, so in that
     * beat he has gone out of the corridor, 10,537 km off, and she was dropped "alone" at 993 permille where she was in
     * the lane. Only a host still in his bubble has an edge; after him she rides out at her place beside him.
     */
    @Test
    void herEdgeIsJudgedOnlyWhileHerHostIsStillInHisBubble() {
        assertTrue(BubbleFlight.hostHoldsHisBubble(Warp.State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR, false));
        assertFalse(BubbleFlight.hostHoldsHisBubble(Warp.State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR, true),
                "his move out is in hand");
        assertFalse(BubbleFlight.hostHoldsHisBubble(Warp.State.TRANSIT, WarpJournal.Stage.PLACE_INTENT, false));
        for (Warp.State gone : new Warp.State[] {Warp.State.ARRIVING, Warp.State.DROPPING_OUT, Warp.State.COOLDOWN,
                Warp.State.IDLE}) {
            assertFalse(BubbleFlight.hostHoldsHisBubble(gone, WarpJournal.Stage.IN_CORRIDOR, false), gone.name());
            assertFalse(BubbleFlight.hostHoldsHisBubble(gone, WarpJournal.Stage.NONE, false), gone.name());
        }
    }

    private static WarpChaseRules.Hull hull(double x, double y, double z, double sx, double sy, double sz) {
        return new WarpChaseRules.Hull(new double[] {x, y, z}, new double[] {sx, sy, sz});
    }

    /** His box, 20 x 10 x 40 at the middle; hers 10 x 6 x 20, coming at him from his right. */
    private static final WarpChaseRules.Hull HIS = hull(0, 0, 0, 20, 10, 40);
    private static final double MASS = 2.0e6;

    @Test
    void nobodyFliesThroughHerHostSheIsTurnedBackInsideTheShellRoundHim() {
        // Her left side 2 m inside the 4 m shell round his right side (x = 10): depth 2 m, closing at 6 m/s.
        WarpChaseRules.Hull hers = hull(10 + 4 - 2 + 5, 0, 0, 10, 6, 20);
        double[] impulse = BubbleFlight.keepOut(hers, new double[] {-6, 0, 0}, HIS, new double[3], MASS)
                .orElseThrow();
        double opening = BubbleFlight.OPENING_PER_SECOND * 2;
        assertEquals(MASS * (6 + opening), impulse[0], 1e-6, "her closing speed becomes an opening one");
        assertEquals(0, impulse[1], 1e-9);
        assertEquals(0, impulse[2], 1e-9);
    }

    @Test
    void theOpeningIsGentleAndBounded() {
        // Deep inside his own box (a restart put her there): opened at no more than 4 m/s.
        WarpChaseRules.Hull hers = hull(3, 0, 0, 10, 10, 20);
        double[] impulse = BubbleFlight.keepOut(hers, new double[3], HIS, new double[3], MASS).orElseThrow();
        assertEquals(MASS * BubbleFlight.MOST_OPENING, Math.abs(impulse[0]) + Math.abs(impulse[1])
                + Math.abs(impulse[2]), 1e-6);
        assertTrue(BubbleFlight.MOST_OPENING <= 4.0);
    }

    @Test
    void sheIsLeftAloneOutsideTheShellOrWhenSheIsOpeningAlready() {
        WarpChaseRules.Hull atHerBerth = hull(10 + ChaseBerths.ROOM + 5, 0, 0, 10, 6, 20);
        assertEquals(Optional.empty(), BubbleFlight.keepOut(atHerBerth, new double[] {-6, 0, 0}, HIS, new double[3],
                MASS), "at her berth, 8 m off, she is outside the shell");
        WarpChaseRules.Hull inShell = hull(10 + 4 - 2 + 5, 0, 0, 10, 6, 20);
        assertEquals(Optional.empty(), BubbleFlight.keepOut(inShell, new double[] {3, 0, 0}, HIS, new double[3],
                MASS), "already opening faster than she is asked to");
    }

    @Test
    void theAxisIsTheOneSheIsLeastFarInOn() {
        // Over his bow (z = +20), 1 m into the shell; she overlaps him far more across and up.
        WarpChaseRules.Hull overBow = hull(0, 0, 20 + 4 - 1 + 10, 10, 6, 20);
        double[] impulse = BubbleFlight.keepOut(overBow, new double[] {0, 0, -2}, HIS, new double[3], MASS)
                .orElseThrow();
        assertEquals(0, impulse[0], 1e-9);
        assertTrue(impulse[2] > 0, "pushed out ahead of his bow");
    }

    @Test
    void sheComesOutWhereSheIsRelativeToHim() {
        // He comes out at his own place in the group; she exactly where she is from him, not at her berth's
        // spread-out arrival place (the live run's 34 m: the spread stretched a berth she had flown away from).
        WorldVector hisOut = new WorldVector(0, 0, 0);
        WorldPoint him = new WorldPoint(5_620_000, 128, 5_600_000);
        WorldPoint her = new WorldPoint(5_620_010, 390, 5_600_057);
        WorldVector out = BubbleFlight.liveOffset(hisOut, her, him);
        assertEquals(10, out.x(), 1e-9);
        assertEquals(262, out.y(), 1e-9, "262 m over him in the bubble, 262 m over him out of it");
        assertEquals(57, out.z(), 1e-9);
        // A host who is himself placed in a group carries her with him.
        WorldVector placed = BubbleFlight.liveOffset(new WorldVector(-40, 0, 30), her, him);
        assertEquals(new WorldVector(-30, 262, 87), placed);
    }
}
