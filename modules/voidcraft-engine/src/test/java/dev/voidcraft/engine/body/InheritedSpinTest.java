package dev.voidcraft.engine.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

final class InheritedSpinTest {
    private static final BodyId PUSHER = new BodyId(8);
    private static final WorldVector SPIN = new WorldVector(0, 0, 1);

    private static EngineBody spinning() {
        var table = LabTables.named(LabTables.TODAY);
        var hull = LabHull.box("bar", LabTables.block("voidcraft:hull_plating"), 4, 1, 1);
        var motion = new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, SPIN);
        var bar = new EngineBody(BodyStart.hull(new BodyId(1), hull.with(table), motion), table);
        var turn = new GivenSpeed(PUSHER, WorldVector.ZERO, SPIN);
        bar.given(new TreeMap<>(Map.of(PUSHER, turn)));
        return bar;
    }

    private static void inherited(EngineBody bar, double speed) {
        var given = bar.given().get(PUSHER);
        assertEquals(speed, bar.motion().velocity().y(), 1e-9);
        assertEquals(0, bar.motion().velocity().minus(given.velocity()).length(), 1e-9);
        assertEquals(SPIN, given.spin());
    }

    @Test
    void neitherHalfDroveItselfWhenSomeoneElseStartedTheSpin() {
        var bar = spinning();
        var before = bar.fork();
        var child = bar.split(List.of(new BlockCell(2, 0, 0), new BlockCell(3, 0, 0)), Set.of());
        inherited(child, 1);
        inherited(bar, -1);
        inherited(before, 0);
    }

    @Test
    void losingAnEndPlateCannotMakeTheRemainingHullResponsibleForThePush() {
        var bar = spinning();
        var end = new BlockCell(3, 0, 0);
        int material = bar.materialAt(3, 0, 0);
        assertTrue(bar.remove(end));
        inherited(bar, -0.5);
        assertTrue(bar.place(end, material));
        inherited(bar, 0);
    }
}
