package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's kept settings (plan section 1.4): what a crew set survives a restart, by the emitter's cell. */
class TractorSettingsIntegrationTest {

    private static final BlockCell SECOND = new BlockCell(4, 0, 4);

    private static void toggle(TractorWorld rig, dev.voidcraft.model.component.ComponentKey key,
            TractorEmitterSwitch which, boolean on) {
        assertTrue(rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(key),
                which, on, rig.world.tick()).isApplied());
    }

    private static TractorEmitterSample sampleAt(TractorWorld rig, BlockCell cell) {
        return rig.tractors.emitterSamples(rig.source, rig.world.tick()).stream()
                .filter(sample -> sample.cell().equals(cell)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("the level, Stay armed, Auto re-latch off and Power off are kept by cell, and nothing else is")
    void whatACrewSetIsWhatIsKept() {
        TractorWorld rig = new TractorWorld();
        var second = rig.installEmitter(rig.source, SECOND, TractorWorld.PLUS_X);
        assertTrue(rig.tractors.settingsOf(rig.source).isDefault());
        assertTrue(rig.tractors.dirtySettings().isEmpty());
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        toggle(rig, rig.emitter, TractorEmitterSwitch.STAY_ARMED, true);
        toggle(rig, rig.emitter, TractorEmitterSwitch.AUTO_RELATCH, false);
        toggle(rig, second, TractorEmitterSwitch.POWER, false);
        toggle(rig, second, TractorEmitterSwitch.ARM, false);
        assertEquals(Set.of(rig.source), rig.tractors.dirtySettings());
        TractorShipSettings kept = rig.tractors.settingsOf(rig.source);
        assertEquals(TractorAutoLevel.MANUAL, kept.level());
        assertEquals(Map.of(
                TractorWorld.EMITTER_CELL, new TractorShipSettings.EmitterSwitches(true, Optional.of(false), false),
                SECOND, new TractorShipSettings.EmitterSwitches(false, Optional.empty(), true)), kept.switches());
        rig.tractors.acknowledgeSettings(Set.of(rig.source));
        assertTrue(rig.tractors.dirtySettings().isEmpty());
        rig.command(TractorMode.HOLD);
        rig.ticks(80);
        assertTrue(rig.tractors.dirtySettings().isEmpty(), "a beam is not a setting");
        assertEquals(Set.of(rig.source), rig.tractors.settingsShips());
    }

    @Test
    @DisplayName("after a restart each emitter on a kept cell takes its switches when it is found, even later")
    void aRestartFindsTheSwitchesAgain() {
        TractorWorld before = new TractorWorld();
        var second = before.installEmitter(before.source, SECOND, TractorWorld.PLUS_X);
        before.tractors.setAutoLevel(TractorCommandOrigin.SERVER, before.source, TractorAutoLevel.MANUAL);
        toggle(before, before.emitter, TractorEmitterSwitch.STAY_ARMED, true);
        toggle(before, second, TractorEmitterSwitch.POWER, false);
        TractorShipSettings kept = before.tractors.settingsOf(before.source);

        TractorWorld after = new TractorWorld(ShieldFieldLookup.none(), false);
        after.tractors.installSettings(after.source, kept);
        assertEquals(TractorAutoLevel.MANUAL, after.tractors.autoLevelOf(after.source));
        assertEquals(kept, after.tractors.settingsOf(after.source), "kept, though no emitter stands there yet");
        assertTrue(after.tractors.dirtySettings().isEmpty(), "installing is not a change");
        after.emitter = after.installEmitter(after.source, TractorWorld.EMITTER_CELL, TractorWorld.PLUS_X);
        var secondAfter = after.installEmitter(after.source, SECOND, TractorWorld.PLUS_X);
        after.tick();
        assertTrue((sampleAt(after, TractorWorld.EMITTER_CELL).flags() & TractorEmitterSample.STAY_ARMED) != 0);
        assertEquals(TractorEmitterPhase.OFFLINE, sampleAt(after, SECOND).phase());
        assertFalse(after.tractors.standsBy(after.source, secondAfter));
        assertEquals(kept, after.tractors.settingsOf(after.source));
    }

    @Test
    @DisplayName("a retired ship's settings are to be deleted; her catch list names ships, never RELEASE")
    void aRetiredShipIsForgotten() {
        TractorWorld rig = new TractorWorld();
        rig.tractors.installSettings(rig.source, new TractorShipSettings(TractorAutoLevel.AUTO_CATCH, Map.of(),
                Map.of(rig.target, TractorMode.PULL)));
        assertEquals(Map.of(rig.target, TractorMode.PULL), rig.tractors.settingsOf(rig.source).catches());
        rig.world.retire(rig.source);
        assertEquals(Set.of(rig.source), rig.tractors.retiredSettings());
        assertTrue(rig.tractors.settingsOf(rig.source).isDefault());
        rig.tractors.acknowledgeRetiredSettings(Set.of(rig.source));
        assertTrue(rig.tractors.retiredSettings().isEmpty());
        ShipKey never = new ShipKey(999L);
        assertTrue(rig.tractors.settingsOf(never).isDefault());
    }
}
