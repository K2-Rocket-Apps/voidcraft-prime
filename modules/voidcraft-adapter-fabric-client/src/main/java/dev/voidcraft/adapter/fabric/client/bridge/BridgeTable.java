package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;

import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Block faces and the light table use the same camera as picks. No world lookups for a contact. */
final class BridgeTable {
    private final double[] a = new double[4], b = new double[4], c = new double[4], d = new double[4];
    private long[] order = new long[0];
    private long token = -1, born;
    private BridgeGlass g;
    private HoloCam camera;
    private Box area;
    private double build;
    private int wasWorking;
    private final long[] broken = new long[16];

    void begin(BridgeGlass glass, Box box) {
        g = glass;
        area = box;
        g.p.clip(box.x(), box.y(), box.w(), box.h());
        g.pass(BridgePrograms.SIGNAL);
        g.fill(box.x(), box.y(), box.w(), box.h(), 0x030a10, 1);
        g.p.additive();
        g.p.bloom(box.x() + box.w() * .5, box.y() + box.h() * .52, box.w() * .6, 0x7398a3, .36);
        for (int i = 0; i < 162; i++) {
            double x = box.x() + box.w() * ((i * 157.71) % 199) / 199;
            double y = box.y() + box.h() * ((i * i * 13.17) % 181) / 181;
            g.fill(x, y, .85, .85, INK, .18 + .12 * Math.sin(i + g.time));
        }
    }

    void end() {
        g.p.unclip();
        g.pass(BridgePrograms.GLASS);
    }

    void deck(double x, double y, double r, double rise) {
        g.pass(BridgePrograms.TABLE);
        g.p.additive();
        double h = r * rise;
        g.p.bloom(x, y, r * 1.22, 0x59b4d0, .4);
        for (int i = 0; i < 192; i++) {
            double t = Math.PI * i / 96, next = t + Math.PI / 96;
            double dx = r * Math.cos(t), dy = h * Math.sin(t);
            double nx = r * Math.cos(next), ny = h * Math.sin(next);
            g.p.quad(x, y, x + dx, y + dy, x + nx, y + ny, x, y, 0x4595b1, .24);
            g.p.line(x + dx, y + dy, x + nx, y + ny, 0x63eeff, .44, 6);
            g.p.line(x + dx, y + dy, x + nx, y + ny, 0xbaffff, 1, 1.8);
            g.p.line(x + dx * .94, y + dy * .94, x + nx * .94, y + ny * .94, CYAN, .55, 1);
            if (i % 2 == 0) {
                double s = i % 8 == 0 ? .91 : .955;
                g.p.line(x + s * dx, y + s * dy, x + dx, y + dy, INK, .85, 1);
            }
        }
        double angle = .57 + .018 * g.time, co = Math.cos(angle), si = Math.sin(angle);
        for (int j = -7; j <= 7; j++) {
            double q = j * .125, span = Math.sqrt(.88 - q * q);
            for (int axis = 0; axis < 2; axis++) {
                double u = axis == 0 ? co : -si, v = axis == 0 ? si : co;
                g.p.line(x + r * (q * v - span * u), y - h * (q * u + span * v),
                        x + r * (q * v + span * u), y - h * (q * u - span * v), INK, .26, .65);
            }
        }
        for (int i = 0; i < 30; i++) {
            double t = i * 7.93;
            double px = x + Math.cos(t) * r * .73, py = y + Math.sin(t) * h * .73;
            double high = (i * .312 + g.time * .17) % 1;
            g.p.line(px, py - high * h, px, py - high * h - 13, CYAN, .25 * (1 - high), .8);
        }
    }

    void ship(TacticalHoloScreen screen, boolean own, boolean shields, List<TargetDesk.Part> parts) {
        TacticalHoloFrame f = g.f;
        Optional<HullSilhouetteClientState.Shell> target = !own && !f.foreignTarget && f.designated != null
                ? HullSilhouetteClientState.shown(f.designated.token(), f.science) : Optional.empty();
        long next = own ? -2 : target.isPresent() ? f.designated.token().value() : -1;
        if (next != token) {
            token = next;
            born = f.nowMs;
            wasWorking = 0;
            Arrays.fill(broken, 0);
        }
        build = f.config.motionReduced() ? 1 : Math.min(1, (f.nowMs - born) / 1350.0);
        double yaw = own ? screen.defenseYaw - .28 : screen.targetYaw;
        double pitch = own ? screen.defensePitch + .09 : screen.targetPitch;
        double zoom = own ? 1.22 : screen.targetZoom;
        double dx = own ? 0 : screen.panX;
        double dy = own ? 0 : screen.panY;
        double centre = area.x() + area.w() * .5;
        deck(centre, area.y() + area.h() * .76, area.w() * .335, .46);
        camera = HoloCam.orbit(area.x() + dx, area.y() + dy + area.h() * (.035 + .17 * (1 - build)),
                area.w(), area.h(), yaw, pitch, 4.8, 0, 0, 0, .75 / zoom);
        BoxMesh mesh = own ? f.own.map(OwnShipHull.Model::mesh).orElse(null)
                : target.map(s -> ContactMeshes.of(s, true)).orElse(null);
        if (mesh == null) {
            return;
        }
        double ceiling = mesh.lowest() + (mesh.highest() - mesh.lowest())
                * Math.min(own ? 1 : screen.cut, build) + .0001;
        f.tableCamera = camera;
        f.tableMesh = mesh;
        f.cutHeight = ceiling;
        double[] ext = faces(mesh, ceiling, !own && TargetDesk.aim(f) instanceof AimSpec.Salvo);
        if (target.isPresent()) {
            markers(screen, target.get().silhouette(), parts, ceiling);
        } else {
            g.pass(BridgePrograms.PARTS);
            for (var mount : f.own.orElseThrow().mounts()) {
                if (mount.y() <= ceiling) {
                    cube(mount.x(), mount.y(), mount.z(), .04, SYSTEM[mount.family().ordinal()], .95);
                }
            }
        }
        if (build < 1 || !own && screen.cut < .999 || !own && parts.isEmpty()) {
            g.pass(BridgePrograms.SCAN);
            double plane = build < 1 || screen.cut < .999 ? ceiling : Math.sin(g.time * 2) * ext[1];
            if (project(-ext[0], plane, -ext[2], a) && project(ext[0], plane, -ext[2], b)
                    && project(ext[0], plane, ext[2], c) && project(-ext[0], plane, ext[2], d)) {
                quad(CYAN, .22);
                g.p.line(a[0], a[1], b[0], b[1], INK, 1, 2);
                g.p.line(b[0], b[1], c[0], c[1], INK, 1, 2);
            }
        }
        if ((own && HoloDefensePage.charges(f) != null || !own && f.target.readings().shield().drawsShell())
                && build > .65 && (own || screen.cut >= .99)) {
            shell(ext, shields);
        }
    }

    private boolean project(double x, double y, double z, double[] point) {
        return camera.project(x, y, z, point);
    }

    private void quad(int colour, double alpha) {
        g.p.quad(a[0], a[1], b[0], b[1], c[0], c[1], d[0], d[1], colour, alpha);
    }

    private double[] faces(BoxMesh mesh, double high, boolean dim) {
        g.pass(BridgePrograms.HULL);
        double[] half = {.12, .12, .12};
        if (order.length < mesh.faces()) {
            order = new long[mesh.faces()];
        }
        int n = 0;
        for (int i = 0; i < mesh.faces(); i++) {
            int normal = mesh.normal(i);
            double x = mesh.centre(i, 0), y = mesh.centre(i, 1), z = mesh.centre(i, 2);
            if (y > high || (camera.eyeX() - x) * BoxMesh.normalComponent(normal, 0)
                    + (camera.eyeY() - y) * BoxMesh.normalComponent(normal, 1)
                    + (camera.eyeZ() - z) * BoxMesh.normalComponent(normal, 2) < 0) {
                continue;
            }
            camera.toCamera(x, y, z, a);
            order[n++] = ((long) (-a[2] * 100000) << 32) | i;
        }
        Arrays.sort(order, 0, n);
        double[][] points = {a, b, c, d};
        for (int j = 0; j < n; j++) {
            int i = (int) order[j];
            boolean ok = true;
            for (int corner = 0; corner < 4; corner++) {
                for (int axis = 0; axis < 3; axis++) {
                    half[axis] = Math.max(half[axis], Math.abs(mesh.at(i, corner, axis)));
                }
                ok &= project(mesh.at(i, corner, 0), Math.min(high, mesh.at(i, corner, 1)),
                        mesh.at(i, corner, 2), points[corner]);
            }
            if (!ok) {
                continue;
            }
            int normal = mesh.normal(i);
            int rgb = BoxMesh.normalComponent(normal, 1) > 0 ? 0x567481
                    : BoxMesh.normalComponent(normal, 0) != 0 ? 0x304958 : 0x1b2a37;
            quad(rgb, dim ? .58 : .94);
            for (int edge = 0; edge < 4; edge++) {
                double[] start = points[edge], end = points[(edge + 1) % 4];
                g.p.line(start[0], start[1], end[0], end[1], 0xbdefff, dim ? .05 : .14, .54);
            }
        }
        return half;
    }

    private void cube(double x, double y, double z, double r, int rgb, double alpha) {
        double sx = Math.copySign(r, camera.eyeX() - x);
        double sy = Math.copySign(r, camera.eyeY() - y);
        double sz = Math.copySign(r, camera.eyeZ() - z);
        project(x - sx, y + sy, z - sz, a);
        project(x + sx, y + sy, z - sz, b);
        project(x + sx, y + sy, z + sz, c);
        project(x - sx, y + sy, z + sz, d);
        quad(rgb, alpha);
        quad(WHITE, alpha * .32);
        project(x + sx, y - sy, z - sz, a);
        project(x + sx, y - sy, z + sz, d);
        quad(rgb, alpha);
        project(x - sx, y - sy, z + sz, a);
        project(x - sx, y + sy, z + sz, b);
        quad(rgb, alpha);
        quad(DARK, alpha * .24);
    }

    private void markers(TacticalHoloScreen screen, HullSilhouetteProjection model, List<TargetDesk.Part> parts,
            double high) {
        TacticalHoloFrame f = g.f;
        g.pass(BridgePrograms.PARTS);
        AimSpec.Salvo salvo = TargetDesk.aim(f) instanceof AimSpec.Salvo selected ? selected : null;
        var networks = TargetDesk.networks(TargetDesk.contact(f));
        boolean first = true;
        int labelled = 0;
        for (var part : parts) {
            var v = part.cell();
            if (v == null) {
                continue;
            }
            var marker = model.marker(v.x(), v.y(), v.z()).orElse(null);
            if (marker == null || marker.y() > high || !project(marker.x(), marker.y(), marker.z(), a)) {
                continue;
            }
            double x = a[0], y = a[1];
            int bit = 1 << part.index();
            int rgb = part.colour();
            int bus = 0;
            boolean picked = salvo != null && salvo.matches(part.index(), part.type());
            for (var network : networks) {
                if ((network.members() & bit) != 0 && screen.tab == 1) {
                    bus = network.index();
                    rgb = BUS[bus - 1];
                    picked |= salvo != null && salvo.networkIndex() == network.index()
                            && salvo.networkVersion() == network.version();
                }
            }
            boolean dead = part.hp() == 0;
            if (dead && (wasWorking & bit) != 0) {
                broken[part.index()] = f.nowMs;
            }
            wasWorking = dead ? wasWorking & ~bit : wasWorking | bit;
            double r = Math.min(14, Math.max(4, a[3] * .05));
            if (area.holds(x, y)) {
                Box hit = new Box((int) (x - r), (int) (y - r), (int) (2 * r), (int) (2 * r));
                f.partBoxes[part.index()] = hit;
                if (!screen.boxMode) {
                    int selectedBus = bus;
                    g.hit(hit, () -> {
                        if (selectedBus == 0) {
                            TargetDesk.pick(screen, f, part.index());
                        } else {
                            networks.stream().filter(net -> net.index() == selectedBus).findFirst().ifPresent(net -> {
                                var order = AimSpec.Salvo.network(net.index(), net.version(),
                                        salvo != null && salvo.destroy(), salvo != null && salvo.spread());
                                screen.submitSet(f.designated.token().value(), order.argument());
                            });
                        }
                    }, TargetDesk.tooltip(part));
                }
            }
            cube(marker.x(), marker.y(), marker.z(), .047, dead ? 0x644849 : picked && bus == 0 ? GOLD : rgb,
                    salvo == null || picked ? 1 : .44);
            if (bus != 0 && (labelled & (1 << bus)) == 0) {
                labelled |= 1 << bus;
                double py = Math.max(area.y() + 64, y - 56);
                g.p.line(x, y, x, py, rgb, .9, .9);
                Box badge = new Box((int) x - 8, (int) py - 8, 16, 16);
                g.plate(badge, rgb, .16, true);
                g.print(TargetDesk.letter(bus), x, py, 13, 1, rgb, 1);
                g.pass(BridgePrograms.PARTS);
            }
            if (picked && !dead) {
                g.pass(BridgePrograms.LOCK);
                corners(x, y, r + 3 + Math.sin(g.time * 5), GOLD);
                if (first && f.lock == LockState.LOCKED) {
                    g.p.dashed(x, y, area.right(), area.y() + area.h() * .55, GOLD, .8, 5, g.time * 20);
                    first = false;
                }
                g.pass(BridgePrograms.PARTS);
            }
            double age = (f.nowMs - broken[part.index()]) / 900.0;
            if (age >= 0 && age < 1 && !f.config.motionReduced() && !f.config.flashReduced()) {
                for (int j = 0; j < 18; j++) {
                    g.fill(x + Math.sin(j * 7.1) * age * 15, y - age * (8 + j) + age * age * 12,
                            1.4, 1.4, GOLD, 1 - age);
                }
            }
        }
    }

    private void corners(double x, double y, double r, int colour) {
        for (int i = 0; i < 4; i++) {
            int sx = (i & 1) == 0 ? 1 : -1, sy = (i & 2) == 0 ? 1 : -1;
            g.fill(x + sx * r - (sx > 0 ? 5 : 0), y + sy * r, 6, 1, colour, 1);
            g.fill(x + sx * r, y + sy * r - (sy > 0 ? 5 : 0), 1, 6, colour, 1);
        }
    }

    private void shell(double[] half, boolean strong) {
        g.pass(BridgePrograms.SHIELD);
        double rx = half[0] * 1.28 + .11, ry = half[1] * 1.33 + .13, rz = half[2] * 1.25 + .11;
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
                quad(0x7ac8f9, (strong ? .24 : .115) + .17 / dot);
            }
        }
    }
}
