package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Binding transporter parts to cores, {@link TransporterInstallations} (plan section 5.1), on the three factory layouts
 * of ADR-0157 and on the edge cases of the rule.
 */
class TransporterInstallationsTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static long nextKey = 1;

    private static ComponentRecord part(ComponentTypeId type, ComponentGrade grade, int x, int y, int z) {
        return part(type, grade, x, y, z, ComponentOperatingState.OPERATIONAL);
    }

    private static ComponentRecord part(ComponentTypeId type, ComponentGrade grade, int x, int y, int z,
            ComponentOperatingState state) {
        return new ComponentRecord(new ComponentKey(nextKey++), SHIP, type, ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(x, y, z), new ModelVector(0, 1, 0)),
                new ComponentHealth(state == ComponentOperatingState.DESTROYED ? 0 : 100, 100),
                state, new ComponentRevision(1L), Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION,
                grade);
    }

    @Test
    @DisplayName("the Endeavour's alcove is one LIGHT installation, its emitter three cells over its one pad")
    void endeavour() {
        ComponentRecord core = part(TransporterTypes.CORE, ComponentGrade.LIGHT, 6, 2, 6);
        ComponentRecord buffer = part(TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 6, 2, 7);
        ComponentRecord pad = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 4, 1, 6);
        ComponentRecord emitter = part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, 4, 4, 6);
        var installations = TransporterInstallations.bind(List.of(core), List.of(buffer, pad, emitter));
        assertEquals(1, installations.size());
        var installation = installations.get(0);
        assertEquals(List.of(pad), installation.pads());
        assertEquals(List.of(buffer), installation.buffers());
        assertEquals(emitter.key(), installation.emitterOver().get(pad.key()));
        assertEquals(1, installation.tuning().pads());
        assertTrue(installation.hasBuffer());
    }

    @Test
    @DisplayName("the Strake's two pads each get the emitter six cells above them")
    void strake() {
        ComponentRecord core = part(TransporterTypes.CORE, ComponentGrade.STANDARD, 6, 2, 9);
        ComponentRecord padA = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 5, 1, 8);
        ComponentRecord padB = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 5, 1, 10);
        ComponentRecord emitterA = part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, 5, 7, 8);
        ComponentRecord emitterB = part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, 5, 7, 10);
        ComponentRecord buffer = part(TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 6, 2, 11);
        var installation = TransporterInstallations.bind(List.of(core),
                List.of(padA, padB, emitterA, emitterB, buffer)).get(0);
        assertEquals(2, installation.pads().size());
        assertEquals(emitterA.key(), installation.emitterOver().get(padA.key()));
        assertEquals(emitterB.key(), installation.emitterOver().get(padB.key()));
    }

    @Test
    @DisplayName("the Bastion's four pads, four emitters and two buffers all bind to her capital core across the room")
    void bastion() {
        ComponentRecord core = part(TransporterTypes.CORE, ComponentGrade.CAPITAL, -5, 15, -28);
        List<ComponentRecord> parts = new ArrayList<>();
        List<ComponentRecord> pads = new ArrayList<>();
        for (int x : new int[] {3, 5}) {
            for (int z : new int[] {-28, -26}) {
                ComponentRecord pad = part(TransporterTypes.PAD, ComponentGrade.STANDARD, x, 14, z);
                pads.add(pad);
                parts.add(pad);
                parts.add(part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, x, 18, z));
            }
        }
        parts.add(part(TransporterTypes.PATTERN_BUFFER, ComponentGrade.CAPITAL, -5, 15, -26));
        parts.add(part(TransporterTypes.PATTERN_BUFFER, ComponentGrade.CAPITAL, -5, 15, -24));
        var installation = TransporterInstallations.bind(List.of(core), parts).get(0);
        assertEquals(4, installation.pads().size());
        assertEquals(4, installation.emitters().size());
        assertEquals(2, installation.buffers().size());
        for (ComponentRecord pad : pads) {
            assertTrue(installation.emitterOver().containsKey(pad.key()), "pad " + pad.placement().cell());
        }
    }

    @Test
    @DisplayName("a part two cores reach equally binds to the lower key; a part no core reaches binds to none")
    void tieAndReach() {
        ComponentRecord low = part(TransporterTypes.CORE, ComponentGrade.LIGHT, 0, 0, 0);
        ComponentRecord high = part(TransporterTypes.CORE, ComponentGrade.LIGHT, 10, 0, 0);
        ComponentRecord middle = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 5, 0, 0);
        ComponentRecord far = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 40, 0, 0);
        var installations = TransporterInstallations.bind(List.of(high, low), List.of(far, middle));
        assertEquals(low.key(), installations.get(0).core().key(), "cores are in key order");
        assertEquals(List.of(middle), installations.get(0).pads());
        assertTrue(installations.get(1).pads().isEmpty());
    }

    @Test
    @DisplayName("an emitter two cells over a pad (in a passenger's head) or seven over it is not that pad's")
    void emitterHeightLimits() {
        ComponentRecord core = part(TransporterTypes.CORE, ComponentGrade.STANDARD, 0, 0, 0);
        ComponentRecord pad = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 2, 0, 2);
        ComponentRecord low = part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, 2, 2, 2);
        ComponentRecord high = part(TransporterTypes.EMITTER, ComponentGrade.STANDARD, 2, 7, 2);
        var installation = TransporterInstallations.bind(List.of(core), List.of(pad, low, high)).get(0);
        assertFalse(installation.emitterOver().containsKey(pad.key()));
    }

    @Test
    @DisplayName("destroyed pads and buffers stay bound but are not in service")
    void outOfService() {
        ComponentRecord core = part(TransporterTypes.CORE, ComponentGrade.STANDARD, 0, 0, 0);
        ComponentRecord pad = part(TransporterTypes.PAD, ComponentGrade.STANDARD, 1, 0, 0,
                ComponentOperatingState.DESTROYED);
        ComponentRecord buffer = part(TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 2, 0, 0,
                ComponentOperatingState.INOPERATIVE);
        var installation = TransporterInstallations.bind(List.of(core), List.of(pad, buffer)).get(0);
        assertEquals(1, installation.pads().size());
        assertTrue(installation.padsInService().isEmpty());
        assertFalse(installation.hasBuffer());
    }
}
