package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class HoloPickingTest {

    @Test
    void aRayTakesTheNearestBoxItHitsAndMissesWhatIsBehindOrBeside() {
        HoloPicking.Box far = new HoloPicking.Box(0, 0, 10, 1, 1, 11);
        HoloPicking.Box near = new HoloPicking.Box(0, 0, 4, 1, 1, 5);
        HoloPicking.Box beside = new HoloPicking.Box(5, 0, 2, 6, 1, 3);
        double[] origin = {0.5, 0.5, 0};
        double[] forward = {0, 0, 1};
        assertEquals(OptionalInt.of(1), HoloPicking.nearest(origin, forward, List.of(far, near, beside)));
        assertEquals(4.0, HoloPicking.hit(origin, forward, near), 1e-12);
        assertEquals(OptionalInt.empty(), HoloPicking.nearest(origin, new double[] {0, 0, -1}, List.of(far, near)),
                "boxes behind the eye are not hit");
        assertEquals(0.0, HoloPicking.hit(new double[] {0.5, 0.5, 4.5}, forward, near), 1e-12, "from inside");
    }

    @Test
    void aClickTakesTheNearestMarkerUnderItAndNothingOutsideItsReach() {
        List<HoloPicking.Projected> markers = List.of(new HoloPicking.Projected(100, 100, 0.5),
                new HoloPicking.Projected(102, 101, 0.1), new HoloPicking.Projected(200, 200, -0.5));
        assertEquals(OptionalInt.of(1), HoloPicking.marker(101, 100, markers), "the one nearer the eye");
        assertEquals(OptionalInt.empty(), HoloPicking.marker(150, 150, markers));
        assertEquals(OptionalInt.of(2), HoloPicking.marker(204, 204, markers));
    }

    private static dev.voidcraft.model.transporter.TransporterConsoleView.ShipRow row(int bearing, int span,
            dev.voidcraft.model.transporter.TransporterConsoleView.Relation relation) {
        return new dev.voidcraft.model.transporter.TransporterConsoleView.ShipRow(bearing, span, -1, 3, 16, relation,
                false, java.util.Optional.empty());
    }

    @Test
    void aRingContactIsTheShipsRowOnItsBearing() {
        var own = dev.voidcraft.model.transporter.TransporterConsoleView.Relation.OWN;
        var friendly = dev.voidcraft.model.transporter.TransporterConsoleView.Relation.FRIENDLY;
        var hostile = dev.voidcraft.model.transporter.TransporterConsoleView.Relation.HOSTILE;
        List<dev.voidcraft.model.transporter.TransporterConsoleView.ShipRow> rows = List.of(row(-1, 0, own),
                row(180, 0, friendly), row(90, 30, hostile), row(357, 0, friendly));
        assertEquals(OptionalInt.of(1), HoloPicking.shipRow(182, 0, rows), "within five degrees");
        assertEquals(OptionalInt.of(2), HoloPicking.shipRow(103, 0, rows), "within the row's own sector");
        assertEquals(OptionalInt.of(3), HoloPicking.shipRow(2, 0, rows), "across north");
        assertEquals(OptionalInt.empty(), HoloPicking.shipRow(270, 0, rows), "no ship on that bearing");
        assertEquals(OptionalInt.empty(), HoloPicking.shipRow(0, 0, List.of(row(-1, 0, own))),
                "her own ship is never a ring contact");
        // Two ships near one bearing: the nearer bearing wins, then the earlier (nearer) row.
        assertEquals(OptionalInt.of(1), HoloPicking.shipRow(181, 0, List.of(row(-1, 0, own), row(180, 0, friendly),
                row(183, 0, hostile))));
        assertEquals(OptionalInt.of(1), HoloPicking.shipRow(180, 0, List.of(row(-1, 0, own), row(180, 0, friendly),
                row(180, 0, hostile))));
    }
}
