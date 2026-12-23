package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CrewDoseRecoveryTest {

    private final EnvironmentTuning tuning = EnvironmentTuning.defaults();

    @Test
    @DisplayName("away from the source the dose halves every half-life, so a crew heals")
    void doseRecovers() {
        CrewDoseState harmed = new CrewDoseState(tuning.harmDoseNanoGray());
        CrewDoseState later = CrewDoseMath.advance(harmed, 0.0, tuning.doseRecoveryHalfLifeSeconds(), tuning);
        assertEquals(tuning.harmDoseNanoGray() / 2, later.accumulatedNanoGray(), 1.0);
    }

    @Test
    @DisplayName("under real exposure the dose accumulates and does not heal")
    void doseAccumulatesUnderExposure() {
        CrewDoseState dose = CrewDoseMath.advance(CrewDoseState.NONE, 1_000.0, 3_600.0, tuning);
        assertEquals(3_600_000L, dose.accumulatedNanoGray());
    }

    @Test
    @DisplayName("an old dose hurts only while the crew is still being irradiated; acute always hurts")
    void harmNeedsExposure() {
        assertEquals(0.0f, CrewRadiationHarm.amount(RadiationBand.HARM, 0.0, tuning));
        assertEquals(0.0f, CrewRadiationHarm.amount(RadiationBand.STRAIN, 12.0, tuning));
        assertEquals(1.0f, CrewRadiationHarm.amount(RadiationBand.STRAIN, 500.0, tuning));
        assertEquals(2.0f, CrewRadiationHarm.amount(RadiationBand.HARM, 500.0, tuning));
        assertEquals(4.0f, CrewRadiationHarm.amount(RadiationBand.ACUTE, 2_500.0, tuning));
    }

    @Test
    @DisplayName("recovery is an operator setting")
    void configurable() {
        EnvironmentTuning fast = EnvironmentTuningParser.parse(Map.of(
                "dose_recovery_half_life_seconds", "10", "recovery_below_nanogray_per_second", "50"));
        CrewDoseState later = CrewDoseMath.advance(new CrewDoseState(1_000L), 0.0, 10.0, fast);
        assertEquals(500L, later.accumulatedNanoGray());
        assertTrue(CrewRadiationHarm.amount(RadiationBand.HARM, 60.0, fast) > 0.0f);
    }
}
