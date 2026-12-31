package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteCodec;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouette;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.CommandDomain;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HullSilhouetteMarkersTest {

    private final HullSilhouetteCodec codec = new HullSilhouetteCodec();
    private final HullSilhouetteService.Shells built = new HullSilhouetteService.Shells(1L, 0L, 1L,
            new HullSilhouette(8, 5, 16, new BitSet()), new HullSilhouette(16, 9, 32, new BitSet()),
            BlockRegion.between(new BlockCell(1000, -21, 50), new BlockCell(1031, -5, 113)));

    private ContactProjection report(ScanTier tier, List<DisclosedField> fields) {
        return new ContactProjection(new ContactToken(4L), ContactState.TRACKED, tier, Confidence.FULL, 0,
                Provenance.OWN_SENSORS, Set.of(CommandDomain.SENSORS), fields);
    }

    @Test
    void anOffsetGridPlacesOnlyDisclosedCellsAtTheirCentresEvenWhenCoarsened() {
        ContactProjection report = report(ScanTier.DEEP, List.of(
                new DisclosedField(KnowledgeField.SUBSYSTEM_CELLS, new DisclosedValue.Vector(1000, -21, 113, 1)),
                new DisclosedField(KnowledgeField.SUBSYSTEM_CELLS, new DisclosedValue.Vector(999, -21, 113, 1))));
        for (int resolution : List.of(32, 16)) {
            HullSilhouetteProjection sent = HullSilhouetteReplicator.projectionOf(report, built, resolution);
            HullSilhouetteProjection back = codec.decode(codec.encode(sent));
            HullSilhouetteProjection.Marker p = back.marker(1000, -21, 113).orElseThrow();
            assertEquals(-15.5 / 32, p.x(), 1e-5);
            assertEquals((resolution == 32 ? -8.5 : -9.5) / 32, p.y(), 1e-5);
            assertEquals(31.5 / 32, p.z(), 1e-5);
            assertTrue(back.marker(999, -21, 113).isEmpty(), "stale cell outside the measured hull");
            assertTrue(back.marker(1001, -21, 113).isEmpty(), "unreported neighbour");
        }
    }

    @Test
    void noCellsMeansNoMarkersRegardlessOfShellOrTier() {
        for (ScanTier tier : List.of(ScanTier.BETTER, ScanTier.DEEP)) {
            HullSilhouetteProjection sent = HullSilhouetteReplicator.projectionOf(report(tier, List.of()), built, 16);
            assertTrue(sent.markers().isEmpty());
            assertEquals(1, codec.encode(sent)[3], "no change to a marker-free shell");
        }
    }
}
