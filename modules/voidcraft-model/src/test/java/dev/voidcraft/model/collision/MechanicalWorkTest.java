package dev.voidcraft.model.collision;

import static dev.voidcraft.model.collision.MechanicalWork.Loading.DYNAMIC;
import static dev.voidcraft.model.collision.MechanicalWork.Loading.STATIC;
import static dev.voidcraft.model.collision.MechanicalWork.Mode.COMPRESSION;
import static dev.voidcraft.model.collision.MechanicalWork.Mode.SHEAR;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MechanicalWorkTest {
    private static final MechanicalMaterialProfile PROFILE = profile(1_001_003);

    @Test
    void pressureNeedsAreaAndDynamicWorkAndUsesTheRightYieldCriterion() {
        assertFalse(resolve(new MechanicalWork.Load(COMPRESSION, DYNAMIC, 199, 2), 12, 12, 500_000).yielded());
        assertTrue(resolve(new MechanicalWork.Load(COMPRESSION, DYNAMIC, 200, 2), 12, 12, 0).yielded());
        var support = resolve(new MechanicalWork.Load(COMPRESSION, STATIC, 199, 1), 12, 12, 500_000);
        assertFalse(support.yielded());
        assertEquals(12, support.after());
        var overload = resolve(new MechanicalWork.Load(COMPRESSION, STATIC, 200, 1), 12, 12, Long.MAX_VALUE);
        assertTrue(overload.yielded());
        assertEquals(Joules.ZERO, overload.consumed());
        assertEquals(Long.MAX_VALUE, overload.remaining().value());
        // Issue #676 (C9): a sliding (dynamic shear) load abrades at any nominal pressure; work decides how much. A
        // static shear load still has to reach the shear yield, and an unloaded slide does nothing.
        assertTrue(resolve(new MechanicalWork.Load(SHEAR, DYNAMIC, 1, 1), 12, 12, 500_000).yielded());
        assertEquals(0, resolve(new MechanicalWork.Load(SHEAR, DYNAMIC, 50, 1), 12, 12, 500_000).after());
        assertFalse(resolve(new MechanicalWork.Load(SHEAR, STATIC, 49, 1), 12, 12, 500_000).yielded());
        assertFalse(resolve(new MechanicalWork.Load(SHEAR, DYNAMIC, 0, 1), 12, 12, 500_000).yielded());
        assertFalse(resolve(new MechanicalWork.Load(COMPRESSION, DYNAMIC, 75 * Double.MIN_VALUE, Double.MIN_VALUE),
                12, 12, 500_000).yielded());
        assertFalse(resolve(new MechanicalWork.Load(COMPRESSION, DYNAMIC, Double.MAX_VALUE, Double.MAX_VALUE),
                12, 12, 500_000).yielded());
    }

    @Test
    void workRoundsAgainstDamageAndTelescopesAcrossRepeatedHits() {
        var load = new MechanicalWork.Load(COMPRESSION, DYNAMIC, 100, 1);
        assertEquals(12, resolve(load, 12, 12, 83_416).after());
        var first = resolve(load, 12, 12, 83_417);
        assertEquals(11, first.after());
        var second = resolve(load, 12, first.after(), Long.MAX_VALUE);
        assertEquals(0, second.after());
        assertEquals(PROFILE.crushWork().value(), first.consumed().value() + second.consumed().value());
        assertEquals(Long.MAX_VALUE, second.consumed().value() + second.remaining().value());
        assertEquals(0, PROFILE.deformationStages().stage(12, 12));
        assertEquals(1, PROFILE.deformationStages().stage(12, 9));
        assertEquals(2, PROFILE.deformationStages().stage(12, 4));
        // Issue #677 (D1): the derived stage; whatever lost the integrity, the same value gives the same stage.
        assertEquals(DeformationStage.INTACT, DeformationStage.of(PROFILE.deformationStages(), 12, 12));
        assertEquals(DeformationStage.STRAINED, DeformationStage.of(PROFILE.deformationStages(), 12, 11));
        assertEquals(DeformationStage.DENTED, DeformationStage.of(PROFILE.deformationStages(), 12, 9));
        assertEquals(DeformationStage.CRUSHED, DeformationStage.of(PROFILE.deformationStages(), 12, 4));
        assertFalse(DeformationStage.STRAINED.visible());
        assertTrue(DeformationStage.DENTED.visible());
    }

    @Test
    void boundedInputsAndExtremeWorkConserveEveryJoule() {
        var random = new Random(648);
        var load = new MechanicalWork.Load(COMPRESSION, DYNAMIC, Double.MAX_VALUE, Double.MIN_VALUE);
        MechanicalMaterialProfile upper = profile(MechanicalMaterialProfile.MAX_WORK_JOULES);
        for (int i = 0; i < 10_000; i++) {
            int maximum = 1 + random.nextInt(MaterialProfile.MAX_INTEGRITY);
            int before = 1 + random.nextInt(maximum);
            long work = switch (i % 3) {
                case 0 -> Long.MAX_VALUE;
                case 1 -> random.nextLong(MechanicalMaterialProfile.MAX_WORK_JOULES);
                default -> random.nextInt(1000);
            };
            var result = MechanicalWork.resolve(upper, load, new Joules(work), maximum, before);
            assertTrue(result.yielded());
            assertTrue(result.after() >= 0 && result.after() <= before);
            assertEquals(work, result.consumed().value() + result.remaining().value());
            long exactCost = upper.crushWork().value() * before / maximum
                    - upper.crushWork().value() * result.after() / maximum;
            assertEquals(exactCost, result.consumed().value());
            if (result.after() > 0) {
                long next = upper.crushWork().value() * result.after() / maximum
                        - upper.crushWork().value() * (result.after() - 1) / maximum;
                assertTrue(result.remaining().value() < next);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> profile(MaterialProfile.MAX_INTEGRITY - 1));
        assertThrows(IllegalArgumentException.class, () -> profile(MechanicalMaterialProfile.MAX_WORK_JOULES + 1));
        assertThrows(IllegalArgumentException.class, () -> new MechanicalMaterialProfile(PROFILE.id(),
                200, 100, 50, PROFILE.crushWork(), PROFILE.shearWork(), 20_001, PROFILE.deformationStages()));
        assertThrows(IllegalArgumentException.class,
                () -> new MechanicalWork.Load(COMPRESSION, DYNAMIC, Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new MechanicalWork.Load(COMPRESSION, DYNAMIC, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> resolve(load, 12, 13, 10));
        assertThrows(IllegalArgumentException.class, () -> resolve(load, 12, 0, 10));
    }

    private static MechanicalMaterialProfile profile(long crush) {
        return new MechanicalMaterialProfile(new MaterialId("voidcraft", "fixture"), 200, 100, 50,
                new Joules(crush), new Joules(400_000), 5000, new MechanicalMaterialProfile.DeformationStages(25, 60));
    }

    private static MechanicalWork.Result resolve(MechanicalWork.Load load, int maximum, int before, long work) {
        return MechanicalWork.resolve(PROFILE, load, new Joules(work), maximum, before);
    }
}
