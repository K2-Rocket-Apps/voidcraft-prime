package dev.voidcraft.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0194: what the map's words say of a lane only one drive flies, and of a route refused for it. */
class NavTextLaneDriveTest {

    @Test
    void aLaneOnlyTranswarpFliesSaysSo() {
        assertEquals("Transwarp only", NavText.laneDrive(new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false,
                Optional.of(Warp.Kind.TRANSWARP))));
        assertEquals("Riptide only", NavText.laneDrive(new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false,
                Optional.of(Warp.Kind.RIPTIDE))));
        assertEquals("", NavText.laneDrive(new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false)));
    }

    @Test
    void aRouteRefusedForItNamesTheCore() {
        assertEquals("no route: the way there is a Transwarp lane, and she has no working Transwarp core",
                NavText.fault(RouteFault.NEEDS_TRANSWARP));
    }
}
