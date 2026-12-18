package dev.voidcraft.verification.contact;

final class FlightSectionsTest {
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("flight section");
    }

    public static void main(String[] args) {
        // peak47. Supplied positions are section origins, not centres.
        FlightSections path = new FlightSections(-2172, 131, -2780, -.3, .1, 135);
        require(path.near(-2176, 128, -2624));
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
