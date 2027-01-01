package dev.voidcraft.persistence.hull;

import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.header;
import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.parts;
import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.write;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class FileShipPackagesTest {

    @TempDir Path world;

    private static ShipPackage ship(long owner, long save) throws IOException {
        return new ShipPackage(header(owner, save, Optional.empty()), parts());
    }

    private Path file(ShipPackage ship) {
        return world.resolve("voidcraft/engine/ships").resolve(ship.header().id() + ".vship");
    }

    @Test
    void savesAreIdempotentAndAnOlderOwnerOrSaveCannotReplaceTheFile() throws IOException {
        var store = new FileShipPackages(world);
        var current = ship(4, 12);
        assertEquals(List.of(), store.headers());
        assertThrows(IllegalArgumentException.class, () -> store.save(List.of(current, current)));
        assertFalse(Files.exists(file(current)));
        store.save(List.of(current));
        byte[] bytes = Files.readAllBytes(file(current));
        store.save(List.of(current));
        assertArrayEquals(write(current), bytes);
        var changed = parts();
        changed.remove("dry_mask");
        for (var wrong : List.of(ship(3, 13), ship(4, 11), new ShipPackage(current.header(), changed))) {
            assertThrows(IOException.class, () -> store.save(List.of(wrong)));
            assertArrayEquals(bytes, Files.readAllBytes(file(current)));
        }
        var next = ship(5, 13);
        store.save(List.of(next));
        assertEquals(List.of(next.header()), store.headers());
        assertEquals(next, new FileShipPackages(world).load(current.header().id()));
    }

    @Test
    void incomingShipsNeverAppearInTheLiveIndexEvenWithAMatchingId() throws IOException {
        var store = new FileShipPackages(world);
        var move = new ShipHeader.Transfer(ShipHeader.Stage.ARRIVING, new UUID(93, 12));
        var arrival = new ShipPackage(header(5, 13, Optional.of(move)), parts());
        var id = arrival.header().id();
        store.save(List.of(arrival));
        assertTrue(store.headers().isEmpty());
        assertThrows(IOException.class, () -> store.load(id));
        var live = ship(4, 12);
        store.save(List.of(live));
        assertEquals(live, store.load(id));
        assertEquals(List.of(live.header()), store.headers());
        var folder = world.resolve("voidcraft/engine/arriving").resolve(move.id().toString());
        assertArrayEquals(write(arrival), Files.readAllBytes(folder.resolve(id + ".vship")));
        Files.write(file(live), write(arrival));
        assertThrows(IOException.class, store::headers);
        assertThrows(IOException.class, () -> store.load(id));
    }

    @Test
    void anUnplacedShipKeepsItsBytesAndReasonEvenAfterARetry() throws IOException {
        var store = new FileShipPackages(world);
        var saved = ship(1, 1);
        var id = saved.header().id();
        store.save(List.of(saved));
        var folder = Files.createDirectories(world.resolve("voidcraft/engine/aside"));
        String reason = "blocked by terrain";
        Files.writeString(folder.resolve(id + ".txt"), reason);
        assertThrows(IOException.class, () -> store.aside(id, "different reason"));
        store.aside(id, reason);
        assertTrue(store.headers().isEmpty());
        assertFalse(Files.exists(file(saved)));
        assertArrayEquals(write(saved), Files.readAllBytes(folder.resolve(id + ".vship")));
        assertEquals(reason, Files.readString(folder.resolve(id + ".txt")));
    }

    @Test
    void aBlockedMoveSurvivesRestartUntilTheMatchingSaveIsRetried() throws IOException {
        var store = new FileShipPackages(world);
        var live = ship(1, 1);
        store.save(List.of(live));
        var staged = ship(3, 3);
        var temp = file(live).resolveSibling(live.header().id() + ".vship.tmp");
        Files.write(temp, write(staged));
        store = new FileShipPackages(world);
        assertEquals(List.of(live.header()), store.headers());
        var reopened = store;
        assertThrows(IOException.class, () -> reopened.save(List.of(ship(2, 2))));
        assertArrayEquals(write(staged), Files.readAllBytes(temp));
        assertEquals(live, store.load(live.header().id()));
        store.save(List.of(staged));
        assertFalse(Files.exists(temp));
        assertEquals(staged, store.load(live.header().id()));
    }

    @Test
    void aNewerSnapshotCanFollowTwoPendingMovesWithoutRegressing() throws IOException {
        var store = new FileShipPackages(world);
        var live = ship(1, 1);
        store.save(List.of(live));
        var temp = file(live).resolveSibling(live.header().id() + ".vship.tmp");
        var next = temp.resolveSibling(temp.getFileName() + ".new");
        Files.write(temp, write(ship(1, 2)));
        Files.write(next, write(ship(1, 4)));
        assertThrows(IOException.class, () -> store.save(List.of(ship(1, 3))));
        assertArrayEquals(write(ship(1, 2)), Files.readAllBytes(temp));
        assertArrayEquals(write(ship(1, 4)), Files.readAllBytes(next));
        var latest = ship(1, 5);
        store.save(List.of(latest));
        assertEquals(latest, store.load(live.header().id()));
        assertFalse(Files.exists(next));
        assertFalse(Files.exists(temp));
    }

    @Test
    void damagedAndFuturePackagesAreNeverSilentlyReplaced() throws IOException {
        var store = new FileShipPackages(world);
        var live = ship(1, 1);
        var next = ship(2, 2);
        store.save(List.of(live));
        byte[] good = write(live);
        byte[] flip = good.clone();
        flip[flip.length - 1] ^= 1;
        byte[] newer = good.clone();
        ByteBuffer.wrap(newer).putInt(4, 2);
        for (byte[] bad : List.of(flip, newer, Arrays.copyOf(good, good.length - 1), futureRequired(live))) {
            Files.write(file(live), bad);
            assertThrows(IOException.class, () -> store.load(live.header().id()));
            assertThrows(IOException.class, () -> store.save(List.of(next)));
            assertArrayEquals(bad, Files.readAllBytes(file(live)));
        }
        var message = assertThrows(IOException.class, store::headers).getMessage();
        assertTrue(message.contains("future"));
        assertTrue(message.contains(live.header().build()));
    }

    // A newer writer sets the required flag and covers it with a valid index digest.
    private static byte[] futureRequired(ShipPackage live) throws IOException {
        var all = parts();
        all.put("future", new ShipPackage.Part(2, false, new byte[] {42}));
        byte[] bytes = write(new ShipPackage(live.header(), all));
        int end = 44 + ByteBuffer.wrap(bytes).getInt(8);
        int at = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("future", 44);
        assertTrue(at > 44 && at + 10 < end);
        bytes[at + 10] = 1;
        byte[] hash = ShipPackageCodec.digest(Arrays.copyOfRange(bytes, 44, end));
        System.arraycopy(hash, 0, bytes, 12, hash.length);
        return bytes;
    }
}
