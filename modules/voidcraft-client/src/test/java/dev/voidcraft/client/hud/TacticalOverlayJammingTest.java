package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216: jamming never reveals a suppressed contact.
 *
 * <p>{@code InterferenceBand} names no emitter, no bearing, no range and no count, so there is no
 * degraded sector the overlay could wash: it washes the whole view evenly, with a noise whose amount
 * is a function of the band alone. That is what these tests pin — the wash reads nothing but the band,
 * a jammed report that withheld a contact draws exactly what a report that never held it draws, and
 * the speckles fall evenly across the view rather than clustering where something was hidden.
 */
class TacticalOverlayJammingTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    private static OverlayFrame frameOf(ScienceProjection report, long tick) {
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report), DEFAULTS, Double.NaN, tick, frame);
        return frame;
    }

    @Test
    @DisplayName("the wash is the band's alone: the same speckle count as the tactical plot, for any contacts")
    void theWashIsAFunctionOfTheBand() {
        for (InterferenceBand band : InterferenceBand.values()) {
            OverlayFrame empty = frameOf(report().jammed(band).build(), 40);
            OverlayFrame crowded = frameOf(report().jammed(band).with(OverlayFixtures.hostileAt(1, 0, 0, -400),
                    OverlayFixtures.bearingOnly(2, 3), OverlayFixtures.hostileAt(3, 900, 0, 100)).build(), 40);
            assertEquals(ContactPlot.Jamming.of(band).speckles(), empty.speckles(), band.name());
            assertEquals(empty.speckles(), crowded.speckles(), band + ": the contacts change nothing about the wash");
            assertEquals(empty.noiseSeed(), crowded.noiseSeed(), band.name());
            assertEquals(band, crowded.interference());
        }
    }

    @Test
    @DisplayName("a withheld contact leaves no trace: every other mark and the wash are exactly as they were")
    void aSuppressedContactLeavesNoTrace() {
        ContactProjection seen = OverlayFixtures.hostileAt(1, -60, 0, -500);
        ContactProjection alsoSeen = contact(2).bearing(0, 16).position(40, 0, -700).relation(IffRelation.NEUTRAL)
                .build();
        ContactProjection hidden = OverlayFixtures.hostileAt(3, 0, 0, -450);
        // Nothing in the real system withholds a contact for jamming (ContactPlotPipelineTest); if the
        // server ever did, nothing the client draws may shift, dim, gain a gap or a hint around it.
        OverlayFrame withIt =
                frameOf(report().jammed(InterferenceBand.SEVERE).with(seen, hidden, alsoSeen).build(), 77);
        OverlayFrame withheld = frameOf(report().jammed(InterferenceBand.SEVERE).with(seen, alsoSeen).build(), 77);

        assertEquals(3, withIt.size());
        assertEquals(2, withheld.size(), "withheld, nothing at all stands in for it");
        assertEquals(withIt.speckles(), withheld.speckles(), "the wash does not thicken where a contact went");
        assertEquals(withIt.noiseSeed(), withheld.noiseSeed(), "nor move");
        for (long token : new long[] {1, 2}) {
            assertEquals(OverlayFixtures.markOf(withIt.snapshot(), token),
                    OverlayFixtures.markOf(withheld.snapshot(), token),
                    "contact " + token + " is drawn exactly alike with or without the withheld one");
        }
        OverlayMark seenJammed = OverlayFixtures.markOf(withheld.snapshot(), 1);
        OverlayMark seenClear =
                OverlayFixtures.markOf(frameOf(report().with(seen, alsoSeen).build(), 77).snapshot(), 1);
        assertTrue(seenJammed.sameAppearance(seenClear),
                "jamming changes nothing about a contact the report still carries");
    }

    @Test
    @DisplayName("the speckles fall evenly over the whole view: no sector is washed harder than another")
    void theSpecklesAreEven() {
        int width = OverlayFixtures.WIDTH;
        int height = OverlayFixtures.HEIGHT;
        int speckles = ContactPlot.Jamming.of(InterferenceBand.SEVERE).speckles();
        int[] sectors = new int[8];
        int total = 0;
        for (long seed = 0; seed < 64; seed++) {
            for (int index = 0; index < speckles; index++) {
                double x = TacticalOverlay.speckle(seed, index, 0, width) - width / 2.0;
                double y = TacticalOverlay.speckle(seed, index, 1, height) - height / 2.0;
                double angle = Math.atan2(y / height, x / width) + Math.PI;
                sectors[Math.min(7, (int) (angle / (2 * Math.PI) * 8))]++;
                total++;
            }
        }
        for (int sector = 0; sector < sectors.length; sector++) {
            double share = sectors[sector] / (double) total;
            assertTrue(share > 0.10 && share < 0.15, "sector " + sector + " holds " + share + " of the wash");
        }
    }
}
