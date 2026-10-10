package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.TrackedVessel;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D11: a vessel is a tracked reference to a ship that already exists. The binding is durable and the
 * tracking is what the ship API says this pass.
 */
class VesselRegistryTest {

    private static final CelestialKey HARNESS = new CelestialKey("voidcraft", "harness");
    private static final CelestialKey PATROL = new CelestialKey("voidcraft", "patrol");
    private static final CelestialKey GHOST = new CelestialKey("voidcraft", "ghost");
    private static final ShipKey ONE = new ShipKey(1);
    private static final ShipKey TWO = new ShipKey(2);

    private RecordCap cap;
    private VesselRegistry registry;

    private static VesselDeclaration declared(CelestialKey key) {
        return new VesselDeclaration(key, SkyAppearance.VESSEL_HULL);
    }

    private static VesselPose pose(double x) {
        return new VesselPose(new WorldPoint(x, 128.5, 0.5), 6.0);
    }

    @BeforeEach
    void setUp() {
        cap = new RecordCap(100);
        registry = new VesselRegistry(cap);
        registry.install(List.of(declared(HARNESS), declared(PATROL)));
    }

    @Test
    @DisplayName("a binding needs a declared vessel, and is idempotent for the same pair")
    void bind() {
        assertEquals(VesselRegistry.Bind.UNDECLARED, registry.bind(GHOST, ONE));
        assertEquals(VesselRegistry.Bind.BOUND, registry.bind(HARNESS, ONE));
        assertEquals(Optional.of(ONE), registry.boundTo(HARNESS));
        long version = registry.version();
        assertEquals(VesselRegistry.Bind.ALREADY_BOUND, registry.bind(HARNESS, ONE));
        assertEquals(version, registry.version(), "binding the same pair again changes nothing");
        assertEquals(Optional.empty(), registry.boundTo(PATROL));
        assertEquals(Set.of(ONE), registry.boundShips());
    }

    @Test
    @DisplayName("one ship is one vessel and one vessel is one ship, so a hull is never projected twice")
    void exclusive() {
        registry.bind(HARNESS, ONE);
        assertEquals(VesselRegistry.Bind.SHIP_BOUND_ELSEWHERE, registry.bind(PATROL, ONE));
        assertEquals(VesselRegistry.Bind.VESSEL_BOUND_ELSEWHERE, registry.bind(HARNESS, TWO));
        assertEquals(Optional.of(ONE), registry.boundTo(HARNESS));
        assertEquals(Optional.empty(), registry.boundTo(PATROL));
        assertTrue(registry.unbind(HARNESS));
        assertEquals(VesselRegistry.Bind.BOUND, registry.bind(HARNESS, TWO), "after an unbind it can move");
        assertEquals(VesselRegistry.Bind.BOUND, registry.bind(PATROL, ONE));
    }

    @Test
    @DisplayName("unbinding removes the binding and the tracking, and says whether there was one")
    void unbind() {
        registry.bind(HARNESS, ONE);
        registry.update(Map.of(ONE, pose(100)));
        assertEquals(1, registry.tracked().size());
        assertTrue(registry.unbind(HARNESS));
        assertEquals(List.of(), registry.tracked());
        assertEquals(Set.of(), registry.boundShips());
        assertEquals(List.of(), registry.snapshot());
        assertFalse(registry.unbind(HARNESS));
    }

    @Test
    @DisplayName("a vessel is tracked only while its ship resolves, and the binding outlives the ship going away")
    void trackedWhileTheShipResolves() {
        registry.bind(HARNESS, ONE);
        assertEquals(List.of(), registry.tracked(), "bound but nothing has resolved it yet");
        registry.update(Map.of(ONE, pose(100)));
        TrackedVessel tracked = registry.tracked().get(0);
        assertEquals(HARNESS, tracked.key());
        assertEquals(ONE, tracked.ship());
        assertEquals(pose(100), tracked.pose());
        assertEquals(SkyAppearance.VESSEL_HULL, tracked.appearance());
        registry.update(Map.of());
        assertEquals(List.of(), registry.tracked(), "the ship was unloaded, destroyed or moved away");
        assertEquals(List.of(new VesselBinding(HARNESS, ONE)), registry.snapshot(), "the binding is kept");
        assertEquals(Set.of(ONE), registry.boundShips(), "and the runtime keeps asking for the ship");
        registry.update(Map.of(ONE, pose(250)));
        assertEquals(pose(250), registry.tracked().get(0).pose(), "it comes back where it now is");
    }

    @Test
    @DisplayName("a pose that is for a ship nothing is bound to is ignored")
    void strayPose() {
        registry.bind(HARNESS, ONE);
        registry.update(Map.of(TWO, pose(1), ONE, pose(2)));
        assertEquals(1, registry.tracked().size());
        assertEquals(ONE, registry.tracked().get(0).ship());
    }

    @Test
    @DisplayName("the tracking version moves when the set of tracked vessels changes, never when a pose does")
    void trackingVersion() {
        registry.bind(HARNESS, ONE);
        long start = registry.trackingVersion();
        registry.update(Map.of(ONE, pose(100)));
        long appeared = registry.trackingVersion();
        assertEquals(start + 1, appeared);
        registry.update(Map.of(ONE, pose(900)));
        registry.update(Map.of(ONE, pose(1_000)));
        assertEquals(appeared, registry.trackingVersion(), "a vessel flying along is not a change of the set");
        registry.update(Map.of());
        assertEquals(appeared + 1, registry.trackingVersion());
        registry.update(Map.of());
        assertEquals(appeared + 1, registry.trackingVersion(), "still gone: no change");
        registry.update(Map.of(ONE, pose(5)));
        registry.unbind(HARNESS);
        assertEquals(appeared + 3, registry.trackingVersion(), "back, then unbound");
    }

    @Test
    @DisplayName("a pack edit that drops a declaration keeps the binding, untracks it, and puts it back when declared")
    void undeclaredBindingIsKept() {
        registry.bind(HARNESS, ONE);
        registry.update(Map.of(ONE, pose(100)));
        long tracking = registry.trackingVersion();
        registry.install(List.of(declared(PATROL)));
        assertEquals(List.of(), registry.tracked());
        assertNotEquals(tracking, registry.trackingVersion());
        assertEquals(List.of(new VesselBinding(HARNESS, ONE)), registry.snapshot());
        assertTrue(registry.status().stream().anyMatch(line -> line.vessel().equals(HARNESS) && !line.declared()
                && line.ship().equals(Optional.of(ONE))), registry.status().toString());
        registry.install(List.of(declared(HARNESS), declared(PATROL)));
        registry.update(Map.of(ONE, pose(100)));
        assertEquals(HARNESS, registry.tracked().get(0).key());
    }

    @Test
    @DisplayName("the status lists every declared vessel and every bound key that is not declared, with the pose")
    void status() {
        registry.bind(HARNESS, ONE);
        registry.update(Map.of(ONE, pose(100)));
        List<VesselRegistry.VesselStatus> status = registry.status();
        assertEquals(2, status.size());
        VesselRegistry.VesselStatus harness = status.stream().filter(line -> line.vessel().equals(HARNESS))
                .findFirst().orElseThrow();
        assertTrue(harness.declared());
        assertTrue(harness.resolved());
        assertEquals(Optional.of(pose(100)), harness.pose());
        VesselRegistry.VesselStatus patrol = status.stream().filter(line -> line.vessel().equals(PATROL))
                .findFirst().orElseThrow();
        assertEquals(Optional.empty(), patrol.ship());
        assertFalse(patrol.resolved());
    }

    @Test
    @DisplayName("at the shared cap a new binding is refused STATE_CAP, earlier bindings stay, and room brings it back")
    void cap() {
        RecordCap small = new RecordCap(2);
        VesselRegistry capped = new VesselRegistry(small);
        small.add(() -> 1);
        capped.install(List.of(declared(HARNESS), declared(PATROL)));
        assertEquals(VesselRegistry.Bind.BOUND, capped.bind(HARNESS, ONE));
        assertEquals(VesselRegistry.Bind.STATE_CAP, capped.bind(PATROL, TWO));
        assertEquals(List.of(new VesselBinding(HARNESS, ONE)), capped.snapshot());
        assertEquals(VesselRegistry.Bind.ALREADY_BOUND, capped.bind(HARNESS, ONE), "a known pair needs no room");
        small.setCapacity(3);
        assertEquals(VesselRegistry.Bind.BOUND, capped.bind(PATROL, TWO));
    }

    @Test
    @DisplayName("a restore keeps a binding for a vessel nobody declares, and the cap never drops one")
    void restore() {
        RecordCap small = new RecordCap(1);
        VesselRegistry restored = new VesselRegistry(small);
        restored.install(List.of(declared(HARNESS)));
        restored.restore(List.of(new VesselBinding(HARNESS, ONE), new VesselBinding(GHOST, TWO)));
        assertEquals(2, restored.size());
        assertEquals(Optional.of(TWO), restored.boundTo(GHOST));
        restored.update(Map.of(ONE, pose(1), TWO, pose(2)));
        assertEquals(List.of(HARNESS), restored.tracked().stream().map(TrackedVessel::key).toList(),
                "only a declared vessel is tracked");
        assertEquals(List.of(new VesselBinding(GHOST, TWO), new VesselBinding(HARNESS, ONE)).stream()
                .sorted(java.util.Comparator.comparing(binding -> binding.vessel().toString())).toList(),
                restored.snapshot());
    }

    @Test
    @DisplayName("tracked vessels come back sorted by key, whatever order they were bound in")
    void trackedOrder() {
        registry.bind(PATROL, TWO);
        registry.bind(HARNESS, ONE);
        registry.update(Map.of(TWO, pose(2), ONE, pose(1)));
        assertEquals(List.of(HARNESS, PATROL), registry.tracked().stream().map(TrackedVessel::key).toList());
    }


    @Test
    @DisplayName("a key no client could be told is simply undeclared, not an exception (review minor 2)")
    void unreplicableKeyIsUndeclared() {
        CelestialKey tooLong = new CelestialKey("voidcraft", "x".repeat(80));
        assertEquals(VesselRegistry.Bind.UNDECLARED, registry.bind(tooLong, ONE));
        assertEquals(List.of(), registry.snapshot());
    }

    @Test
    @DisplayName("only ships of declared vessels are asked for each pass; the binding of an undeclared one is kept "
            + "and reported (review minor 8)")
    void undeclaredBindingIsNotResolved() {
        registry.bind(HARNESS, ONE);
        registry.bind(PATROL, TWO);
        registry.install(List.of(declared(PATROL)));
        assertEquals(Set.of(TWO), registry.boundShips());
        assertEquals(2, registry.snapshot().size(), "both bindings are kept");
        assertTrue(registry.status().stream().anyMatch(line -> line.vessel().equals(HARNESS) && !line.declared()));
        registry.install(List.of(declared(HARNESS), declared(PATROL)));
        assertEquals(Set.of(ONE, TWO), registry.boundShips(), "declared again, asked for again");
    }

    @Test
    @DisplayName("the snapshot is in key-text order whatever order the bindings were made in (review I1)")
    void snapshotOrder() {
        CelestialKey early = new CelestialKey("a", "z");
        CelestialKey late = new CelestialKey("zz", "a");
        registry.install(List.of(declared(late), declared(HARNESS), declared(early)));
        registry.bind(late, ONE);
        registry.bind(early, TWO);
        registry.bind(HARNESS, new ShipKey(3));
        assertEquals(List.of(early, HARNESS, late), registry.snapshot().stream().map(VesselBinding::vessel).toList());
    }
}
