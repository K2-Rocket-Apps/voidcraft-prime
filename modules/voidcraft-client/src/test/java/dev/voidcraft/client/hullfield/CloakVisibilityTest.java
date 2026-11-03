package dev.voidcraft.client.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.contract.hullfield.OccupancyProjection;
import dev.voidcraft.contract.hullfield.StealthListProjection;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0148 D9 and D11: who sees what of a stealthed ship, as a truth table, and the store that feeds it. */
class CloakVisibilityTest {

    @Test
    @DisplayName("occupant, outsider, every phase, both modes: camouflage is never hidden, cloak is never a ghost")
    void truthTable() {
        for (StealthMode mode : StealthMode.values()) {
            for (StealthPhase phase : StealthPhase.values()) {
                for (int progress : new int[] {0, 400, 600, 800, 1000}) {
                    long age = progress * 60L / 1000;
                    assertEquals(CloakVisibility.Mode.NORMAL, CloakVisibility.modeOf(mode, phase, age, 60, true),
                            "an occupant always sees her as she is: " + mode + " " + phase);
                    CloakVisibility.Mode outsider = CloakVisibility.modeOf(mode, phase, age, 60, false);
                    if (mode == StealthMode.OFF) {
                        assertEquals(CloakVisibility.Mode.NORMAL, outsider);
                    }
                    if (mode == StealthMode.CAMOUFLAGE) {
                        assertTrue(outsider != CloakVisibility.Mode.HIDDEN, "camouflage is only ever a ghost");
                    }
                    if (mode == StealthMode.CLOAK) {
                        assertTrue(outsider != CloakVisibility.Mode.GHOST, "a cloak is never a ghost");
                    }
                    boolean stealthed = phase == StealthPhase.ACTIVE
                            || (phase == StealthPhase.ENGAGING && progress >= CloakVisibility.DROP_AT_PERMILLE)
                            || (phase == StealthPhase.DISENGAGING && progress < CloakVisibility.RETURN_AT_PERMILLE);
                    assertEquals(mode != StealthMode.OFF && stealthed, outsider != CloakVisibility.Mode.NORMAL,
                            mode + " " + phase + " at " + progress);
                }
            }
        }
    }

    @Test
    @DisplayName("the outline: her crew in third person, and an authorised outsider, only while she is stealthed")
    void outline() {
        assertTrue(CloakVisibility.outlineOf(StealthMode.CLOAK, StealthPhase.ACTIVE, true, true, false));
        assertFalse(CloakVisibility.outlineOf(StealthMode.CLOAK, StealthPhase.ACTIVE, true, false, true));
        assertTrue(CloakVisibility.outlineOf(StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE, false, false, true));
        assertFalse(CloakVisibility.outlineOf(StealthMode.CLOAK, StealthPhase.ACTIVE, false, true, false));
        assertFalse(CloakVisibility.outlineOf(StealthMode.CLOAK, StealthPhase.RECOVERY, false, true, true));
    }

    @Test
    @DisplayName("an unknown ship is drawn; a listed one hides from the moment the list arrives, and its phase runs on")
    void storeFeedsTheRule() {
        HullFieldClientStore store = new HullFieldClientStore();
        assertEquals(CloakVisibility.Mode.NORMAL, store.mode(7L, 100));
        store.onStealth(new StealthListProjection(List.of(
                new StealthListProjection.Entry(7L, StealthMode.CLOAK, StealthPhase.ENGAGING, 30, 60))), 100);
        assertEquals(CloakVisibility.Mode.NORMAL, store.mode(7L, 100), "half way into engaging: still drawn");
        assertEquals(CloakVisibility.Mode.HIDDEN, store.mode(7L, 116), "past three quarters by this client's clock");
        store.onOccupancy(new OccupancyProjection(OptionalLong.of(7L), List.of(7L)));
        assertEquals(CloakVisibility.Mode.NORMAL, store.mode(7L, 116), "aboard: she is drawn");
        store.onOccupancy(new OccupancyProjection(OptionalLong.empty(), List.of(7L)));
        assertTrue(store.outlineAuthorised(7L));
        store.onState(new HullFieldStateProjection(7L, StealthMode.OFF, StealthPhase.RECOVERY, 0, 100, false,
                Optional.empty()), 300);
        assertEquals(CloakVisibility.Mode.NORMAL, store.mode(7L, 300), "a state saying she is off takes her off");
        store.onEvent(new HullFieldEventProjection(7L, HullFieldEventProjection.Kind.CLOAKED_HIT,
                new ModelPoint(0, 0, 0), -1, 0, HullFieldBand.DEPLETED, Optional.empty()), 300);
        assertEquals(1, store.effects().size());
        store.prune(300 + HullFieldClientStore.EFFECT_TICKS + 1);
        assertTrue(store.effects().isEmpty());
        store.reset();
        assertTrue(store.stealthed().isEmpty() && store.ships().isEmpty());
    }

    @Test
    @DisplayName("the store is bounded")
    void bounded() {
        HullFieldClientStore store = new HullFieldClientStore();
        for (long ship = 0; ship < HullFieldClientStore.MAX_SHIPS + 20; ship++) {
            store.onState(new HullFieldStateProjection(ship, StealthMode.OFF, StealthPhase.OFF, 0, 0, false,
                    Optional.empty()), 0);
        }
        assertEquals(HullFieldClientStore.MAX_SHIPS, store.ships().size());
        for (int i = 0; i < HullFieldClientStore.MAX_EFFECTS + 20; i++) {
            store.onEvent(new HullFieldEventProjection(1L, HullFieldEventProjection.Kind.FIELD_HIT,
                    new ModelPoint(0, 0, 0), 1, 1, HullFieldBand.LOW, Optional.empty()), 0);
        }
        assertEquals(HullFieldClientStore.MAX_EFFECTS, store.effects().size());
    }
}
