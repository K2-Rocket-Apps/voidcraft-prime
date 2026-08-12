package dev.voidcraft.verification.issue3.fixture;

import java.util.List;

/**
 * A generated benchmark fixture.
 *
 * <p>The fixture describes <b>active state</b> — components, compartments,
 * conduits, observers, pathological features, and system cadences — plus the
 * authored block count as a declared number. It deliberately does not enumerate
 * blocks. Enumerating 1.6 million of them would make fixture generation itself
 * proportional to block count, which is the shape of work the whole
 * specification exists to forbid; and no budget in the specification is
 * proportional to it, so nothing downstream needs the enumeration.</p>
 *
 * <p>{@code digest} is SHA-256 over {@code body}, which is a canonical,
 * deterministically ordered text. Two runs of the same generator inputs produce
 * the same digest; the {@code fixture-determinism} scenario proves it, including
 * across a separate process.</p>
 */
public record Fixture(String tierId,
                      String workloadId,
                      String revision,
                      long declaredSeed,
                      long derivedSeed,
                      String specDigest,
                      int blockScale,
                      List<Ship> ships,
                      List<Observer> observers,
                      List<Pathology> pathologies,
                      List<Schedule> schedules,
                      List<String> body,
                      String digest) {

    public record Component(int shipIndex, int componentId, String kind, int x, int y, int z,
                            int compartment, int healthPermille) {
    }

    public record Compartment(int shipIndex, int compartmentId, int volume, int doors, int sealEdges,
                              int neighbours) {
    }

    public record Conduit(int shipIndex, int from, int to, int capacity) {
    }

    public record Ship(int index, String shipId, String classId, long blocks, int activeSystems,
                       List<Component> components, List<Compartment> compartments,
                       List<Conduit> conduits) {
    }

    public record Observer(int observerId, int shipIndex, String role, int x, int y, int z,
                           int interestSize) {
    }

    public record Pathology(int shipIndex, String kind, int size) {
    }

    public record Schedule(String systemKind, int cadenceTicks) {
    }

    public String fixtureId() {
        return tierId + "/" + workloadId;
    }

    public int componentCount() {
        return ships.stream().mapToInt(ship -> ship.components().size()).sum();
    }

    public int compartmentCount() {
        return ships.stream().mapToInt(ship -> ship.compartments().size()).sum();
    }

    public int conduitCount() {
        return ships.stream().mapToInt(ship -> ship.conduits().size()).sum();
    }

    public long blockCount() {
        return ships.stream().mapToLong(Ship::blocks).sum();
    }

    public int activeSystemCount() {
        return ships.stream().mapToInt(Ship::activeSystems).sum();
    }
}
