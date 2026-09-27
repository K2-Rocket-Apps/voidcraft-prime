package dev.voidcraft.client.tactical;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.hostileAt;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.ScanTier;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue D: the one target read-out every surface shows — which contact is designated, the lock on that
 * same contact, how far along it is and why it is not holding, and where the contact is believed to be —
 * and nothing the picture did not disclose.
 */
class TargetStatusTest {

    private static final TargetStatus.Viewpoint ORIGIN = new TargetStatus.Viewpoint(0, 0, 0, true, 0, 0, 0);

    static List<Readout> readouts(ScienceProjection report) {
        List<Readout> readouts = new ArrayList<>();
        for (var row : ScienceHudPresentation.lockRowsOf(report)) {
            readouts.add(LockIndicatorPresentation.readoutOf(row, Optional.empty()));
        }
        return readouts;
    }

    private static TargetStatus of(ScienceProjection report) {
        return TargetStatus.of(Optional.of(report), readouts(report), Optional.of(ORIGIN), 0);
    }

    @Test
    @DisplayName("no designation reads NO TARGET, with how many contacts Next target could step to")
    void noTarget() {
        TargetStatus status = of(report().with(hostileAt(3, 0, 0, -500), hostileAt(4, 50, 0, -500)).build());
        assertTrue(status.target().isEmpty());
        assertEquals(TargetStatus.Keys.NO_TARGET_HELD, status.lines().get(0).key());
        assertEquals(List.of(2), status.lines().get(0).args());
        assertEquals(TargetStatus.Keys.NO_TARGET, status.compact().key());
        assertEquals(TargetStatus.Keys.NO_TARGET_EMPTY, of(report().build()).lines().get(0).key());
        assertEquals(TargetStatus.Keys.UNMANNED, TargetStatus.UNMANNED.compact().key());
        assertEquals(TargetStatus.Keys.NO_PICTURE,
                TargetStatus.of(Optional.empty(), List.of(), Optional.empty(), 0).compact().key());
    }

    @Test
    @DisplayName("the lock reported is the lock on the designated contact, never another one")
    void theLockIsOnTheDesignatedContact() {
        ScienceProjection report = report()
                .with(hostileAt(7, 0, 0, -500), hostileAt(9, 60, 0, -500))
                .lock(9, LockState.LOCKED, 1000)
                .lock(7, LockState.ACQUIRING, 450)
                .select(7).build();
        TargetStatus status = of(report);
        assertEquals(Optional.of(new ContactToken(7)), status.target());
        assertEquals(new ContactToken(7), status.lock().orElseThrow().contact());
        assertEquals(LockState.ACQUIRING, status.lock().orElseThrow().state());
        assertEquals(1, status.otherLocks(), "the lock on #9 is another contact's, counted apart");
        ConsoleText lock = status.lines().get(1);
        assertEquals(TargetStatus.Keys.LOCK_ACQUIRING, lock.key());
        assertEquals(45, lock.args().get(1), "acquisition progress is the published one, in percent");
        assertEquals(TargetStatus.Keys.OTHER_LOCKS, status.lines().get(status.lines().size() - 1).key());
    }

    @Test
    @DisplayName("the relation is a word only when disclosed; otherwise UNKNOWN, never neutral")
    void relation() {
        TargetStatus hostile = of(report().with(hostileAt(1, 0, 0, -300)).select(1).build());
        assertEquals(Optional.of(IffRelation.HOSTILE), hostile.relation());
        TargetStatus unknown = of(report().with(contact(1).bearing(0, 16).position(0, 0, -300).build()).select(1)
                .build());
        assertTrue(unknown.relation().isEmpty());
        ConsoleText line = unknown.lines().get(0);
        assertEquals("voidcraft.overlay.relation.unknown", ((ConsoleText) line.args().get(1)).key());
    }

    @Test
    @DisplayName("range is the distance to the believed position, not a constant, and needs a position")
    void rangeIsTheBelievedRange() {
        double near = of(report().with(hostileAt(1, 0, 0, -200)).select(1).build()).rangeMetres().orElseThrow();
        double far = of(report().with(hostileAt(1, 0, 0, -1500)).select(1).build()).rangeMetres().orElseThrow();
        assertEquals(200.0, near, 1e-6);
        assertEquals(1500.0, far, 1e-6);
        TargetStatus banded = of(report().with(contact(1).tier(ScanTier.BASIC).bearing(1, 4).range(2, 4).build())
                .select(1).build());
        assertTrue(banded.rangeMetres().isEmpty(), "a band is never turned into a distance");
        assertEquals(2, banded.rangeBand().orElseThrow()[0]);
        assertEquals(90, banded.bearingSector().orElseThrow()[0]);
        assertEquals(180, banded.bearingSector().orElseThrow()[1]);
    }

    @Test
    @DisplayName("a moving contact's range is measured to where it is believed to be now, and closes")
    void carriedForwardAndClosing() {
        ScienceProjection report = report()
                .with(contact(1).bearing(0, 16).position(0, 0, -1000).velocity(0, 0, 50).age(20)
                        .relation(IffRelation.HOSTILE).build())
                .select(1).build();
        TargetStatus status = of(report);
        assertEquals(950.0, status.rangeMetres().orElseThrow(), 1e-6, "one second at 50 m/s towards us");
        assertEquals(50.0, status.closingMetresPerSecond().orElseThrow(), 1e-6);
        ScienceProjection stale = report()
                .with(contact(1).state(dev.voidcraft.model.sensor.ContactState.STALE).bearing(0, 16)
                        .position(0, 0, -1000).velocity(0, 0, 50).age(20).build())
                .select(1).build();
        assertEquals(1000.0, of(stale).rangeMetres().orElseThrow(), 1e-6, "a stale track is not carried forward");
    }

    @Test
    @DisplayName("the bearing is never finer than the fix: coarse steps close in, fine steps far out")
    void bearingStepFollowsTheFix() {
        assertEquals(1, TargetStatus.bearingStep(8.0, 2000.0));
        assertEquals(15, TargetStatus.bearingStep(14.0, 60.0));
        assertEquals(90, TargetStatus.bearingStep(128.0, 10.0));
        TargetStatus east = of(report().with(hostileAt(1, 800, 0, 0)).select(1).build());
        assertEquals(90.0, east.bearingDegrees().orElseThrow(), 1e-9, "due east is 090");
        TargetStatus north = of(report().with(hostileAt(1, 0, 0, -800)).select(1).build());
        assertEquals(0.0, north.bearingDegrees().orElseThrow(), 1e-9, "north is -Z");
    }

    @Test
    @DisplayName("a designation whose contact left the picture says so and keeps no stale values")
    void lostDesignation() {
        TargetStatus status = of(report().with(hostileAt(2, 0, 0, -300)).select(5).build());
        assertFalse(status.targetHeld());
        assertEquals(TargetStatus.Keys.TARGET_LOST, status.lines().get(0).key());
        assertTrue(status.rangeMetres().isEmpty());
        assertNotEquals(TargetStatus.Keys.COMPACT, status.compact().key());
    }

    @Test
    @DisplayName("every read-out key has an English string")
    void everyKeyHasAString() throws IOException {
        JsonObject lang;
        try (InputStream in = TargetStatusTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json");
                Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (String key : TargetStatus.Keys.ALL) {
            assertTrue(lang.has(key), key);
        }
        for (String key : List.of("voidcraft.tactical.lock.on", "voidcraft.tactical.view.zoom.tooltip",
                "voidcraft.viewscreen.zoom_in", "voidcraft.viewscreen.zoom_out", "voidcraft.viewscreen.zoom.tooltip",
                "voidcraft.viewscreen.fabulous", "message.voidcraft.console.no_designation_candidate",
                "message.voidcraft.console.refusal.target_unavailable")) {
            assertTrue(lang.has(key), key);
        }
    }
}
