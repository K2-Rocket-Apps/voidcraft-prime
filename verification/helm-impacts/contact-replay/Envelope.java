package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Manifold.*;

import org.joml.Vector3d;

/** Conservative lower bound on native separation up to one metre. */
final class Envelope {
    private Envelope() {}

    static double clearance(ContactSolver solver, Body a, Body b) {
        Manifold grid = solver.grid;
        if (grid.left.length == 0 || grid.right.length == 0) return Double.NEGATIVE_INFINITY;
        grid.axes(a, b);
        // Failed cells may still exist until edits and shape rebuilds finish. Use the
        // full original cubes, including cells with zero remaining material work.
        var centre = new Vector3d();
        var delta = new Vector3d();
        double gap = 1;
        for (var x : solver.l) {
            ContactSolver.placeCube(x, a);
            x.q.center.sub(b.p, centre);
            b.q.transformInverse(centre);
            centre.add(b.origin).sub(grid.lx + .5, grid.ly + .5, grid.lz + .5);
            int x0 = Math.max(0, (int) Math.ceil(centre.x - grid.span[3] - gap));
            int x1 = Math.min(grid.nx - 1, (int) Math.floor(centre.x + grid.span[3] + gap));
            int y0 = Math.max(0, (int) Math.ceil(centre.y - grid.span[4] - gap));
            int y1 = Math.min(grid.ny - 1, (int) Math.floor(centre.y + grid.span[4] + gap));
            int z0 = Math.max(0, (int) Math.ceil(centre.z - grid.span[5] - gap));
            int z1 = Math.min(grid.nz - 1, (int) Math.floor(centre.z + grid.span[5] + gap));
            for (int i = x0; i <= x1; i++)
                for (int j = y0; j <= y1; j++)
                    for (int k = z0; k <= z1; k++) {
                        if (solver.at(i, j, k) == null) continue;
                        // The lattice key already gives the original target centre.
                        delta.set(centre.x - i, centre.y - j, centre.z - k).rotate(b.q);
                        double separation = Double.NEGATIVE_INFINITY;
                        for (int d = 0; d < 15 && separation < gap; d++)
                            if (grid.span[d] > 0)
                                separation = Math.max(separation,
                                        Math.abs(delta.dot(grid.axes[d])) - grid.span[d]);
                        gap = Math.min(gap, separation);
                        if (gap <= 0) return gap;
                    }
        }
        return gap - 1e-7;
    }
}
