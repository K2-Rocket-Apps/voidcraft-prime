package dev.voidcraft.verification.contact;

final class FlightSectionsTest {
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("flight section");
    }

    public static void main(String[] args) {
        // peak47. Supplied positions are section origins, not centres.
        FlightSections path = new FlightSections(-2172, 131, -2780, -.3, .1, 135);
        require(path.near(-2176, 128, -2624));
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
}
