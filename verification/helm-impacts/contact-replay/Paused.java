package dev.voidcraft.adapter.vs.contact;

import java.nio.file.Files;
import java.nio.file.Path;

/** Two complete hulls. A stale host cannot accrue work or release the native filter. */
final class Paused {
    public static void main(String[] args) throws Exception {
        var lines = Files.readAllLines(Path.of("approach100.txt"));
        var solver = new ContactSolver(Severity.survey());
        var a = Replay.body(lines.get(0));
        var b = Replay.body(lines.get(1));
        var oldA = Replay.body(lines.get(0));
        var oldB = Replay.body(lines.get(1));
        double dt = 1. / 60;
        if (Envelope.canPause(solver, oldA, oldB, a, b, dt, .02))
            throw new AssertionError("paused in contact");
        // Terminal centre spacing and speeds from step 57347 of the
        // 287 m/s through pass. B then repeated its pose.
        a.v.set(0, 0, 18.13);
        b.v.set(0, 0, 271.75);
        b.p.set(a.p).add(0, 0, 80.61);
        oldA.v.set(a.v);
        oldB.v.set(b.v);
        oldA.p.set(a.p).fma(-dt, a.v);
        oldB.p.set(b.p);
        if (!Envelope.canPause(solver, oldA, oldB, a, b, dt, .02))
            throw new AssertionError("separated ships abandoned edits");
        if (Envelope.canPause(solver, oldA, oldB, a, b, dt, Double.NaN))
            throw new AssertionError("invalid travel bound");
        oldA.p.set(b.p).add(0, 0, 80);
        if (Envelope.canPause(solver, oldA, oldB, a, b, dt, .02))
            throw new AssertionError("missed crossing between disjoint endpoints");
        oldA.p.set(a.p);
        b.v.z = a.v.z = 2400;
        if (Envelope.canPause(solver, oldA, oldB, a, b, dt, .02))
            throw new AssertionError("relative velocity hid a frozen partner");
        System.out.println("paused only outside both full-hull sweeps");
    }
}
