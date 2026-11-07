package dev.voidcraft.adapter.fabric.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.transporter.BeaconState;
import dev.voidcraft.model.transporter.LandingMarkerColour;
import dev.voidcraft.model.transporter.LandingMarkerReason;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0152 Amendment 25: the ship computer's targets are the console's rows, as tokens, pressed as its keys. */
class TransporterTargetTokensTest {

    private static TransporterConsoleView view() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        return new TransporterConsoleView(true, 5, base.grade(), true, false, base.stage(), 0, 0, 0, base.alarm(), 0,
                -1, 0, -1, -1, List.of(), Optional.empty(), 0, 0, -1, 0, 0, 0, List.of("MESS HALL"),
                List.of(new TransporterConsoleView.Marker(7, 0, 1f, 2f, 3f, LandingMarkerColour.GREEN, 0),
                        new TransporterConsoleView.Marker(8, 0, 1f, 2f, 3f, LandingMarkerColour.RED,
                                LandingMarkerReason.bits(Set.of(LandingMarkerReason.OCCUPIED)))),
                7, base.scan(), List.of(), List.of(), base.involuntary(), List.of(), false, base.path(),
                Optional.empty(), base.deployment(), new TransporterConsoleView.Stations(List.of(
                        new TransporterConsoleView.StationRow("CRADLE STATION", 400, true, true)), List.of(
                                new TransporterConsoleView.StationSite(0, 1, 2, 3, LandingMarkerColour.AMBER, 0)), 0),
                List.of(new TransporterConsoleView.BeaconRow("WORLD", 90, BeaconState.OFFLINE, 0, false, 0)),
                List.of(new TransporterConsoleView.ShipRow(-1, 0, -1, -1, 0, TransporterConsoleView.Relation.OWN,
                        true, Optional.empty())));
    }

    @Test
    @DisplayName("each row a token with a label in words, never a coordinate; each token its row's own key")
    void tokensAndKeys() {
        List<TransporterTargetTokens.Target> targets = TransporterTargetTokens.of(view());
        assertEquals(List.of("ship 1", "marker 1", "marker 2", "station 1", "site 1", "beacon 1"),
                targets.stream().map(TransporterTargetTokens.Target::token).toList());
        assertTrue(targets.get(1).label().contains("MESS HALL") && targets.get(1).label().contains("(chosen)"));
        assertEquals(Optional.of("occupied"), targets.get(2).unavailable());
        assertEquals(Optional.of("offline"), targets.get(5).unavailable());
        for (TransporterTargetTokens.Target target : targets) {
            assertTrue(!target.label().matches(".*\\d+\\.\\d+.*"), "no coordinate in " + target.label());
        }
        assertEquals(OptionalInt.of(TransporterConsoles.BUTTON_SHIP_BASE), TransporterTargetTokens.button(view(),
                "ship 1"));
        assertEquals(OptionalInt.of(TransporterConsoles.BUTTON_MARKER_BASE + 1), TransporterTargetTokens.button(
                view(), "MARKER  2"));
        assertEquals(OptionalInt.of(TransporterConsoles.BUTTON_STATION_BASE), TransporterTargetTokens.button(view(),
                "station 1"));
        assertEquals(OptionalInt.of(TransporterConsoles.BUTTON_STATION_SITE_BASE), TransporterTargetTokens.button(
                view(), "site 1"));
        assertEquals(OptionalInt.of(TransporterConsoles.BUTTON_BEACON_BASE), TransporterTargetTokens.button(view(),
                "beacon 1"));
        for (String nothing : List.of("ship 2", "marker 0", "pad 1", "ship", "ship two", "")) {
            assertEquals(OptionalInt.empty(), TransporterTargetTokens.button(view(), nothing), nothing);
        }
    }
}
