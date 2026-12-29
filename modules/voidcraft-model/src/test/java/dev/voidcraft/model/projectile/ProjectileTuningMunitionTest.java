package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.Test;

/** Every round a launcher or mount of any class sends is recognised as its own munition from its tuning. */
class ProjectileTuningMunitionTest {

    @Test
    void everyClassOfEveryMunitionIsRecognised() {
        for (MunitionKind kind : MunitionKind.values()) {
            for (ComponentGrade grade : ComponentGrade.values()) {
                assertEquals(kind, ProjectileTuning.munitionOf(ProjectileTuning.launchedBy(kind, grade)),
                        kind + " from a " + grade + " launcher");
            }
        }
    }

    @Test
    void aGroundFiredNullstarAndAShortFusedShellAreStillThemselves() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(MunitionKind.NULLSTAR, ProjectileTuning.munitionOf(ProjectileTuning.nullstarUnguided(grade)));
            assertEquals(MunitionKind.FLAK, ProjectileTuning.munitionOf(ProjectileTuning.flak(grade, 1)));
        }
        assertEquals(MunitionKind.TORPEDO, ProjectileTuning.munitionOf(ProjectileTuning.torpedoDefaults()));
        assertEquals(MunitionKind.MISSILE, ProjectileTuning.munitionOf(ProjectileTuning.missileDefaults()));
    }
}
