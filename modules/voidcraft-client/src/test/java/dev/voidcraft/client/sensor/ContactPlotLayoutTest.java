package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ContactState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #164: the tactical plot's geometry, proved without a screen. */
class ContactPlotLayoutTest {

    private static final int RADIUS = 44;

    private static ContactPlot.Contact entry(long token, int bearing, int range) {
        return ContactPlotPresentation.plotOf(PlotFixtures.report(PlotFixtures.basic(token, bearing, range)))
                .contacts().get(0);
    }

    @Test
    @DisplayName("north is up and east is right: the axes the plot labels are the axes it draws")
    void northIsUpEastIsRight() {
        assertEquals(0, ContactPlotLayout.offsetX(0.0, 1.0, RADIUS));
        assertEquals(-RADIUS, ContactPlotLayout.offsetY(0.0, 1.0, RADIUS), "north is up the screen");
        assertEquals(RADIUS, ContactPlotLayout.offsetX(90.0, 1.0, RADIUS), "east is to the right");
        assertEquals(0, ContactPlotLayout.offsetY(90.0, 1.0, RADIUS));
        assertEquals(RADIUS, ContactPlotLayout.offsetY(180.0, 1.0, RADIUS), "south is down");
        assertEquals(-RADIUS, ContactPlotLayout.offsetX(270.0, 1.0, RADIUS), "west is to the left");
    }

    @Test
    @DisplayName("every stipple of a tight fix lies inside the contact's disclosed sector and band")
    void aTightFixIsStippledInsideItsRegion() {
        ContactPlot.Contact contact = new ContactPlot.Contact(entry(1L, 1, 2).token(), ContactPlot.Placement.PLOTTED,
                90.0, 180.0, 0.5, 0.75, 0, 5, 1000, 0, ContactPlot.Freshness.LIVE, 1.0,
                entry(1L, 1, 2).tier(), entry(1L, 1, 2).deepestReachable(), 0, true,
                ContactPlot.Identification.UNIDENTIFIED, List.of());
        int angular = ContactPlotLayout.angularSamples(contact, RADIUS);
        int radial = ContactPlotLayout.radialSamples(contact, RADIUS);
        for (int a = 0; a < angular; a++) {
            double bearing = ContactPlotLayout.sampleBearing(contact, a, angular);
            assertTrue(bearing > 90.0 && bearing < 180.0, "sample bearing " + bearing);
            for (int r = 0; r < radial; r++) {
                double range = ContactPlotLayout.sampleRange(contact, r, radial);
                assertTrue(range > 0.5 && range < 0.75, "sample range " + range);
            }
        }
    }

    @Test
    @DisplayName("a looser fix is stippled wider, never tighter than its buckets")
    void aLooserFixIsDrawnWider() {
        assertEquals(0.0, ContactPlotLayout.spread(0, 5), 0.0);
        assertEquals(ContactPlotLayout.LOOSEST_SPREAD, ContactPlotLayout.spread(4, 5), 1e-9);
        assertTrue(ContactPlotLayout.spread(2, 5) > ContactPlotLayout.spread(1, 5));
    }

    @Test
    @DisplayName("a region's stipple count is bounded, whatever its size")
    void stippleIsBounded() {
        ContactPlot.Contact whole = new ContactPlot.Contact(entry(1L, 0, 0).token(), ContactPlot.Placement.RANGE_ONLY,
                0.0, 360.0, 0.0, 1.0, 4, 5, 0, 0, ContactPlot.Freshness.LIVE, 1.0,
                entry(1L, 0, 0).tier(), entry(1L, 0, 0).deepestReachable(), 0, true,
                ContactPlot.Identification.UNIDENTIFIED, List.of());
        assertEquals(ContactPlotLayout.MAX_ANGULAR_SAMPLES, ContactPlotLayout.angularSamples(whole, 10_000));
        assertEquals(ContactPlotLayout.MAX_RADIAL_SAMPLES, ContactPlotLayout.radialSamples(whole, 10_000));
        assertTrue(ContactPlotLayout.angularSamples(entry(2L, 3, 3), RADIUS) >= 2);
        assertTrue(ContactPlotLayout.radialSamples(entry(2L, 3, 3), RADIUS) >= 1);
    }

    @Test
    @DisplayName("a label hangs on the region's outer edge, so nothing marks a point inside it")
    void theAnchorIsOnTheOuterEdge() {
        ContactPlot.Contact contact = entry(1L, 1, 2);
        assertEquals(135.0, ContactPlotLayout.anchorBearing(contact), 1e-9);
        assertTrue(ContactPlotLayout.anchorRange(contact) >= contact.rangeTo(),
                "the anchor is at or beyond the disclosed band's outer edge, never inside the region");
    }

    @Test
    @DisplayName("the outermost range band is open: the server clamps range before bucketing it")
    void theOutermostBandIsOpen() {
        assertTrue(ContactPlotLayout.openBeyondRim(entry(1L, 0, 3)));
        assertTrue(!ContactPlotLayout.openBeyondRim(entry(1L, 0, 2)));
        ContactPlot.Contact unscanned = ContactPlotPresentation.plotOf(
                PlotFixtures.report(PlotFixtures.unscanned(4L))).contacts().get(0);
        assertTrue(!ContactPlotLayout.openBeyondRim(unscanned), "an unplotted contact claims no range at all");
    }

    @Test
    @DisplayName("stale reads stale, unidentified reads unknown, and nothing is ever coloured as a side")
    void statesAreHonest() {
        ContactPlot plot = ContactPlotPresentation.plotOf(PlotFixtures.report(
                PlotFixtures.basic(1L, 0, 0),
                PlotFixtures.aged(PlotFixtures.basic(2L, 0, 0), ContactState.STALE, 150),
                PlotFixtures.classified(3L, 0, 0, 3)));
        List<ContactPlot.Contact> entries = plot.contacts();

        assertEquals(ConsoleState.UNKNOWN_AFFILIATION, ContactPlotLayout.stateOf(entries.get(0)));
        assertEquals(ConsoleState.STALE, ContactPlotLayout.stateOf(entries.get(1)));
        assertEquals(ConsoleState.NORMAL, ContactPlotLayout.stateOf(entries.get(2)),
                "a disclosed relation bucket does not say which side it is, so it is not coloured as one");
        for (AccessibilityConfig config : List.of(AccessibilityConfig.defaults(),
                new AccessibilityConfig(false, false, false, 1.0, true, true))) {
            for (ContactPlot.Contact contact : entries) {
                int colour = ContactPlotLayout.colourOf(contact, config);
                assertNotEquals(ConsolePalette.stateArgb(ConsoleState.FRIENDLY, config), colour,
                        contact.token() + " must not be painted the friendly colour");
                assertNotEquals(ConsolePalette.stateArgb(ConsoleState.HOSTILE, config), colour,
                        contact.token() + " must not be painted the hostile colour");
            }
        }
    }

    @Test
    @DisplayName("jamming reads as the lock indicator reads the same band")
    void jammingStates() {
        assertEquals(ConsoleState.WARNING, ContactPlotLayout.jammingStateOf(InterferenceBand.LIGHT));
        assertEquals(ConsoleState.CRITICAL, ContactPlotLayout.jammingStateOf(InterferenceBand.MODERATE));
        assertEquals(ConsoleState.CRITICAL, ContactPlotLayout.jammingStateOf(InterferenceBand.SEVERE));
    }

    @Test
    @DisplayName("fading keeps a colour's hue and scales only its alpha")
    void withAlphaScalesOnlyAlpha() {
        assertEquals(0x80123456, ContactPlotLayout.withAlpha(0xFF123456, 128 / 255.0));
        assertEquals(0x00123456, ContactPlotLayout.withAlpha(0xFF123456, -1.0));
        assertEquals(0xFF123456, ContactPlotLayout.withAlpha(0xFF123456, 2.0));
    }
}
