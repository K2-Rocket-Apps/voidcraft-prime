package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorDocks;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Plan 3.2 must not cost a crew strength: N beams on one hull pull, at most, N times what one pulls, as they did before
 * the beams shared the load (before 6aeecfe7f each beam was clamped on its own). On a light hull each standard beam
 * is held to the acceleration cap, 20 m/s² × the lighter hull's 20 t = 400 kN, so the group's is N × 400 kN; on two
 * 2,000 t hulls each beam's own 1.5 MN binds, and the group's is N × 1.5 MN. Both hulls are anchored, so only the
 * beams' own caps decide the pull: the target is put past the rest point and the load each beam takes up (ADR-0072
 * D13) winds up to the group's cap. The pull is the most the tractor's ledger ever published on the target.
 */
class TractorGroupPullTest {

    private static final double HEAVY_KG = 2_000_000.0;
    private static final double HEAVY_INERTIA = 1e9;
    private static final double LIGHT_BEAM = TractorBehaviour.DEFAULT.maxAccelerationMetresPerSecondSquared()
            * TractorWorld.SOURCE_MASS;
    private static final double HEAVY_BEAM = TractorTuning.STANDARD.maxForceNewtons();
    /** The extra emitters, beside the fixture's at (4, 1, 2): the plate's +X edge, all pointing +X. */
    private static final List<BlockCell> MORE = List.of(new BlockCell(4, 0, 0), new BlockCell(4, 0, 1),
            new BlockCell(4, 0, 2), new BlockCell(4, 0, 3), new BlockCell(4, 0, 4));

    @ParameterizedTest(name = "{0} beam(s), {1}, {2}")
    @CsvSource({
        "1, light, HOLD", "2, light, HOLD", "3, light, HOLD", "6, light, HOLD",
        "2, light, TOW", "2, light, PUSH", "1, light, DOCK", "2, light, DOCK",
        "1, heavy, HOLD", "2, heavy, HOLD", "3, heavy, HOLD", "6, heavy, HOLD"
    })
    @DisplayName("N beams on one hull pull N times one beam's cap, on a light hull as on a heavy one")
    void nBeamsPullNTimesOne(int beams, String hull, TractorMode mode) {
        boolean heavy = hull.equals("heavy");
        double pull = pull(beams, heavy, mode);
        double expected = beams * (heavy ? HEAVY_BEAM : LIGHT_BEAM);
        System.out.printf("PULL %d beam(s) %s %s: %.0f kN (N x one beam's cap: %.0f kN)%n", beams, hull, mode,
                pull / 1000.0, expected / 1000.0);
        assertEquals(expected, pull, 0.03 * expected,
                beams + " beams on the " + hull + " hull in " + mode + " pulled " + pull + " N");
    }

    /** The most the ledger published on the target while {@code beams} beams held her in {@code mode}. */
    static double pull(int beams, boolean heavy, TractorMode mode) {
        TractorWorld rig = new TractorWorld();
        if (heavy) {
            heavy(rig, rig.source, new ModelPoint(2.5, 0.5, 2.5));
            heavy(rig, rig.target, new ModelPoint(2.5, 1.0, 2.5));
        }
        rig.world.anchor(rig.source);
        rig.world.anchor(rig.target);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        if (mode == TractorMode.DOCK) {
            rig.tractors.useDocks((source, emitterCell, target) -> TractorDocks.Resolution.of(
                    new TractorDocks.DockPoint("Test bay", new ModelPoint(4.5 + 14.0, 1.5, 2.5),
                            new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelPoint(2.5, 1.0, 2.5),
                            new ModelVector(1, 0, 0), new ModelVector(0, 1, 0))));
        }
        List<ComponentKey> keys = new ArrayList<>();
        keys.add(rig.emitter);
        for (int index = 0; index < beams - 1; index++) {
            keys.add(rig.installEmitter(rig.source, MORE.get(index), TractorWorld.PLUS_X));
        }
        TractorMode first = mode == TractorMode.DOCK ? TractorMode.HOLD : mode;
        for (ComponentKey key : keys) {
            int heard = rig.events.size();
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), key, first,
                    TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick()).isApplied());
            rig.settle(key, heard);
        }
        assertEquals(beams, rig.tractors.linkCount(), "every beam holds her: " + rig.events);
        if (mode == TractorMode.DOCK) {
            for (ComponentKey key : keys) {
                assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), key,
                        TractorMode.DOCK, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(),
                        rig.world.tick()).isApplied(), "sent to the dock");
            }
        }
        if (mode != TractorMode.PUSH) {
            // Past the rest point, by less than one beam's spring could ask of its cap before the shares (so no
            // beam strains, then or now): the load taken up winds up to the cap.
            rig.world.reposition(rig.target, new WorldPoint(30 + (heavy ? 1.4 : 20.0), 100, 0), Rotation.IDENTITY);
        }
        double most = 0.0;
        int since = 0;
        for (int tick = 0; tick < 8_000 && rig.tractors.linkCount() > 0 && since < 1_000; tick++) {
            rig.tick();
            Optional<ExternalWrenchSource.ExternalWrench> on =
                    rig.tractors.ledger().externalWrench(rig.handle(rig.target), rig.world.tick());
            double now = on.isPresent() && on.get().tick().equals(rig.world.tick())
                    ? on.get().wrench().forceNewtons().length() : 0.0;
            if (now > most * (1.0 + 1e-6)) {
                most = now;
                since = 0;
            } else {
                since++;
            }
        }
        return most;
    }

    private static void heavy(TractorWorld rig, ShipKey ship, ModelPoint centre) {
        rig.world.setMass(ship, new MassProperties(HEAVY_KG, centre));
        rig.world.setMomentOfInertia(ship, new InertiaTensor(
                HEAVY_INERTIA, 0, 0, 0, HEAVY_INERTIA, 0, 0, 0, HEAVY_INERTIA));
    }
}
