package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import dev.voidcraft.model.targeting.TargetSystem;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 3.1: the Target page's aim strip, what each key sends, which one is lit and what the read-out says. */
class TargetAimStripTest {

    private static TargetSolutionProjection aimed(AimSpec aim, OptionalInt index, Optional<SubsystemClass> part) {
        return new TargetSolutionProjection(new ContactToken(4L), ScanTier.DEEP, 900, 3, index, part, false, aim);
    }

    @Test
    @DisplayName("the classic two rows and the salvo controls cover each aim key exactly once")
    void everyKeyOnce() {
        TargetAimStrip strip = TargetAimStrip.of(true, Optional.empty());
        List<Integer> ids = new java.util.ArrayList<>();
        strip.rows().forEach(row -> row.forEach(key -> ids.add(key.buttonId())));
        assertEquals(2, strip.rows().size());
        for (TargetGroup group : TargetGroup.values()) {
            ids.add(TacticalAimButtons.GROUP + group.ordinal());
        }
        ids.addAll(List.of(TacticalAimButtons.WHOLE, TacticalAimButtons.DISABLE, TacticalAimButtons.DESTROY,
                TacticalAimButtons.FOCUS, TacticalAimButtons.SPREAD, TacticalAimButtons.CONFIRM_DESTROY));
        assertEquals(new HashSet<>(TacticalAimButtons.ids()), new HashSet<>(ids));
        assertEquals(ids.size(), new HashSet<>(ids).size());
    }

    @Test
    @DisplayName("with nothing designated every key is dark and the read-out says so")
    void nothingDesignated() {
        TargetAimStrip strip = TargetAimStrip.of(false, Optional.empty());
        strip.rows().forEach(row -> row.forEach(key -> assertFalse(key.enabled())));
        assertEquals(TargetAimStrip.NO_TARGET, strip.readoutKey());
    }

    @Test
    @DisplayName("the key for the aim the server reports is lit, and only it")
    void theChosenAimIsLit() {
        for (AimSpec aim : List.of(AimSpec.centre(), new AimSpec.SystemClass(TargetSystem.PROPULSION),
                new AimSpec.Area(HullArea.STERN_UPPER), AimSpec.scienceMark())) {
            TargetAimStrip strip = TargetAimStrip.of(true, Optional.of(
                    aimed(aim, OptionalInt.empty(), Optional.empty())));
            long lit = strip.rows().stream().flatMap(List::stream).filter(TargetAimStrip.Key::lit).count();
            assertEquals(1, lit, aim.toString());
        }
        TargetAimStrip part = TargetAimStrip.of(true, Optional.of(
                aimed(new AimSpec.Subsystem(3), OptionalInt.of(3), Optional.of(SubsystemClass.SHIELD_EMITTER))));
        assertTrue(part.rows().stream().flatMap(List::stream).noneMatch(TargetAimStrip.Key::lit),
                "a part aim lights no fixed key: the read-out names the part");
        assertEquals("voidcraft.tactical.aim.readout.part", part.readoutKey());
        assertEquals(Optional.of("4"), part.readoutArgument(), "parts are counted from one for the crew");
    }

    @Test
    @DisplayName("the read-out names the aim")
    void theReadoutNamesTheAim() {
        assertEquals("voidcraft.tactical.aim.readout.system.propulsion", TargetAimStrip.of(true, Optional.of(
                aimed(new AimSpec.SystemClass(TargetSystem.PROPULSION), OptionalInt.empty(), Optional.empty())))
                .readoutKey());
        assertEquals("voidcraft.tactical.aim.readout.area.stern_upper", TargetAimStrip.of(true, Optional.of(
                aimed(new AimSpec.Area(HullArea.STERN_UPPER), OptionalInt.empty(), Optional.empty()))).readoutKey());
        assertEquals("voidcraft.tactical.aim.readout.centre", TargetAimStrip.of(true, Optional.empty()).readoutKey());
    }
}
