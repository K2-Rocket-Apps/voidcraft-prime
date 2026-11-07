package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TransporterProjectionViewTest {

    private final TransporterProjectionView view = new TransporterProjectionView(11, 4, 9, -2, 22, true,
            new TransporterCameraReport(TransporterHoloMode.CUTAWAY, 1.25f, -0.5f, 3.0f, 2),
            Optional.of(TransportStage.LOCKED));

    @Test
    void viewsAndReportsRoundTripWithinTheirCaps() {
        byte[] bytes = view.encode();
        assertTrue(bytes.length <= TransporterProjectionView.MAX_BYTES, "size " + bytes.length);
        assertEquals(view, TransporterProjectionView.decode(bytes));
        byte[] report = view.camera().encode();
        assertTrue(report.length <= TransporterCameraReport.MAX_BYTES);
        assertEquals(view.camera(), TransporterCameraReport.decode(report));
    }

    @Test
    void anOutsiderIsShownTheConsolesOwnShipSchematicAndNoStage() {
        TransporterProjectionView outsider = view.outsider(11);
        assertEquals(11, outsider.drawnShip());
        assertFalse(outsider.target());
        assertEquals(TransporterHoloMode.TECHNICAL, outsider.camera().mode());
        assertEquals(-1, outsider.camera().deck());
        assertEquals(Optional.empty(), outsider.stage());
    }

    @Test
    void aClientsCameraIsClampedAndMalformedBytesAreRefused() {
        TransporterCameraReport wild = new TransporterCameraReport(TransporterHoloMode.PHYSICAL, 100f, 9f, 500f, -1);
        assertTrue(Math.abs(wild.yaw()) <= Math.PI + 1e-6);
        assertEquals((float) Math.toRadians(85.0), wild.pitch(), 1e-6);
        assertEquals(12f, wild.zoom());
        assertThrows(IllegalArgumentException.class,
                () -> new TransporterCameraReport(TransporterHoloMode.PHYSICAL, Float.NaN, 0, 1, -1));
        byte[] bytes = view.encode();
        assertThrows(IllegalArgumentException.class,
                () -> TransporterProjectionView.decode(Arrays.copyOf(bytes, bytes.length - 2)));
        byte[] longer = Arrays.copyOf(bytes, bytes.length + 1);
        assertThrows(IllegalArgumentException.class, () -> TransporterProjectionView.decode(longer));
        byte[] report = view.camera().encode();
        report[1] = 9;
        assertThrows(IllegalArgumentException.class, () -> TransporterCameraReport.decode(report));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("a projector table travels with the view, outsiders included, within the cap")
    void table() {
        TransporterProjectionView view = new TransporterProjectionView(7, 1, 2, 3, 9, true,
                TransporterCameraReport.DEFAULT, Optional.of(TransportStage.LOCKED),
                Optional.of(new TransporterProjectionView.Table(-4, 15, -23, true)));
        byte[] bytes = view.encode();
        assertTrue(bytes.length <= TransporterProjectionView.MAX_BYTES, "size " + bytes.length);
        assertEquals(view, TransporterProjectionView.decode(bytes));
        assertEquals(view.table(), view.outsider(11).table(), "the table stands in the room for everyone");
        assertEquals(Optional.empty(), TransporterProjectionView.decode(new TransporterProjectionView(7, 1, 2, 3, 9,
                false, TransporterCameraReport.DEFAULT, Optional.empty()).encode()).table());
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("a fault crosses the wire; an outsider is never shown it")
    void fault() {
        TransporterProjectionView view = new TransporterProjectionView(7, 1, 2, 3, 9, true,
                TransporterCameraReport.DEFAULT, Optional.empty(),
                Optional.of(new TransporterProjectionView.Table(-4, 15, -23, true)), true);
        byte[] bytes = view.encode();
        assertTrue(bytes.length <= TransporterProjectionView.MAX_BYTES, "size " + bytes.length);
        assertTrue(TransporterProjectionView.decode(bytes).fault());
        org.junit.jupiter.api.Assertions.assertFalse(view.outsider(11).fault());
    }
}
