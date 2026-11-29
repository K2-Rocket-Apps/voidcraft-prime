package dev.voidcraft.bootstrap.scenario;

/** Assembles the frame, physical outfit and power grid as a single blueprint. */
final class AeternumHull {

    record Build(ShipworksBuild hull, AeternumPowerGrid.Result power) {
    }

    private AeternumHull() {
    }

    static Build assemble() {
        ShipworksBuild b = AeternumFrame.build();
        AeternumOutfit.install(b);
        AeternumPowerGrid.Result power = AeternumPowerGrid.install(b);
        if (b.ship.size() < AeternumFrame.MIN_BLOCKS || b.ship.size() > AeternumFrame.MAX_BLOCKS) {
            throw new IllegalStateException("Aeternum final blueprint outside block budget: " + b.ship.size());
        }
        return new Build(b, power);
    }
}
