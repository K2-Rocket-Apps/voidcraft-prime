package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.space.ModelVector;
import java.util.Arrays;
import java.util.List;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;

/** Per-voxel material and reveal data. Cached independently of the eye and the scan animation. */
final class TacticalSurface {
    final BoxMesh mesh;
    private final TacticalFolds folds;
    final double unit;
    final double[] radius = new double[3];
    final double[] bound = new double[3];
    final double rows;
    private final double[] row, random, position;
    // holo2.js uses a different, slightly cooler palette on the hull than on internal marks.
    private static final int[] SLOT = {0xff4458, 0x40d0ff, 0xffd040, 0xff9a3c, 0xb080ff, 0xb6f06c, 0xff9fd0, 0x60e090};
    private static final String[] GLOW = {"Glow0", "Glow1", "Glow2", "Glow3", "Glow4", "Glow5", "Glow6", "Glow7"};
    private final double[] emission = new double[8];
    private final int[] material;
    private boolean materialDirty = true;
    private TacticalFaceIndex byBlock;
    private double powered = 1;
    private final int[] packed;
    private final java.util.BitSet used = new java.util.BitSet();
    private double shieldLayer;
    private double show = 1;
    private boolean initial = true;

    static double ownEmission(int group, double shield) {
        // Holo.base lights the hull only when Guns.own has no active shield layer.
        return shield == 0 ? .9 : group == 1 ? shield : 0;
    }

    void illuminate(boolean own, boolean shields, int tab, AimSpec aim,
            double age, double dt, boolean still) {
        var salvo = aim instanceof AimSpec.Salvo s ? s : null;
        boolean picking = !(aim instanceof AimSpec.Centre);
        boolean sweep = !still && !own && picking && age >= 0 && age < .22;
        double k = initial || still ? 1 : 1 - Math.exp(-dt * (own ? 7 : sweep ? 16 : 8));
        if (own) {
            shieldLayer += ((shields ? 1 : 0) - shieldLayer) * k;
            if (!shields && shieldLayer < .001) {
                shieldLayer = 0;
            }
        }
        for (var group : TargetGroup.values()) {
            int i = group.ordinal();
            double strength;
            if (own) {
                emission[i] = ownEmission(i, shieldLayer);
                continue;
            } else if (tab == 1 || salvo != null && salvo.networkIndex() != 0) {
                strength = 0;
            } else if (salvo != null && !salvo.whole() && salvo.parts() == 0 && salvo.mapVersion() == 0) {
                strength = salvo.includes(group) ? .85 : 0;
            } else if (salvo != null && !salvo.whole()) {
                strength = .30;
            } else {
                strength = salvo != null || !picking && tab != 3 ? .9 : .25;
            }
            emission[i] += ((sweep ? Math.min(.1, strength) : strength) - emission[i]) * k;
        }
        show += ((own ? shields ? .8 : .62 : 1) - show) * k;
        initial = false;
    }

    private static int slot(int rgb) {
        for (int i = 0; i < SYSTEM.length; i++) {
            if (rgb == SYSTEM[i]) {
                return i + 1;
            }
        }
        return 0;
    }

    // Software fallback for resource reloads. The live shader mixes the unrounded brightness and opacity.
    private void palette(int tint, double base) {
        for (int i = used.nextSetBit(0); i >= 0; i = used.nextSetBit(i + 1)) {
            // Contacts use only the plating tone and disclosed marks in the first nine slots.
            int id = i % 9;
            double light = TacticalPigment.brightness(i / 9);
            double e = id == 0 ? 0 : emission[id - 1];
            int colour = id == 0 ? 0 : SLOT[id - 1];
            int rgb = 0;
            for (int shift = 0; shift < 24; shift += 8) {
                double v = (tint >> shift & 255) * light * (1 - e) + (colour >> shift & 255) * e;
                rgb |= Math.min(255, (int) Math.round(v)) << shift;
            }
            int alpha = (int) Math.round(255 * (base + (.98 - base) * e));
            packed[i] = (alpha << 24) | rgb;
        }
    }
    private final long[] sorted;
    private final double[][] vertex = new double[4][4];

    TacticalSurface(BoxMesh mesh, HullVoxels own) {
        this.mesh = mesh;
        packed = new int[own == null ? 9 : TacticalPigment.COUNT * 9];
        used.set(0, own == null ? 9 : 1);
        int count = mesh.faces();
        row = new double[count];
        position = new double[count];
        random = new double[count];
        material = new int[count];
        sorted = new long[count];
        double pitch = 0;
        for (int i = 0; i < count; i++) {
            for (int axis = 0; axis < 3; axis++) {
                double base = mesh.at(i, 0, axis);
                pitch = Math.max(pitch, Math.abs(base - mesh.at(i, 2, axis)));
                bound[axis] = Math.max(bound[axis], Math.abs(base));
                bound[axis] = Math.max(bound[axis], Math.abs(mesh.at(i, 2, axis)));
            }
        }
        unit = Math.max(.0001, pitch);
        rows = 2 * bound[1] / unit;
        folds = new TacticalFolds(mesh, unit, bound);
        // Pol.bubble fits in block coordinates. The normalised mesh spans two units.
        radius[0] = bound[0] + 1.5 * unit;
        radius[1] = Math.max(bound[1], .32) + 1.5 * unit;
        radius[2] = bound[2] + 1.5 * unit;
        double far = .81;
        for (int i = 0; i < count; i++) {
            double x = cell(i, 0), y = cell(i, 1), z = cell(i, 2);
            row[i] = (y + bound[1]) / unit;
            position[i] = .5 + z / (2 * bound[2]);
            double hash = Math.sin((x + bound[0]) / unit * 12.99 + row[i] * 78.23
                    + (z + bound[2]) / unit * 37.72) * 43758.5;
            random[i] = hash - Math.floor(hash);
            far = Math.max(far, square(x / radius[0]) + square(y / radius[1]) + square(z / radius[2]));
        }
        for (int axis = 0; axis < 3; axis++) {
            radius[axis] *= Math.sqrt(far) * 1.06 + .02;
        }
    }

    private double cell(int face, int axis) {
        return mesh.centre(face, axis) - .5 * unit * BoxMesh.normalComponent(mesh.normal(face), axis);
    }

    private static double square(double n) {
        return n * n;
    }

    void paintOwn(double x, double y, double z, int pigment, int system) {
        indexFaces();
        int index = 9 * pigment + system;
        used.set(index);
        byBlock.paint(material, x, y, z, index);
        materialDirty = true;
    }

    private void indexFaces() {
        if (byBlock == null) {
            byBlock = new TacticalFaceIndex(material.length, unit, bound);
            for (int i = 0; i < material.length; i++) {
                byBlock.add(i, cell(i, 0), cell(i, 1), cell(i, 2));
            }
            byBlock.finish();
        }
    }

    void disclose(HullSilhouetteProjection shell, List<TargetDesk.Part> parts, TacticalArmament mounts) {
        indexFaces();
        Arrays.fill(material, 0);
        int plants = 0, online = 0;
        for (var part : parts) {
            if (part.type() == dev.voidcraft.model.sensor.SubsystemClass.POWER_PLANT && part.hp() >= 0) {
                plants++;
                if (part.hp() > 45) {
                    online++;
                }
            }
            if (part.cell() != null && mounts.illuminated(part)) {
                var p = part.marker(shell).orElse(null);
                if (p != null) {
                    byBlock.paint(material, p.x(), p.y(), p.z(), part.hp() == 0 ? 0 : slot(part.colour()));
                }
            }
        }
        powered = plants == 0 ? 1 : (double) online / plants;
        materialDirty = true;
    }

    static ModelVector sun(HoloCam eye) {
        return eye.left().scaled(.42).plus(eye.up().scaled(.78)).minus(eye.forward().scaled(.46));
    }

    static double build(double age) {
        double t = Math.min(1, Math.max(0, (age - .12) / 1.65));
        return Math.max(.001, t * t * (3 - 2 * t));
    }

    static double front(double progress, double rows, double jitter) {
        double spread = 2.5 + rows * .30;
        return progress * (rows + 4 + spread) - 2 - jitter * spread;
    }

    private static int channel(double base, double light, double rim, double glow, double fire) {
        return (int) Math.min(255, 127.5 * (base * light + (.5 + .5 * base) * rim + (base + .35) * glow + fire));
    }

    /** The RGB bytes are the plating swatch. The remaining byte identifies one of nine slots and six normals. */
    static int vertexMaterial(int material, int normal) {
        return ((material % 9 * 6 + normal) << 24) | TacticalPigment.swatch(material / 9);
    }

    /** Lighting is per draw. The buffer follows changes to block assignments, including withdrawn disclosures. */
    static final class Upload {
        private int[] faces;

        boolean changed(int[] material) {
            return !Arrays.equals(faces, material);
        }

        void remember(int[] material) {
            if (faces == null) {
                faces = material.clone();
            } else {
                System.arraycopy(material, 0, faces, 0, material.length);
            }
        }
    }

    private final Upload uploaded = new Upload();
    private VertexBuffer vertices;

    void release() {
        if (vertices != null) {
            vertices.close();
            vertices = null;
        }
    }

    /** Coordinates are local. Cut, build, highlights, lighting and camera stay in the shader. */
    private void bindMesh() {
        boolean fresh = vertices == null;
        if (fresh) {
            vertices = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        vertices.bind();
        if (!fresh && (!materialDirty || !uploaded.changed(material))) {
            materialDirty = false;
            return;
        }
        var buffer = HoloDraw.begin();
        for (int i = 0; i < mesh.faces(); i++) {
            int vertexColour = vertexMaterial(material[i], mesh.normal(i));
            for (int j = 0; j < 4; j++) {
                HoloDraw.vertex(buffer, mesh.at(i, j, 0), mesh.at(i, j, 1), mesh.at(i, j, 2), vertexColour);
            }
        }
        vertices.upload(buffer.end());
        uploaded.remember(material);
        materialDirty = false;
    }

    static void clearDepth() {
        RenderSystem.depthMask(true);
        RenderSystem.clearDepth(1);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    /** The table scissor limits both clears. Only the nearest surviving fragment supplies colour. */
    boolean render(BridgeGlass g, HoloCam eye, double build, double cut, double glass, double wave, double impact,
            double cx, double cy, int tint, boolean own, double dim, double light) {
        double opacity = .8 * (own ? show : 1 - .26 * glass);
        var program = BridgePrograms.VOXELS.shader();
        if (program == null || program.getUniform("Pose") == null || program.getUniform("Style") == null
                || program.getUniform(GLOW[0]) == null) {
            palette(tint, opacity);
            draw(g, eye, build, cut, wave, impact);
            return false;
        }
        g.p.flushText();
        double scale = g.k / g.p.px;
        double cells = 1;
        double range = Math.sqrt(square(eye.eyeX()) + square(eye.eyeY()) + square(eye.eyeZ()));
        while (cells < 1024 && cells * eye.focal() * unit / (range * g.p.px) < 7) {
            cells *= 2;
        }
        double intensity = wave < 0 ? 0 : .9 * Math.max(0, Math.min(1, (1.5 - wave) * 2));
        double plane = cut >= mesh.highest() ? rows + 2 : (cut + bound[1]) / unit;
        HoloDraw.normal();
        BridgePrograms.VOXELS.bind(g.f);
        program.safeGetUniform("Eye").set((float) eye.eyeX(), (float) eye.eyeY(), (float) eye.eyeZ(), (float) unit);
        BridgePrograms.axes(program, eye);
        var sun = sun(eye);
        program.safeGetUniform("Sun").set((float) sun.x(), (float) sun.y(), (float) sun.z());
        program.safeGetUniform("Lens").set((float) cx, (float) cy, (float) eye.focal(), (float) opacity);
        for (int i = 0; i < SLOT.length; i++) {
            int colour = SLOT[i];
            program.safeGetUniform(GLOW[i]).set((colour >> 16 & 255) / 255f, (colour >> 8 & 255) / 255f,
                    (colour & 255) / 255f, (float) emission[i]);
        }
        program.safeGetUniform("Pose").set(g.p.graphics.pose().last().pose());
        program.safeGetUniform("Size").set((float) (2 * bound[0] / unit), (float) rows,
                (float) (2 * bound[2] / unit), (float) cells);
        program.safeGetUniform("Tint").set((tint >> 16 & 255) / 255f, (tint >> 8 & 255) / 255f,
                (tint & 255) / 255f, (float) dim);
        program.safeGetUniform("Reveal").set((float) build, (float) plane, (float) impact, (float) g.p.alpha);
        program.safeGetUniform("Effects").set((float) ((1.06 - 1.12 * Math.min(1.2, wave)) * 2 * bound[2] / unit),
                (float) intensity, (float) Math.max(2, scale), (float) (powered * light));
        boolean retained = false;
        try {
            clearDepth();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            if (mesh.faces() > 0) {
                try {
                    bindMesh();
                    var model = RenderSystem.getModelViewMatrix();
                    var projection = RenderSystem.getProjectionMatrix();
                    RenderSystem.colorMask(false, false, false, false);
                    vertices.drawWithShader(model, projection, program);
                    RenderSystem.colorMask(true, true, true, true);
                    RenderSystem.depthMask(false);
                    vertices.drawWithShader(model, projection, program);
                } finally {
                    VertexBuffer.unbind();
                }
            } else {
                RenderSystem.depthMask(false);
            }
            folds.draw(g, eye, cx, cy, unit, bound, plane, build,
                    TacticalFolds.opacity(own, glass, dim), tint);
            retained = true;
            return true;
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            if (!retained) {
                clearDepth();
            }
            HoloDraw.normal();
            HoloDraw.restore();
        }
    }

    private void draw(BridgeGlass g, HoloCam eye, double build, double cut, double wave, double impact) {
        int faces = 0;
        for (int i = 0; i < mesh.faces(); i++) {
            if (row[i] - .5 > (cut + bound[1]) / unit || build < 1 && row[i] > front(build, rows, random[i])) {
                continue;
            }
            double x = mesh.centre(i, 0), y = mesh.centre(i, 1), z = mesh.centre(i, 2);
            int normal = mesh.normal(i);
            if ((eye.eyeX() - x) * BoxMesh.normalComponent(normal, 0)
                    + (eye.eyeY() - y) * BoxMesh.normalComponent(normal, 1)
                    + (eye.eyeZ() - z) * BoxMesh.normalComponent(normal, 2) < 0) {
                continue;
            }
            eye.toCamera(x, y, z, vertex[0]);
            sorted[faces++] = ((long) (-vertex[0][2] * 100000) << 32) | i;
        }
        Arrays.sort(sorted, 0, faces);
        var sun = sun(eye);
        for (int k = 0; k < faces; k++) {
            int i = (int) sorted[k];
            boolean valid = true;
            for (int j = 0; j < 4; j++) {
                valid &= eye.project(mesh.at(i, j, 0), Math.min(mesh.at(i, j, 1), cut), mesh.at(i, j, 2), vertex[j]);
            }
            if (!valid) {
                continue;
            }
            double dx = eye.eyeX() - mesh.centre(i, 0), dy = eye.eyeY() - mesh.centre(i, 1);
            double dz = eye.eyeZ() - mesh.centre(i, 2);
            int n = mesh.normal(i);
            double nx = BoxMesh.normalComponent(n, 0), ny = BoxMesh.normalComponent(n, 1);
            double nz = BoxMesh.normalComponent(n, 2);
            double facing = (dx * nx + dy * ny + dz * nz) / Math.sqrt(dx * dx + dy * dy + dz * dz);
            double rim = Math.pow(Math.max(0, 1 - facing), 2.5);
            double incidence = sun.x() * nx + sun.y() * ny + sun.z() * nz;
            double light = (.30 + .70 * Math.max(0, incidence)) * (.85 + random[i] * .3);
            double band = (row[i] - (-1 + (g.time * .2 % 1) * (rows + 2))) / Math.max(1.4, rows * .02);
            light += .25 * Math.exp(-band * band);
            double glow = build < 1 ? 1.5 * Math.exp(-(front(build, rows, random[i]) - row[i]) * 6 / (rows + 5)) : 0;
            if (wave >= 0 && wave < 1.5) {
                glow += .9 * Math.min(1, (1.5 - wave) * 2)
                        * Math.exp(-square((position[i] - 1.06 + 1.12 * wave) / (.035 + unit / (2 * bound[2]))));
            }
            double heat = cut < mesh.highest() ? .5 * Math.exp(-Math.max(0, cut - mesh.centre(i, 1)) * 2.2 / unit) : 0;
            if (random[i] > .74) {
                heat += impact * .8;
            }
            int base = packed[material[i]] & 0xffffff;
            int rgb = channel((base >> 16 & 255) / 255.0, light, rim, glow, heat) << 16
                    | channel((base >> 8 & 255) / 255.0, light, rim, glow, heat * .62) << 8
                    | channel((base & 255) / 255.0, light, rim, glow, heat * .22);
            double alpha = Math.min(1, Math.max((packed[material[i]] >>> 24) / 255., glow * .9));
            g.p.quad(vertex[0][0], vertex[0][1], vertex[1][0], vertex[1][1], vertex[2][0], vertex[2][1],
                    vertex[3][0], vertex[3][1], rgb, alpha);
        }
    }
}
