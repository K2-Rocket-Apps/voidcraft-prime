package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Set;

/** Developer-only range requests. All numbers are finite; positions/vectors are on world axes. */
public sealed interface CollisionCommand {
    record Drop(String ship, double height, double vy) implements CollisionCommand { }
    record Ram(String ship, String target, WorldPoint point, double speed, WorldVector offset,
            WorldVector spin) implements CollisionCommand { }
    record Graze(String ship, String target, double speed, double angle) implements CollisionCommand { }
    record Rest(String ship) implements CollisionCommand { }
    /** Read only (#644): where a ship's world anchor is now, so a run can aim from it. */
    record Where(String ship) implements CollisionCommand { }
    record Simple(String verb) implements CollisionCommand { }
    record Record(int ticks) implements CollisionCommand { }
    record Fixture(String kind, int x, int y, int z, boolean hull) implements CollisionCommand { }
    record Target(String ship, String mode, double speed) implements CollisionCommand { }
    /**
     * Issue #666 (B8): remove up to {@code count} of a ship's blocks, layer by layer from one face, while a case may be
     * recording, to measure what the engine does to a body whose mass changes under it. Measurement only.
     */
    record Carve(String ship, int count, String face) implements CollisionCommand { }
    /**
     * Stand a range ship's whole shield down ({@code off}) or raise it ({@code on}) as Tactical's ON/OFF control
     * does, so a real hull (Endeavour, Strake) can be crashed with no bubble taking the blow (C5 is the shield case).
     */
    record Shields(String ship, boolean up) implements CollisionCommand { }
    /** The faces {@link Carve} removes from: the +z face (the bow a ram leads with) or the +x side (off axis). */
    Set<String> CARVE_FACES = Set.of("front", "side");
    /** The most blocks one carve removes. */
    int MAX_CARVE = 10_000;

    static CollisionCommand parse(String command) {
        String[] a = command.strip().split("\\s+");
        try {
            return switch (a[0]) {
                case "status", "reset", "stop" -> { size(a, 1); yield new Simple(a[0]); }
                case "record" -> { size(a, 2); yield new Record(integer(a[1], 1, 10000)); }
                case "rest" -> { size(a, 2); yield new Rest(a[1]); }
                case "where" -> { size(a, 2); yield new Where(a[1]); }
                case "drop" -> {
                    if (a.length != 3 && a.length != 4) { throw bad(); }
                    yield new Drop(a[1], number(a[2], 0, 256), a.length == 4 ? number(a[3], -1000, 1000) : -0.0);
                }
                case "graze" -> {
                    size(a, 5);
                    yield new Graze(a[1], a[2], number(a[3], 0, 1000), number(a[4], 0, 90));
                }
                case "target" -> {
                    size(a, 4);
                    if (!Set.of("stationary", "away", "toward", "opposing", "spin", "raise").contains(a[2])) {
                        throw bad();
                    }
                    yield new Target(a[1], a[2], number(a[3], 0, switch (a[2]) {
                        case "spin" -> 10;
                        case "raise" -> 256;
                        default -> 1000;
                    }));
                }
                case "fixture", "hull" -> {
                    size(a, 5);
                    if (a[0].equals("hull")) { CollisionFixtures.material(a[1]); }
                    else { CollisionFixtures.terrain(a[1]); }
                    yield new Fixture(a[1], integer(a[2], -29999000, 29999000), integer(a[3], -64, 319),
                            integer(a[4], -29999000, 29999000), a[0].equals("hull"));
                }
                case "carve" -> {
                    size(a, 4);
                    if (!CARVE_FACES.contains(a[3])) { throw bad(); }
                    yield new Carve(a[1], integer(a[2], 1, MAX_CARVE), a[3]);
                }
                case "shields" -> {
                    size(a, 3);
                    if (!Set.of("on", "off").contains(a[2])) { throw bad(); }
                    yield new Shields(a[1], a[2].equals("on"));
                }
                case "ram" -> ram(a);
                default -> throw bad();
            };
        } catch (IndexOutOfBoundsException | NumberFormatException malformed) {
            throw bad();
        }
    }

    private static Ram ram(String[] a) {
        int options = a.length;
        for (int i = 2; i < a.length; i++) {
            if (a[i].equals("offset") || a[i].equals("spin")) { options = i; break; }
        }
        if (options != 4 && options != 6) { throw bad(); }
        WorldPoint point = options == 6 ? new WorldPoint(number(a[2], -29999000, 29999000),
                number(a[3], -64, 319), number(a[4], -29999000, 29999000)) : null;
        double speed = number(a[options - 1], 0, 1000);
        WorldVector offset = WorldVector.ZERO;
        WorldVector spin = WorldVector.ZERO;
        var seen = new java.util.HashSet<String>();
        for (int i = options; i < a.length; i += 4) {
            if (i + 3 >= a.length || !Set.of("offset", "spin").contains(a[i]) || !seen.add(a[i])) { throw bad(); }
            double limit = a[i].equals("spin") ? 10 : 256;
            WorldVector v = new WorldVector(number(a[i + 1], -limit, limit), number(a[i + 2], -limit, limit),
                    number(a[i + 3], -limit, limit));
            if (a[i].equals("spin")) { spin = v; } else { offset = v; }
        }
        return new Ram(a[1], point == null ? a[2] : null, point, speed, offset, spin);
    }

    private static void size(String[] a, int size) {
        if (a.length != size) { throw bad(); }
    }

    private static int integer(String a, int min, int max) {
        int value = Integer.parseInt(a);
        if (value < min || value > max) { throw bad(); }
        return value;
    }

    private static double number(String a, double min, double max) {
        double value = Double.parseDouble(a);
        if (!Double.isFinite(value) || value < min || value > max) { throw bad(); }
        return value;
    }

    private static IllegalArgumentException bad() {
        return new IllegalArgumentException("invalid collide request; see docs/dev-commands.md"
                + " (finite, bounded values required)");
    }
}
