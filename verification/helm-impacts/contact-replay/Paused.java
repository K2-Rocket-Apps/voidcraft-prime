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
        // Orbit164, 32819 -> 32825. The target froze at a terrain chunk
        // boundary while edits moved Classic's centre in the shipyard.
        // Reconstruct both world centres from the same surviving material.
        oldA.origin.set(-28669951.541841347, 132.39236196570815, 12290050.960456092);
        a.origin.set(-28669951.56271317, 132.3827145111731, 12290051.149347862);
        oldA.q.set(.05331639810986695, -.02763888823853733, .004721158004484909, .9981839330587449);
        a.q.set(oldA.q);
        oldA.p.set(.02201092505660836, 124.4944803464093, 136.00685526574094);
        oldA.v.set(-.5384325120843266, -1.0302623485615665, 44.871304673533785);
        a.origin.sub(oldA.origin, a.p).rotate(oldA.q).add(oldA.p);
        a.p.z = Math.nextUp(a.p.z);
        if (!ContactSolver.stalled(oldA, a, dt, solver.boundsA))
            throw new AssertionError("mass rebase turned a frozen hull into a fresh impact");
        a.p.fma(dt, oldA.v);
        if (ContactSolver.stalled(oldA, a, dt, solver.boundsA))
            throw new AssertionError("centre update hid real material travel");
        System.out.println("paused only outside both full-hull sweeps");
    }
}
