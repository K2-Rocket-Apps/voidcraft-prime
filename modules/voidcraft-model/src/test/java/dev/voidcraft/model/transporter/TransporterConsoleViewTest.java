package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code voidcraft:transporter_view}'s wire form (ADR-0152 Amendment 3). */
class TransporterConsoleViewTest {

    private static TransporterConsoleView full() {
        List<TransporterConsoleView.Pad> pads = List.of(
                new TransporterConsoleView.Pad(4, 5, 14, -28, true, 1, true),
                new TransporterConsoleView.Pad(5, 5, 14, -26, false, 0, false));
        return new TransporterConsoleView(true, 3, ComponentGrade.CAPITAL, true, false,
                Optional.of(TransportStage.DEMATERIALIZING), 21, 1000, 420, ThermalAlarmLevel.WARNING, 0, -1, 893, 0,
                -1, pads, Optional.of(TransportFaultCode.NO_PASSENGER), 12, 7, 1, 2, 41, 99_001L,
                List.of("MAIN HALL", "DECK 2 \u2014 COMPARTMENT 3"),
                List.of(new TransporterConsoleView.Marker(7, 0, 4.5f, 14f, -20.5f, LandingMarkerColour.GREEN, 0),
                        new TransporterConsoleView.Marker(8, 1, -3.5f, 10f, 2.5f, LandingMarkerColour.RED,
                                LandingMarkerReason.bits(java.util.EnumSet.of(LandingMarkerReason.OCCUPIED,
                                        LandingMarkerReason.SHIELD))),
                        new TransporterConsoleView.Marker(9, -1, 0.5f, 0f, 0.5f, LandingMarkerColour.GREY, 0)),
                8);
    }

    @Test
    @DisplayName("a view with every pad, room and marker it may carry fits its cap")
    void largestFits() {
        List<TransporterConsoleView.Pad> pads = java.util.Collections.nCopies(TransporterConsoleView.MAX_PADS,
                new TransporterConsoleView.Pad(Long.MAX_VALUE, 1, 2, 3, true, 127, true));
        List<String> rooms = java.util.Collections.nCopies(TransporterConsoleView.MAX_ROOMS,
                "\u2014".repeat(TransporterConsoleView.MAX_ROOM_CHARS));
        List<TransporterConsoleView.Marker> markers = java.util.Collections.nCopies(TransporterConsoleView.MAX_MARKERS,
                new TransporterConsoleView.Marker(1, 15, 1f, 2f, 3f, LandingMarkerColour.AMBER, -1));
        TransporterConsoleView largest = new TransporterConsoleView(true, 3, ComponentGrade.CAPITAL, true, false,
                Optional.of(TransportStage.LOCKED), 1, 1, 1, ThermalAlarmLevel.NOMINAL, 1, 1, 1, 0, 1, pads,
                Optional.of(TransportFaultCode.NO_PASSENGER), 1, 1, 1, 1, 1, 1L, rooms, markers, 1);
        byte[] bytes = largest.encode();
        assertTrue(bytes.length <= TransporterConsoleView.MAX_BYTES, "size " + bytes.length);
        assertEquals(largest, TransporterConsoleView.decode(bytes));
        assertEquals(java.util.EnumSet.of(LandingMarkerReason.OCCUPIED, LandingMarkerReason.SHIELD),
                LandingMarkerReason.of(full().markers().get(1).reasons()));
    }

    @Test
    @DisplayName("every field survives a round trip, and so does the unbound view")
    void roundTrip() {
        assertEquals(full(), TransporterConsoleView.decode(full().encode()));
        assertEquals(TransporterConsoleView.UNBOUND,
                TransporterConsoleView.decode(TransporterConsoleView.UNBOUND.encode()));
        assertTrue(full().encode().length <= TransporterConsoleView.MAX_BYTES);
    }

    @Test
    @DisplayName("a truncated, extended, oversized or other-version payload is refused")
    void refusals() {
        byte[] bytes = full().encode();
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(Arrays.copyOf(bytes, bytes.length - 3)));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        byte[] other = bytes.clone();
        other[0] = (byte) (TransporterConsoleView.VERSION + 1);
        assertThrows(IllegalArgumentException.class, () -> TransporterConsoleView.decode(other));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterConsoleView.decode(new byte[TransporterConsoleView.MAX_BYTES + 1]));
    }

    @Test
    @DisplayName("a view of seventeen pads, or a source index past the list, cannot be built")
    void bounds() {
        List<TransporterConsoleView.Pad> many = java.util.Collections.nCopies(17,
                new TransporterConsoleView.Pad(1, 0, 0, 0, true, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new TransporterConsoleView(true, 1, ComponentGrade.LIGHT,
                true, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, many,
                Optional.empty(), 0, 0, -1, 0, 0, 0, List.of(), List.of(), -1));
        assertThrows(IllegalArgumentException.class, () -> new TransporterConsoleView(true, 1, ComponentGrade.LIGHT,
                true, false, Optional.empty(), -1, 0, 0, ThermalAlarmLevel.NOMINAL, 0, -1, 0, 2, -1, List.of(),
                Optional.empty(), 0, 0, -1, 0, 0, 0, List.of(), List.of(), -1));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("version 4 round-trips, and a full view (inhibitors too) fits its byte cap")
    void versionThree() {
        java.util.List<TransporterConsoleView.Pad> pads = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_PADS; i++) {
            pads.add(new TransporterConsoleView.Pad(100 + i, -29_999_000, 320, 29_999_000, true, 1, true));
        }
        java.util.List<String> rooms = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_ROOMS; i++) {
            rooms.add("D".repeat(TransporterConsoleView.MAX_ROOM_CHARS));
        }
        java.util.List<TransporterConsoleView.Marker> markers = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_MARKERS; i++) {
            markers.add(new TransporterConsoleView.Marker(i, i % rooms.size(), 1.5f, 2f, 3.5f,
                    LandingMarkerColour.AMBER, 7));
        }
        java.util.List<TransporterConsoleView.Track> tracks = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_TRACKS; i++) {
            tracks.add(new TransporterConsoleView.Track(i + 1, "N".repeat(TransporterConsoleView.MAX_NAME_CHARS),
                    3f, 9f, 7f, 40, i % 2 == 0, true, i == 0 ? 812 : -1, i == 0));
        }
        java.util.List<TransporterConsoleView.CrewSignal> crew = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_CREW; i++) {
            crew.add(new TransporterConsoleView.CrewSignal(i + 1, "C".repeat(TransporterConsoleView.MAX_NAME_CHARS),
                    true, 1234, true, true, i == 0, java.util.Optional.of(TransportFaultCode.OUT_OF_RANGE)));
        }
        TransporterConsoleView view = new TransporterConsoleView(true, 9, dev.voidcraft.model.component.ComponentGrade
                .CAPITAL, true, false, java.util.Optional.of(TransportStage.LOCKING), 3, 500, 200,
                dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL, 0, -1, 900, 0, 1, pads,
                java.util.Optional.of(TransportFaultCode.NO_TRACK), 12, 44, 0, 2, 380, 77, rooms, markers, 5,
                new TransporterConsoleView.Scan(44, 120, true, false, true), tracks, crew,
                new TransporterConsoleView.Involuntary(true, 600, 2, 1, 300, 0),
                java.util.Collections.nCopies(TransporterConsoleView.MAX_INHIBITORS,
                        new TransporterConsoleView.InhibitorRow(Long.MAX_VALUE, dev.voidcraft.model.component
                                .ComponentGrade.CAPITAL, InhibitorMode.LOCKDOWN, true, 3)));
        byte[] bytes = view.encode();
        org.junit.jupiter.api.Assertions.assertTrue(bytes.length <= TransporterConsoleView.MAX_BYTES,
                "a full view is " + bytes.length + " bytes");
        org.junit.jupiter.api.Assertions.assertEquals(view, TransporterConsoleView.decode(bytes));
        // And with every later list full too: the stations, their sites, the beacons and the ships (versions 7 to 11).
        java.util.List<TransporterConsoleView.StationSite> sites = new java.util.ArrayList<>();
        for (int i = 0; i < TransporterConsoleView.MAX_STATION_SITES; i++) {
            sites.add(new TransporterConsoleView.StationSite(i, -30_000, 300, 30_000, LandingMarkerColour.AMBER, 7));
        }
        TransporterConsoleView everything = new TransporterConsoleView(view.bound(), view.core(), view.grade(),
                view.online(), view.standby(), view.stage(), view.sequenceTick(), view.capacitorPermille(),
                view.heatPermille(), view.alarm(), view.cooldownTicks(), view.selfCountdownTicks(),
                view.lockPermille(), view.source(), view.destination(), view.pads(), view.lastFault(),
                view.transports(), view.target(), view.targetPad(), view.targetPads(), view.distanceMetres(),
                view.hologramShip(), view.rooms(), view.markers(), view.selectedMarker(), view.scan(), view.tracks(),
                view.crew(), view.involuntary(), view.inhibitors(), true,
                new TransporterConsoleView.ShieldPath(0, true, 3, false, true),
                java.util.Optional.of(new TransporterConsoleView.Attitude(0f, 0.6f, 0f, 0.8f)),
                new TransporterConsoleView.Deployment(true, TransporterConsoleView.DeploymentOffer.SUIT_REQUIRED),
                new TransporterConsoleView.Stations(java.util.Collections.nCopies(TransporterConsoleView.MAX_STATIONS,
                        new TransporterConsoleView.StationRow("S".repeat(TransporterConsoleView.MAX_ROOM_CHARS),
                                Integer.MAX_VALUE, true, true)), sites, 31),
                java.util.Collections.nCopies(TransporterConsoleView.MAX_BEACONS,
                        new TransporterConsoleView.BeaconRow("\u2014".repeat(TransporterConsoleView.MAX_ROOM_CHARS),
                                Integer.MAX_VALUE, BeaconState.LOW_CELL, 1000, true, 127)),
                java.util.Collections.nCopies(TransporterConsoleView.MAX_SHIPS, new TransporterConsoleView.ShipRow(359,
                        360, Integer.MAX_VALUE, 254, 255, TransporterConsoleView.Relation.HOSTILE, true,
                        java.util.Optional.of(TransportFaultCode.NOT_IN_SPACE))));
        byte[] all = everything.encode();
        org.junit.jupiter.api.Assertions.assertTrue(all.length <= TransporterConsoleView.MAX_BYTES,
                "a view with every list full is " + all.length + " bytes");
        org.junit.jupiter.api.Assertions.assertEquals(everything, TransporterConsoleView.decode(all));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.Track(0, "", 0f, 0f, 0f, 0, false, false, -1, false));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.Involuntary(true, 0, 1, 2, 0, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.InhibitorRow(0, dev.voidcraft.model.component.ComponentGrade
                        .STANDARD, InhibitorMode.OFF, false, 0));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("versions 6 and 7 carry the shield path and a contact's attitude")
    void shieldPath() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        TransporterConsoleView.ShieldPath path = new TransporterConsoleView.ShieldPath(0, true, 3, false, true);
        TransporterConsoleView view = new TransporterConsoleView(base.bound(), base.core(), base.grade(),
                base.online(), base.standby(), base.stage(), base.sequenceTick(), base.capacitorPermille(),
                base.heatPermille(), base.alarm(), base.cooldownTicks(), base.selfCountdownTicks(),
                base.lockPermille(), base.source(), base.destination(), base.pads(), base.lastFault(),
                base.transports(), base.target(), base.targetPad(), base.targetPads(), base.distanceMetres(),
                base.hologramShip(), base.rooms(), base.markers(), base.selectedMarker(), base.scan(), base.tracks(),
                base.crew(), base.involuntary(), base.inhibitors(), base.vacuumAcknowledged(), path,
                java.util.Optional.of(new TransporterConsoleView.Attitude(0f, 0.6f, 0f, 0.8f)));
        TransporterConsoleView decoded = TransporterConsoleView.decode(view.encode());
        org.junit.jupiter.api.Assertions.assertEquals(path, decoded.path());
        org.junit.jupiter.api.Assertions.assertEquals(view.attitude(), decoded.attitude(), "version 7's attitude");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Optional.empty(), base.attitude());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.Attitude(0f, 2f, 0f, 0f), "a unit quaternion only");
        org.junit.jupiter.api.Assertions.assertEquals(TransporterConsoleView.ShieldPath.NONE, base.path());
        org.junit.jupiter.api.Assertions.assertFalse(TransporterConsoleView.ShieldPath.NONE.crosses());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.ShieldPath(6, true, -1, true, false));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("versions 8 and 9 carry the space deployment and the STATIONS tab")
    void deploymentAndStations() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        TransporterConsoleView.Deployment deployment = new TransporterConsoleView.Deployment(true,
                TransporterConsoleView.DeploymentOffer.SUIT_REQUIRED);
        TransporterConsoleView.Stations stations = new TransporterConsoleView.Stations(List.of(
                new TransporterConsoleView.StationRow("CRADLE STATION", 412, true, true),
                new TransporterConsoleView.StationRow("WRECK", 1_900, false, false)), List.of(
                        new TransporterConsoleView.StationSite(0, -3, 0, 2, LandingMarkerColour.AMBER,
                                LandingMarkerReason.bits(java.util.Set.of(LandingMarkerReason.VACUUM))),
                        new TransporterConsoleView.StationSite(1, 4, -1, 0, LandingMarkerColour.RED,
                                LandingMarkerReason.bits(java.util.Set.of(LandingMarkerReason.OCCUPIED)))), 1);
        TransporterConsoleView view = new TransporterConsoleView(base.bound(), base.core(), base.grade(),
                base.online(), base.standby(), base.stage(), base.sequenceTick(), base.capacitorPermille(),
                base.heatPermille(), base.alarm(), base.cooldownTicks(), base.selfCountdownTicks(),
                base.lockPermille(), base.source(), base.destination(), base.pads(), base.lastFault(),
                base.transports(), base.target(), base.targetPad(), base.targetPads(), base.distanceMetres(),
                base.hologramShip(), base.rooms(), base.markers(), base.selectedMarker(), base.scan(), base.tracks(),
                base.crew(), base.involuntary(), base.inhibitors(), base.vacuumAcknowledged(), base.path(),
                base.attitude(), deployment, stations);
        TransporterConsoleView decoded = TransporterConsoleView.decode(view.encode());
        org.junit.jupiter.api.Assertions.assertEquals(deployment, decoded.deployment());
        org.junit.jupiter.api.Assertions.assertEquals(stations, decoded.stations());
        org.junit.jupiter.api.Assertions.assertEquals(TransporterConsoleView.Stations.NONE, base.stations());
        org.junit.jupiter.api.Assertions.assertEquals(TransporterConsoleView.Deployment.NONE, base.deployment());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.StationRow("X".repeat(TransporterConsoleView.MAX_ROOM_CHARS + 1), 0,
                        false, false));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("version 10 carries the BEACONS tab, at most five, and refuses a sixth")
    void beacons() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        List<TransporterConsoleView.BeaconRow> rows = List.of(
                new TransporterConsoleView.BeaconRow("BEACON 1", 12, BeaconState.TRANSMITTING, 1000, true, 1),
                new TransporterConsoleView.BeaconRow("BEACON 2", 640, BeaconState.LOW_CELL, 150, false, 0),
                new TransporterConsoleView.BeaconRow("BEACON 3", 900, BeaconState.OFFLINE, 0, false, 0));
        TransporterConsoleView view = withBeacons(base, rows);
        TransporterConsoleView decoded = TransporterConsoleView.decode(view.encode());
        org.junit.jupiter.api.Assertions.assertEquals(rows, decoded.beacons());
        org.junit.jupiter.api.Assertions.assertEquals(List.of(), base.beacons());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> withBeacons(base,
                java.util.Collections.nCopies(TransporterConsoleView.MAX_BEACONS + 1, rows.get(1))));
        TransporterConsoleView most = withBeacons(base, java.util.Collections.nCopies(
                TransporterConsoleView.MAX_BEACONS,
                new TransporterConsoleView.BeaconRow("\u2014".repeat(TransporterConsoleView.MAX_ROOM_CHARS),
                        Integer.MAX_VALUE, BeaconState.DAMAGED, 1000, true, 127)));
        org.junit.jupiter.api.Assertions.assertEquals(most, TransporterConsoleView.decode(most.encode()));
    }

    private static TransporterConsoleView withBeacons(TransporterConsoleView base,
            List<TransporterConsoleView.BeaconRow> rows) {
        return new TransporterConsoleView(base.bound(), base.core(), base.grade(), base.online(), base.standby(),
                base.stage(), base.sequenceTick(), base.capacitorPermille(), base.heatPermille(), base.alarm(),
                base.cooldownTicks(), base.selfCountdownTicks(), base.lockPermille(), base.source(),
                base.destination(), base.pads(), base.lastFault(), base.transports(), base.target(), base.targetPad(),
                base.targetPads(), base.distanceMetres(), base.hologramShip(), base.rooms(), base.markers(),
                base.selectedMarker(), base.scan(), base.tracks(), base.crew(), base.involuntary(), base.inhibitors(),
                base.vacuumAcknowledged(), base.path(), base.attitude(), base.deployment(), base.stations(), rows);
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("version 11 carries the SHIPS tab by bearing and range, eight at most, no key")
    void ships() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        List<TransporterConsoleView.ShipRow> rows = List.of(
                new TransporterConsoleView.ShipRow(-1, 0, -1, -1, 0, TransporterConsoleView.Relation.OWN, false,
                        java.util.Optional.empty()),
                new TransporterConsoleView.ShipRow(45, 0, 320, 1, 16, TransporterConsoleView.Relation.FRIENDLY, true,
                        java.util.Optional.empty()),
                new TransporterConsoleView.ShipRow(135, 90, -1, 0, 4, TransporterConsoleView.Relation.HOSTILE, false,
                        java.util.Optional.of(TransportFaultCode.NOT_AUTHORIZED)));
        TransporterConsoleView view = new TransporterConsoleView(base.bound(), base.core(), base.grade(),
                base.online(), base.standby(), base.stage(), base.sequenceTick(), base.capacitorPermille(),
                base.heatPermille(), base.alarm(), base.cooldownTicks(), base.selfCountdownTicks(),
                base.lockPermille(), base.source(), base.destination(), base.pads(), base.lastFault(),
                base.transports(), base.target(), base.targetPad(), base.targetPads(), base.distanceMetres(),
                base.hologramShip(), base.rooms(), base.markers(), base.selectedMarker(), base.scan(), base.tracks(),
                base.crew(), base.involuntary(), base.inhibitors(), base.vacuumAcknowledged(), base.path(),
                base.attitude(), base.deployment(), base.stations(), base.beacons(), rows);
        org.junit.jupiter.api.Assertions.assertEquals(rows, TransporterConsoleView.decode(view.encode()).ships());
        org.junit.jupiter.api.Assertions.assertEquals(List.of(), base.ships());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.ShipRow(360, 0, 0, -1, 0, TransporterConsoleView.Relation.OWN, false,
                        java.util.Optional.empty()), "a bearing is 0 to 359");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TransporterConsoleView.ShipRow(0, 90, -1, 4, 4, TransporterConsoleView.Relation.OWN, false,
                        java.util.Optional.empty()), "a band within its scale");
        org.junit.jupiter.api.Assertions.assertEquals(11, TransporterConsoleView.VERSION);
    }
}
