package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ContactToken;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164's jamming proof: the jammed picture is visibly degraded, and the degradation does not
 * disclose the contact the jamming suppressed.
 *
 * <p>On the server, jamming costs a contact depth and confidence and can cost it outright; a
 * suppressed contact simply is not in the observer's report. The plot's only jamming input is the
 * suite's own {@link InterferenceBand}, which names no direction, so the overlay is scattered over
 * the whole disc and is the same whatever the report's contacts are.
 */
class ContactPlotJammingTest {

    private static final int RADIUS = 44;

    @Test
    @DisplayName("the overlay is a function of the band alone: reports with different contacts get the same one")
    void theOverlayIgnoresTheContacts() {
        for (InterferenceBand band : InterferenceBand.values()) {
            ContactPlot.Jamming withNothing = ContactPlotPresentation.plotOf(PlotFixtures.report(band)).jamming();
            ContactPlot.Jamming withContacts = ContactPlotPresentation.plotOf(PlotFixtures.report(band,
                    PlotFixtures.basic(1L, 0, 0), PlotFixtures.classified(2L, 9, 3, 1))).jamming();
            assertEquals(withNothing, withContacts, band.name());
            assertEquals(ContactPlot.Jamming.of(band), withNothing, band.name());
        }
    }

    @Test
    @DisplayName("a heavier band degrades the picture more, and none degrades it not at all")
    void heavierJammingIsMoreVisible() {
        int previous = -1;
        for (InterferenceBand band : InterferenceBand.values()) {
            int speckles = ContactPlot.Jamming.of(band).speckles();
            assertTrue(speckles > previous, band + " must draw more noise than the band below it");
            previous = speckles;
        }
        assertEquals(0, ContactPlot.Jamming.of(InterferenceBand.NONE).speckles());
    }

    @Test
    @DisplayName("the contact the jamming suppressed is nowhere in the jammed plot")
    void theSuppressedContactIsNotDisclosed() {
        ContactProjection survivor = PlotFixtures.basic(1L, 2, 1);
        ContactProjection suppressed = PlotFixtures.classified(7L, 4, 6, 3);

        ContactPlot clear =
                ContactPlotPresentation.plotOf(PlotFixtures.report(InterferenceBand.NONE, survivor, suppressed));
        ContactPlot jammed = ContactPlotPresentation.plotOf(PlotFixtures.report(InterferenceBand.SEVERE, survivor));
        ContactPlot jammedEmptySky =
                ContactPlotPresentation.plotOf(PlotFixtures.report(InterferenceBand.SEVERE, survivor));

        assertEquals(2, clear.contacts().size());
        assertEquals(1, jammed.contacts().size());
        for (ContactPlot.Contact entry : jammed.contacts()) {
            assertTrue(!entry.token().equals(new ContactToken(7L)), "the suppressed contact must not be plotted");
        }
        assertEquals(clear.contacts().get(0), jammed.contacts().get(0),
                "jamming changes nothing about a contact the report still carries; the server already did");
        assertEquals(jammedEmptySky, jammed,
                "a jammed sky that hides a ship and one that hides nothing are the same picture");
    }

    @Test
    @DisplayName("speckles fall evenly across every sector, so the overlay points at nothing")
    void specklesAreEvenAcrossSectors() {
        int sectors = 8;
        int[] counts = new int[sectors];
        int total = 0;
        int speckles = ContactPlot.Jamming.maximumSpeckles();
        for (long seed = 0; seed < 64; seed++) {
            for (int index = 0; index < speckles; index++) {
                double x = ContactPlotLayout.speckleX(index, seed, RADIUS);
                double y = ContactPlotLayout.speckleY(index, seed, RADIUS);
                assertTrue(x * x + y * y <= (RADIUS + 1) * (RADIUS + 1), "every speckle is on the plot");
                double bearing = Math.toDegrees(Math.atan2(x, -y));
                int sector = (int) Math.floor(((bearing % 360.0) + 360.0) % 360.0 / (360.0 / sectors)) % sectors;
                counts[sector]++;
                total++;
            }
        }
        for (int sector = 0; sector < sectors; sector++) {
            double share = counts[sector] / (double) total;
            assertTrue(share > 0.10 && share < 0.15,
                    "sector " + sector + " holds " + share + " of the noise; an even eighth is 0.125");
        }
    }

    @Test
    @DisplayName("reduced motion and reduced flashing hold the speckles still")
    void reducedMotionHoldsTheOverlayStill() {
        AccessibilityConfig motion = new AccessibilityConfig(true, false, false, 1.0, false, true);
        AccessibilityConfig flash = new AccessibilityConfig(false, true, false, 1.0, false, true);
        AccessibilityConfig defaults = AccessibilityConfig.defaults();

        assertEquals(ContactPlotLayout.speckleSeed(0L, motion), ContactPlotLayout.speckleSeed(400L, motion));
        assertEquals(ContactPlotLayout.speckleSeed(0L, flash), ContactPlotLayout.speckleSeed(400L, flash));
        assertTrue(ContactPlotLayout.speckleSeed(0L, defaults) != ContactPlotLayout.speckleSeed(400L, defaults));
    }
}
