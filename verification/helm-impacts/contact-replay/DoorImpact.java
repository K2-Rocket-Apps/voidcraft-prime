package dev.voidcraft.verification.contact;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Full pair, same pressure door that invalidated edit 1163 on the second 130 m/s flight. */
final class DoorImpact {
    static final int X = -28665860, Y = 130, Z = 12290051;
    static final String TYPE = "Block{voidcraft:pressure_door}";
    static final String CLOSED = TYPE + "[open=false]", OPEN = TYPE + "[open=true]";

    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        for (var c : Severity.survey()) {
            cells.add(!c.state().equals(TYPE) ? c : new ReplayMaterials.Cell(
                    c.side(), c.x(), c.y(), c.z(), CLOSED, c.resistance()));
        }
        var lines = Files.readAllLines(Path.of("approach100.txt"));
        checkInterruption(cells, lines);
        for (var open : List.of(false, true)) {
            var a = Replay.body(lines.get(0));
            var b = Replay.body(lines.get(1));
            b.v.z = 130;
            var solver = new ContactSolver(cells);
            var door = java.util.Arrays.stream(solver.r).filter(c ->
                    c.q.c.x() == X && c.q.c.y() == Y && c.q.c.z() == Z).findFirst().orElseThrow();
            double work = 0;
            double energy = a.energy() + b.energy();
            for (int step = 0; step < 55; step++) {
                if (step == 2 && open) {
                    if (solver.projectDoor(0, X, Y, Z, OPEN) || solver.projectDoor(1, X, Y, Z, "Block{minecraft:air}"))
                        throw new AssertionError("foreign projection accepted");
                    if (!solver.projectDoor(1, X, Y, Z, OPEN))
                        throw new AssertionError("authoritative pressure door not tracked");
                }
                var out = solver.step(a, b, 1. / 60, 32);
                if (out == null) throw new AssertionError("rejected at " + step);
                work += out.spent();
                Replay.check(energy - a.energy() - b.energy(), work, .01);
                Replay.check(solver.receipts(), work, .01);
            }
            if (open && door.q.left != door.q.price) throw new AssertionError("crushed open pressure door");
            if (!open && door.q.left == door.q.price) throw new AssertionError("door outside test footprint");
        }
    }

    static void checkInterruption(List<ReplayMaterials.Cell> cells, List<String> lines) {
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        var solver = new ContactSolver(cells) {
            boolean change = true;

            @Override
            double solve(double dt) {
                var work = super.solve(dt);
                if (change) {
                    change = false;
                    if (!projectDoor(1, X, Y, Z, OPEN)) throw new AssertionError("missing surveyed door");
                }
                return work;
            }
        };
        var expected = new ContactSolver(cells);
        expected.projectDoor(1, X, Y, Z, OPEN);
        var target = expected.step(Replay.body(lines.get(0)), Replay.body(lines.get(1)), 1. / 60, 32);
        if (target == null) throw new AssertionError("invalid control");
        var beforeA = new Replay.BodyState(a);
        var beforeB = new Replay.BodyState(b);
        var denied = solver.step(a, b, 1. / 60, target.passes());
        if (denied != null || solver.receipts() != 0 || Replay.hasImpulse(solver)
                || !beforeA.equals(new Replay.BodyState(a)) || !beforeB.equals(new Replay.BodyState(b)))
            throw new AssertionError("overspent passes or committed stale trial");
        solver.projectDoor(1, X, Y, Z, CLOSED);
        solver.change = true;
        var out = solver.step(a, b, 1. / 60, 32);
        if (out == null || out.passes() != target.passes() + 1 || out.spent() != target.spent())
            throw new AssertionError("did not retry after projection within original pass budget");
    }
}
