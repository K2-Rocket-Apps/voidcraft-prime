package dev.voidcraft.verification.contact;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

final class ReceiptReplay {
    record Rock(int x, int y, int z) {}

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("receipt order");
    }

    private static void sharedTime() {
        var time = new EditWindow(100);
        time.beginTick();
        long start = Long.MAX_VALUE - 5;
        time.enter(start);
        require(time.permits(start + 54));
        time.leave(start + 55);
        // At tick end a new publication may use only what remains.
        time.enter(1000);
        require(time.permits(1044));
        require(!time.permits(1045));
        // A single slow notification may run long. Never admit another edit.
        time.leave(1500);
        time.enter(2000);
        require(!time.permits(2000));
        time.leave(2000);
        time.beginTick();
        time.enter(2100);
        require(time.permits(2199));
        time.leave(2200);
    }

    // peak47, tick 911. Only one server removal fit before the pilot
    // reached the snow and dirt at the same distance along the flight path.
    private static void occupiedHeight() {
        var rocks = Map.of(new Rock(-2176, 129, -2608), 295, new Rock(-2176, 130, -2608), 297,
                new Rock(-2176, 129, -2607), 296, new Rock(-2176, 130, -2607), 298);
        var edits = new ReceiptOrder((x, y, z) -> rocks.getOrDefault(new Rock(x, y, z), -1));
        edits.begin(446);
        edits.project(-2174.9475590996444, 129.71415443703881, -2614.0044054258615,
                -1.8908152041992257, -.12316225265548397, 134.600744220, .34, 1.8);
        for (int expected : new int[] {297, 295, 298, 296, 0}) {
            if (edits.next() != expected)
                throw new AssertionError("crew protection order " + edits.next() + " instead of " + expected);
            edits.confirm(expected);
        }
    }

    private static void guards() {
        var q = new ReceiptOrder((x, y, z) -> x == -2 && y == -1 ? 4 - z : -1);
        q.begin(3);
        q.project(-1.5, -1, .1, 0, 0, 0, .34, 1.8);
        require(q.next() == 0);
        q.begin(5);
        q.project(-1.5, -1, .1, 0, 0, 30, .34, 1.8);
        int first = q.next();
        require(first == 4);
        // A rejected edit must remain pending. No later id may acknowledge it.
        try {
            q.confirm(0);
            throw new AssertionError("confirmation out of order");
        } catch (IllegalStateException expected) {
            require(!q.done(0) && !q.done(first) && q.next() == first);
        }
        q.confirm(first);
        q.begin(5);
        q.project(-1.5, -1, .1, 0, 0, 30, .34, 1.8);
        q.project(-1.5, -1, .1, 0, 0, 30, .34, 1.8);
        require(q.next() == 3);
        q.confirm(3);
        q.begin(5);
        q.project(-1.5, -1, .1, Double.NaN, 0, 30, .34, 1.8);
        for (int i = 0; i < 3; i++) {
            require(q.next() == i);
            q.confirm(i);
        }
        require(q.next() == -1);
    }

    public static void main(String[] args) throws IOException {
        sharedTime();
        occupiedHeight();
        guards();
        var path = new HashMap<Rock, Integer>();
        int issued = 0;
        int total = 0;
        int exposed = 0;
        var edits = new ReceiptOrder((x, y, z) -> path.getOrDefault(new Rock(x, y, z), -1));
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("ridge-crew.txt.gz"))))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] s = line.split(" ");
                if (s[0].equals("edit")) {
                    int id = Integer.parseInt(s[1]);
                    if (id != issued++) throw new AssertionError("missing id");
                    if (s[2].equals("1"))
                        path.put(new Rock(Integer.parseInt(s[3]), Integer.parseInt(s[4]),
                                Integer.parseInt(s[5])), id);
                    continue;
                }
                double x = Double.parseDouble(s[2]), y = Double.parseDouble(s[3]), z = Double.parseDouble(s[4]);
                int end = Integer.parseInt(s[8]);
                edits.begin(end);
                int near = 0;
                for (int i = (int) Math.floor(x - .34); i <= Math.floor(x + .34); i++)
                    for (int j = (int) Math.floor(y - .04); j <= Math.floor(y + 1.84); j++)
                        for (int k = (int) Math.floor(z - .34); k <= Math.floor(z + .34); k++) {
                            var rock = path.get(new Rock(i, j, k));
                            if (rock != null && rock < end && !edits.done(rock)) near++;
                        }
                if (near > 0) {
                    System.out.println("crew touched pending rock on tick " + s[1] + " cells " + near);
                    exposed++;
                }
                edits.project(x, y, z, Double.parseDouble(s[5]), Double.parseDouble(s[6]),
                        Double.parseDouble(s[7]), .34, 1.8);
                int count = Integer.parseInt(s[9]);
                for (int i = 0; i < count; i++) {
                    int id = edits.next();
                    if (id < 0 || id >= end || edits.done(id)) throw new AssertionError("receipt");
                    edits.confirm(id);
                    total++;
                }
            }
        }
        if (issued != 5779 || total != issued || edits.next() >= 0) throw new AssertionError("lost edits");
        if (exposed != 0) throw new AssertionError("exposed for " + exposed + " ticks");
    }
}
