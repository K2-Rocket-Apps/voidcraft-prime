package dev.voidcraft.verification.contact;

final class FlightSectionsTest {
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("flight section");
    }

    public static void main(String[] args) {
        // peak47. Supplied positions are section origins, not centres.
        FlightSections path = new FlightSections(-2172, 131, -2780, -.3, .1, 135);
        require(path.near(-2176, 128, -2624));
        checkLight(path);
        checkDispatch(path);
        // Wet67. Tick transforms returned 16.54 m/s during a much faster
        // approach. The ridge was still outside the prioritized corridor.
        var previous = new FlightSections(-2172.083, 130.333, -2783.513, -.055, .023, 22.487);
        var current = new FlightSections(-2172.117, 130.347, -2770.424, -.043, .017, 16.538);
        require(current.tracked(previous, .10).near(-2176, 128, -2624));
        require(!current.tracked(null, .10).near(-2176, 128, -2624));
        require(!current.tracked(previous, Double.NaN).near(-2176, 128, -2624));
        require(!current.tracked(previous, 0).near(-2176, 128, -2624));
        require(!current.tracked(previous, .0001).near(-2176, 128, -2624));
        require(!current.tracked(previous, .9).near(-2176, 128, -2624));
        // Mesh52 had a moving camera about 90 m astern. Normal camera
        // distance kept approaching terrain behind thousands of older jobs.
        double distance = 247 * 247;
        double ranked = path.rank(-2176, 128, -2624, distance);
        require(ranked >= 0 && ranked < 32 * 32);
        require(path.rank(-2176, 128, -2624, 1) == 1);
        require(path.rank(-2016, 128, -2624, distance) == distance);
        require(path.rank(-2176, 128, -2896, distance) == distance);
        require(new FlightSections(0, 80, 0, 0, 0, 0).rank(0, 80, 0, distance) == distance);
        require(new FlightSections(0, 80, 0, Double.NaN, 0, 0).rank(0, 80, 0, distance) == distance);
        require(!path.near(-2176, 128, -2896));
        require(!path.near(-2176, 128, -2224));
        require(!path.near(-2016, 128, -2624));
        require(!path.near(-28669952, 128, 12290048));
        require(new FlightSections(0, 80, 0, 0, -80, 0).near(0, 0, 0));
        require(!new FlightSections(0, 80, 0, 0, 80, 0).near(0, 0, 0));
        require(new FlightSections(0, 80, 0, 0, 0, 0).near(0, 80, 0));
        require(!new FlightSections(0, 80, 0, Double.NaN, 0, 0).near(0, 80, 0));
        require(!new FlightSections(0, 80, 0, 0, 0, 1e10).near(0, 80, 1600));
    }

    // speed69. The last four probes found 33 lit, dirty sections.
    // Prioritizing already created tasks cannot reach an unscheduled one.
    private static void checkDispatch(FlightSections path) {
        var samples = new java.util.HashSet<String>();
        long[] elapsed = {0};
        FlightSections.Visit tick = (x, y, z) -> {
            require((x | y | z) % 16 == 0);
            require(path.near(x, y, z));
            require(samples.add(x + "/" + y + "/" + z));
        };
        path.visit(10, () -> elapsed[0], tick);
        require(samples.contains("-2176/128/-2704"));
        require(samples.contains("-2176/128/-2624"));
        require(!samples.contains("-2176/128/-2816"));
        samples.clear();
        path.visit(10, () -> elapsed[0], (x,y,z) -> {
            tick.section(x, y, z);
            elapsed[0] += 400_000;
        });
        require(samples.size() == 3);
        samples.clear();
        var hover = new FlightSections(-2172, 131, -2780, 0, 0, 0);
        hover.visit(10, () -> 0, tick);
        path.visit(0, () -> 0, tick);
        new FlightSections(0,0,0,0,0,Double.NaN).visit(10, () -> 0, tick);
        require(samples.isEmpty());
        var up = new FlightSections(-.125, 20, .125, 0, 110, 0);
        up.visit(6, () -> 0, (x,y,z) -> samples.add(x + "/" + y + "/" + z));
        require(samples.contains("-16/80/0"));
        require(!samples.contains("-16/128/0"));
    }

    private static void checkLight(FlightSections path) {
        var jobs = new java.util.ArrayDeque<Runnable>();
        var done = new java.util.ArrayList<Integer>();
        long[] time = {Long.MAX_VALUE - 300_000};
        for (int i = 0; i < 60; i++) {
            int id = i;
            jobs.add(() -> {
                done.add(id);
                time[0] += 400_000;
            });
        }
        var stopped = new FlightSections(0, 80, 0, 0, 0, 0);
        require(stopped.lighting(jobs, 10, .2, 10, () -> time[0]) == 0);
        require(path.lighting(jobs, 10, Double.NaN, 10, () -> time[0]) == 0);
        require(path.lighting(jobs, 10, .04, 10, () -> time[0]) == 0);
        require(path.lighting(jobs, 10, .2, 40, () -> time[0]) == 0);
        require(path.lighting(jobs, 10, .2, 10, () -> time[0]) == 3);
        require(done.equals(java.util.List.of(0, 1, 2)));
        require(jobs.size() == 57);
        // light62, last frame before claim. Normal polling kept pace
        // with new chunks but left the old light queue over a second behind.
        var pending = new java.util.ArrayDeque<Runnable>();
        for (int i = 0; i < 315-31; i++) pending.add(() -> {});
        require(path.lighting(pending, 10, .158781205, 31, () -> 0) == 54);
        require(pending.size() == 230);
        // A frame can cover several client ticks and end with identical
        // current and previous tick transforms on the last tick.
        var last = new FlightSections(0, 80, -32, 0, 0, 0);
        require(stopped.lighting(pending, 10, .25, 25, () -> 0, last) == 77);
        require(pending.size() == 153);
        // If tasks add more work, do not drain it in the same pass.
        jobs.clear();
        jobs.add(() -> jobs.add(() -> done.add(4)));
        require(path.lighting(jobs, 10, .2, 10, () -> 0) == 1);
        require(jobs.size() == 1 && done.size() == 3);
    }
}
