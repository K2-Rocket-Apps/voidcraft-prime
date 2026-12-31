package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.tactical.TargetPageModel.Shield.Presence;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.opengl.GL11;

/** Block faces and the light table use the same camera as picks. No world lookups for a contact. */
final class BridgeTable {
    private final double[] a = new double[4], b = new double[4], c = new double[4], d = new double[4];
    private long token = -1, born;
    final TacticalReveal reveal = new TacticalReveal();
    private final TacticalReveal.Discovery discovery = new TacticalReveal.Discovery();
    boolean warming;
    private BridgeGlass g;
    private HoloCam camera;
    private Box area;
    private double build;
    final double[] charge = new double[6];
    int windowMask;
    int selectedFace;
    boolean firing;
    boolean picksOffline;
    boolean outOfFight;
    long completedAt = -1;
    private double dim;
    private double roll;

    // Sim.step lists the projected ship only after confirmed combat loss. A repair rights it.
    static double listStep(double angle, double dt, boolean disabled, boolean still) {
        return disabled && !still ? angle + (.34 - angle) * Math.min(.1, Math.max(0, dt)) * .35 : 0;
    }
    private double centreX, centreY;
    private final TacticalImpacts impacts = new TacticalImpacts();
    private final TacticalEye eye = new TacticalEye();
    private final TacticalParts components = new TacticalParts();
    private boolean partDepth;
    dev.voidcraft.client.tactical.holo.WeaponFamily gun;
    boolean fixed;
    boolean sheetOpen;
    final Orbit orbit = new Orbit();

    static final class Orbit {
        private long touched, slowUntil;
        double x, y;

        void reset(long now, boolean own) {
            touched = now - (own ? 5000 : 3000);
            slowUntil = own ? now : now + 2100;
            x = y = 0;
        }

        void touch(long now) {
            touched = slowUntil = now;
        }

        boolean entering(long now) {
            return now < slowUntil;
        }

        boolean idle(long now) {
            return now - touched > 5000;
        }

        double advance(long now, double dt, boolean dragging, boolean slicing, boolean paused) {
            if (dragging && !slicing) {
                touch(now);
            }
            return paused || !idle(now) ? 0 : .10 * dt;
        }

        void pan(double toX, double toY, double fraction) {
            x += (toX - x) * fraction;
            y += (toY - y) * fraction;
        }
    }

    void orient(long now, boolean locked) {
        fixed = locked;
        spin = 0;
        orbit.touch(now - 3000);
        eye.centre();
    }

    private final TacticalBarrels barrels = new TacticalBarrels();
    private TacticalOwnBlocks ownBlocks;
    private final TacticalMarks marks = new TacticalMarks();
    private final long[] found = new long[144];
    private FireResult lastResult;

    double slice() {
        return slice;
    }

    boolean assembled() {
        return surface != null && build >= 1;
    }

    void releaseSurface() {
        if (surface != null) {
            surface.release();
            surface = null;
        }
        source = disclosed = null;
        lightingReport = null;
        mounts = TacticalArmament.EMPTY;
        ownBlocks = null;
        inventory = List.of();
    }

    void forgetUndisclosed(TacticalHoloFrame frame) {
        if (token > 0 && (!frame.seatDesignates() || frame.designated.token().value() != token
                || HullSilhouetteClientState.shown(frame.designated.token(), frame.science).isEmpty())) {
            token = -1;
            discovery.clear();
            releaseSurface();
            impacts.reset();
        }
    }

    String orbitState() {
        return " spin=" + spin + " yaw=" + yaw + " buildMs=" + (last - born)
                + " tableMs=" + last + " pitch=" + pitch + " lift=" + lift + " slice=" + slice;
    }

    // Sample the camera actually used for the last draw, including the opening swing
    // before an explicit pick is acknowledged. Never report the previous contact's mesh.
    String projectorSample() {
        if (camera == null || area == null || !warming && surface == null) {
            return "";
        }
        double angle = Math.atan2(camera.left().z(), camera.left().x());
        double elevation = Math.asin(-camera.forward().y());
        double base = Math.min(area.w() * 1.68, (area.h() - g.u(8)) * 1.62);
        int resolution = !warming && source instanceof HullSilhouetteProjection hull ? hull.resolution() : 0;
        return angle + "\t" + elevation + "\t" + camera.focal() / base + "\t" + resolution;
    }

    String listState() {
        return roll > 0 && token > 0 && !warming ? " listRad=" + roll : "";
    }

    long buildMillis(long expected) {
        return surface == null || token <= 0 || token != expected ? -1 : last - born;
    }

    void begin(BridgeGlass glass, Box box) {
        g = glass;
        area = box;
        g.p.clip(box.x(), box.y(), box.w(), box.h());
    }

    private void field(double x, double y, int tint, double strength) {
        var shader = BridgePrograms.FIELD.shader();
        if (shader == null || shader.getUniform("Field") == null) {
            g.pass(BridgePrograms.GLASS);
            g.fill(area.x(), area.y(), area.w(), area.h(), 0x0c1b24, 1);
            return;
        }
        g.pass(BridgePrograms.FIELD);
        shader.safeGetUniform("Field").set((float) x, (float) (g.h - y), (float) area.h(), (float) strength);
        g.fill(area.x(), area.y(), area.w(), area.h(), tint, 1);
        g.p.flush();
    }

    void end() {
        g.p.unclip();
        g.pass(BridgePrograms.GLASS);
    }

    void deck(double x, double y, double r, double rise) {
        g.pass(BridgePrograms.PROJECTION);
        g.p.additive();
        double h = r * rise;
        g.p.bloom(x, y, r * 1.22, 0x59b4d0, .4);
        for (int i = 0; i < 192; i++) {
            double t = Math.PI * i / 96, next = t + Math.PI / 96;
            double dx = r * Math.cos(t), dy = h * Math.sin(t);
            double nx = r * Math.cos(next), ny = h * Math.sin(next);
            g.p.quad(x, y, x + dx, y + dy, x + nx, y + ny, x, y, 0x4595b1, .12);
            g.p.line(x + dx, y + dy, x + nx, y + ny, 0x63eeff, .31, 6);
            g.p.line(x + dx, y + dy, x + nx, y + ny, 0xbaffff, .92, 1.5);
            g.p.line(x + dx * .94, y + dy * .94, x + nx * .94, y + ny * .94, CYAN, .29, .85);
            for (int j = 1; j <= 4; j++) {
                double step = j * .21;
                g.p.line(x + step * dx, y + step * dy, x + step * nx, y + step * ny,
                        CYAN, rise > .55 ? .21 : .085, .66);
            }
            if (i % 6 != 0) {
                g.p.line(x + dx * 1.036, y + dy * 1.036, x + nx * 1.036, y + ny * 1.036, CYAN, .52, 1);
            }
            if (i % 2 == 0) {
                double s = i % 8 == 0 ? .91 : .955;
                g.p.line(x + s * dx, y + s * dy, x + dx, y + dy, INK, .72, 1);
            }
        }
        double angle = .57 + .018 * g.time, co = Math.cos(angle), si = Math.sin(angle);
        for (int j = -7; j <= 7; j++) {
            double q = j * .125, span = Math.sqrt(.88 - q * q);
            for (int axis = 0; axis < 2; axis++) {
                double u = axis == 0 ? co : -si, v = axis == 0 ? si : co;
                g.p.line(x + r * (q * v - span * u), y - h * (q * u + span * v),
                        x + r * (q * v + span * u), y - h * (q * u - span * v), INK, .105, .55);
            }
        }
        for (int i = 0; i < 30; i++) {
            double t = i * 7.93;
            double px = x + Math.cos(t) * r * .73, py = y + Math.sin(t) * h * .73;
            double high = (i * .312 + g.time * .17) % 1;
            g.p.line(px, py - high * h, px, py - high * h - 13, CYAN, .25 * (1 - high), .8);
        }
    }

    private TacticalSurface surface;
    private Object source, disclosed;
    private ContactProjection lightingReport;
    private TacticalArmament mounts = TacticalArmament.EMPTY;
    private List<TargetDesk.Part> inventory = List.of();
    private long last, strikeAt;
    private final SurveyPulse surveyPulse = new SurveyPulse();

    /** A newly disclosed batch lights the table. Hits and slot renumbering leave it alone. */
    static final class SurveyPulse {
        private long contact, discovered = -1;
        private int known;

        void observe(long token, int parts, long now) {
            if (token != contact || token <= 0) {
                contact = token;
                known = parts;
                discovered = -1;
            } else if (parts > known) {
                known = parts;
                discovered = now;
            }
        }

        double phase(long now) {
            long elapsed = now - discovered;
            return discovered >= 0 && elapsed >= 0 && elapsed < 1100 ? elapsed / 1100. : -1;
        }
    }
    private double spin, yaw, pitch, zoom, lift, slice = 1, glass;
    private double tableLight = .85;
    private dev.voidcraft.model.space.ModelVector struck;
    private final double[] ends = new double[4], starts = new double[4];

    private void line(double x, double y, double z, double u, double v, double w, int rgb, double alpha, double width) {
        if (project(x, y, z, starts) && project(u, v, w, ends)) {
            g.p.line(starts[0], starts[1], ends[0], ends[1], rgb, alpha, width);
        }
    }

    private void loop(double rx, double y, double rz, int n, int rgb, double alpha, double width) {
        for (int i = 0; i < n; i++) {
            double q = i * 2 * Math.PI / n, t = q + 2 * Math.PI / n;
            line(Math.cos(q) * rx, y, Math.sin(q) * rz, Math.cos(t) * rx, y, Math.sin(t) * rz,
                    rgb, alpha, width);
        }
    }

    static double rnd(int seed) {
        double v = Math.sin(seed * 12.9898) * 43758.5453;
        return v - Math.floor(v);
    }

    private void rings(double floor, double radius) {
        if (project(0, floor, 0, a)) {
            g.p.bloom(a[0], a[1], Math.min(area.w(), a[3] * 1.3), 0x59b4d0, .34);
        }
        double amount = tableLight;
        for (int i = 0; i < 144; i++) {
            double q = i * Math.PI / 72, t = (i + 1) * Math.PI / 72;
            double x = radius * Math.cos(q), z = radius * Math.sin(q);
            double sweep = Math.pow(Math.max(0, Math.cos(q - g.time * Math.PI / 4)), 32);
            if (project(0, floor, 0, a) && project(x, floor, z, b)
                    && project(radius * Math.cos(t), floor, radius * Math.sin(t), c)) {
                g.p.quad(a[0], a[1], b[0], b[1], c[0], c[1], a[0], a[1], CYAN, (.08 + .13 * sweep) * amount);
            }
            if (i % 2 == 0) {
                double inner = i % 6 == 0 ? .925 : .96;
                line(x * inner, floor, z * inner, x, floor, z, INK, .87 * amount, 1.3);
            }
            if (i % 12 < 10) {
                line(x * 1.035, floor, z * 1.035, Math.cos(t) * 1.035 * radius, floor, Math.sin(t) * 1.035 * radius,
                        CYAN, amount, 1.65);
            }
        }
        loop(radius, floor, radius, 144, CYAN, .21 * amount, 9);
        loop(radius, floor, radius, 144, CYAN, .46 * amount, 4);
        loop(radius, floor, radius, 144, INK, amount, 1.5);
        loop(.92 * radius, floor, .92 * radius, 144, CYAN, .52 * amount, .75);
        for (int i = -7; i <= 7; i++) {
            double v = i * .125 * radius, u = Math.sqrt(.88 * radius * radius - v * v);
            line(v, floor, -u, v, floor, u, CYAN, .13 * amount, .68);
            line(-u, floor, v, u, floor, v, CYAN, .13 * amount, .68);
        }
    }

    private final double[][] corners = new double[4][4];
    private final Map<BoxMesh, TacticalSurface> miniatures = new IdentityHashMap<>();
    private final Map<BoxMesh, Boolean> visible = new IdentityHashMap<>();

    private OwnShipHull.Model chartShip;
    private BoxMesh chartMesh;

    BoxMesh ownMiniature(TacticalHoloFrame f) {
        var ship = f.own.orElse(null);
        if (chartShip != ship) {
            chartShip = ship;
            chartMesh = ship == null ? null : ship.mesh();
            var hull = f.ship.map(ShipHologram::of).map(ShipHologram::voxels).orElse(null);
            if (ship != null && hull != null) {
                chartMesh = BoxMesh.closeUp(hull.sizeX(), hull.sizeY(), hull.sizeZ(), hull::occupied);
            }
        }
        return chartMesh;
    }

    void finishPlot() {
        miniatures.keySet().retainAll(visible.keySet());
        visible.clear();
    }

    void plot(double angle, double elevation, double power, boolean fleet) {
        yaw = angle;
        pitch = elevation;
        centreX = area.x() + area.w() * .5;
        centreY = area.y() + area.h() * (fleet ? .48 : .46);
        double focal = Math.min(area.w() * 1.68, area.h() * 1.62) * power;
        camera = HoloCam.orbit(area.x(), centreY - area.h() * .5, area.w(), area.h(), angle, elevation,
                3.5, 0, 0, 0, 2 * Math.atan(area.h() * .5 / focal));
        field(centreX, centreY + area.h() * .12, CYAN, 1);
        emitter(-.62, 1, true, CYAN);
        if (!fleet) {
            for (double metres : new double[] {150, 400, 900}) {
                double r = TacticalPlot.rangeRadius(metres);
                loop(r, -.616, r, 96, CYAN, .35, .65 * g.k);
                if (metres >= 400 && project(-r * .707, -.62, -r * .707, a)) {
                    g.pass(BridgePrograms.GLASS);
                    g.print((int) metres + " M", a[0], a[1], 45 * g.k, .8, DIM, 1);
                    g.pass(BridgePrograms.PROJECTION);
                }
            }
        }
    }

    void bearing(double x, double z, int colour) {
        g.pass(BridgePrograms.PROJECTION);
        double phase = g.f.config.motionReduced() ? 0 : g.time;
        double wave = phase * .9 % 1;
        loopAt(x, z, .055 + wave * .12, colour, 1 - wave);
        for (int i = 0; i < 16; i++) {
            double p = i / 16., q = (i + .5) / 16.;
            line(x * p, -.61, z * p, x * q, -.61, z * q, colour, .35 + .65 * ((phase * 1.4 - p + 1) % 1),
                    .83 * g.k);
        }
    }

    boolean spot(double x, double y, double z, double[] out) {
        return project(x, y, z, out) && area.holds(out[0], out[1]);
    }

    void fleetGrid(double ownX, double ownZ, double range) {
        double step = TacticalPlot.step(range) * .92 / range;
        for (int i = 1; i <= 4 && step * i <= 1.05; i++) {
            floorMark(ownX, ownZ, step * i, CYAN, .22, 64, 0, .55 * g.k);
        }
        for (int i = -3; i <= 3; i++) {
            double q = i * .25, h = Math.sqrt(1 - q * q);
            line(q, -.618, -h, q, -.618, h, CYAN, .07, .45 * g.k);
            line(-h, -.618, q, h, -.618, q, CYAN, .07, .45 * g.k);
        }
    }

    void fleetMark(double x, double z, int side, int tint, boolean selected) {
        g.pass(BridgePrograms.PROJECTION);
        if (side == 0) {
            loopAt(x, z, .04, tint, .9);
        } else if (side >= 1 && side <= 4) {
            int count = side == 4 ? 3 : side == 1 ? 24 : 4;
            double turn = side == 4 ? Math.PI : side == 2 ? Math.PI / 4 : 0;
            floorMark(x, z, .045, tint, .95, count, turn, .9 * g.k);
            if (side == 1 && project(x, -.614, z, a)) {
                g.p.bloom(a[0], a[1], g.k * 2, tint, .76);
            }
        }
        if (selected) {
            double wave = g.f.config.motionReduced() ? .5 : (g.time * .9) % 1;
            loopAt(x, z, .05 + wave * .08, tint, 1 - wave);
        }
    }

    boolean miniature(BoxMesh mesh, double x, double y, double z, double heading, double length, int tint,
            double[] point, boolean fleet, boolean own) {
        if (!project(x, y, z, point)) {
            return false;
        }
        g.pass(BridgePrograms.PROJECTION);
        double stem = fleet ? length * .2 : own ? .06 : .05;
        line(x, -.62, z, x, y - stem, z, tint, (own ? .7 : .6) - (fleet ? .1 : 0), (fleet ? .6 : .75) * g.k);
        if (!fleet && !own) {
            loopAt(x, z, .055, tint, .9);
        }
        if (mesh == null) {
            g.p.ring(point[0], point[1], 4 * g.k, tint, .93, 1.15 * g.k);
            return true;
        }
        double co = Math.cos(heading), si = Math.sin(heading);
        double scale = length / 2;
        if (mesh.faces() != 0 && BridgePrograms.VOXELS.shader() != null) {
            // Bring the plot camera into this ship's local coordinates so the voxel shader
            // can use the exact same face normals, folds and depth as on the target table.
            visible.put(mesh, true);
            var ship = miniatures.computeIfAbsent(mesh, m -> new TacticalSurface(m, null));
            var local = HoloCam.orbit(area.x(), centreY - area.h() * .5, area.w(), area.h(),
                    yaw + heading, pitch, 3.5 / scale, (z * si - x * co) / scale, -y / scale,
                    -(x * si + z * co) / scale, 2 * Math.atan(area.h() * .5 / camera.focal()));
            if (ship.render(g, local, 1, mesh.highest() + .001, 0, -1, 0,
                    centreX, centreY, tint, false, 0, 1)) {
                TacticalSurface.clearDepth();
            }
            return true;
        }
        g.pass(BridgePrograms.HULL);
        for (int i = 0; i < mesh.faces(); i++) {
            int normal = mesh.normal(i);
            double nx = BoxMesh.normalComponent(normal, 0), ny = BoxMesh.normalComponent(normal, 1);
            double nz = BoxMesh.normalComponent(normal, 2);
            double u = nx * co + nz * si, v = nz * co - nx * si;
            if (u * (camera.eyeX() - x) + ny * (camera.eyeY() - y) + v * (camera.eyeZ() - z) <= 0) {
                continue;
            }
            for (int j = 0; j < 4; j++) {
                double dx = mesh.at(i, j, 0), dz = mesh.at(i, j, 2);
                project(x + scale * (dx * co + dz * si), y + scale * mesh.at(i, j, 1),
                        z + scale * (dz * co - dx * si), corners[j]);
            }
            double light = .22 + .33 * Math.max(0, -.42 * u + .78 * ny + .46 * v);
            int rgb = (int) ((tint >> 16) * light) << 16 | (int) ((tint >> 8 & 255) * light) << 8
                    | (int) ((tint & 255) * light);
            g.p.quad(corners[0][0], corners[0][1], corners[1][0], corners[1][1],
                    corners[2][0], corners[2][1], corners[3][0], corners[3][1], rgb, .96);
        }
        return true;
    }

    private void loopAt(double x, double z, double radius, int colour, double opacity) {
        floorMark(x, z, radius, colour, opacity, 24, 0, .65 * g.k);
    }

    private void floorMark(double x, double z, double radius, int colour, double opacity, int count,
            double turn, double width) {
        double step = 2 * Math.PI / count;
        for (int i = 0; i < count; i++) {
            double t = turn + i * step, u = t + step;
            line(x + radius * Math.sin(t), -.614, z + radius * Math.cos(t),
                    x + radius * Math.sin(u), -.614, z + radius * Math.cos(u), colour, opacity, width);
        }
    }

    static float integrity(boolean target, int lit, int count) {
        return target && lit > 0 && lit <= count ? (float) lit / count : -1f;
    }

    private void emitter(double floor, double radius, boolean map, int tint) {
        var shader = BridgePrograms.TABLE.shader();
        if (shader != null && shader.getUniform("Table") != null) {
            g.pass(BridgePrograms.TABLE);
            shader.safeGetUniform("Eye").set((float) camera.eyeX(), (float) camera.eyeY(), (float) camera.eyeZ(),
                    (float) camera.focal());
            shader.safeGetUniform("Orbit").set((float) Math.cos(yaw), (float) Math.sin(yaw),
                    (float) Math.cos(pitch), (float) Math.sin(pitch));
            float arc = -1f;
            if (!map && token > 0 && g.f.seatDesignates() && !g.f.foreignTarget) {
                var hull = g.f.target.readings().hull();
                arc = integrity(g.f.designated.token().value() == token, hull.lit(), hull.count());
            }
            shader.safeGetUniform("Viewport").set((float) centreX, (float) centreY, (float) g.h, arc);
            double wave = map || token <= 0 || g.f.config.motionReduced() || g.f.config.flashReduced()
                    ? -1 : surveyPulse.phase(last);
            float busy = map ? 1f : token == -2 ? .4f : g.f.science.flatMap(s -> s.solution())
                    .filter(s -> s.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP).isPresent() ? .35f : 1f;
            shader.safeGetUniform("Table").set((float) floor, (float) radius, busy,
                    (float) wave);
            g.fill(area.x(), area.y(), area.w(), area.h(), tint, 1);
            g.p.flush();
        } else {
            g.pass(BridgePrograms.PROJECTION);
            rings(floor, radius);
        }
        g.pass(BridgePrograms.PROJECTION);
    }

    // The rise shares the depth of the assembled cells. Width is in table units on either side of the ray.
    void light(BufferBuilder buffer, double x, double y, double z, double u, double v, double w,
            double width, int tint, double alpha) {
        if (alpha < .004 || !project(x, y, z, starts) || !project(u, v, w, ends)) {
            return;
        }
        double dx = ends[0] - starts[0], dy = ends[1] - starts[1];
        double length = Math.hypot(dx, dy);
        if (length < .001) {
            return;
        }
        int colour = HoloDraw.argb(alpha * g.p.alpha, tint);
        for (int i = 0; i < 4; i++) {
            var p = i < 2 ? starts : ends;
            double d = (i == 0 || i == 3 ? width : -width) * p[3] / length;
            HoloDraw.vertex(buffer, p[0] - dy * d, p[1] + dx * d, p[2], colour);
        }
    }

    void glow(BufferBuilder buffer, double x, double y, double z, double radius, int tint, double alpha) {
        if (alpha * g.p.alpha < .004 || !project(x, y, z, starts)) {
            return;
        }
        double w = radius * starts[3];
        // A negative depth tags a round light in the same batch as the rays.
        HoloDraw.quad(buffer, starts[0] - w, starts[1] - w, starts[0] + w, starts[1] + w,
                -starts[2], HoloDraw.argb(alpha * g.p.alpha, tint));
    }

    private void lights(boolean depth, java.util.function.Consumer<BufferBuilder> draw) {
        var program = BridgePrograms.RISE.shader();
        if (program == null || program.getUniform("Pose") == null) {
            return;
        }
        g.p.flushText();
        HoloDraw.additive();
        BridgePrograms.RISE.bind(g.f);
        program.safeGetUniform("Pose").set(g.p.graphics.pose().last().pose());
        if (depth) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
        }
        RenderSystem.depthMask(false);
        try {
            draw.accept(HoloDraw.begin());
            HoloDraw.end();
        } finally {
            RenderSystem.depthMask(true);
            HoloDraw.normal();
            HoloDraw.restore();
        }
    }

    private void rise(double progress, double floor, double radius, boolean depth, RiseRing ring) {
        lights(depth, buffer -> {
            for (int i = 0; i < 12; i++) {
                double q = i * .5236 + g.time * .1;
                light(buffer, Math.cos(q) * radius, floor, Math.sin(q) * radius,
                        Math.cos(q) * .72 * radius, floor + (.34 + .25 * (1 - progress)) * radius,
                        Math.sin(q) * .72 * radius, .012 * radius, CYAN, .05 + .4 * (1 - progress));
            }
            for (int i = 0; i < 26; i++) {
                double q = rnd(i * 5 + 2) * 6.283 + g.time * .05;
                double r = (.15 + .85 * rnd(i * 5 + 3)) * radius;
                double h = moteHeight(i, g.time);
                glow(buffer, Math.cos(q) * r, floor + h * 1.05 * radius, Math.sin(q) * r,
                        .014 * radius, 0x9febff, .55 * Math.sin(h * 3.1416));
            }
            if (progress < 1 && ring != null) {
                sparks(buffer, progress, floor, radius, ring);
            }
        });
    }

    static double moteHeight(int i, double seconds) {
        return (rnd(i * 5 + 1) + seconds * (.03 + .05 * rnd(i * 5 + 4))) % 1;
    }

    // BoxMesh normalises the longest dimension to two units. The shield never scales the hull.
    static double hullScale(boolean own) {
        return own ? .95 : .975;
    }

    static double lift(boolean own, double halfHeight, double time, boolean down) {
        double bottom = -.62 + halfHeight * hullScale(own) + (own ? .18 : .16);
        return Math.max(bottom, own ? -.04 : -.06) + .012 * Math.sin(time * (own ? .7 : .8))
                - (down ? .05 : 0);
    }

    record RiseRing(double rx, double rz, double halfHeight) {
        static RiseRing of(double x, double y, double z) {
            return new RiseRing(1.24 * x + .10 * z, 1.24 * z, y);
        }

        double height(double progress) {
            return halfHeight * (2 * Math.min(1, progress * 1.12) - 1);
        }
    }

    // Only use the already disclosed dimensions. The previous surface belongs to a different contact.
    static RiseRing previewRing(long wanted, HullSilhouetteProjection shell, List<ContactProjection> contacts,
            int held) {
        if (wanted <= 0 || shell == null || shell.contact().value() != wanted
                || TacticalReveal.previewTier(wanted, contacts, held) == null) {
            return null;
        }
        double unit = hullScale(false) / shell.resolution();
        return RiseRing.of(shell.sizeX() * unit, shell.sizeY() * unit, shell.sizeZ() * unit);
    }

    private void sparks(BufferBuilder buffer, double progress, double floor, double radius, RiseRing ring) {
        double height = ring.height(progress);
        double rx = ring.rx(), rz = ring.rz();
        for (int i = 0; i < 44; i++) {
            double a = i * .1428, b = a + .1428;
            light(buffer, Math.cos(a) * rx, height, Math.sin(a) * rz, Math.cos(b) * rx, height, Math.sin(b) * rz,
                    .012 * radius, 0xe8fbff, .95 * (1 - progress * progress * progress));
        }
        for (int i = 0; i < 46; i++) {
            double q = rnd(i * 7 + 3) * 6.283, r = Math.sqrt(rnd(i * 7 + 4));
            double u = (rnd(i * 7 + 5) + g.time * (1.1 + rnd(i * 7 + 6))) % 1;
            double x = Math.cos(q) * r * rx * .8, z = Math.sin(q) * r * rz * .8;
            double y = floor + (height - floor) * u * u;
            light(buffer, x, y, z, x, Math.min(height, y + (.05 + .10 * u) * radius), z,
                    .007 * radius, CYAN, (1 - progress) * .9 * Math.sin(u * 3.1416));
        }
    }

    private void updateSurface(TacticalHoloFrame f, boolean own, HullSilhouetteClientState.Shell target,
            List<TargetDesk.Part> parts) {
        Object input = own ? f.own.orElse(null) : target == null ? null : target.silhouette();
        if (input != source) {
            releaseSurface();
            source = input;
            if (own && input != null) {
                var voxels = f.ship.map(ShipHologram::of).map(ShipHologram::voxels).orElse(null);
                var mesh = f.own.orElseThrow().mesh();
                if (voxels != null) {
                    ownBlocks = new TacticalOwnBlocks(voxels, f.own.orElseThrow());
                    mesh = BoxMesh.closeUp(voxels.sizeX(), voxels.sizeY(), voxels.sizeZ(), voxels::occupied);
                }
                surface = new TacticalSurface(mesh, voxels);
                barrels.build(f.own.orElseThrow(), voxels == null ? null : voxels.extent());
            } else if (target != null) {
                var hull = target.silhouette();
                surface = new TacticalSurface(BoxMesh.closeUp(hull.sizeX(), hull.sizeY(), hull.sizeZ(),
                        hull::occupied), null);
            }
            disclosed = null;
        }
        if (own && ownBlocks != null) {
            ownBlocks.advance(net.minecraft.client.Minecraft.getInstance().level, surface, barrels);
        }
        if (target == null) {
            return;
        }
        var report = TargetDesk.contact(f);
        var current = report == lightingReport ? mounts : TacticalArmament.from(report);
        lightingReport = report;
        if (disclosed != input || !inventory.equals(parts) || !mounts.equals(current)) {
            mounts = current;
            surface.disclose(target.silhouette(), parts, mounts);
            disclosed = input;
            inventory = List.copyOf(parts);
        }
    }

    /** An explicit pick can light the disclosed outline before the seat confirms the designation. */
    private void lightProjector(double age, long wanted) {
        var f = g.f;
        RiseRing ring = null;
        if (wanted > 0 && !f.foreignTarget && f.science.isPresent()) {
            var token = new dev.voidcraft.model.sensor.ContactToken(wanted);
            var shell = HullSilhouetteClientState.shown(token, f.science)
                    .map(HullSilhouetteClientState.Shell::silhouette).orElse(null);
            ring = previewRing(wanted, shell, f.science.get().knowledge().contacts(), f.reportHeldTicks);
        }
        double base = ring == null ? -.06 : lift(false, ring.halfHeight() / hullScale(false), g.time, false);
        double oldYaw = yaw, oldPitch = pitch;
        yaw = 2.35 - 1.9 * Math.exp(-2.6 * age);
        pitch = .36 + .59 * Math.exp(-2.6 * age);
        double height = area.h() - g.u(8);
        double focal = Math.min(area.w() * 1.68, height * 1.62) * (1 - .58 * Math.exp(-2.4 * age));
        centreX = area.x() + area.w() * .5;
        centreY = area.bottom() - height * .5;
        camera = HoloCam.orbit(area.x(), area.bottom() - height, area.w(), height, yaw, pitch,
                3.5, 0, -base, 0, 2 * Math.atan(height * .5 / focal));
        field(centreX, centreY + focal * .62 / 3.5 * .7, CYAN,
                g.f.config.flashReduced() ? 1 : 1 + .8 * Math.exp(-age * 2));
        emitter(-.62 - base, 1, true, blend(0, CYAN, .85));
        rise(TacticalSurface.build(age), -.62 - base, 1, false, ring);
        yaw = oldYaw;
        pitch = oldPitch;
    }

    void ship(TacticalHoloScreen screen, boolean own, boolean shields, List<TargetDesk.Part> parts,
            int observerFace) {
        TacticalHoloFrame f = g.f;
        HullSilhouetteClientState.Shell target = !own && !f.foreignTarget && f.designated != null
                ? HullSilhouetteClientState.shown(f.designated.token(), f.science).orElse(null) : null;
        var previous = inventory;
        updateSurface(f, own, target, parts);
        long next = surface == null ? -1 : own ? -2 : f.designated.token().value();
        long pending = own ? -1 : reveal.warming(next, f.nowMs, f.config.motionReduced());
        warming = pending >= 0;
        if (warming) {
            lightProjector(pending * .001, reveal.preview(next, f.nowMs));
            return;
        }
        boolean changed = next != token;
        if (changed) {
            discovery.clear();
            surveyPulse.observe(-1, 0, f.displayMs);
            token = next;
            born = last = f.displayMs - reveal.lead(next, f.nowMs, f.config.motionReduced());
            java.util.Arrays.fill(found, -1);
            orbit.reset(born, own);
            spin = glass = 0;
            slice = 1;
            impacts.reset();
            targetWaves.clear();
            strikeAt = -10000;
            struck = null;
            lastResult = null;
            yaw = .45;
            pitch = .95;
            zoom = .42;
            if (!own && target != null) {
                screen.targetYaw = 2.35;
                screen.targetPitch = .36;
                screen.panX = screen.panY = 0;
            }
        }
        if (target != null && (inventory != previous || changed)) {
            surveyPulse.observe(token, inventory.size(), f.displayMs);
            // Sense starts the clock at discovery, even while the hull is still assembling.
            // Later health updates keep that clock. Losing disclosure forgets the part.
            for (int i = 0; i < inventory.size(); i++) {
                var part = inventory.get(i);
                if (found[i] < 0 || i >= previous.size() || previous.get(i).type() != part.type()
                        || !java.util.Objects.equals(previous.get(i).cell(), part.cell())) {
                    found[i] = f.displayMs;
                }
            }
            java.util.Arrays.fill(found, inventory.size(), found.length, -1);
        }
        if (surface == null) {
            field(area.x() + area.w() * .5, area.y() + area.h() * .70, CYAN, 1);
            deck(area.w() * .50, area.y() + area.h() * .74, area.w() * .33, .48);
            return;
        }
        boolean still = f.config.motionReduced();
        boolean calm = still || f.config.flashReduced();
        double age = still || own ? 10 : (f.displayMs - born) * .001;
        // Only integrate visible frames. Returning from a different page must not jump the orbit.
        double dt = f.displayMs - last > 250 ? 0 : Math.max(0, (f.displayMs - last) * .001);
        last = f.displayMs;
        if (changed) {
            dim = 0;
            roll = 0;
        }
        roll = listStep(roll, dt, !own && outOfFight, still);
        dim += ((outOfFight ? .45 : 0) - dim) * (still ? 1 : 1 - Math.exp(-2 * dt));
        build = TacticalSurface.build(age);
        boolean aimed = !own && !(TargetDesk.aim(f) instanceof AimSpec.Centre);
        boolean paused = still || fixed || !own && (aimed || firing || sheetOpen || screen.boxMode);
        spin += orbit.advance(f.displayMs, dt, screen.dragging, !own && screen.slicing, paused);
        double h = area.h() - (own ? 0 : g.u(8));
        double base = Math.min(area.w() * 1.68, h * 1.62);
        boolean slow = orbit.entering(f.displayMs);
        double k = still || own && changed ? 1 : 1 - Math.exp(-dt * (slow ? 2.6 : 9));
        double s = still || own ? 1 : 1 - Math.exp(-dt * (slow ? 2.4 : 5.5));
        if (aimed) {
            // Freeze the angle reached by the idle orbit before choosing a part or the entire ship.
            screen.targetYaw += spin;
            spin = 0;
        }
        eye.follow(screen, f, target == null ? null : target.silhouette(), parts, area.w(), base, g.k, s);
        yaw = HoloCam.turnToward(yaw, (own ? 2.35 + screen.defenseYaw - .8 : screen.targetYaw) + spin, k);
        pitch += ((own ? screen.defensePitch + .05 : screen.targetPitch) - pitch) * k;
        zoom += ((own ? screen.ownZoom : screen.targetZoom) - zoom) * s;
        double seeThrough = own ? shields ? 0 : .72 : aimed || screen.tab == 1 || screen.tab == 3 ? 1 : 0;
        glass += (seeThrough - glass) * (still || changed && own ? 1 : 1 - Math.exp(-7 * dt));
        slice += ((own ? 1 : screen.cut) - slice) * (still ? 1 : 1 - Math.exp(-18 * dt));
        double scale = hullScale(own);
        lift = lift(own, surface.bound[1], g.time, !own && outOfFight);
        double focal = base * zoom;
        orbit.pan(own ? 0 : screen.panX, own ? 0 : screen.panY, k);
        camera = HoloCam.orbit(area.x() + orbit.x,
                area.bottom() - h + orbit.y, area.w(), h, yaw, pitch, 3.5 / scale,
                eye.x, eye.y - lift / scale, eye.z, 2 * Math.atan(h * .5 / focal));
        centreX = area.x() + area.w() * .5 + orbit.x;
        centreY = area.bottom() - h * .5 + orbit.y;
        double highlight = calm ? 1 : 1 + .8 * Math.exp(-age * 2);
        field(centreX, centreY + (own ? h * .18 : focal * .62 / 3.5 * .7),
                shields ? shieldTint() : CYAN, own ? 1.1 : highlight);
        double brightness = own ? 1 : aimed ? .42 : .85;
        tableLight += (brightness - tableLight) * (still || changed ? 1 : 1 - Math.exp(-6 * dt));
        int tableTint = own ? shields ? shieldTint() : CYAN : blend(0, outOfFight ? GOLD : CYAN, tableLight);
        emitter((-.62 - lift) / scale, 1 / scale, false, tableTint);
        HoloCam desk = camera;
        camera = desk.inHull(roll * .35, roll);
        double high = slice >= .999 ? surface.mesh.highest() + .0001
                : surface.mesh.lowest() + Math.max(surface.unit, surface.bound[1] * 2 * slice);
        f.tableCamera = camera;
        f.tableMesh = surface.mesh;
        f.cutHeight = high;
        var report = own ? null : TargetDesk.contact(f);
        boolean fresh = report != null && !f.foreignTarget && TacticalReveal.current(token,
                report.token().value(), report.state(), report.ageTicks(), f.reportHeldTicks);
        Presence presence = fresh ? f.target.readings().shield().presence() : Presence.UNKNOWN;
        if (!own && !fresh) {
            strikeAt = -10000;
            struck = null;
        }
        if (presence == Presence.UNKNOWN) {
            targetWaves.clear();
        }
        for (var result : f.arrivals) {
            if (!fresh || changed || result.contact().filter(t -> t.value() == token).isEmpty()
                    || result.outcome() != FireOutcome.HIT_SHIELD && result.outcome() != FireOutcome.HIT_HULL) {
                continue;
            }
            lastResult = result;
            struck = result.face().map(face -> face.outwardAxis()).orElse(null);
            strikeAt = f.nowMs;
            if (struck != null && presence != Presence.UNKNOWN
                    && (result.outcome() == FireOutcome.HIT_SHIELD || result.absorbed() > 0)) {
                if (targetWaves.size() == IMPACTS.length) {
                    targetWaves.remove(0);
                }
                targetWaves.add(new TacticalWaves.Hit(struck.x(), struck.y(), struck.z(), strikeAt,
                        beamTint(f, result), result.absorbed()));
            }
        }
        if (own && !f.shieldHits.isEmpty()) {
            var ripple = f.shieldHits.get(f.shieldHits.size() - 1);
            strikeAt = ripple.atMs();
            struck = new dev.voidcraft.model.space.ModelVector(ripple.dx(), ripple.dy(), ripple.dz());
        }
        double since = (f.nowMs - strikeAt) * .001;
        double wave = !calm && aimed && build >= 1 ? (f.nowMs - screen.focusAt) / 340.0 : -1;
        g.pass(BridgePrograms.HULL);
        surface.illuminate(own, shields, screen.tab, TargetDesk.aim(f), (f.nowMs - screen.focusAt) * .001,
                dt, still);
        boolean depth = surface.render(g, camera, build, high, glass, wave,
                calm ? 0 : own ? Math.max(0, 1 - since * 3) * .6 : TacticalImpacts.flash(since),
                centreX, centreY, own ? shields ? blend(0x4a90b8, shieldTint(), .25)
                        : 0x4c84b0 : 0x3c8fb4, own, dim, outOfFight ? .25
                                * (calm || Math.sin(g.time * 17) > .2 ? 1 : .3) : 1);
        try {
            camera = desk;
            rise(build, (-.62 - lift) / scale, 1 / scale, depth, build >= 1 ? null
                    : RiseRing.of(surface.bound[0], surface.bound[1], surface.bound[2]));
            camera = f.tableCamera;
            if (depth && !own && build >= 1) {
                wires.draw(g, camera, screen, trace, area, high);
            }
            components.reset();
            partDepth = depth && BridgePrograms.PARTS.shader() != null && BridgePrograms.PARTS_BACK.shader() != null;
            if (build >= 1 && target != null) {
                if (fresh) {
                    boolean direct = since >= 0 && since < .3 && lastResult != null
                            && lastResult.outcome() == FireOutcome.HIT_HULL && lastResult.componentsHit() > 0
                            && lastResult.contact().filter(t -> t.value() == token).isPresent();
                    impacts.observe(parts, f.nowMs, direct ? struck : null);
                } else {
                    impacts.reset();
                }
                markers(screen, target.silhouette(), parts, high);
                boolean waveVisible = slice >= .99 && !targetWaves.isEmpty()
                        && f.nowMs - targetWaves.get(targetWaves.size() - 1).atMs() < 1000;
                if (!calm && (waveVisible || impacts.count() > 0)) {
                    lights(depth, buffer -> impacts.draw(this, buffer, f.nowMs, target.silhouette(), high,
                            surface.radius, waveVisible ? targetWaves : List.of()));
                }
            } else if (own && !shields) {
                g.pass(BridgePrograms.GLASS);
                barrels.observe(f.ship.orElse(-1L), f.nowMs);
                barrels.readBanks(f.readiness.isPresent() ? f.readiness.get().banks() : List.of());
                for (var mount : barrels.lamps()) {
                    double min = f.own.orElseThrow().metres() > 150 ? .95 : 1.2;
                    double r = surface.unit * (mount.family() == dev.voidcraft.client.tactical.holo.WeaponFamily.SPINAL
                            ? 150 : 118) * 2.26 / 255.;
                    if (project(mount.x(), mount.y(), mount.z(), a)) {
                        r = Math.max(r, min * g.k / a[3]);
                    }
                    boolean defense = mount.family() == WeaponFamily.POINT_DEFENSE
                            || mount.family() == WeaponFamily.FLAK;
                    boolean chosen = mount.family() == gun;
                    boolean unavailable = barrels.unavailable(mount.bankIndex());
                    if (mount.bankIndex() < 0 && !defense) {
                        var card = f.board.card(mount.family());
                        unavailable = card.isPresent() && card.get().ready() == 0;
                    }
                    double alpha = defense ? gun == null ? 150. / 255 : 0
                            : gun != null && !chosen ? .10 : unavailable ? .42 : 1;
                    if (alpha > 0) {
                        cube(mount.x(), mount.y(), mount.z(), r, defense ? SYSTEM[6] : BridgeIcon.tint(mount.family()),
                                alpha, !calm && barrels.hot(mount, f.nowMs) ? 4 : chosen ? 1 : 0);
                    }
                }
                components.draw(g, camera, centreX, centreY, surface.unit, .65);
            }
            // The voxel shader lights only the exposed cut edge. The shield stays at its full radius.
            double[] bank = own ? HoloDefensePage.charges(f) : null;
            if (bank != null) {
                System.arraycopy(bank, 0, charge, 0, 6);
            }
            boolean charged;
            boolean fading = false;
            if (own) {
                charged = bank != null;
                bubble += ((shields ? .85 : .16) - bubble) * (still || changed ? 1 : 1 - Math.exp(-6 * dt));
            } else {
                if (fresh && target != null) {
                    scan(f, report, target.silhouette(), inventory != previous, depth, scale);
                } else {
                    discovery.clear();
                }
                charged = presence == Presence.RAISED;
                bubble = targetGlow(presence, aimed || screen.tab == 1 || screen.tab == 3, bubble, dt,
                        still || changed || age <= 1.8);
                if (presence == Presence.NONE_DETECTED) {
                    fading = bubble >= .02 || !calm && !targetWaves.isEmpty()
                            && f.nowMs - targetWaves.get(targetWaves.size() - 1).atMs() < 2000;
                }
            }
            if ((charged || fading) && age > 1.8) {
                shell(surface.radius, shields, Math.min(1, (age - 1.8) / .7), aimed, calm ? 10 : since,
                        depth, charged);
            }
            if (own) {
                ownSignals(f, shields, calm, lift, scale);
            } else if (target != null && observerFace >= 0 && observerFace < charge.length) {
                var path = shieldPath(observerFace, charge[observerFace], g.time, calm);
                if (path != null) {
                    lights(depth, buffer -> approach(buffer, path, scale));
                }
                if (!observerSpot(desk, area, observerFace, scale, lift, g.k, a)) {
                    return;
                }
                g.pass(BridgePrograms.GLASS);
                g.p.ring(a[0], a[1], g.k, CYAN, .6, 2 * g.k);
                double alpha = g.p.alpha;
                g.p.alpha *= .9;
                String label = net.minecraft.network.chat.Component.translatable("voidcraft.tactical.bridge.you")
                        .getString();
                g.print(label, a[0] + .5 * g.k, a[1] + 7.5 * g.k, g.u(28), 1, CYAN, 1);
                g.p.alpha = alpha;
            }
        } finally {
            if (depth) {
                TacticalSurface.clearDepth();
            }
        }
    }

    private static int beamTint(TacticalHoloFrame frame, FireResult result) {
        if (result.mount() == FireMount.LAUNCHER) {
            return BridgeIcon.tint(WeaponFamily.TUBES);
        }
        if (frame.readiness.isPresent()) {
            for (var mount : frame.readiness.get().weapons()) {
                if (mount.slot() == result.slot()) {
                    return BridgeIcon.tint(WeaponFamily.of(mount.kind()));
                }
            }
        }
        return 0x9fd8ff;
    }

    static double targetGlow(Presence presence, boolean dim, double previous, double dt, boolean reset) {
        if (presence == Presence.UNKNOWN) {
            return 0;
        }
        double goal = presence == Presence.RAISED ? (dim ? .1 : .30) : 0;
        return reset ? goal : previous + (goal - previous) * (1 - Math.exp(-5 * dt));
    }

    private void scan(TacticalHoloFrame f, ContactProjection report, HullSilhouetteProjection hull,
            boolean updated, boolean depth, double scale) {
        boolean deep = report.tier() == ScanTier.DEEP;
        if (deep && (f.config.motionReduced() || f.config.flashReduced())) {
            discovery.clear();
            return;
        }
        if (!deep || updated || !discovery.following(token)) {
            discovery.observe(token, deep ? TacticalContactSheet.regions(hull, inventory) : 0, f.displayMs);
        }
        double plane = deep ? discovery.position(f.displayMs)
                : TacticalReveal.scanPlane(token, report, f.science.orElseThrow().progress(), f.reportHeldTicks);
        if (!Double.isFinite(plane)) {
            return;
        }
        boolean across = deep && hull.sizeX() >= hull.sizeZ();
        double at = surface.bound[across ? 0 : 2] * plane;
        // Use the same depth-tested rays as the projector. Keep a flat pass during a shader reload.
        var program = BridgePrograms.RISE.shader();
        if (program == null || program.getUniform("Pose") == null) {
            g.pass(BridgePrograms.SCAN);
            scanLines(null, across, at, deep, scale);
        } else {
            lights(depth, buffer -> scanLines(buffer, across, at, deep, scale));
        }
    }

    private void scanLines(BufferBuilder buffer, boolean across, double at, boolean deep, double scale) {
        double x = surface.bound[across ? 2 : 0] + .06, y = surface.bound[1] + .06;
        int colour = deep ? 0x7ff0ff : CYAN;
        for (int i = 0; i < (deep ? 4 : 8); i++) {
            boolean edge = i < 4;
            double ax = i == 1 || i == 2 ? x : -x, bx = i == 2 || i == 3 ? -x : x;
            double ay = edge ? (i < 2 ? -y : y) : y * ((i - 3) * .4 - 1);
            double by = i == 1 || i == 3 ? -ay : ay;
            double alpha = deep ? .3 : edge ? .9 : .36;
            double x0 = across ? at : ax, x1 = across ? at : bx;
            double z0 = across ? ax : at, z1 = across ? bx : at;
            if (buffer == null) {
                line(x0, ay, z0, x1, by, z1, colour, alpha, edge ? 1.35 : .52);
            } else {
                light(buffer, x0, ay, z0, x1, by, z1, (edge ? .012 : .004) / scale, colour, alpha);
            }
        }
    }

    record ShieldPath(dev.voidcraft.model.space.ModelVector axis, boolean open, double pulse, double travel) {
        double radius(double t) {
            return (1.15 - .53 * t) * 1.95;
        }

        boolean lit(int step) {
            return open || step % 2 == 0;
        }
    }

    // The scan discloses a face, not an exact incoming vector. Use its centre even on a vertical approach.
    static ShieldPath shieldPath(int face, double strength, double time, boolean calm) {
        if (face < 0 || face >= 6 || !(strength >= 0 && strength <= 1)) {
            return null;
        }
        boolean open = strength == 0;
        var axis = dev.voidcraft.model.shield.ShieldRegion.values()[face].outwardAxis();
        return new ShieldPath(axis, open, open || calm ? 1 : .7 + .3 * Math.sin(time * 6),
                open && !calm ? (time * .8) % 1 : 0);
    }

    private void approach(BufferBuilder buffer, ShieldPath path, double scale) {
        var axis = path.axis();
        int tint = path.open() ? GREEN : RED;
        for (int i = 0; i < 12; i++) {
            if (!path.lit(i)) {
                continue;
            }
            double start = path.radius(i / 12.) / scale, end = path.radius((i + 1) / 12.) / scale;
            light(buffer, axis.x() * start, axis.y() * start, axis.z() * start,
                    axis.x() * end, axis.y() * end, axis.z() * end, .006 / scale, tint, .85 * path.pulse());
        }
        for (int i = 0; i < (path.open() ? 2 : 1); i++) {
            double r = path.radius(i == 0 ? 1 : path.travel()) / scale;
            if (project(axis.x() * r, axis.y() * r, axis.z() * r, a)) {
                double w = (i == 0 ? .035 : .03) * a[3] / scale;
                HoloDraw.quad(buffer, a[0] - w, a[1] - w, a[0] + w, a[1] + w, -a[2],
                        HoloDraw.argb(.9 * path.pulse() * g.p.alpha, tint));
            }
        }
    }

    // Use the centre of the disclosed sector. A vertical sector gives us no direction
    // on the horizontal rim of the light table.
    static boolean observerSpot(HoloCam camera, Box area, int face, double scale, double lift,
            double unit, double[] point) {
        if (face < 0 || face >= 4) {
            return false;
        }
        var normal = dev.voidcraft.model.shield.ShieldRegion.values()[face].outwardAxis();
        return camera.project(normal.x() * 1.24 / scale, (-.62 - lift) / scale,
                normal.z() * 1.24 / scale, point)
                && point[0] > area.x() + 14 * unit && point[0] < area.right() - 34 * unit
                && point[1] > area.y() + 44 * unit && point[1] < area.bottom() - 32 * unit;
    }

    private void ownSignals(TacticalHoloFrame f, boolean shields, boolean calm, double lift, double scale) {
        g.pass(BridgePrograms.PROJECTION);
        g.p.additive();
        if (!calm && !shields) {
            for (var shot : barrels.shots()) {
                var m = shot.lamp();
                double alpha = 1 - (f.nowMs - shot.at()) / 500.;
                int tint = BridgeIcon.tint(m.family());
                if (project(m.x(), m.y(), m.z(), a)) {
                    double len = 3 / scale;
                    line(m.x(), m.y(), m.z(), m.x() + shot.dx() * len, m.y() + shot.dy() * len,
                            m.z() + shot.dz() * len, tint, alpha, .014 * a[3] / scale);
                    g.p.bloom(a[0], a[1], .09 * a[3] / scale, tint, alpha);
                }
            }
        }
        if (!calm) {
            for (var hit : f.shieldHits) {
                double hot = 1 - (f.nowMs - hit.atMs()) / 250.;
                if (hot > 0) {
                    double contact = TacticalWaves.distance(hit.dx(), hit.dy(), hit.dz(), surface.radius);
                    double reach = 3 / scale;
                    double x = hit.dx() * contact, y = hit.dy() * contact, z = hit.dz() * contact;
                    if (project(x, y, z, a)) {
                        line(hit.dx() * reach, hit.dy() * reach, hit.dz() * reach, x, y, z,
                                0xff6a5a, hot, .012 * a[3] / scale);
                    }
                }
            }
        }
        var target = f.designated;
        if (target != null && target.positioned()) {
            var m = f.ownRotation;
            double x = target.positionX() - f.ownX;
            double y = target.positionY() - f.ownY;
            double z = target.positionZ() - f.ownZ;
            double dx = m[0] * x + m[3] * y + m[6] * z;
            double dz = m[2] * x + m[5] * y + m[8] * z;
            double len = Math.hypot(dx, dz);
            if (len > .01) {
                int tint = f.relationRgb(target.relation().orElse(null));
                dx /= len * scale;
                dz /= len * scale;
                double floor = (-.61 - lift) / scale;
                double phase = f.config.motionReduced() ? 0 : g.time * 1.6;
                for (int i = 0; i < 9; i++) {
                    double from = .62 + i * .05, to = from + .025;
                    line(dx * from, floor, dz * from, dx * to, floor, dz * to, tint,
                            .4 + .6 * ((phase - i * .111 + 1) % 1), 1.25 * g.k);
                }
                if (project(dx * 1.16, floor, dz * 1.16, a)) {
                    g.pass(BridgePrograms.GLASS);
                    String name = f.designatedLabel().getString().toUpperCase(java.util.Locale.ROOT);
                    double w = Math.min(area.w() - 8 * g.k, length(name) * g.k);
                    double tx = Math.max(area.x() + g.u(4) + w / 2, Math.min(area.right() - g.u(4) - w / 2, a[0]));
                    double ty = Math.max(area.y() + g.u(30), Math.min(area.bottom() - g.u(20), a[1]));
                    g.print(name, tx, ty, w, 1, tint, 1);
                }
            }
        }
        g.pass(BridgePrograms.GLASS);
    }

    boolean face(int side, double[] out) {
        if (surface == null || camera == null || token != -2) {
            return false;
        }
        var normal = dev.voidcraft.model.shield.ShieldRegion.values()[side].outwardAxis();
        return project(normal.x() * surface.radius[0] * 1.04, normal.y() * surface.radius[1] * 1.04,
                normal.z() * surface.radius[2] * 1.04, out)
                && (side == selectedFace || project(0, 0, 0, a) && out[2] <= a[2] + .05);
    }

    private boolean project(double x, double y, double z, double[] point) {
        return camera.project(x, y, z, point);
    }

    private void quad(int colour, double alpha) {
        g.p.quad(a[0], a[1], b[0], b[1], c[0], c[1], d[0], d[1], colour, alpha);
    }

    private void faceColour(int rgb, double alpha, int side) {
        quad(blend(rgb, DARK, side * .15), alpha);
    }

    private void cube(double x, double y, double z, double r, int rgb, double alpha, int kind) {
        if (partDepth) {
            components.add(x, y, z, r, rgb, alpha, kind);
            return;
        }
        double sx = Math.copySign(r, camera.eyeX() - x);
        double sy = Math.copySign(r, camera.eyeY() - y);
        double sz = Math.copySign(r, camera.eyeZ() - z);
        project(x - sx, y + sy, z - sz, a);
        project(x + sx, y + sy, z - sz, b);
        project(x + sx, y + sy, z + sz, c);
        project(x - sx, y + sy, z + sz, d);
        faceColour(rgb, alpha, 0);
        project(x + sx, y - sy, z - sz, a);
        project(x + sx, y - sy, z + sz, d);
        faceColour(rgb, alpha, 1);
        project(x - sx, y - sy, z + sz, a);
        project(x - sx, y + sy, z + sz, b);
        faceColour(rgb, alpha, 2);
    }

    final TacticalWires wires = new TacticalWires();
    final TacticalNetworkTrace trace = new TacticalNetworkTrace();

    private void networkLabel(TacticalHoloScreen screen, HullSilhouetteProjection model, List<TargetDesk.Part> parts,
            double high, AimSpec.Salvo order, dev.voidcraft.model.sensor.PowerNetworkReading network) {
        double x = 0, y = 0, z = 0;
        int count = 0;
        for (var part : parts) {
            if (!part.on(network)
                    || !TargetGroup.POWER.onPanel(part.type(), part.function()) || part.cell() == null) {
                continue;
            }
            var p = part.marker(model).orElse(null);
            if (p != null && p.y() <= high) {
                x += p.x();
                y += p.y();
                z += p.z();
                count++;
            }
        }
        if (count == 0 || !project(x / count, y / count, z / count, a)
                || !project(x * 1.25 / count, y / count + .62 / .975, z * 1.25 / count, b)) {
            return;
        }
        double tx = Math.max(area.x() + g.u(10), Math.min(area.right() - g.u(28), b[0]));
        double ty = Math.max(area.y() + g.u(44), Math.min(area.bottom() - g.u(40), b[1]));
        int slot = network.index() - 1;
        if (trace.progress(network) < 1) {
            return;
        }
        boolean selected = order != null && order.networkIndex() == network.index()
                && order.networkVersion() == network.version();
        double alpha = order != null && order.networkIndex() != 0 && !selected ? .45 : 1;
        double age = g.f.config.motionReduced() ? 1 : (g.f.nowMs - trace.foundAt(network)) * .001;
        double t = Math.min(1, age / .30) - 1;
        double spring = 1 + t * t * (2.4 * t + 1.4);
        alpha *= Math.min(1, age / .1);
        tx = a[0] + (tx - a[0]) * spring;
        ty = a[1] + (ty - a[1]) * spring;
        int rgb = BUS[slot];
        g.pass(BridgePrograms.GLASS);
        if (age < .7 && !g.f.config.flashReduced()) {
            g.p.ring(a[0], a[1], (4 + age * 46) * g.k, rgb, 1 - age / .7, 1.4 * g.k);
        }
        g.p.line(a[0], a[1], tx, ty + g.u(7), rgb, .9 * alpha, .8 * g.k);
        Box tag = new Box((int) tx - g.u(8), (int) ty - g.u(8), g.u(16), g.u(15));
        g.surface(tag, rgb, blend(0x0a1a24, rgb, selected ? .6 : .25), 0x050d14, alpha, alpha, false);
        g.print(TargetDesk.letter(network.index()), tx, ty, tag.w(), 1, selected ? WHITE : rgb, 1);
        if (!screen.boxMode) {
            long contact = g.f.designated.token().value();
            g.hit(tag, () -> screen.submitSet(contact, AimSpec.Salvo.network(network.index(), network.version(),
                    order != null && order.destroy(), order != null && order.spread()).argument()), null);
        }
    }

    private void markers(TacticalHoloScreen screen, HullSilhouetteProjection model, List<TargetDesk.Part> parts,
            double high) {
        TacticalHoloFrame f = g.f;
        g.pass(BridgePrograms.GLASS);
        AimSpec.Salvo salvo = TargetDesk.aim(f) instanceof AimSpec.Salvo selected ? selected : null;
        var networks = TargetDesk.networks(TargetDesk.contact(f));
        marks.begin(g, area, screen.focusAt);
        boolean done = picksOffline && !firing && salvo != null && !salvo.whole();
        boolean fading = completedAt >= screen.focusAt && f.nowMs - completedAt < 2200;
        var selectedBusReading = done ? TacticalVolley.network(salvo, networks) : null;
        boolean motion = !f.config.motionReduced();
        int focused = firing ? TargetDesk.focused(f, parts) : -1;
        for (var part : parts) {
            var v = part.cell();
            if (v == null) {
                continue;
            }
            var marker = part.marker(model).orElse(null);
            if (marker == null || marker.y() > high || !project(marker.x(), marker.y(), marker.z(), a)) {
                continue;
            }
            double x = a[0], y = a[1];
            int rgb = part.colour();
            int bus = 0;
            boolean picked = salvo != null && salvo.whole() || part.picked(salvo);
            for (var network : networks) {
                if (part.on(network) && screen.tab == 1) {
                    bus = network.index();
                    rgb = BUS[bus - 1];
                    picked |= salvo != null && salvo.networkIndex() == network.index()
                            && salvo.networkVersion() == network.version();
                }
            }
            boolean dead = part.hp() == 0;
            double r = Math.min(14, Math.max(4, a[3] * Math.min(.05, surface.unit * .65)));
            int selectedBus = bus;
            Runnable select = () -> {
                if (selectedBus == 0) {
                    TargetDesk.pick(screen, f, part.index());
                } else {
                    networks.stream().filter(net -> net.index() == selectedBus).findFirst().ifPresent(net -> {
                        if (trace.progress(net) < 1) {
                            trace.prefer(net);
                            return;
                        }
                        if (salvo != null && salvo.networkIndex() == net.index()
                                && salvo.networkVersion() == net.version()) {
                            TargetDesk.pick(screen, f, part.index());
                            return;
                        }
                        var order = AimSpec.Salvo.network(net.index(), net.version(),
                                salvo != null && salvo.destroy(), salvo != null && salvo.spread());
                        screen.submitSet(f.designated.token().value(), order.argument());
                    });
                }
            };
            if (area.holds(x, y)) {
                Box hit = new Box((int) (x - r), (int) (y - r), (int) (2 * r), (int) (2 * r));
                f.partBoxes[part.index()] = hit;
                if (!screen.boxMode) {
                    g.hit(hit, select, TargetDesk.tooltip(part));
                }
            }
            // Keep the cell selectable and preserve real damage and active picks on unconfirmed hardware.
            if (!picked && screen.tab != 2 && part.hp() > 45 && !mounts.illuminated(part)
                    && !impacts.hot(part.index(), f.nowMs)) {
                continue;
            }
            int size = mounts.size(part);
            double stern = .5 - marker.z() / (2 * surface.bound[2]);
            double delay = TargetGroup.POWER.onPanel(part.type(), part.function()) ? .12 * stern : 0;
            double elapsed = motion ? (f.displayMs - found[part.index()]) * .001 - delay : 1;
            double u = Math.min(1, Math.max(0, elapsed / .32)) - 1;
            double pop = Math.max(.05, 1 + u * u * (2.4 * u + 1.4));
            double landed = motion ? (f.nowMs - screen.focusAt) * .001 - .32 * stern : 1;
            double alpha = picked ? 1 : salvo == null ? screen.tab == 2 ? 1 : .70
                    : salvo.parts() != 0 || salvo.mapVersion() != 0 ? .45 : 0;
            if (screen.tab == 1 && bus == 0 && !picked) {
                alpha = 0;
            }
            if (picked && landed < 0) {
                alpha *= .22;
            }
            double flare = Math.max(0, 1 - elapsed / .5);
            if (picked && landed >= 0 && landed < .6) {
                double decay = 1 - landed / .6;
                pop *= 1 + .38 * decay * decay;
                flare = Math.max(flare, decay * .9);
            }
            if (dead) {
                rgb = 0x644849;
            } else if (!f.config.flashReduced() && flare > 0) {
                rgb = blend(rgb, WHITE, Math.min(1, flare));
            }
            double pixels = a[3] * surface.unit;
            double min = g.k * (salvo == null && screen.tab == 0 ? .6 : 1.15) / a[3];
            if (elapsed >= 0 && alpha > 0) {
                boolean hitNow = !dead && motion && !f.config.flashReduced() && (impacts.hot(part.index(), f.nowMs)
                        || picked && focused == part.index());
                int packed = Math.max(1, Math.min(255, (int) (size * pop)));
                double half = surface.unit * packed * 2.26 / 255.;
                double radius = Math.max(min, half) * (hitNow ? 1.2 + .15 * Math.sin(g.time * 26) : 1);
                boolean damaged = part.hp() >= 0 && part.hp() <= 45;
                boolean recent = damaged && impacts.recent(part.index(), f.nowMs, 1400);
                int kind = dead ? 3 : hitNow ? 4 : recent ? 2 : damaged ? 3 : picked ? 1 : 0;
                // Fade the completed order with the table. Intact hardware stays distinguishable.
                if (dim > 0 && !firing && salvo != null && salvo.whole() && !salvo.destroy() && !hitNow) {
                    double progress = dim / .45;
                    rgb = blend(rgb, 0x101820, .78 * progress);
                    alpha *= 1 - .20 * progress;
                    if (!damaged && progress > .5) {
                        kind = 0;
                    }
                }
                cube(marker.x(), marker.y(), marker.z(), radius, rgb, alpha, kind);
            }
            if (done ? fading && TacticalVolley.selected(salvo, selectedBusReading, part)
                    : picked && TacticalMarks.keepPin(part.hp(), part.index(), focused,
                            f.lock == dev.voidcraft.model.lock.LockState.LOCKED)) {
                marks.add(part, x, y, pixels, stern);
            }
        }
        components.draw(g, camera, centreX, centreY, surface.unit,
                salvo == null && screen.tab != 1 ? .34 : .85);
        g.pass(BridgePrograms.LOCK);
        boolean finished = outOfFight && salvo != null && salvo.whole() && !salvo.destroy() && !firing;
        if (!firing && !outOfFight && salvo != null && salvo.whole() && project(0, 0, 0, a)) {
            marks.whole(a[0], a[1], a[3]);
        }
        if (finished || done) {
            if (fading) {
                marks.finish(parts, (f.nowMs - completedAt) * .001, done);
            }
        } else {
            marks.draw(screen, salvo, firing, focused, parts);
        }
        if (screen.tab == 1 && (salvo == null || salvo.networkIndex() == 0)) {
            for (var network : networks) {
                networkLabel(screen, model, parts, high, salvo, network);
            }
        }
    }

    // If a partial bank has no face identifiers, draw a neutral surface without assigning outages.
    private float level(int side) {
        if (token == -2 && (windowMask & (1 << side)) != 0) {
            return 0;
        }
        return charge[side] < 0 ? .65f : (float) charge[side];
    }

    private static final String[] IMPACTS = {"Impact", "Impact1", "Impact2", "Impact3", "Impact4", "Impact5"};
    private final List<TacticalWaves.Hit> targetWaves = new java.util.ArrayList<>(IMPACTS.length);
    private double bubble;

    int shieldTint() {
        return shieldTint(g.f.readout.flatMap(r -> r.tactical().colour())
                .orElse(dev.voidcraft.model.shield.ShieldColour.DEFAULT));
    }

    static int shieldTint(dev.voidcraft.model.shield.ShieldColour colour) {
        return switch (colour) {
            case BLUE -> 0x45a8ff;
            case GREEN -> 0x3ff0c0;
            case AMBER -> 0xffb347;
            case VIOLET -> 0xc08cff;
        };
    }

    private void shell(double[] half, boolean strong, double grow, boolean dim, double since, boolean depth,
            boolean charged) {
        g.pass(BridgePrograms.SHIELD);
        var shader = BridgePrograms.SHIELD.shader();
        if (shader != null && shader.getUniform("Radii") != null) {
            var waves = token == -2 ? g.f.shieldHits : targetWaves;
            long lifetime = token == -2 ? TacticalWaves.LIFETIME_MS + 1 : 2000;
            boolean hit = since * 1000 < lifetime && !waves.isEmpty()
                    && g.f.nowMs - waves.get(waves.size() - 1).atMs() < lifetime;
            double intensity = bubble + (hit ? .25 : 0);
            intensity *= grow;
            if (charged && !g.f.config.flashReduced()) {
                intensity += .7 * Math.sin(grow * Math.PI);
            }
            shader.safeGetUniform("Eye").set((float) camera.eyeX(), (float) camera.eyeY(), (float) camera.eyeZ(),
                    (float) camera.focal());
            BridgePrograms.axes(shader, camera);
            shader.safeGetUniform("Viewport").set((float) centreX, (float) centreY, (float) g.h, 0f);
            shader.safeGetUniform("Radii").set((float) half[0], (float) half[1], (float) half[2], (float) intensity);
            if (charged) {
                shader.safeGetUniform("Faces").set(level(0), level(1), level(2), level(3));
                shader.safeGetUniform("Poles").set(level(4), level(5), strong ? (float) selectedFace : -1f, 0f);
            } else {
                // Empty faces are visual only. Never replace the observer's unknown readings with zero.
                shader.safeGetUniform("Faces").set(0f, 0f, 0f, 0f);
                shader.safeGetUniform("Poles").set(0f, 0f, -1f, 0f);
            }
            for (int i = 0; i < IMPACTS.length; i++) {
                var uniform = shader.safeGetUniform(IMPACTS[i]);
                int index = waves.size() - 1 - i;
                if (!hit || index < 0 || g.f.nowMs - waves.get(index).atMs() >= lifetime) {
                    uniform.set(0f, 0f, 0f, -1f);
                    continue;
                }
                var wave = waves.get(index);
                double distance = TacticalWaves.distance(wave.dx(), wave.dy(), wave.dz(), half);
                uniform.set((float) (wave.dx() * distance / half[0]), (float) (wave.dy() * distance / half[1]),
                        (float) (wave.dz() * distance / half[2]),
                        (g.f.nowMs - wave.atMs()) * .001f);
            }
            g.p.flushText();
            HoloDraw.normal();
            BridgePrograms.SHIELD.bind(g.f);
            if (depth) {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
            }
            RenderSystem.depthMask(false);
            try {
                // Draw the back and front separately. The hull masks only the hidden fragments.
                int tint = token != -2 ? 0x4fb8ff : shieldTint();
                for (int side = 1; side >= -1; side -= 2) {
                    shader.safeGetUniform("Viewport").set((float) centreX, (float) centreY, (float) g.h, (float) side);
                    var buffer = HoloDraw.begin();
                    HoloDraw.quad(buffer, g.p.graphics.pose().last().pose(), area.x(), area.y(),
                            area.right(), area.bottom(), HoloDraw.argb(g.p.alpha, tint));
                    HoloDraw.end();
                }
            } finally {
                RenderSystem.depthMask(true);
                HoloDraw.normal();
                HoloDraw.restore();
            }
            return;
        }
        double rx = half[0], ry = half[1], rz = half[2];
        for (int j = 0; j < 22; j++) {
            double t = Math.PI * (j / 22.0 - .5), u = t + Math.PI / 22;
            for (int i = 0; i < 48; i++) {
                double l = i * Math.PI / 24, m = l + Math.PI / 24;
                double x = Math.cos(l) * Math.cos(t), y = Math.sin(t), z = Math.sin(l) * Math.cos(t);
                double dot = x * camera.eyeX() / rx + y * camera.eyeY() / ry + z * camera.eyeZ() / rz;
                if (dot < 1) {
                    continue;
                }
                project(x * rx, y * ry, z * rz, a);
                project(Math.cos(m) * Math.cos(t) * rx, y * ry, Math.sin(m) * Math.cos(t) * rz, b);
                project(Math.cos(m) * Math.cos(u) * rx, Math.sin(u) * ry, Math.sin(m) * Math.cos(u) * rz, c);
                project(Math.cos(l) * Math.cos(u) * rx, Math.sin(u) * ry, Math.sin(l) * Math.cos(u) * rz, d);
                double rim = 1.0 / dot;
                double pulse = 0;
                if (struck != null && since < 2) {
                    double cos = x * struck.x() + y * struck.y() + z * struck.z();
                    double arc = Math.acos(Math.max(-1, Math.min(1, cos)));
                    double wave = (arc - since * 1.8) * 8;
                    pulse = Math.exp(-2 * since) * (Math.exp(-wave * wave) + Math.exp(-arc * arc * 4));
                }
                double close = !charged || g.f.config.flashReduced() ? 0 : .17 * Math.sin(grow * Math.PI);
                double opacity = (dim ? .35 : 1) * (strong ? .19 : .097) + .51 * rim * rim;
                quad(0x7ac8f9, Math.min(.88, opacity * grow * (charged ? 1 : bubble) + close + .62 * pulse));
            }
        }
    }
}
