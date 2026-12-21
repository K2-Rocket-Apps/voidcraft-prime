package dev.voidcraft.adapter.vs.contact;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class WrenchTest {
    static Vector3d vec(double[] v, int i) {
        return new Vector3d(v[i], v[i+1], v[i+2]);
    }

    public static void main(String[] args) throws Exception {
        queued();
        TrackedPath.check();
        var strike = Files.readAllLines(Path.of("../keel125-strike.txt"));
        for (int side = 0; side < 2; side++) verifyStrike(strike, side);
        var lines = Files.readAllLines(Path.of("../keel125-ground.txt"));
        var a = Arrays.stream(lines.get(0).split(" ")).skip(3).mapToDouble(Double::parseDouble).toArray();
        var b = Arrays.stream(lines.get(lines.size()-1).split(" ")).skip(3).mapToDouble(Double::parseDouble).toArray();
        var rot = new Quaterniond(a[29], a[30], a[31], a[32]);
        var loads = recorded(lines,"VCLOAD ADD 4104 30332 1 ");
        var zero = new Vector3d();
        try {
            new ShipContact.Drive(zero, zero, zero, new Vector3d(0, 10, 0), zero, loads);
            throw new AssertionError("counted the air load twice");
        } catch (IllegalArgumentException expected) {
            // The measured loads already include the external forces.
        }
        var speed = vec(a, 3).fma(1./(60*a[24]), loads.force()).add(0, -10./60, 0);
        Replay.check(speed.distance(vec(b, 3)), 0, 1e-9);
        var drive = loads.predict(vec(a, 6), rot, 1./60, a[25]);
        var spin = ContactSolver.Pose.endSpin(drive, new Vector3d(), 1./60, rot);
        Replay.check(spin.distance(vec(b, 6)), 0, 1e-9);
        Replay.check(rot.difference(new Quaterniond(b[29], b[30], b[31], b[32])).angle(), 0, 1e-7);
    }

    static void queued() {
        var lever = new Vector3d(3, -4, 7);
        var force = new Vector3d(-30, 2, 5);
        var q = new Quaterniond().rotateXYZ(.12, -.35, .45);
        var local = new Vector3d(11, 2, 1);
        var expected = new Vector3d(lever).rotate(q).cross(force).add(new Vector3d(local).rotate(q)).add(0, 3, 0);
        var saved = HostLoads.queued(List.of(new Vector3d(1, 0, 0)), List.of(new Vector3d(0, 3, 0)),
                List.of(), List.of(local), List.of(force), List.of(lever));
        lever.zero();
        force.zero();
        local.zero();
        Replay.check(saved.force().distance(new Vector3d(-29, 2, 5)), 0, 1e-12);
        Replay.check(saved.torque(q).distance(expected), 0, 1e-12);
        for (int mode = 0; mode < 4; mode++) {
            try {
                HostLoads.queued(List.of(), List.of(), mode == 0 ? List.of(new Vector3d(1, 2, 3)) : List.of(),
                        mode == 1 ? List.of(new Vector3d(Double.NaN)) : List.of(),
                        mode == 2 ? List.of(force) : List.of(), mode == 3 ? List.of(lever) : List.of());
                throw new AssertionError("accepted incomplete or unsupported force queue");
            } catch (IllegalArgumentException expectedFailure) { }
        }
    }

    static double[] read(java.util.List<String> lines, String name) {
        return Arrays.stream(lines.stream().filter(l -> l.startsWith("VCERODE " + name + " "))
                .findFirst().orElseThrow().split(" ")).skip(3).mapToDouble(Double::parseDouble).toArray();
    }

    // Remove the two recorded contact commands from the external forces.
    // Reapply the proposed impulse and moment exactly once through the predictor.
    static void verifyStrike(java.util.List<String> lines, int side) {
        var in = read(lines, "INPUT 26462");
        var start = read(lines, "DRIVE 26462");
        var end = read(lines, "DRIVE 26468");
        var mapped = read(lines, "MAPPED 26462");
        double mass = read(lines, "EXTERNAL 26462")[side];
        double moment = read(lines, "HOST 26462")[6 + side];
        int i = 3 * side, j = 18 + 4 * side;
        var rot = new Quaterniond(in[j], in[j+1], in[j+2], in[j+3]);
        var impulse = vec(mapped, i);
        var torque = vec(mapped, 6+i);
        var points = new java.util.ArrayList<HostLoads.Point>();
        var local = new Vector3d();
        var world = new Vector3d();
        int forces = 0, torques = 0;
        for (String line : lines) {
            if (!line.startsWith("VCLOAD ADD 234 26462 " + (side + 1) + " ")) continue;
            String[] fields = line.split(" ");
            var values = Arrays.stream(fields).skip(6).mapToDouble(Double::parseDouble).toArray();
            var v = vec(values, 0);
            switch (fields[5]) {
                case "T" -> {
                    if (v.distance(new Vector3d(torque).mul(60)) < 1e-5) torques++;
                    else world.add(v);
                }
                case "RT" -> local.add(v);
                case "P" -> {
                    if (v.distance(new Vector3d(impulse).mul(60)) < 1e-5) forces++;
                    else points.add(new HostLoads.Point(vec(values, 3), v));
                }
                default -> throw new AssertionError("unexpected load");
            }
        }
        if (forces != 1 || torques != 1) throw new AssertionError("missing or duplicate submission");
        var loads = new HostLoads(new Vector3d(), world, local, points);
        var drive = loads.predict(vec(start, 6+i), rot, 1./60, moment);
        var spin = ContactSolver.Pose.endSpin(drive, torque.div(moment), 1./60, rot);
        Replay.check(spin.distance(vec(end, 6+i)), 0, 1e-9);
        var speed = vec(start, i).fma(1./(60*mass), loads.force()).add(0, -10./60, 0).fma(1./mass, impulse);
        Replay.check(speed.distance(vec(end, i)), 0, 1e-9);
    }

    static HostLoads recorded(java.util.List<String> lines, String prefix) {
        var world = new Vector3d();
        var local = new Vector3d();
        var points = new java.util.ArrayList<HostLoads.Point>();
        for (String line : lines) {
            if (!line.startsWith(prefix)) continue;
            String[] fields = line.split(" ");
            var v = Arrays.stream(fields).skip(6).mapToDouble(Double::parseDouble).toArray();
            switch (fields[5]) {
                case "T" -> world.add(vec(v, 0));
                case "RT" -> local.add(vec(v, 0));
                case "P" -> points.add(new HostLoads.Point(vec(v, 3), vec(v, 0)));
                default -> throw new AssertionError("unexpected force");
            }
        }
        var loads = new HostLoads(new Vector3d(), world, local, points);
        world.zero();
        local.zero();
        points.clear();
        return loads;
    }
}
