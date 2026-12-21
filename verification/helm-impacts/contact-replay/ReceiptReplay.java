package dev.voidcraft.adapter.vs.contact;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

final class ReceiptReplay {
    record Rock(int x, int y, int z) {}

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("receipt order");
    }

    // A server task may run recursively from an edit listener. It
    // cannot open a second editing interval or reset the shared clock.
    private static void sharedWakeup() {
        var window = new EditWindow(100);
        long[] clock = {5};
        java.util.function.LongSupplier now = () -> clock[0];
        int[] runs = {0};
        Runnable batch = () -> {
            runs[0]++;
            require(window.permits(clock[0]));
            window.drain(now, () -> { throw new AssertionError("recursive"); });
            clock[0] += 51;
        };
        window.drain(now, batch);
        window.beginTick();
        window.drain(now, batch);
        clock[0] += 1000;
        window.drain(now, batch);
        window.drain(now, batch);
        require(runs[0] == 2);
        window.beginTick();
        try {
            window.drain(now, () -> {
                clock[0] += 101;
                throw new IllegalArgumentException("edit failed");
            });
            throw new AssertionError("swallowed edit failure");
        } catch (IllegalArgumentException expected) {
            window.drain(now, batch);
        }
        window.beginTick();
        window.drain(now, batch);
        require(runs[0] == 3);
    }

    // door61 published two obstructing cells between the last drain
    // of 1148 and the next player observation. A wakeup may advance
    // delivery, never reset the shared allowance or force a new tick.
    private static void latePublication() {
        var queue = new ArrayDeque<Runnable>();
        var time = new EditWindow(100);
        int[] reads = {0};
        EditWindow.Signal[] wake = new EditWindow.Signal[1];
        wake[0] = new EditWindow.Signal(queue::add, () -> {
            time.enter(200);
            if (time.permits(200)) {
                reads[0]++;
                wake[0].publish();
            }
            time.leave(245);
        });
        time.beginTick();
        time.enter(20);
        time.leave(80);
        for (int i = 0; i < 1000; i++) wake[0].publish();
        require(reads[0] == 0 && queue.size() == 1);
        queue.remove().run();
        require(reads[0] == 1 && queue.size() == 1);
        queue.remove().run();
        require(reads[0] == 1 && queue.isEmpty());
        wake[0].publish();
        wake[0].close();
        time.beginTick();
        queue.remove().run();
        wake[0].publish();
        require(reads[0] == 1 && queue.isEmpty());
    }

    private static void noWakeAfterExhaustion() {
        var queue = new ArrayDeque<Runnable>();
        var window = new EditWindow(100);
        var calls = new int[1];
        var signal = window.signal(queue::add, () -> calls[0]++);
        window.beginTick();
        signal.publish();
        window.enter(20);
        window.leave(121);
        queue.remove().run();
        for (int i = 0; i < 1000; i++) signal.publish();
        require(calls[0] == 0 && queue.isEmpty());
        window.beginTick();
        signal.publish();
        signal.publish();
        queue.remove().run();
        require(calls[0] == 1 && queue.isEmpty());
        signal.publish();
        signal.close();
        queue.remove().run();
        require(calls[0] == 1);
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

    // reach57, tick 941. Fifteen removals went through before the
    // next sample. Rock at boot height lost to the extra fall margin.
    private static void bootHeight() {
        var rocks = new HashMap<Rock, Integer>();
        int[][] rows = {
            {1040,7,124,8}, {1037,8,124,8}, {1041,7,124,7}, {1206,7,124,6},
            {1208,7,125,5}, {1196,8,124,5}, {1207,7,124,5}, {1195,8,123,6},
            {1341,8,123,5}, {1205,7,123,6}, {1359,7,123,5}, {1345,8,125,4},
            {1210,7,125,4}, {1342,8,123,4}, {1360,7,123,4}, {1343,8,124,4}, {1209,7,124,4}
        };
        for (var r : rows) rocks.put(new Rock(-2170-r[1], r[2], -2600-r[3]), r[0]);
        var edits = new ReceiptOrder((x, y, z) -> rocks.getOrDefault(new Rock(x, y, z), -1));
        edits.begin(1968);
        edits.project(-2176.4804330281913, 124.15287554015231, -2608.5658536003903,
                -12.035179758969301, -.8415958059917561, 92.393320155346, .34, 1.8);
        for (int i = 0; i < 15; i++) edits.confirm(edits.next());
        if (!edits.done(1209) || !edits.done(1343))
            throw new AssertionError("boot cells behind fall margin");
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

    private static void delayedTrace() {
        // Record completion on the server, emit the trace later. Two batches
        // can share a tick. Preserve the elapsed time of each individual edit.
        var trace = new EditTrace(3);
        trace.record(0, 11, 100, 112, 8);
        trace.record(1, 11, 100, 129, 19);
        trace.record(2, 11, 206, 214, 6);
        require(trace.count() == 3);
        var rows = new ArrayList<String>();
        trace.emit((index, tick, time, elapsed, cpu) ->
                rows.add(index + " " + tick + " " + time + " " + elapsed + " " + cpu));
        require(rows.equals(List.of("0 11 112 12 8", "1 11 129 29 19", "2 11 214 8 6")));
        try {
            trace.record(1, 12, 300, 309, 7);
            throw new AssertionError("overwrote a committed receipt");
        } catch (IllegalArgumentException expected) {
            require(trace.count() == 3);
        }
    }

    // The pilot advanced 15 m between 1098 and 1099 as the hull yawed.
    // Only 26 edits fit before observation. Replay the published subset
    // within the sweep, excluding terrain already delivered before 1098.
    private static void rotatingDeck() throws IOException {
        var path = new HashMap<Rock, Integer>();
        var blocked = new HashSet<Integer>();
        var q = new ReceiptOrder((x,y,z) -> path.getOrDefault(new Rock(x,y,z), -1));
        q.begin(916);
        double[] pose = null, box = null;
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("turn-crew.txt"))) {
            String[] s = line.split(" ");
            switch (s[0]) {
                case "pose" -> pose = Arrays.stream(s).skip(1).mapToDouble(Double::parseDouble).toArray();
                case "box" -> box = Arrays.stream(s).skip(1).mapToDouble(Double::parseDouble).toArray();
                case "rock" -> path.put(new Rock(Integer.parseInt(s[2]), Integer.parseInt(s[3]),
                        Integer.parseInt(s[4])), Integer.parseInt(s[1]));
                case "blocked" -> blocked.add(Integer.parseInt(s[1]));
                default -> throw new AssertionError(line);
            }
        }
        require(pose.length == 16 && box.length == 9 && blocked.size() == 6 && path.size() == 176);
        q.project((box[0]+box[3])/2, box[1]+.04, (box[2]+box[5])/2, 0, 0, 0, .34, 1.8);
        // Local foot position used to enter the helm, transformed by the recorded body.
        q.deck(new org.joml.Vector3d(-28669953.5, 130, 12290062.2),
                new org.joml.Vector3d(pose[9],pose[10],pose[11]),
                new org.joml.Quaterniond(pose[12],pose[13],pose[14],pose[15]),
                new org.joml.Vector3d(pose[0],pose[1],pose[2]),
                new org.joml.Vector3d(pose[3],pose[4],pose[5]),
                new org.joml.Vector3d(pose[6],pose[7],pose[8]), .34, 1.8);
        q.project((box[0]+box[3])/2, box[1]+.04, (box[2]+box[5])/2, box[6],box[7],box[8],.34,1.8);
        for (int i = 0; i < 26; i++) {
            blocked.remove(q.next());
            q.confirm(q.next());
        }
        if (!blocked.isEmpty()) throw new AssertionError("ridge97 pilot intersects " + blocked);
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        rotatingDeck();
        delayedTrace();
        sharedWakeup();
        latePublication();
        // Flight 133. The stopped Minecraft executor ran the task inline
        // on the VS thread. Never enter a server edit from there.
        var notifications = new java.util.concurrent.atomic.AtomicInteger();
        var stopped = new EditWindow.Signal(Runnable::run, notifications::incrementAndGet);
        var physics = new Thread(stopped::publish);
        physics.start();
        physics.join();
        require(notifications.get() == 0);
        stopped.publish();
        require(notifications.get() == 1);
        stopped.close();
        sharedTime();
        noWakeAfterExhaustion();
        occupiedHeight();
        bootHeight();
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
