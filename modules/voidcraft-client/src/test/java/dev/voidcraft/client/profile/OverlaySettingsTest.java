package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.profile.TickWork;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OverlaySettingsTest {
    private final OverlaySettings d = OverlaySettings.DEFAULT;

    @Test
    void theDefaultIsOffAtTheTopRightWithTheOwnersParts() {
        assertFalse(d.on());
        assertEquals(1, d.x());
        assertEquals(0, d.y());
        assertEquals(1, d.scale());
        assertEquals(80, d.opacity());
        assertEquals(EnumSet.of(OverlayPart.RATE, OverlayPart.BUDGET, OverlayPart.GRAPH, OverlayPart.SYSTEMS,
                OverlayPart.SHIPS), d.parts());
        assertEquals(6, d.systemRows());
        assertEquals(3, d.shipRows());
        assertEquals(10, d.graphSeconds());
        assertEquals(OverlayUnits.BOTH, d.units());
        assertTrue(d.families());
        assertFalse(d.shipDetail());
        assertTrue(d.pinned().isEmpty());
        var box = d.place(640, 360, 200, 100);
        assertEquals(440, box.x());
        assertEquals(0, box.y());
    }

    @Test
    void theConstructorRefusesWhatTheWithersClamp() {
        assertThrows(IllegalArgumentException.class, () -> new OverlaySettings(true, 1.1, 0, 1, 70, Set.of(), 6, 4,
                10, OverlayUnits.MS, false, true, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new OverlaySettings(true, 0, 0, 1, 70, Set.of(), 6, 4,
                15, OverlayUnits.MS, false, true, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new OverlaySettings(true, 0, 0, 1, 70, Set.of(), 21, 4,
                10, OverlayUnits.MS, false, true, Set.of()));
        assertEquals(2, d.scale(9).scale());
        assertEquals(.5, d.scale(0).scale());
        assertEquals(1, d.scale(Double.NaN).scale());
        assertEquals(100, d.opacity(300).opacity());
        assertEquals(0, d.opacity(-1).opacity());
        assertEquals(20, d.systemRows(99).systemRows());
        assertEquals(1, d.shipRows(0).shipRows());
        assertEquals(16, d.shipRows(17).shipRows());
        assertEquals(30, d.graphSeconds(25).graphSeconds());
        assertEquals(5, d.graphSeconds(-3).graphSeconds());
        assertEquals(60, d.graphSeconds(1000).graphSeconds());
        assertEquals(1, d.at(7, -2).x());
        assertEquals(0, d.at(7, -2).y());
        assertEquals(OverlayUnits.BOTH, d.units(null).units());
    }

    @Test
    void aPanelAlwaysFitsAndShrinksOnlyWhenItMust() {
        var big = d.scale(2);
        for (int w : new int[] {120, 320, 1920}) {
            for (int h : new int[] {60, 240, 1080}) {
                var box = big.place(w, h, 300, 200);
                assertTrue(box.x() >= 0 && box.y() >= 0, box.toString());
                assertTrue(box.x() + box.width() <= w && box.y() + box.height() <= h, box.toString());
                assertTrue(box.scale() <= 2);
            }
        }
        assertEquals(2, big.place(1920, 1080, 300, 200).scale());
        assertEquals(600, big.place(1920, 1080, 300, 200).width());
        assertEquals(1, d.place(0, 0, 0, 0).width(), "a degenerate screen still gets a box");
    }

    @Test
    void aPanelAtTheRightStaysAtTheRightWhenItGrows() {
        var right = d.moveTo(10_000, 40, 800, 600, 200, 100);
        assertEquals(1, right.x());
        for (int width : new int[] {150, 200, 260}) {
            for (int height : new int[] {60, 100, 300}) {
                var box = right.place(800, 600, width, height);
                assertEquals(800, box.x() + box.width());
            }
        }
        var bottom = d.moveTo(0, 10_000, 800, 600, 200, 100);
        var box = bottom.place(800, 600, 200, 350);
        assertEquals(600, box.y() + box.height());
    }

    @Test
    void draggingSnapsToEdgesAndBothCentreLinesButNudgingDoesNot() {
        int w = 800, h = 600, pw = 200, ph = 100;
        assertEquals(0, d.moveTo(5, 6, w, h, pw, ph).x());
        assertEquals(0, d.moveTo(5, 6, w, h, pw, ph).y());
        assertEquals(1, d.moveTo(595, 300, w, h, pw, ph).x());
        var centred = d.moveTo(296, 254, w, h, pw, ph);
        assertEquals(.5, centred.x());
        assertEquals(.5, centred.y());
        assertEquals(300, centred.place(w, h, pw, ph).x());
        assertEquals(250, centred.place(w, h, pw, ph).y());
        var free = d.moveTo(150, 80, w, h, pw, ph);
        assertEquals(150, free.place(w, h, pw, ph).x());
        assertEquals(80, free.place(w, h, pw, ph).y());
        var corner = d.at(0, 0);
        var nudged = corner.nudge(1, 1, w, h, pw, ph).place(w, h, pw, ph);
        assertEquals(1, nudged.x());
        assertEquals(1, nudged.y());
        var nearCentre = corner.moveTo(297, 0, w, h, pw, ph).nudge(1, 0, w, h, pw, ph);
        assertEquals(301, nearCentre.place(w, h, pw, ph).x(), "a nudge moves off a snap line by a pixel");
        assertEquals(0, corner.nudge(-5, -5, w, h, pw, ph).place(w, h, pw, ph).x(), "never off screen");
    }

    @Test
    void partsAndPinsToggle() {
        var s = d.toggle(OverlayPart.STATS).toggle(OverlayPart.GRAPH);
        assertTrue(s.shows(OverlayPart.STATS));
        assertFalse(s.shows(OverlayPart.GRAPH));
        assertSame(s, s.show(OverlayPart.STATS, true));
        assertFalse(s.show(OverlayPart.STATS, false).shows(OverlayPart.STATS));
        var pinned = d.togglePin(TickWork.HELM).togglePin(TickWork.POWER).togglePin(TickWork.HELM);
        assertEquals(Set.of(TickWork.POWER), pinned.pinned());
        assertThrows(UnsupportedOperationException.class, () -> pinned.pinned().add(TickWork.HELM));
    }

    @Test
    void savedSettingsRoundTripAndABadFieldCostsOnlyItself() {
        var s = d.on(true).at(.25, .75).scale(1.5).opacity(40).toggle(OverlayPart.STATS).systemRows(12)
                .shipRows(9).graphSeconds(60).units(OverlayUnits.BOTH).families(true).shipDetail(false)
                .togglePin(TickWork.SENSORS).togglePin(TickWork.FAR_HULL_GALLERY);
        assertEquals(s, OverlaySettings.parse(s.save()));
        assertEquals(d, OverlaySettings.parse(d.save()));
        var text = s.save().replace("opacity=40", "opacity=lots").replace("scale=1.5", "scale=NaN");
        var partial = OverlaySettings.parse(text);
        assertEquals(80, partial.opacity(), "a bad value takes the default");
        assertEquals(1, partial.scale());
        assertEquals(12, partial.systemRows());
        assertEquals(Set.of(TickWork.SENSORS), OverlaySettings.parse(s.save().replace("FAR_HULL_GALLERY",
                "SOMETHING_NEWER")).pinned(), "an unknown system from a newer build is skipped");
        assertEquals(d, OverlaySettings.parse("v9;on=1"));
        assertEquals(d, OverlaySettings.parse(""));
        assertEquals(d, OverlaySettings.parse(null));
        assertEquals(d, OverlaySettings.parse("garbage"));
        assertEquals(s, OverlaySettings.parse("\uFEFF" + s.save() + "\r\n"), "a byte order mark and a CRLF");
    }

    @Test
    void aLineSavedWithTheOldDefaultsKeepsWhatItSays() {
        // What OverlaySettings.DEFAULT.save() wrote before the defaults changed.
        var old = OverlaySettings.parse("v2;on=0;x=1.0;y=0.0;scale=1.0;opacity=70;"
                + "parts=RATE,BUDGET,GRAPH,SYSTEMS,SHIPS;systems=6;ships=4;graph=10;units=MS;families=0;detail=1;"
                + "pinned=");
        assertEquals(70, old.opacity());
        assertEquals(4, old.shipRows());
        assertEquals(OverlayUnits.MS, old.units());
        assertFalse(old.families());
        assertTrue(old.shipDetail());
        assertEquals(6, old.systemRows());
        // A line that never stated a field takes the new default for it.
        var sparse = OverlaySettings.parse("v2;on=1;opacity=55");
        assertEquals(55, sparse.opacity());
        assertEquals(d.on(true).opacity(55), sparse);
    }

    @Test
    void aVersionOneFileKeepsItsPlaceSizeAndOpacity() {
        // ProfileDisplay.save(): v1,x,y,scale,alpha,rows,span,compact.
        var old = OverlaySettings.parse("v1,0.0,0.5,1.75,55,9,300,0");
        assertEquals(0, old.x());
        assertEquals(.5, old.y());
        assertEquals(1.75, old.scale());
        assertEquals(55, old.opacity());
        assertEquals(d.parts(), old.parts());
        assertEquals(d.systemRows(), old.systemRows());
        assertFalse(old.on(), "version one never saved whether it was on");
        assertEquals(d, OverlaySettings.parse("v1,NaN,Infinity,100,40,9,0,0"));
        assertEquals(d, OverlaySettings.parse("v1,0,0,1,10,5,60,1"), "alpha below the old minimum");
    }
}
