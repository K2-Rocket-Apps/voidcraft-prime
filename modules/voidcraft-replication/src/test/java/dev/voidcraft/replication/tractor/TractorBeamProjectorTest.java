package dev.voidcraft.replication.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamProjectorTest {

    static final ShipKey TARGET = new ShipKey(21L);

    /** An emitter at {@code (x, 1, 3)}, holding {@link #TARGET} when {@code mode} is present. */
    static TractorViews.Emitter emitter(long key, int x, Optional<TractorMode> mode, double strain) {
        Optional<TractorViews.Link> link = mode.map(held -> new TractorViews.Link(
                key * 100L, TARGET, new BlockCell(0, 2, -4), held, 20.0, 20.5, strain, 10.0, 1.5e6,
                new WorldVector(1.0e5, 0.0, 0.0), WorldVector.ZERO, Wrench.ZERO, Wrench.ZERO, 40L,
                Optional.empty()));
        return new TractorViews.Emitter(
                new ComponentKey(key), new BlockCell(x, 1, 3), new ModelVector(0.0, 0.0, 1.0),
                ComponentOperatingState.OPERATIONAL, 1000, "standard", 1000, 12.0, false,
                ThermalAlarmLevel.NOMINAL, Optional.empty(), Optional.empty(), 140_000, 140_000, link,
                Optional.of(TractorFaultCode.OVERSTRAINED), 3L);
    }

    @Test
    @DisplayName("only latched emitters are projected, at their cell centres, with the strain as a band")
    void projectsHeldLinksOnly() {
        List<TractorBeamVisual> beams = TractorBeamProjector.project(List.of(
                emitter(1L, 0, Optional.of(TractorMode.PULL), 1.0),
                emitter(2L, 2, Optional.empty(), 0.0),
                emitter(3L, 4, Optional.of(TractorMode.HOLD), 9.0)));

        assertEquals(2, beams.size(), "an idle emitter must not disclose the hull's emitter layout");
        TractorBeamVisual pull = beams.get(0);
        assertEquals(new ComponentKey(1L), pull.emitterKey());
        assertEquals(new ModelPoint(0.5, 1.5, 3.5), pull.emitter());
        assertEquals(TARGET, pull.target());
        assertEquals(new ModelPoint(0.5, 2.5, -3.5), pull.attachment());
        assertEquals(TractorMode.PULL, pull.mode());
        assertEquals(0, pull.strainBand(), "10% of the limit is the easy band");
        assertEquals(TractorBeamPhase.HELD, pull.phase());
        assertEquals(3, beams.get(1).strainBand(), "90% of the limit is the near-breaking band");
    }

    @Test
    @DisplayName("a ship's beams are capped at the packet's twelve (tractor v2)")
    void capsPerShip() {
        List<TractorViews.Emitter> emitters = new ArrayList<>();
        for (int index = 0; index < TractorWire.MAX_BEAMS_PER_SHIP + 3; index++) {
            emitters.add(emitter(index + 1L, index, Optional.of(TractorMode.HOLD), 0.0));
        }

        List<TractorBeamVisual> beams = TractorBeamProjector.project(emitters);

        assertEquals(TractorWire.MAX_BEAMS_PER_SHIP, beams.size());
        assertEquals(new ComponentKey(1L), beams.get(0).emitterKey(), "emitter order is kept");
    }

    @Test
    @DisplayName("the wire sample drops the ShipKey and the component key and carries the engine id")
    void toSampleDropsServerKeys() {
        TractorBeamVisual visual = TractorBeamProjector.project(
                List.of(emitter(1L, 0, Optional.of(TractorMode.PUSH), 5.0))).get(0);

        var sample = visual.toSample(9_001L);

        assertEquals(9_001L, sample.targetId());
        assertEquals(visual.emitter(), sample.emitter());
        assertEquals(visual.attachment(), sample.attachment());
        assertEquals(TractorMode.PUSH, sample.mode());
        assertEquals(2, sample.strainBand());
        assertTrue(sample.sameBeam(visual.toSample(9_001L)));
        assertFalse(sample.sameBeam(visual.toSample(9_002L)), "another hull is another beam");
    }
}
