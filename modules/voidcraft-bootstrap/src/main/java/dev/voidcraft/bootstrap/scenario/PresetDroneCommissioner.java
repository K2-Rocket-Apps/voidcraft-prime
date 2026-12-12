package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Invoked only by the authoring step of an eligible preset, after physical discovery. */
public final class PresetDroneCommissioner {
    @FunctionalInterface
    public interface StarterLockers {
        /** Returns false while the newly placed locker block entities have yet to arrive. */
        boolean stock(ShipKey ship, List<BlockCell> lockers, List<RepairMaterial> manifest);
    }

    private final RepairDroneSystem fleets;
    private final ComponentRegistry registry;
    private final StarterLockers lockers;

    public PresetDroneCommissioner(RepairDroneSystem fleets, ComponentRegistry registry, StarterLockers lockers) {
        this.fleets = Objects.requireNonNull(fleets);
        this.registry = Objects.requireNonNull(registry);
        this.lockers = Objects.requireNonNull(lockers);
    }

    boolean commission(ScenarioShip ship, ShipHandle handle, PresetDroneBays preset) {
        if (!fleets.fitHistoryAvailable(handle.ship())) {
            throw new ScenarioException("Restore readable fleet data before commissioning " + ship.name());
        }
        if (fleets.fitted(handle.ship())) {
            return true;
        }
        List<DroneBaySite> sites = new ArrayList<>();
        for (var berth : preset.berths) {
            var consumer = registry.inRegion(handle.ship(), BlockRegion.of(ship.local(berth.consumer())))
                    .value().stream().flatMap(List::stream)
                    .filter(record -> PowerTypes.CONSUMER.equals(record.typeId()))
                    .map(ComponentRecord::key).findFirst();
            if (consumer.isEmpty()) {
                return false;
            }
            var design = switch (preset) {
                case ENDEAVOUR, ENDEAVOUR_THREE, HORIZON -> DroneBayDesign.ENDEAVOUR;
                case ENDEAVOUR_TWO, ENDEAVOUR_FOUR, ENDEAVOUR_FIVE, AETERNUM -> DroneBayDesign.ENDEAVOUR_CAPITAL;
                case STRAKE -> sites.isEmpty() ? DroneBayDesign.STRAKE_PORT : DroneBayDesign.STRAKE_STARBOARD;
                case BASTION -> DroneBayDesign.BASTION;
            };
            sites.add(new DroneBaySite(new DroneBayId(sites.size() + 1), preset.grade,
                    ship.local(berth.dock()), ship.local(berth.mouth()), consumer, design));
        }
        List<BlockCell> physical = preset.lockers.stream().map(ship::local).toList();
        if (!lockers.stock(handle.ship(), physical, preset.manifest)) {
            return false;
        }
        // Initial material lives only in these physical barrels. The scheduler withdraws its actual shortfall.
        fleets.fit(handle, sites, physical.size() * 27 * 64);
        for (DroneBaySite site : sites) {
            fleets.commission(handle.ship(), site.id(), preset.grade, ship.name() + " " + site.id().value(), true);
        }
        return true;
    }

    static ScenarioStep step(String label, String name, PresetDroneBays preset) {
        return ScenarioStep.await(ScenarioLifecycle.SETUP, label, "commission the repair bays", 400, run -> {
            var ctx = run.context();
            ScenarioShip ship = ctx.ship(name);
            return ship.handle(ctx.systems().directory())
                    .map(handle -> ctx.systems().droneFitter().commission(ship, handle, preset)).orElse(false);
        }, run -> name + " is waiting for its bay power consumers and physical starter lockers").asStaging();
    }
}
