package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #1055: the environment's energy is spent against the ship's real faces, not a configured block. */
class EnvironmentLoadTest {

    private static final EnvironmentTuning TUNING = EnvironmentTuning.defaults();

    /** A box hull whose every ray met plating of the given armour. */
    private static HullFaces box(int width, int height, int length) {
        java.util.EnumMap<ShieldRegion, HullFaces.Face> faces = new java.util.EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            int cells = switch (region) {
                case FORWARD, AFT -> width * height;
                case PORT, STARBOARD -> length * height;
                case DORSAL, VENTRAL -> width * length;
            };
            List<HullFaces.Patch> patches = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                patches.add(new HullFaces.Patch(new BlockCell(i, 0, 0), 12, 400));
            }
            faces.put(region, new HullFaces.Face(cells, 9, patches));
        }
        return new HullFaces(faces, 1L);
    }

    @Test
    @DisplayName("turning the ship moves the load from one face to another")
    void rotationMovesTheLoad() {
        Map<ShieldRegion, Double> bow = FaceExposure.weights(Optional.of(new ModelVector(0, 0, 5)));
        assertEquals(1.0, bow.get(ShieldRegion.FORWARD), 1e-9);
        assertEquals(0.0, bow.get(ShieldRegion.AFT), 1e-9);
        assertEquals(Optional.of(ShieldRegion.FORWARD), FaceExposure.sunward(bow));
        Map<ShieldRegion, Double> beam = FaceExposure.weights(Optional.of(new ModelVector(-1, 0, 0)));
        assertEquals(Optional.of(ShieldRegion.STARBOARD), FaceExposure.sunward(beam));
        Map<ShieldRegion, Double> quarter = FaceExposure.weights(Optional.of(new ModelVector(1, 0, 1)));
        assertEquals(Math.sqrt(0.5), quarter.get(ShieldRegion.PORT), 1e-9);
        assertEquals(Math.sqrt(0.5), quarter.get(ShieldRegion.FORWARD), 1e-9);
        assertEquals(FaceExposure.UNDIRECTED, FaceExposure.weights(Optional.empty()).get(ShieldRegion.DORSAL));
    }

    @Test
    @DisplayName("a larger ship takes more energy at the same place, and the side she shows decides how much")
    void sizeAndAspect() {
        HullFaces small = box(5, 4, 10);
        HullFaces large = box(40, 30, 250);
        Map<ShieldRegion, Double> beam = FaceExposure.weights(Optional.of(new ModelVector(1, 0, 0)));
        Map<ShieldRegion, Double> bow = FaceExposure.weights(Optional.of(new ModelVector(0, 0, 1)));
        int smallBeam = total(EnvironmentLoad.arriving(small, beam, 6.7, 1_000, 1.0, TUNING));
        int largeBeam = total(EnvironmentLoad.arriving(large, beam, 6.7, 1_000, 1.0, TUNING));
        int largeBow = total(EnvironmentLoad.arriving(large, bow, 6.7, 1_000, 1.0, TUNING));
        assertTrue(largeBeam > smallBeam * 100, smallBeam + " vs " + largeBeam);
        assertTrue(largeBow * 5 < largeBeam, "bow-on she shows far less: " + largeBow + " vs " + largeBeam);
        // Per cell, the strike is the same whatever her size: armour meets the same energy on both. Over a long run
        // (fractions carried from sample to sample) a small face's per-cell energy matches a large one's exactly.
        double[] carrySmall = new double[EnvironmentLoad.CARRY];
        double[] carryLarge = new double[EnvironmentLoad.CARRY];
        double small30 = 0.0;
        double large30 = 0.0;
        for (int second = 0; second < 30; second++) {
            small30 += EnvironmentLoad.arriving(small, beam, 6.7, 1_000, 1.0, TUNING, carrySmall)
                    .residualThermalPerCellSecond(ShieldRegion.PORT);
            large30 += EnvironmentLoad.arriving(large, beam, 6.7, 1_000, 1.0, TUNING, carryLarge)
                    .residualThermalPerCellSecond(ShieldRegion.PORT);
        }
        assertEquals(large30 / 30.0, small30 / 30.0, 0.004);
    }

    @Test
    @DisplayName("the block is what the shield face and the polarized section actually took, nothing configured")
    void protectionIsWhatWasTaken() {
        HullFaces hull = box(10, 8, 30);
        Map<ShieldRegion, Double> beam = FaceExposure.weights(Optional.of(new ModelVector(1, 0, 0)));
        EnvironmentLoad load = EnvironmentLoad.arriving(hull, beam, 55.0, 1_000, 1.0, TUNING);
        EnvironmentLoad.FaceLoad port = load.byFace().get(ShieldRegion.PORT);
        assertEquals(EnvironmentProtection.NONE, load.protection(), "nothing raised, nothing stopped");
        // A shield face holding all of it blocks all of it.
        EnvironmentLoad held = load.with(port.withShield(port.incoming()));
        assertEquals(new EnvironmentProtection(1_000, 1_000), held.protection());
        assertEquals(0.0, held.residualThermalPerCellSecond(ShieldRegion.PORT), 1e-9);
        // A face that runs out at a quarter, and a polarized section that takes another quarter, pass half.
        EnvironmentLoad.FaceLoad spent = port.withShield(port.incoming() / 4).withField(port.incoming() / 4);
        EnvironmentLoad half = load.with(spent);
        assertEquals(500, half.protection().thermalBlockPermille(), 2);
        assertEquals(load.residualThermalPerCellSecond(ShieldRegion.PORT) / 2,
                half.residualThermalPerCellSecond(ShieldRegion.PORT), 0.01);
        // The field never takes more than the shield passed.
        assertEquals(port.incoming(), port.withShield(port.incoming()).withField(500).shieldAbsorbed());
        assertEquals(0, port.withShield(port.incoming()).withField(500).fieldAbsorbed());
    }

    @Test
    @DisplayName("a strike carries one window's energy, and armour, not distance, decides whether it does anything")
    void strikesMeetArmour() {
        int mercury = EnvironmentStrikes.hullStrikeEnergy(TUNING.thermalEnergyPerCellSolarSecond() * 6.7, TUNING);
        int deep = EnvironmentStrikes.hullStrikeEnergy(TUNING.thermalEnergyPerCellSolarSecond() * 55.0, TUNING);
        assertTrue(mercury <= 4, "nothing even for exposed machinery at Mercury: " + mercury);
        assertTrue(deep > 24 && deep < 120, "burns plate and ablative skin, not strategic plate: " + deep);
        assertEquals(0, EnvironmentStrikes.hullStrikeEnergy(0.0, TUNING));
        assertEquals(0, EnvironmentStrikes.roomStrikeEnergy(TUNING.damageCelsius(), TUNING));
        assertTrue(EnvironmentStrikes.roomStrikeEnergy(TUNING.damageCelsius() + 60.0, TUNING) > 4);
    }

    @Test
    @DisplayName("heavier plate stops more of the ionizing flux, and layers multiply")
    void layersStopRadiation() {
        BlockTypeId slag = new BlockTypeId("voidcraft", "slag");
        int plate = EnvironmentStrikes.layerStopPermille(
                new MaterialProfile(new MaterialId("voidcraft", "hull_plate"), 12, 5, 12, slag), TUNING);
        int strategic = EnvironmentStrikes.layerStopPermille(
                new MaterialProfile(new MaterialId("voidcraft", "strategic_armor"), 384, 96, 400, slag), TUNING);
        assertTrue(plate > 300 && plate < 500, "one ordinary plate: " + plate);
        assertTrue(strategic > 990, "strategic armour: " + strategic);
        int two = EnvironmentStrikes.pass(EnvironmentStrikes.pass(1_000, plate), plate);
        assertTrue(two < 1_000 - plate, "two plates pass less than one");
    }

    private static int total(EnvironmentLoad load) {
        int sum = 0;
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            sum += face.incoming();
        }
        return sum;
    }
}
