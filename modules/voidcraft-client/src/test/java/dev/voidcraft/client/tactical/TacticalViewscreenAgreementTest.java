package dev.voidcraft.client.tactical;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.hostileAt;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFixtures;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureCodec;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0066's invariant: the Tactical console and the main viewscreen agree on which contact is
 * designated and locked, the lock's state and quality, where the contact is believed to be and what it is
 * believed to be — because the viewscreen's picture is the Tactical seat's own report, through the
 * picture's own wire format, under the same tokens.
 */
class TacticalViewscreenAgreementTest {

    private static ScienceProjection tacticalSeatReport() {
        return report()
                .with(hostileAt(3, -80, 0, -700),
                        contact(5).bearing(0, 16).position(90, 4, -650).velocity(10, 0, 0)
                                .relation(IffRelation.NEUTRAL).build(),
                        contact(8).state(ContactState.STALE).bearing(2, 16).position(300, 0, -400).build(),
                        OverlayFixtures.bearingOnly(11, 1))
                .lock(3, LockState.LOCKED, 1000)
                .lock(5, LockState.BROKEN, 0)
                .select(3)
                .build();
    }

    private static ScienceProjection throughTheWire(ScienceProjection seat) {
        TacticalPictureCodec codec = new TacticalPictureCodec();
        return codec.decode(codec.encode(TacticalPictureProjection.of(seat))).picture();
    }

    @Test
    @DisplayName("the screen's picture is the Tactical seat's report, token for token, minus only point defense")
    void thePictureIsTheSeatsReport() {
        ScienceProjection seat = tacticalSeatReport();
        ScienceProjection withArray = new ScienceProjection(seat.knowledge(), seat.progress(), seat.solution(),
                seat.locks(), seat.interference(), PointDefenseProjection.from(new PointDefenseModeCounts(1, 2, 0)));
        ScienceProjection screen = throughTheWire(withArray);
        assertEquals(seat.knowledge(), screen.knowledge(), "same contacts, same tokens, same disclosed fields");
        assertEquals(seat.solution(), screen.solution(), "same designation");
        assertEquals(seat.locks(), screen.locks(), "same locks");
        assertEquals(seat.interference(), screen.interference());
        assertTrue(screen.pointDefense().isEmpty(), "the WEAPONS-gated array readout is not a picture");
    }

    @Test
    @DisplayName("console and viewscreen name the same designated contact, the same lock and the same relation")
    void consoleAndScreenAgree() {
        ScienceProjection seat = tacticalSeatReport();
        ScienceProjection screen = throughTheWire(seat);
        TacticalConsoleView console = TacticalConsolePresentation.viewOf(Optional.of(seat),
                TargetStatusTest.readouts(seat), Optional.empty(), Optional.empty());
        TargetStatus onScreen = TargetStatus.of(Optional.of(screen), TargetStatusTest.readouts(screen),
                Optional.empty(), 0);
        assertEquals(console.target(), onScreen.target());
        assertEquals(console.targetLock().map(lock -> lock.contact()), onScreen.lock().map(lock -> lock.contact()));
        assertEquals(console.targetLock().map(lock -> lock.state()), onScreen.lock().map(lock -> lock.state()));
        assertEquals(console.targetLock().map(lock -> lock.qualityPermille()),
                onScreen.lock().map(lock -> lock.qualityPermille()));
        assertEquals(Optional.of(IffRelation.HOSTILE), onScreen.relation());

        // The viewscreen's overlay emphasises the same contact the console calls the target, and places it
        // exactly where the seat's own overlay would from the same eye.
        List<OverlayMark> seatMarks = TacticalOverlay.marksOf(OverlayFixtures.north(), seat,
                AccessibilityConfig.defaults(), OptionalDouble.empty());
        List<OverlayMark> screenMarks = TacticalOverlay.marksOf(OverlayFixtures.north(), screen,
                AccessibilityConfig.defaults(), OptionalDouble.empty());
        assertEquals(seatMarks, screenMarks);
        OverlayMark selected = screenMarks.stream().filter(mark -> mark.emphasis() == OverlayMark.Emphasis.SELECTED)
                .findFirst().orElseThrow();
        assertEquals(new ContactToken(3), selected.token());
    }

    @Test
    @DisplayName("unknown stays unknown, stale stays stale, withheld stays withheld on the screen")
    void knowledgeBoundariesSurvive() {
        ScienceProjection screen = throughTheWire(tacticalSeatReport());
        OverlayContacts decoded = OverlayContacts.of(screen);
        OverlayContact stale = decoded.contacts().stream().filter(c -> c.token().value() == 8).findFirst()
                .orElseThrow();
        assertEquals(ContactState.STALE, stale.state());
        assertTrue(stale.dashed());
        assertTrue(stale.relation().isEmpty(), "no relation was disclosed, so none appears");
        OverlayContact bearingOnly = decoded.contacts().stream().filter(c -> c.token().value() == 11).findFirst()
                .orElseThrow();
        assertFalse(bearingOnly.positioned(), "a bearing-only contact gains no position on the screen");
        for (ContactProjection contact : screen.knowledge().contacts()) {
            if (contact.token().value() == 11) {
                assertTrue(contact.entriesOf(KnowledgeField.ESTIMATED_POSITION).isEmpty());
                assertTrue(contact.entriesOf(KnowledgeField.IFF_RELATION).isEmpty());
            }
        }
    }

    @Test
    @DisplayName("an unmanned bridge carries no picture at all, never an empty sky presented as one")
    void unmanned() {
        TacticalPictureCodec codec = new TacticalPictureCodec();
        TacticalPictureProjection decoded = codec.decode(codec.encode(TacticalPictureProjection.UNMANNED));
        assertFalse(decoded.manned());
        assertTrue(decoded.picture().knowledge().contacts().isEmpty());
    }
}
