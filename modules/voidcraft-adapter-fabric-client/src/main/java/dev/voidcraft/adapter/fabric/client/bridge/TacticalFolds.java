package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import java.util.Arrays;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** The demo's folds, merged once along each grid axis. No seams across a flat panel. */
final class TacticalFolds {
    private final int[] folds;

    TacticalFolds(BoxMesh mesh, double unit, double[] bound) {
        // The close-up mesh is capped at 160 cells per axis. Pack a grid line and offset
        // into the high 26 bits. The low bits describe the wall that meets it.
        int[] edges = new int[mesh.faces() * 4];
        int count = 0;
        for (int i = 0; i < mesh.faces(); i++) {
            for (int j = 0; j < 4; j++) {
                if (!mesh.outlined(i, j)) {
                    continue;
                }
                int k = (j + 1) % 4;
                int a = mesh.at(i, j, 0) != mesh.at(i, k, 0) ? 0 : mesh.at(i, j, 1) != mesh.at(i, k, 1) ? 1 : 2;
                int u = (a + 1) % 3, v = (a + 2) % 3;
                int x = (int) Math.round((Math.min(mesh.at(i, j, a), mesh.at(i, k, a)) + bound[a]) / unit);
                int y = (int) Math.round((mesh.at(i, j, u) + bound[u]) / unit);
                int z = (int) Math.round((mesh.at(i, j, v) + bound[v]) / unit);
                int wall = mesh.normal(i) / 2 == u ? v : u;
                int inward = mesh.centre(i, wall) > mesh.at(i, j, wall) ? 1 : 0;
                edges[count++] = a << 28 | y << 20 | z << 12 | x << 4 | mesh.normal(i) << 1 | inward;
            }
        }
        Arrays.sort(edges, 0, count);
        int cursor = 0;
        int[] runs = new int[count * 2];
        for (int i = 0; i < count;) {
            int start = edges[i] >>> 4;
            int first = i++;
            while (i < count && edges[i] >>> 4 == start) {
                i++;
            }
            // On a concave fold the neighbouring face extends along the first face's normal.
            boolean inner = i - first == 2 && (edges[first] >> 1 & 1) != (edges[first + 1] & 1);
            int line = start >>> 8 | (inner ? 1 << 18 : 0);
            if (cursor > 0 && runs[cursor - 2] == line && (runs[cursor - 1] & 255) == (start & 255)) {
                runs[cursor - 1]++;
            } else {
                runs[cursor++] = line;
                runs[cursor++] = (start & 255) << 8 | (start & 255) + 1;
            }
        }
        folds = Arrays.copyOf(runs, cursor);
    }

    int count() {
        return folds.length / 2;
    }

    int concave() {
        int total = 0;
        for (int i = 0; i < folds.length; i += 2) {
            total += folds[i] >> 18;
        }
        return total;
    }

    static double opacity(boolean own, double glass, double dim) {
        return .7 * (own ? 1 : 1 - .30 * glass) * (1 - .7 * dim);
    }

    void draw(BridgeGlass g, HoloCam eye, double cx, double cy, double unit,
            double[] bound, double plane, double build, double opacity, int tint) {
        var program = BridgePrograms.EDGES.shader();
        if (program == null || program.getUniform("Pose") == null || folds.length == 0) {
            return;
        }
        BridgePrograms.EDGES.bind(g.f);
        program.safeGetUniform("Eye").set((float) eye.eyeX(), (float) eye.eyeY(), (float) eye.eyeZ(), (float) unit);
        BridgePrograms.axes(program, eye);
        program.safeGetUniform("Lens").set((float) cx, (float) cy, (float) eye.focal(), (float) g.p.px);
        program.safeGetUniform("Pose").set(g.p.graphics.pose().last().pose());
        double high = build >= 1 ? plane : Math.min(plane, build * 1.7 * (2 * bound[1] / unit + 4) - 3.5);
        program.safeGetUniform("Edge").set((float) (high * unit - bound[1]), (float) g.k,
                (float) (opacity * g.p.alpha), 0f);
        program.safeGetUniform("Tint").set((tint >> 16 & 255) / 255f, (tint >> 8 & 255) / 255f,
                (tint & 255) / 255f, 1f);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        var buffer = HoloDraw.begin();
        double[] start = new double[3];
        for (int i = 0; i < folds.length; i += 2) {
            int line = folds[i], axis = line >> 16 & 3, u = (axis + 1) % 3, v = (axis + 2) % 3;
            int from = folds[i + 1] >> 8, length = (folds[i + 1] & 255) - from;
            start[axis] = from * unit - bound[axis];
            start[u] = (line >> 8 & 255) * unit - bound[u];
            start[v] = (line & 255) * unit - bound[v];
            int packed = axis << 16 | length << 8 | line >> 18;
            for (int j = 0; j < 4; j++) {
                HoloDraw.vertex(buffer, start[0], start[1], start[2], packed);
            }
        }
        // The edge shader uses MAX so overlapping folds never turn white. MAX ignores
        // alpha factors. Restore the equation even when the next effects batch is empty.
        try {
            RenderSystem.blendEquation(GL14.GL_MAX);
            HoloDraw.end();
        } finally {
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
        }
    }
}
