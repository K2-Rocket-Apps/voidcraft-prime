package dev.voidcraft.contract.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.SecurityLevel;
import dev.voidcraft.model.navigation.StaleReason;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.station.CommandPayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D7: the Helm map's bytes are bounded, strict and exact. */
class NavMapCodecTest {

    private static NavMapView.Place place(String path, int nameLength) {
        String name = ("N" + path).repeat(8).substring(0, nameLength);
        return new NavMapView.Place(new CelestialKey("voidcraft", path), DestinationTier.BODY, name,
                ChartLevel.SURVEYED);
    }

    /** A view with every list at its cap and realistic key and name lengths: the budget's worst case. */
    static NavMapView full() {
        List<NavMapView.Place> crumbs = new ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_BREADCRUMB; i++) {
            crumbs.add(place("orion_arm/crumb" + i, 24));
        }
        List<NavMapView.MapNode> children = new ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_CHILDREN; i++) {
            children.add(new NavMapView.MapNode(place("sol/body_number_" + i, 24), new NavMapView.MapPoint(i, -i),
                    i, Optional.of(CubeFace.NEG_X), true, 2, 1, Optional.of(SecurityLevel.CONTESTED)));
        }
        List<NavMapView.MapLane> lanes = new ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_LANES; i++) {
            lanes.add(new NavMapView.MapLane(i % 39, i % 39 + 1, ChartLevel.CHARTED, i % 2 == 0,
                    i % 3 == 0 ? Optional.of(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP) : Optional.empty()));
        }
        List<NavMapView.Leg> legs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            legs.add(new NavMapView.Leg(place("sol/leg_end_" + i, 24), LegMode.WARP,
                    DistanceFrame.CELESTIAL_METRES, 1e16, 300, true, 1, 1));
        }
        List<DisclosedFeature> features = new ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_FEATURES; i++) {
            features.add(i % 2 == 0 ? DisclosedFeature.known(FeatureCategory.OBSTACLE, "debris field " + i, 3, true)
                    : DisclosedFeature.suspected(FeatureCategory.ANOMALY));
        }
        NavMapView.Selection selection = new NavMapView.Selection(place("sol/selected", 24), features,
                KnowledgeState.KNOWN, Optional.of(SecurityLevel.HOSTILE), KnowledgeState.KNOWN,
                Optional.of("Vael Remnant"), true, List.of(
                        new NavMapView.RouteOption(RoutePreference.FASTEST, Optional.empty(), legs, 2400,
                                OptionalDouble.of(4e10), true, 77L),
                        new NavMapView.RouteOption(RoutePreference.SAFEST, Optional.empty(), legs, 2600,
                                OptionalDouble.empty(), true, 78L)));
        return new NavMapView(9, 4, place("sol", 3), NavMapView.Frame.SPACE, 100_000, crumbs, children, 1, 3,
                Optional.of(new NavMapView.MapPoint(5, 6)), Optional.of(place("sol/earth", 5)), lanes,
                Optional.of(selection), Optional.of(new NavMapView.Confirmed(place("sol/selected", 24),
                        RoutePreference.SAFEST, PlanStatus.STALE, StaleReason.LANE_MISSING, legs, 2600, 78L)),
                contacts(), markers(), warpTraces());
    }

    /** The star map's warp layer: a full view's traces, every kind, at the cap. */
    private static java.util.List<NavMapView.MapWarpTrace> warpTraces() {
        java.util.List<NavMapView.MapWarpTrace> traces = new java.util.ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_WARP; i++) {
            traces.add(new NavMapView.MapWarpTrace(new NavMapView.MapPoint(2e9 - i, -i),
                    NavMapView.WarpTraceKind.values()[i % NavMapView.WarpTraceKind.values().length], i * 600,
                    dev.voidcraft.model.component.ComponentGrade.values()[i % 5],
                    i % 4 == 0 ? Optional.empty() : Optional.of(dev.voidcraft.model.warp.Warp.Kind.values()[i % 3]),
                    i % 3 == 0 ? -1 : i % NavMapView.MAX_LANES));
        }
        return traces;
    }

    /** Issue #43: a full view's overboard markers, at the cap, with the longest labels. */
    private static java.util.List<NavMapView.MapMarker> markers() {
        java.util.List<NavMapView.MapMarker> markers = new java.util.ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_MARKERS; i++) {
            markers.add(new NavMapView.MapMarker(new NavMapView.MapPoint(i * 1e15, -i * 1e15),
                    "\u00e9".repeat(NavMapView.MAX_MARKER_LABEL)));
        }
        return markers;
    }

    /** Issue #43: a full view's contacts, every relation, at the cap. */
    private static java.util.List<NavMapView.MapContact> contacts() {
        java.util.List<NavMapView.MapContact> contacts = new java.util.ArrayList<>();
        for (int i = 0; i < NavMapView.MAX_CONTACTS; i++) {
            contacts.add(new NavMapView.MapContact(new NavMapView.MapPoint(-1e9 + i, 3e8 - i),
                    NavMapView.ContactRelation.values()[i % NavMapView.ContactRelation.values().length]));
        }
        return contacts;
    }

    @Test
    @DisplayName("ADR-0194: version 4 carries the drive a lane needs; a lane that needs Warp is refused")
    void laneDriveRoundTrips() {
        assertEquals(4, NavMapCodec.WIRE_VERSION);
        NavMapView view = full();
        assertEquals(view.lanes(), NavMapCodec.decodeView(NavMapCodec.encodeView(view)).lanes());
        assertTrue(view.lanes().stream().anyMatch(lane -> lane.requiredDrive().isPresent()));
        assertEquals(Optional.empty(), new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false).requiredDrive());
        assertThrows(IllegalArgumentException.class, () -> new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false,
                Optional.of(dev.voidcraft.model.warp.Warp.Kind.NORMAL)));
    }

    @Test
    @DisplayName("the warp layer crosses the wire; a trace's age and lane are bounded")
    void warpTracesRoundTripAndAreBounded() {
        NavMapView view = full();
        assertEquals(NavMapView.MAX_WARP, NavMapCodec.decodeView(NavMapCodec.encodeView(view)).warp().size());
        assertThrows(IllegalArgumentException.class, () -> new NavMapView.MapWarpTrace(new NavMapView.MapPoint(0, 0),
                NavMapView.WarpTraceKind.FIELD, -1, dev.voidcraft.model.component.ComponentGrade.LIGHT,
                Optional.empty(), -1));
        assertThrows(IllegalArgumentException.class, () -> new NavMapView.MapWarpTrace(new NavMapView.MapPoint(0, 0),
                NavMapView.WarpTraceKind.FIELD, 0, dev.voidcraft.model.component.ComponentGrade.LIGHT,
                Optional.empty(), NavMapView.MAX_LANES));
    }

    @Test
    @DisplayName("a view at every cap round-trips exactly and fits the per-seat budget")
    void roundTripAtTheCaps() {
        NavMapView view = full();
        byte[] bytes = NavMapCodec.encodeView(view);
        assertTrue(bytes.length <= NavMapCodec.MAX_VIEW_BYTES, "worst realistic view is " + bytes.length + " bytes");
        System.out.println("issue-42-wire fullViewBytes=" + bytes.length + " trimmedBytes="
                + NavMapCodec.encodeView(view.withoutLegs()).length + " cap=" + NavMapCodec.MAX_VIEW_BYTES);
        assertEquals(view, NavMapCodec.decodeView(bytes));
    }

    @Test
    @DisplayName("requests and route orders round-trip; trailing bytes, bad enums and versions are refused")
    void strict() {
        NavMapRequest request = new NavMapRequest(Optional.of(new CelestialKey("voidcraft", "sol")),
                Optional.of(new CelestialKey("voidcraft", "sol/earth")), 3);
        assertEquals(request, NavMapCodec.decodeRequest(NavMapCodec.encodeRequest(request)));
        CommandPayload.RoutePayload order = new CommandPayload.RoutePayload(
                Optional.of(new CelestialKey("voidcraft", "barnard")), RoutePreference.SAFEST, 4, -99L);
        assertEquals(order, NavMapCodec.decodeOrder(NavMapCodec.encodeOrder(order)));
        byte[] bytes = NavMapCodec.encodeRequest(request);
        byte[] longer = Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(IllegalArgumentException.class, () -> NavMapCodec.decodeRequest(longer));
        byte[] version = bytes.clone();
        version[0] = (byte) (NavMapCodec.WIRE_VERSION + 1);
        assertThrows(IllegalArgumentException.class, () -> NavMapCodec.decodeRequest(version));
        byte[] orderBytes = NavMapCodec.encodeOrder(order);
        int preference = orderBytes.length - 17;
        orderBytes[preference] = 9;
        assertThrows(IllegalArgumentException.class, () -> NavMapCodec.decodeOrder(orderBytes));
        assertThrows(IllegalArgumentException.class, () -> NavMapCodec.decodeView(new byte[NavMapCodec
                .MAX_VIEW_BYTES + 1]));
    }

    @Test
    @DisplayName("ten thousand random corruptions of a view never decode to anything but a valid view or a refusal")
    void fuzz() {
        byte[] good = NavMapCodec.encodeView(full());
        Random random = new Random(42);
        int refused = 0;
        for (int i = 0; i < 10_000; i++) {
            byte[] bad = good.clone();
            int flips = 1 + random.nextInt(4);
            for (int f = 0; f < flips; f++) {
                bad[random.nextInt(bad.length)] = (byte) random.nextInt(256);
            }
            byte[] cut = random.nextInt(4) == 0 ? Arrays.copyOf(bad, random.nextInt(bad.length)) : bad;
            try {
                NavMapView decoded = NavMapCodec.decodeView(cut);
                assertEquals(decoded, NavMapCodec.decodeView(NavMapCodec.encodeView(decoded)));
            } catch (IllegalArgumentException expected) {
                refused++;
            }
        }
        assertTrue(refused > 0);
    }
}
