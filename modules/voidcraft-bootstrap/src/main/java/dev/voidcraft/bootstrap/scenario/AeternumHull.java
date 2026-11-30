package dev.voidcraft.bootstrap.scenario;

import java.util.List;

/** Assembles the original Strategic dreadnought with its physical service, combat and power systems. */
final class AeternumHull {

    record Build(ShipworksBuild hull, AeternumPowerGrid.Result power) {
    }

    private static Build cached;

    private AeternumHull() {
    }

    static synchronized Build build() {
        if (cached == null) {
            cached = assemble();
        }
        return cached;
    }

    static Build assemble() {
        ShipworksBuild b = AeternumFrame.build();
        AeternumServices.install(b);
        AeternumPressureZones.install(b);
        AeternumOutfit.install(b);
        AeternumPowerGrid.Result power = AeternumPowerGrid.install(b);
        if (b.ship.size() < AeternumFrame.MIN_BLOCKS || b.ship.size() > AeternumFrame.MAX_BLOCKS) {
            throw new IllegalStateException("Aeternum final blueprint outside block budget: " + b.ship.size());
        }
        if (!power.unassigned().isEmpty() || power.networks().values().stream()
                .anyMatch(report -> !report.unreached().isEmpty())
                || power.ties().size() < 200 || power.ties().size() > 300) {
            throw new IllegalStateException("Aeternum power fit-out incomplete: " + power);
        }
        return new Build(b, power);
    }

    static List<HangarSite> hangars() {
        return AeternumServices.HANGARS;
    }
}
