package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ImpactReportTest {

    private static final EpisodeId EPISODE = new EpisodeId(new DimensionKey("minecraft", "overworld"), new ShipKey(1),
            Optional.empty(), 1, 1, 1, new dev.voidcraft.model.space.BlockCell(0, 0, 0));

    @Test
    void theSideIsTheFaceTheBlowCameThroughOnHerOwnAxes() {
        assertEquals(Optional.of(ShieldRegion.FORWARD), ImpactReport.side(new ModelVector(0.2, 0.1, 3)));
        assertEquals(Optional.of(ShieldRegion.AFT), ImpactReport.side(new ModelVector(0, 0, -1)));
        assertEquals(Optional.of(ShieldRegion.PORT), ImpactReport.side(new ModelVector(1, 0, 0.5)));
        assertEquals(Optional.of(ShieldRegion.STARBOARD), ImpactReport.side(new ModelVector(-1, 0.2, 0)));
        assertEquals(Optional.of(ShieldRegion.DORSAL), ImpactReport.side(new ModelVector(0, 2, 0)));
        assertEquals(Optional.of(ShieldRegion.VENTRAL), ImpactReport.side(new ModelVector(0.3, -1, 0.3)));
        // An edge is broken as the shield faces break it: forward before port.
        assertEquals(Optional.of(ShieldRegion.FORWARD), ImpactReport.side(new ModelVector(1, 0, 1)));
        assertTrue(ImpactReport.side(new ModelVector(0, 0, 0)).isEmpty());
    }

    @Test
    void theWordsAreTheHelmsAnswer() {
        assertEquals("IMPACT: STBD HULL 12.4 m/s", new ImpactReport(new ShipKey(1), EPISODE, ShieldRegion.STARBOARD,
                ImpactReport.Layer.HULL, false, 12.36, 10, 2, 5).words());
        assertEquals("SCRAPE: VENTRAL HULL 29.9 m/s", new ImpactReport(new ShipKey(1), EPISODE,
                ShieldRegion.VENTRAL, ImpactReport.Layer.HULL, true, 29.94, 10, 0, 5).words());
        assertThrows(IllegalArgumentException.class, () -> new ImpactReport(new ShipKey(1), EPISODE,
                ShieldRegion.AFT, ImpactReport.Layer.HULL, false, -1, 0, 0, 0));
    }
}
