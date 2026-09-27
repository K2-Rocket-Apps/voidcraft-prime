package dev.voidcraft.contract.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0065's wire format: the Tactical seat's own report, embedded, and nothing more. */
class TacticalPictureCodecTest {

    private final TacticalPictureCodec codec = new TacticalPictureCodec();

    @Test
    @DisplayName("a manned picture round-trips, and is the seat's report without the point-defense readout")
    void roundTrip() {
        ScienceProjection seat = new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(), InterferenceBand.MODERATE, PointDefenseProjection.from(new PointDefenseModeCounts(0, 2, 1)));
        TacticalPictureProjection picture = TacticalPictureProjection.of(seat);
        assertTrue(picture.manned());
        assertTrue(picture.picture().pointDefense().isEmpty());
        assertEquals(InterferenceBand.MODERATE, picture.picture().interference());
        assertEquals(picture, codec.decode(codec.encode(picture)));
        assertEquals(TacticalPictureProjection.UNMANNED,
                codec.decode(codec.encode(TacticalPictureProjection.UNMANNED)));
    }

    @Test
    @DisplayName("an unmanned bridge cannot carry a picture, and no picture carries point defense")
    void invariants() {
        ScienceProjection jammed = new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(), InterferenceBand.LIGHT, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> new TacticalPictureProjection(false, jammed));
        ScienceProjection armed = new ScienceProjection(KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(), InterferenceBand.NONE, PointDefenseProjection.from(new PointDefenseModeCounts(1, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> new TacticalPictureProjection(true, armed));
        assertFalse(TacticalPictureProjection.UNMANNED.manned());
    }

    @Test
    @DisplayName("decoding is strict: wrong version, truncation and trailing bytes are refused")
    void strictDecoding() {
        byte[] good = codec.encode(TacticalPictureProjection.UNMANNED);
        byte[] versioned = good.clone();
        versioned[3] = 9;
        assertThrows(MalformedScienceProjectionException.class, () -> codec.decode(versioned));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(MalformedScienceProjectionException.class,
                () -> codec.decode(Arrays.copyOf(good, good.length + 1)));
    }
}
