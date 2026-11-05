package dev.voidcraft.application.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransportProjectionAudienceTest {

    private static final ShipKey HOME = new ShipKey(1);
    private static final ShipKey ALLY = new ShipKey(2);
    private static final ShipKey ENEMY = new ShipKey(3);
    private final UUID operator = new UUID(0, 1);
    private final TransportProjectionAudience audience = new TransportProjectionAudience(
            (from, to) -> !from.equals(ENEMY) && !to.equals(ENEMY));

    @Test
    void theOperatorTheCrewAndAlliesAreEntitledAndABoarderIsNot() {
        UUID other = new UUID(0, 2);
        assertEquals(TransportProjectionAudience.Role.OPERATOR,
                audience.roleOf(operator, Optional.of(operator), HOME, Optional.empty()));
        assertEquals(TransportProjectionAudience.Role.CREW,
                audience.roleOf(other, Optional.of(operator), HOME, Optional.of(HOME)));
        assertEquals(TransportProjectionAudience.Role.CREW,
                audience.roleOf(other, Optional.of(operator), HOME, Optional.of(ALLY)));
        assertEquals(TransportProjectionAudience.Role.OUTSIDER,
                audience.roleOf(other, Optional.of(operator), HOME, Optional.of(ENEMY)));
        assertEquals(TransportProjectionAudience.Role.OUTSIDER,
                audience.roleOf(other, Optional.of(operator), HOME, Optional.empty()), "aboard nothing");
    }

    @Test
    void aHostileObserverIsSentOwnShipOnly() {
        TransporterProjectionView full = new TransporterProjectionView(10, 1, 2, 3, 30, true,
                new TransporterCameraReport(TransporterHoloMode.CUTAWAY, 2f, 0.3f, 4f, 3),
                Optional.of(TransportStage.ENERGIZING));
        TransporterProjectionView sent = TransportProjectionAudience.viewFor(
                TransportProjectionAudience.Role.OUTSIDER, full, 10);
        assertEquals(10, sent.drawnShip(), "the console's own ship, not the target");
        assertFalse(sent.target());
        assertEquals(TransporterHoloMode.TECHNICAL, sent.camera().mode());
        assertEquals(Optional.empty(), sent.stage());
        assertEquals(full, TransportProjectionAudience.viewFor(TransportProjectionAudience.Role.CREW, full, 10));
    }
}
