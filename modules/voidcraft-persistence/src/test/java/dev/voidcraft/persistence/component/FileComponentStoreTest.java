package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileComponentStoreTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    @Test
    @DisplayName("missing files load as empty; a save round-trips; a corrupt file is preserved")
    void saveLoadAndCorruptPreservation(@TempDir Path directory) throws Exception {
        ComponentCodec codec = new ComponentCodec(ProbeTypes.catalog());
        FileComponentStore store = new FileComponentStore(directory, codec);
        assertEquals(ComponentCatalogSnapshot.EMPTY, store.loadCatalog());
        assertTrue(store.loadShip(SHIP).isEmpty());

        ComponentRecord record = registerProbe();
        store.saveCatalog(new ComponentCatalogSnapshot(2L));
        store.saveShip(new ComponentShipSnapshot(SHIP, List.of(record)));
        assertFalse(Files.exists(directory.resolve("catalog.dat.tmp")));
        assertEquals(2L, store.loadCatalog().nextKeyValue());
        assertEquals(List.of(record), store.loadShip(SHIP).orElseThrow().records());
        assertEquals(List.of(SHIP), store.listShips());

        Path shipFile = directory.resolve("ship-7.dat");
        byte[] original = Files.readAllBytes(shipFile);
        Files.write(shipFile, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
        assertThrows(CorruptComponentDataException.class, () -> store.loadShip(SHIP));
        assertEquals(12, Files.readAllBytes(shipFile).length);
        Files.write(shipFile, original);
        assertEquals(record, store.loadShip(SHIP).orElseThrow().records().get(0));
    }

    @Test
    @DisplayName("only dirty ships are rewritten")
    void dirtyPersistenceSkipsCleanShips(@TempDir Path directory) throws Exception {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey a = new ShipKey(1L);
        ShipKey b = new ShipKey(2L);
        registerOn(registry, a, 0);
        registerOn(registry, b, 1);
        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(registry);
        assertTrue(registry.dirtyShips().isEmpty());

        Path fileB = directory.resolve("ship-2.dat");
        byte[] unchanged = java.nio.file.Files.readAllBytes(fileB);
        registerOn(registry, a, 2);
        persister.saveDirty(registry);
        assertEquals(
                java.util.HexFormat.of().formatHex(unchanged),
                java.util.HexFormat.of().formatHex(java.nio.file.Files.readAllBytes(fileB)));
        ComponentRegistry rehydrated = new ComponentRegistry(ProbeTypes.catalog());
        persister.loadAll(rehydrated);
        assertEquals(2, rehydrated.recordsOf(a).size());
        assertEquals(1, rehydrated.recordsOf(b).size());
        assertEquals(4L, rehydrated.nextKeyValue());
    }

    @Test
    @DisplayName("an idle save and a health-only update do not rewrite the catalog")
    void catalogIsNotRewrittenWhenTheCounterIsUnchanged(@TempDir Path directory) throws Exception {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentRecord live = registerOn(registry, SHIP, 0);
        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(registry);
        Path catalog = directory.resolve("catalog.dat");
        byte[] catalogBytes = Files.readAllBytes(catalog);
        persister.saveDirty(registry);
        assertEquals(
                java.util.HexFormat.of().formatHex(catalogBytes),
                java.util.HexFormat.of().formatHex(Files.readAllBytes(catalog)));
        registry.update(
                live.key(),
                SHIP,
                live.revision(),
                new ComponentHealth(4, 10),
                ComponentOperatingState.DEGRADED,
                Optional.of(new ProbeExtension(0)),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
        persister.saveDirty(registry);
        assertEquals(
                java.util.HexFormat.of().formatHex(catalogBytes),
                java.util.HexFormat.of().formatHex(Files.readAllBytes(catalog)));
        assertFalse(registry.catalogDirty());
    }

    @Test
    @DisplayName("a corrupt second ship rolls the registry back to empty")
    void loadAllIsAtomicAcrossShips(@TempDir Path directory) throws Exception {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey a = new ShipKey(1L);
        ShipKey b = new ShipKey(2L);
        registerOn(registry, a, 0);
        registerOn(registry, b, 1);
        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(registry);
        Files.write(directory.resolve("ship-2.dat"), new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
        ComponentRegistry rehydrated = new ComponentRegistry(ProbeTypes.catalog());
        assertThrows(CorruptComponentDataException.class, () -> persister.loadAll(rehydrated));
        assertEquals(0, rehydrated.size());
        assertEquals(1L, rehydrated.nextKeyValue());
    }

    private static ComponentRecord registerProbe() {
        return registerOn(new ComponentRegistry(ProbeTypes.catalog()), SHIP, 0);
    }

    private static ComponentRecord registerOn(ComponentRegistry registry, ShipKey ship, int x) {
        return registry.register(
                ship,
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(x)),
                ComponentCause.FIXTURE,
                new TickStamp(0L)).orElseThrow();
    }
}
