package dev.voidcraft.client.lumen.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.menu.Box;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StationLayoutTest {

    /** 1920x1080 at GUI scale 4, 1280x720 at scale 2, and 1280x720 at scale 1. */
    private static final int[][] GUIS = {{480, 270}, {640, 360}, {1280, 720}};

    private static List<StationLayout> every(int width, int height) {
        return List.of(StationLayout.station(width, height, true), StationLayout.station(width, height, false),
                StationLayout.overlay(width, height));
    }

    @Test
    void everyPartLiesInsideThePanelAndApartFromTheOthers() {
        for (int[] gui : GUIS) {
            for (StationLayout layout : every(gui[0], gui[1])) {
                assertTrue(new Box(0, 0, gui[0], gui[1]).contains(layout.panel()));
                List<Box> parts = new ArrayList<>(layout.parts());
                for (int first = 0; first < parts.size(); first++) {
                    assertTrue(layout.panel().contains(parts.get(first)), parts.get(first) + " leaves the panel");
                    for (int second = first + 1; second < parts.size(); second++) {
                        assertFalse(parts.get(first).overlaps(parts.get(second)),
                                gui[0] + "x" + gui[1] + ": " + parts.get(first) + " overlaps " + parts.get(second));
                    }
                }
            }
        }
    }

    @Test
    void theConversationIsTheMainAreaAndTheKeysArePressable() {
        for (int[] gui : GUIS) {
            for (StationLayout layout : every(gui[0], gui[1])) {
                assertTrue(layout.conversation().width() >= 280, "conversation " + layout.conversation());
                assertTrue(layout.conversation().height() >= 150, "conversation " + layout.conversation());
                assertTrue(layout.input().width() >= 160, "input " + layout.input());
                for (Box key : List.of(layout.cancel(), layout.clear())) {
                    assertTrue(key.width() >= 44 && key.height() >= 16, key.toString());
                }
                layout.consoles().ifPresent(consoles -> {
                    assertTrue(consoles.width() >= 136 && consoles.height() >= 150, consoles.toString());
                    assertTrue(layout.conversation().width() > consoles.width());
                });
                assertTrue(layout.state().width() >= 70);
                layout.consolesKey().ifPresent(key -> assertTrue(key.width() >= 64 && key.height() >= 14));
            }
        }
    }

    @Test
    void theConsolesPanelStartsFoldedOnlyWhereItWouldCrowdTheConversation() {
        assertFalse(StationLayout.consolesOpenByDefault(480));
        assertTrue(StationLayout.consolesOpenByDefault(640));
        assertTrue(StationLayout.station(480, 270, true).consoles().isPresent());
        assertTrue(StationLayout.station(480, 270, false).consoles().isEmpty());
        assertTrue(StationLayout.overlay(480, 270).consolesKey().isEmpty());
    }

    @Test
    void onlyTheStationSaysWhatTheComputerIsRunning() {
        StationLayout station = StationLayout.station(480, 270, false);
        assertTrue(station.running().isPresent());
        assertTrue(station.conversation().y() > station.running().get().bottom());
        assertTrue(StationLayout.overlay(480, 270).running().isEmpty());
    }
}
