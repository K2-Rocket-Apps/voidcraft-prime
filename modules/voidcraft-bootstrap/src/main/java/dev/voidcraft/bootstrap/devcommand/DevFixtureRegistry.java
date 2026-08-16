package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * In-memory ledger of what {@code DevFixtureRig} installed on each ship.
 *
 * <p>Nothing here is authoritative state: it is a bounded, session-lifetime index that lets
 * {@code fixture remove} undo exactly what {@code fixture install} did, and nothing else. A dev
 * fixture does not survive a restart and this ledger does not need to either.
 */
final class DevFixtureRegistry {

    private final Map<ShipKey, DevFixtureRecord> installed = new LinkedHashMap<>();

    Optional<DevFixtureRecord> get(ShipKey ship) {
        return Optional.ofNullable(installed.get(Objects.requireNonNull(ship, "ship")));
    }

    boolean isInstalled(ShipKey ship) {
        return installed.containsKey(Objects.requireNonNull(ship, "ship"));
    }

    void put(ShipKey ship, DevFixtureRecord record) {
        installed.put(Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(record, "record"));
    }

    void remove(ShipKey ship) {
        installed.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * One ship's installed fixture: exactly the component and station identities dev fixture
     * install created, so removal never has to guess which live records were fixture-owned.
     *
     * @param components the components fixture install registered, in installation order
     * @param stations the stations fixture install bound, in installation order
     */
    record DevFixtureRecord(List<ComponentKey> components, List<StationId> stations) {

        DevFixtureRecord {
            components = List.copyOf(Objects.requireNonNull(components, "components"));
            stations = List.copyOf(Objects.requireNonNull(stations, "stations"));
        }

        static Builder builder() {
            return new Builder();
        }

        static final class Builder {
            private final List<ComponentKey> components = new ArrayList<>();
            private final List<StationId> stations = new ArrayList<>();

            Builder component(ComponentKey key) {
                components.add(key);
                return this;
            }

            Builder station(StationId id) {
                stations.add(id);
                return this;
            }

            DevFixtureRecord build() {
                return new DevFixtureRecord(components, stations);
            }
        }
    }
}
