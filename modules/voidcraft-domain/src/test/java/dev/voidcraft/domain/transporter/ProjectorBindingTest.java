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
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.ProjectorRatings;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 5.7: which table draws which console's hologram, and what each class of table is. */
class ProjectorBindingTest {

    private static final ShipKey SHIP = new ShipKey(3);

    private static ComponentRecord table(long key, int x, int y, int z, ComponentOperatingState state) {
        return new ComponentRecord(new ComponentKey(key), SHIP, TransporterTypes.PROJECTOR, ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(x, y, z), new ModelVector(0, 0, -1)),
                new ComponentHealth(state == ComponentOperatingState.DESTROYED ? 0 : 100, 100), state,
                new ComponentRevision(1L), Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION,
                ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("each console takes its nearest table within reach, one table a console, nearest pairs first")
    void nearestFirst() {
        BlockCell a = new BlockCell(0, 1, 0);
        BlockCell b = new BlockCell(6, 1, 0);
        ComponentRecord near = table(1, 2, 1, 0, ComponentOperatingState.OPERATIONAL);
        ComponentRecord other = table(2, 7, 1, 0, ComponentOperatingState.OPERATIONAL);
        Map<BlockCell, ComponentRecord> bound = ProjectorBinding.bind(List.of(a, b), List.of(near, other),
                cell -> true);
        assertEquals(near, bound.get(a));
        assertEquals(other, bound.get(b));
        Map<BlockCell, ComponentRecord> one = ProjectorBinding.bind(List.of(a, b), List.of(near), cell -> true);
        assertEquals(Map.of(a, near), one, "the nearer console takes the only table");
        assertTrue(ProjectorBinding.bind(List.of(new BlockCell(0, 1, ProjectorRatings.BINDING_REACH + 3)),
                List.of(near), cell -> true).isEmpty(), "beyond reach");
    }

    @Test
    @DisplayName("a table out of service, or without three clear cells above it, binds to nothing")
    void serviceAndHeadroom() {
        BlockCell console = new BlockCell(0, 1, 0);
        assertTrue(ProjectorBinding.bind(List.of(console),
                List.of(table(1, 2, 1, 0, ComponentOperatingState.DESTROYED)), cell -> true).isEmpty());
        ComponentRecord table = table(2, 2, 1, 0, ComponentOperatingState.DEGRADED);
        assertFalse(ProjectorBinding.bind(List.of(console), List.of(table), cell -> true).isEmpty(),
                "a degraded table still draws");
        Set<BlockCell> blocked = Set.of(new BlockCell(2, 4, 0));
        assertTrue(ProjectorBinding.bind(List.of(console), List.of(table), cell -> !blocked.contains(cell))
                .isEmpty(), "its third cell up is blocked");
    }

    @Test
    @DisplayName("a STANDARD table draws 40 W and fills 3 by 3 by 2; a CAPITAL one 90 W and 3 by 3 by 3, finer")
    void ratings() {
        ProjectorRatings standard = ProjectorRatings.of(ComponentGrade.STANDARD);
        ProjectorRatings capital = ProjectorRatings.of(ComponentGrade.CAPITAL);
        assertEquals(new ProjectorRatings(40, 3, 2, 1), standard);
        assertEquals(new ProjectorRatings(90, 3, 3, 0), capital);
        assertTrue(TransporterTypes.isPoweredType(TransporterTypes.PROJECTOR), "the allocator serves it");
        assertEquals("holo_projector_capital", TransporterTypes.PROJECTOR_CAPITAL_BLOCK.path());
    }
}
