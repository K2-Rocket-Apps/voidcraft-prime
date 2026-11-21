package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0135 Amendment 3: a trail is the seat's own memory of what its reports disclosed, and nothing else. */
class ContactTrailsTest {

    private static OverlayContacts at(long token, double x, double y, double z) {
        return OverlayContacts.of(OverlayFixtures.report().with(OverlayFixtures.hostileAt(token, x, y, z)).build());
    }

    private static List<double[]> points(ContactTrails trails, long token) {
        List<double[]> points = new ArrayList<>();
        trails.of(token).forEach(points::add);
        return points;
    }

    @Test
    @DisplayName("a point is kept once the contact has moved a step, not on every report")
    void stepsNotReports() {
        ContactTrails trails = new ContactTrails();
        trails.observe(at(7, 160, 0, 0));
        trails.observe(at(7, 160, 0, 0));
        assertEquals(1, points(trails, 7).size());
        trails.observe(at(7, 160, 0, 64));
        assertEquals(2, points(trails, 7).size());
        assertEquals(64.0, points(trails, 7).get(1)[2], 16.0, "the disclosed position, on its own grid");
    }

    @Test
    @DisplayName("a trail keeps its newest points and forgets the oldest")
    void bounded() {
        ContactTrails trails = new ContactTrails();
        for (int i = 0; i < ContactTrails.MAX_POINTS + 10; i++) {
            trails.observe(at(7, 160 + i * 64, 0, 0));
        }
        List<double[]> points = points(trails, 7);
        assertEquals(ContactTrails.MAX_POINTS, points.size());
        assertTrue(points.get(0)[0] > 160 + 5 * 64, "the first ten were dropped");
    }

    @Test
    @DisplayName("a contact the report no longer carries is forgotten with its trail")
    void forgotten() {
        ContactTrails trails = new ContactTrails();
        trails.observe(at(7, 160, 0, 0));
        trails.observe(at(8, 160, 0, 0));
        assertEquals(1, trails.size());
        assertFalse(trails.of(7).iterator().hasNext());
        assertTrue(trails.of(8).iterator().hasNext());
    }

    @Test
    @DisplayName("a contact with only a bearing has no place, so it has no trail")
    void bearingOnlyHasNoTrail() {
        ContactTrails trails = new ContactTrails();
        trails.observe(OverlayContacts.of(OverlayFixtures.report().with(OverlayFixtures.bearingOnly(9, 1)).build()));
        assertEquals(0, trails.size());
    }

    @Test
    @DisplayName("where a contact came from leaves no mark: the same fields leave the same trail (ADR-0041)")
    void provenanceLeavesNoMark() {
        ContactTrails real = new ContactTrails();
        ContactTrails decoy = new ContactTrails();
        for (int i = 0; i < 4; i++) {
            real.observe(OverlayContacts.of(OverlayFixtures.report().with(OverlayFixtures.contact(5)
                    .bearing(0, 16).range(4, 16).position(160 + i * 64, 32, 0).build()).build()));
            decoy.observe(OverlayContacts.of(OverlayFixtures.report().with(OverlayFixtures.contact(5)
                    .provenance(dev.voidcraft.model.sensor.Provenance.CREW_SHARED)
                    .bearing(0, 16).range(4, 16).position(160 + i * 64, 32, 0).build()).build()));
        }
        List<double[]> a = points(real, 5);
        List<double[]> b = points(decoy, 5);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i)[0], b.get(i)[0]);
            assertEquals(a.get(i)[1], b.get(i)[1]);
            assertEquals(a.get(i)[2], b.get(i)[2]);
        }
    }
}
