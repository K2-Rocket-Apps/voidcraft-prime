package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

/** Read-only pressure grouping over at most the fitted bays, never a hull or connection scan. */
final class DroneBayRecoveryForecast {
    private DroneBayRecoveryForecast() { }

    static OptionalInt ticks(DroneBaySite bay, List<DroneBaySite> fitted, CompartmentPublishedView view,
            Function<CompartmentId, Optional<CompartmentAtmosphereStatus>> statuses, double exterior,
            AirlockTuning pump, double molarPressure, double threshold) {
        if (bay == null || view == null || view.dirty() || !view.ownershipValid() || fitted == null || statuses == null
                || fitted.isEmpty() || fitted.size() > DroneFleetSnapshot.MAX_BAYS || !fitted.contains(bay)) {
            return OptionalInt.empty();
        }
        var chamberId = view.lookup().compartmentAt(chamberCell(bay)).orElse(null);
        var cabinId = view.lookup().compartmentAt(cabinCell(bay)).orElse(null);
        if (chamberId == null || cabinId == null || chamberId.equals(cabinId)) {
            return OptionalInt.empty();
        }
        var chamber = statuses.apply(chamberId).orElse(null);
        var cabin = statuses.apply(cabinId).orElse(null);
        if (chamber == null || cabin == null || !chamber.id().equals(chamberId) || !cabin.id().equals(cabinId)) {
            return OptionalInt.empty();
        }
        var single = price(bay, chamber, cabin, exterior, pump, molarPressure, threshold, List.of());
        if (single.isEmpty()) {
            return single;
        }
        // Existing gates allow an already depressurized breached cabin to cycle without any pump. No bay's
        // pump may transfer into that breached cabin; preserve this measured zero-conditioning case.
        if (cabin.breached()) {
            return single.getAsInt() == 0 ? single : OptionalInt.empty();
        }
        List<DroneBayPump.Chamber> peers = new ArrayList<>();
        var seen = new HashSet<CompartmentId>();
        seen.add(chamberId);
        for (DroneBaySite peer : fitted) {
            if (peer == null) {
                return OptionalInt.empty();
            }
            if (peer.design() == DroneBayDesign.LEGACY
                    || !view.lookup().compartmentAt(cabinCell(peer)).filter(cabinId::equals).isPresent()) {
                continue;
            }
            var id = view.lookup().compartmentAt(chamberCell(peer)).orElse(null);
            // Clean absence/shared space means this peer cannot pump under equalise()'s own guards. It must
            // not veto healthy-bay reassignment. Do not cache that classification across topology changes.
            if (id == null || id.equals(cabinId) || !seen.add(id)) {
                continue;
            }
            var gas = statuses.apply(id).orElse(null);
            if (gas == null || !gas.id().equals(id)) {
                // A real same-cabin chamber without trustworthy gas is unknown, never an empty reservoir.
                return OptionalInt.empty();
            }
            // Even a breached peer may pass retained gas through an already-open inner connector.
            peers.add(new DroneBayPump.Chamber(gas.pressurePascals(), gas.volumeCells()));
        }
        var estimate = price(bay, chamber, cabin, exterior, pump, molarPressure, threshold, peers);
        return estimate.orElse(0) > 0 && chamber.breached() ? OptionalInt.empty() : estimate;
    }

    private static OptionalInt price(DroneBaySite bay, CompartmentAtmosphereStatus chamber,
            CompartmentAtmosphereStatus cabin, double exterior, AirlockTuning pump, double molarPressure,
            double threshold, List<DroneBayPump.Chamber> peers) {
        return DroneBayPump.recoveryTicks(chamber.pressurePascals(), chamber.volumeCells(),
                cabin.pressurePascals(), cabin.volumeCells(), exterior, bay.design() == DroneBayDesign.BASTION,
                pump, molarPressure, threshold, peers);
    }

    static BlockCell chamberCell(DroneBaySite bay) {
        return bay.dock().offset(0, bay.design() == DroneBayDesign.BASTION ? 6 : 1, 0);
    }

    static BlockCell cabinCell(DroneBaySite bay) {
        return switch (bay.design()) {
            case BASTION -> bay.dock();
            case STRAKE_PORT -> bay.dock().offset(-5, 0, 0);
            case STRAKE_STARBOARD -> bay.dock().offset(5, 0, 0);
            default -> bay.dock().offset(-3, 0, 0);
        };
    }
}
