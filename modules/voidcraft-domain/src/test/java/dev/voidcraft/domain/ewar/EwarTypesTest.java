package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarMode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: the two shipped emitter types are registrable, tuned, and thermally honest.
 */
class EwarTypesTest {

    /**
     * The tuning defect {@code SensorTypes} documents, asserted away before it can ship. Cooling
     * is set against {@link EwarMode#TARGETED}, which makes 1.4 times nominal heat, so every mode
     * closes its duty cycle and no emitter switches itself off permanently the first time a crew
     * uses it properly.
     */
    @Test
    @DisplayName("every mode of every shipped emitter sheds at least as much heat as it makes")
    void everyShippedModeIsSustainable() {
        for (EwarEmitterTuning tuning
                : List.of(EwarTypes.JAMMER_TUNING, EwarTypes.DECOY_TUNING)) {
            for (EwarMode mode : EwarMode.values()) {
                assertTrue(tuning.sustainable(mode),
                        mode + " makes " + tuning.heatPerTickIn(mode)
                                + " heat a tick and sheds only " + tuning.coolingPerTick());
            }
        }
    }

    @Test
    @DisplayName("each shipped type resolves to its own tuning and nothing else does")
    void tuningsResolveByType() {
        assertEquals(Optional.of(EwarTypes.JAMMER_TUNING),
                EwarTypes.tuningOf(EwarTypes.JAMMER_ARRAY));
        assertEquals(Optional.of(EwarTypes.DECOY_TUNING),
                EwarTypes.tuningOf(EwarTypes.DECOY_LAUNCHER));
        assertEquals(Optional.empty(), EwarTypes.tuningOf(SensorTypes.SURVEY_ARRAY));
    }

    @Test
    @DisplayName("both emitter types register with their own capability")
    void bothTypesRegister() {
        ComponentTypeCatalog catalog = EwarTypes.catalog();
        assertEquals(Set.of(EwarTypes.EWAR_EMITTER),
                catalog.find(EwarTypes.JAMMER_ARRAY).orElseThrow().capabilities());
        assertEquals(Set.of(EwarTypes.EWAR_DECOY),
                catalog.find(EwarTypes.DECOY_LAUNCHER).orElseThrow().capabilities());
        assertTrue(catalog.find(EwarTypes.JAMMER_ARRAY).orElseThrow().extensionCodec().isPresent(),
                "an emitter's commanded mode has to survive a restart");
        assertTrue(catalog.find(EwarTypes.DECOY_LAUNCHER).orElseThrow().extensionCodec().isPresent());
    }
}
