package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

final class DebrisCostTest {
    private static Mover plate(int id, double speed) {
        var table = LabTables.named(LabTables.TODAY);
        var hull = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        var motion = new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, new WorldVector(speed, 0, 0),
                WorldVector.ZERO);
        var body = new EngineBody(BodyStart.hull(new BodyId(id), hull.with(table), motion), table);
        return new Mover(body, id - 1, Outside.NONE, false);
    }

    @Test
    void aTonnePickingUpAStationaryTonneAlsoPaysForTheirInelasticImpact() {
        Mover breaker = plate(1, 10);
        Mover owner = plate(2, 0);
        assertEquals(1_000, breaker.body.mass().kilograms(), 1e-9);
        var at = breaker.body.motion().toRegion(breaker.body.mass().centre());
        breaker.load(owner, at, WorldVector.ZERO, 1_000, false);
        var brought = breaker.bring();
        assertEquals(1, brought.size());
        double speed = breaker.body.motion().velocity().x();
        assertEquals(5, speed, 1e-9);
        double kinetic = 0.5 * 1_000 * speed * speed;
        assertEquals(12_500, kinetic, 1e-9);
        assertEquals(37_500, brought.get(0).joules(), 1e-9);
        assertEquals(25_000, brought.get(0).joules() - kinetic, 1e-9);
    }
}
